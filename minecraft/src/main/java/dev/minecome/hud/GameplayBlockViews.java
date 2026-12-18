package dev.minecome.hud;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.Registries;
import dev.minecome.gameplay.GameplayBlocksPalette;
import dev.minecome.terrain.GroundPatch;
import com.google.gson.JsonArray;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** The rays through the six faces of a box with half extents (a,b,1)
 * cover all directions. The ordinary Minecraft view owns its front face.
 * See McWarpVS for the inverse mapping, including the vertical tile order. */
final class GameplayBlockViews {
    private GameplayBlockViews(){}
    // Integer edges shared by the projection, wire and shader. Adjacent
    // subfrusta use the exact same edge even if the split is asymmetric.
    static final int GRID=1024;
    // Yarn 1.21.1+build.3 BookModel.getTexturedModelData gives each
    // cover a 6 x 10 span and a one-unit hinge offset. After the 80°
    // tilt and yaw a corner can extend beyond the 16-wide base.
    private static final double BOOK_PAD=.08;
    // One rounded edge can change which half of a wall receives the last
    // tile. Break close ties spatially without snapping any projected edges.
    private static final double NEAR_TIE=.98;
    private static final Comparator<Tile> SPATIAL=Comparator.comparingInt((Tile t)->t.face.column)
            .thenComparingInt(Tile::left).thenComparingInt(Tile::bottom);
    record Tile(Face face,int left,int bottom,int right,int top){
        private double slopeX(int edge){return (edge*2.0/GRID-1)*face.tanX();}
        private double slopeY(int edge){return (edge*2.0/GRID-1)*face.tanY();}
        float x(int edge){return (float)(slopeX(edge)*.05);}
        float y(int edge){return (float)(slopeY(edge)*.05);}
        // Inward planes through the eye for the same asymmetric frustum
        // passed to setFrustum. A plane test rejects only whole boxes.
        Vec3d[] planes(){
            var f=face.forward();var r=face.right();var u=face.up();
            return new Vec3d[]{f,r.subtract(f.multiply(slopeX(left))),f.multiply(slopeX(right)).subtract(r),
                    u.subtract(f.multiply(slopeY(bottom))),f.multiply(slopeY(top)).subtract(u)};
        }
        // Intersect each padded footprint with this child BEFORE taking the
        // union. A large empty gap between two builds need not spend texels.
        Tile occupied(List<Tile> footprints){
            int l=right,b=top,r=left,t=bottom;
            for(var p:footprints){
                if(p.face()!=face || p.right<=left || p.left>=right || p.top<=bottom || p.bottom>=top)continue;
                l=Math.min(l,p.left);b=Math.min(b,p.bottom);
                r=Math.max(r,p.right);t=Math.max(t,p.top);
            }
            if(l>=r||b>=t)return null;
            return new Tile(face,Math.max(left,l),Math.max(bottom,b),Math.min(right,r),Math.min(top,t));
        }
        // A one-unit edge cannot be split on the wire grid, even when a
        // very narrow primary lens gives this side face a large tangent.
        double width(){return right-left<2?0:(right-left)*face.tanX()/256;}
        double height(){return top-bottom<2?0:(top-bottom)*face.tanY()/160;}
        double demand(){return Math.max(width(),height());}
        void split(List<Tile> result){split(result,0);}
        void split(List<Tile> result,double target){
            if(width()>=height()||(width()>target&&width()>=NEAR_TIE*height())){
                int mid=(left+right)/2;
                result.add(new Tile(face,left,bottom,mid,top));
                result.add(new Tile(face,mid,bottom,right,top));
            }else{
                int mid=(bottom+top)/2;
                result.add(new Tile(face,left,bottom,right,mid));
                result.add(new Tile(face,left,mid,right,top));
            }
        }
    }
    static JsonArray encode(List<Tile> tiles){
        var fields=new JsonArray();
        for(var tile:tiles){
            fields.add(tile.face().column()+1);fields.add(tile.left());fields.add(tile.bottom());
            fields.add(tile.right());fields.add(tile.top());
        }
        return fields;
    }
    static List<Tile> pack(GameplayWorldRenderer.View view,Iterable<BlockPos> cells){
        return pack(view,cells,p->false);
    }
    static List<Tile> pack(GameplayWorldRenderer.View view,Map<BlockPos,BlockState> blocks){
        if(blocks.isEmpty())return List.of();
        var table=Blocks.ENCHANTING_TABLE.getDefaultState();
        return pack(view,blocks.keySet(),cell->plainCube(blocks.get(cell)),
                blocks.containsValue(table)?cell->blocks.get(cell)==table:cell->false);
    }
    static boolean plainCube(BlockState state){
        return state!=null&&state.getEntries().isEmpty()&&unitCube(Registries.BLOCK.getId(state.getBlock()).toString());
    }
    // The enchanting table also has a bare id, but its book can rise
    // above a full cell. Keep all shaped and unknown models padded.
    static boolean unitCube(String id){
        return id!=null&&id.indexOf('[')<0&&!"minecraft:enchanting_table".equals(id)&&GameplayBlocksPalette.supportsState(id);
    }
    static List<Tile> pack(GameplayWorldRenderer.View view,Iterable<BlockPos> cells,Predicate<BlockPos> cubes){
        return pack(view,cells,cubes,cell->false);
    }
    static List<Tile> pack(GameplayWorldRenderer.View view,Iterable<BlockPos> cells,Predicate<BlockPos> cubes,Predicate<BlockPos> books){
        var result=new ArrayList<Tile>(5);
        var footprints=new ArrayList<Tile>();
        for(var face:sides(view)){
            face.project(cells,view.origin(),footprints,cubes,books);
            var tile=new Tile(face,0,0,GRID,GRID).occupied(footprints);
            if(tile!=null)result.add(tile);
        }
        // Reallocate unused panels along the least sampled axis, stopping
        // when the panel already matches the central view's angular density.
        double target=GRID*Math.tan(.5*view.verticalFovRadians())/720;
        while(!result.isEmpty()&&result.size()<5){
            double max=target;
            for(var candidate:result)max=Math.max(max,candidate.demand());
            if(max<=target)break;
            int index=-1;
            for(int i=0;i<result.size();i++){
                var candidate=result.get(i);
                if(candidate.demand()>target&&candidate.demand()>=NEAR_TIE*max&&
                        (index<0||SPATIAL.compare(candidate,result.get(index))<0))index=i;
            }
            var tile=result.remove(index);
            int firstChild=result.size();
            tile.split(result,target);
            for(int i=result.size()-1;i>=firstChild;i--){
                var clipped=result.get(i).occupied(footprints);
                if(clipped==null)result.remove(i);else result.set(i,clipped);
            }
        }
        result.sort(SPATIAL);
        return List.copyOf(result);
    }
    record Face(int column,Vec3d forward,Vec3d right,Vec3d up,double tanX,double tanY){
        Face(int column,Vec3d forward,Vec3d up,double tanX,double tanY){
            this(column,forward,forward.crossProduct(up),up,tanX,tanY);
        }
        void project(Iterable<BlockPos> cells,Vec3d eye,List<Tile> footprints,Predicate<BlockPos> cubes,Predicate<BlockPos> books){
            var planes=planes();
            for(var cell:cells){
                double pad=books.test(cell)?BOOK_PAD:.01;
                if(!visible(planes,cell,eye,false,pad))continue;
                // Leave full height for tall walls and fences. If the
                // near plane crosses it we retain the full face. Otherwise
                // projective extrema occur at one of its eight corners.
                double upper=cubes.test(cell)?1.01:1.51;
                double minX=Double.POSITIVE_INFINITY,minY=minX,maxX=-minX,maxY=-minY;
                for(int corner=0;corner<8;corner++){
                    double x=cell.getX()-eye.x+((corner&1)==0?-pad:1+pad);
                    double y=cell.getY()-eye.y+((corner&2)==0?-.01:upper);
                    double z=cell.getZ()-eye.z+((corner&4)==0?-pad:1+pad);
                    double d=x*forward.x+y*forward.y+z*forward.z;
                    if(d<=.05){
                        footprints.add(new Tile(this,0,0,GRID,GRID));
                        return;
                    }
                    double a=(x*right.x+y*right.y+z*right.z)/(d*tanX);
                    double b=(x*up.x+y*up.y+z*up.z)/(d*tanY);
                    minX=Math.min(minX,a);maxX=Math.max(maxX,a);
                    minY=Math.min(minY,b);maxY=Math.max(maxY,b);
                }
                if(minX>1||maxX< -1||minY>1||maxY< -1)continue;
                footprints.add(new Tile(this,low(minX),low(minY),high(maxX),high(maxY)));
            }
        }
        private static int low(double edge){return Math.max(0,(int)Math.floor((edge+1)*(GRID/2))-2);}
        private static int high(double edge){return Math.min(GRID,(int)Math.ceil((edge+1)*(GRID/2))+2);}
        Vec3d[] planes(){
            return new Tile(this,0,0,GRID,GRID).planes();
        }
    }
    static boolean visible(Vec3d[] planes,BlockPos cell,Vec3d eye){
        return visible(planes,cell,eye,false);
    }
    static boolean visible(Vec3d[] planes,BlockPos cell,Vec3d eye,boolean cube){
        return visible(planes,cell,eye,cube,.01);
    }
    static boolean visible(Vec3d[] planes,BlockPos cell,Vec3d eye,BlockState state){
        return visible(planes,cell,eye,false,state!=null&&state.isOf(Blocks.ENCHANTING_TABLE)?BOOK_PAD:.01);
    }
    private static boolean visible(Vec3d[] planes,BlockPos cell,Vec3d eye,boolean cube,double pad){
        double x=cell.getX()-eye.x,y=cell.getY()-eye.y,z=cell.getZ()-eye.z;
        return visible(planes,x-pad,y-.01,z-pad,x+1+pad,y+(cube?1.01:1.51),z+1+pad);
    }
    // Yarn 1.21.1+build.3 BakedQuadFactory.packVertexData allocates 32
    // words, then writes XYZ float bits at each vertex index times eight.
    static boolean insideCube(int[] data){
        if(data.length!=32)return false;
        for(int i=0;i<32;i+=8)for(int j=0;j<3;j++){
            float coordinate=Float.intBitsToFloat(data[i+j]);
            if(!(coordinate>=0&&coordinate<=1))return false;
        }
        return true;
    }
    // Test each plane's farthest box corner. Slabs can be much wider than a
    // block and a slab with its centre outside can still occlude an edge.
    static boolean visible(Vec3d[] planes,GroundPatch.Slab box,Vec3d eye){
        return visible(planes,box.minX()-eye.x,box.minY()-eye.y,box.minZ()-eye.z,
                box.maxX()-eye.x,box.maxY()-eye.y,box.maxZ()-eye.z);
    }
    private static boolean visible(Vec3d[] planes,double x0,double y0,double z0,double x1,double y1,double z1){
        for(var n:planes){
            double x=n.x>=0?x1:x0,y=n.y>=0?y1:y0,z=n.z>=0?z1:z0;
            if(x*n.x+y*n.y+z*n.z<-.001)return false;
        }
        return true;
    }
    static Face primary(GameplayWorldRenderer.View view){
        var f=view.forward().normalize();
        var r=f.crossProduct(view.up()).normalize();
        var u=r.crossProduct(f);
        // The 560-row primary viewport still uses the full framebuffer lens.
        double b=Math.tan(view.verticalFovRadians()*.5),a=b*(1280.0/720);
        return new Face(-1,f,r,u,a,b);
    }
    static Face[] sides(GameplayWorldRenderer.View view){
        var main=primary(view);
        var f=main.forward();var r=main.right();var u=main.up();
        double a=main.tanX(),b=main.tanY();
        return new Face[]{
            new Face(0,r,u,1/a,b/a),new Face(1,r.negate(),u,1/a,b/a),
            new Face(2,f.negate(),u,a,b),
            new Face(3,u,f.negate(),a/b,1/b),new Face(4,u.negate(),f,a/b,1/b)
        };
    }
}
