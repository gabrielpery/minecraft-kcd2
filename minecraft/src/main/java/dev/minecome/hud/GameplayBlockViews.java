package dev.minecome.hud;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.PistonExtensionBlock;
import net.minecraft.block.PistonHeadBlock;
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
    // PistonBlockEntity.getRenderOffsetX/Y/Z and getAmountExtended put
    // the source up to one cell either way along the facing axis. The
    // stationary head's rod reaches 4/16 beyond its cell (PistonHeadBlock
    // static initializer 140..266). Cache the entire sweep so the layout
    // stays valid through animation without retaining a block entity.
    enum Pad {
        BASE(.01,0,.01),BOOK(.08,0,.08),
        MOVE_X(1.01,0,.01),MOVE_Y(.01,1,.01),MOVE_Z(.01,0,1.01),
        HEAD_X(.26,0,.01),HEAD_Y(.01,.25,.01),HEAD_Z(.01,0,.26);
        final double x,y,z;
        Pad(double x,double y,double z){this.x=x;this.y=y;this.z=z;}
        static Pad piston(Direction.Axis axis,boolean moving){
            return switch(axis){
                case X -> moving?MOVE_X:HEAD_X;
                case Y -> moving?MOVE_Y:HEAD_Y;
                case Z -> moving?MOVE_Z:HEAD_Z;
            };
        }
        static Pad forState(BlockState state){
            if(state==null)return BASE;
            if(state.isOf(Blocks.ENCHANTING_TABLE))return BOOK;
            if(state.isOf(Blocks.MOVING_PISTON))return piston(state.get(PistonExtensionBlock.FACING).getAxis(),true);
            if(state.isOf(Blocks.PISTON_HEAD))return piston(state.get(PistonHeadBlock.FACING).getAxis(),false);
            return BASE;
        }
    }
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
        Tile occupied(Footprints footprints){
            int l=right,b=top,r=left,t=bottom;
            int[] bounds=footprints.bounds;
            int end=footprints.ends[face.column];
            for(int i=footprints.starts[face.column];i<end;i+=4){
                if(bounds[i+2]<=left || bounds[i]>=right || bounds[i+3]<=bottom || bounds[i+1]>=top)continue;
                l=Math.min(l,bounds[i]);b=Math.min(b,bounds[i+1]);
                r=Math.max(r,bounds[i+2]);t=Math.max(t,bounds[i+3]);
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
    private record Cell(BlockPos pos,double upper,Pad pad){}
    // The scratch rectangles never leave the render thread. A child panel
    // only visits the footprints on its own face, including after splits.
    private static final class Footprints {
        int[] bounds=new int[4*64];
        final int[] starts=new int[5],ends=new int[5];
        int size;
        void add(int left,int bottom,int right,int top){
            if(size==bounds.length)bounds=java.util.Arrays.copyOf(bounds,size*2);
            bounds[size++]=left;bounds[size++]=bottom;bounds[size++]=right;bounds[size++]=top;
        }
    }
    static final class Planner {
        private final Footprints footprints=new Footprints();
        private final ArrayList<Tile> panels=new ArrayList<>(5);
        private Map<BlockPos,BlockState> revision;
        private Cell[] cells=new Cell[0];
        private GameplayWorldRenderer.View previous;
        private List<Tile> layout=List.of();

        // GameplayRenderStates publishes a new immutable map when any visible
        // state changes. A light update still redraws the world every frame.
        List<Tile> plan(GameplayWorldRenderer.View view,Map<BlockPos,BlockState> blocks){
            if(revision!=blocks){
                var next=new Cell[blocks.size()];
                int i=0;
                for(var entry:blocks.entrySet()){
                    BlockState state=entry.getValue();
                    next[i++]=new Cell(entry.getKey(),plainCube(state)?1.01:1.51,Pad.forState(state));
                }
                reset(next);
                revision=blocks;
            }
            return project(view);
        }

        void prepare(Iterable<BlockPos> source,Predicate<BlockPos> cubes,Predicate<BlockPos> books){
            prepareGeometry(source,cubes,p->books.test(p)?Pad.BOOK:Pad.BASE);
        }
        void prepareGeometry(Iterable<BlockPos> source,Predicate<BlockPos> cubes,java.util.function.Function<BlockPos,Pad> pads){
            var next=new ArrayList<Cell>();
            for(var p:source)next.add(new Cell(p.toImmutable(),cubes.test(p)?1.01:1.51,pads.apply(p)));
            reset(next.toArray(Cell[]::new));
        }
        private void reset(Cell[] next){
            cells=next;previous=null;revision=null;layout=List.of();
        }
        List<Tile> project(GameplayWorldRenderer.View view){
            if(cells.length==0||view.equals(previous))return layout;
            layout=packPanels(view,cells,footprints,panels);
            previous=view;
            return layout;
        }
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
        var planner=new Planner();
        planner.prepare(cells,cubes,books);
        return planner.project(view);
    }
    private static List<Tile> packPanels(GameplayWorldRenderer.View view,Cell[] cells,Footprints footprints,ArrayList<Tile> result){
        result.clear();
        footprints.size=0;
        for(var face:sides(view)){
            footprints.starts[face.column]=footprints.size;
            face.project(cells,view.origin(),footprints);
            footprints.ends[face.column]=footprints.size;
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
        void project(Cell[] cells,Vec3d eye,Footprints footprints){
            var planes=planes();
            for(var geometry:cells){
                var cell=geometry.pos;
                var pad=geometry.pad;
                if(!visible(planes,cell,eye,false,pad))continue;
                // Leave full height for tall walls and fences. If the
                // near plane crosses it we retain the full face. Otherwise
                // projective extrema occur at one of its eight corners.
                double upper=geometry.upper;
                double minX=Double.POSITIVE_INFINITY,minY=minX,maxX=-minX,maxY=-minY;
                for(int corner=0;corner<8;corner++){
                    double x=cell.getX()-eye.x+((corner&1)==0?-pad.x:1+pad.x);
                    double y=cell.getY()-eye.y+((corner&2)==0?-.01-pad.y:upper+pad.y);
                    double z=cell.getZ()-eye.z+((corner&4)==0?-pad.z:1+pad.z);
                    double d=x*forward.x+y*forward.y+z*forward.z;
                    if(d<=.05){
                        footprints.add(0,0,GRID,GRID);
                        return;
                    }
                    double a=(x*right.x+y*right.y+z*right.z)/(d*tanX);
                    double b=(x*up.x+y*up.y+z*up.z)/(d*tanY);
                    minX=Math.min(minX,a);maxX=Math.max(maxX,a);
                    minY=Math.min(minY,b);maxY=Math.max(maxY,b);
                }
                if(minX>1||maxX< -1||minY>1||maxY< -1)continue;
                footprints.add(low(minX),low(minY),high(maxX),high(maxY));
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
        return visible(planes,cell,eye,cube,Pad.BASE);
    }
    static boolean visible(Vec3d[] planes,BlockPos cell,Vec3d eye,BlockState state){
        return visible(planes,cell,eye,false,Pad.forState(state));
    }
    static boolean visible(Vec3d[] planes,BlockPos cell,Vec3d eye,boolean cube,Pad pad){
        double x=cell.getX()-eye.x,y=cell.getY()-eye.y,z=cell.getZ()-eye.z;
        return visible(planes,x-pad.x,y-.01-pad.y,z-pad.z,x+1+pad.x,y+(cube?1.01:1.51)+pad.y,z+1+pad.z);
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
