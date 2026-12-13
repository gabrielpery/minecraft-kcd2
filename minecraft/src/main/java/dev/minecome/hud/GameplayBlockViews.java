package dev.minecome.hud;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import dev.minecome.terrain.GroundPatch;
import com.google.gson.JsonArray;
import java.util.ArrayList;
import java.util.List;

/** The rays through the six faces of a box with half extents (a,b,1)
 * cover all directions. The ordinary Minecraft view owns its front face.
 * See McWarpVS for the inverse mapping, including the vertical tile order. */
final class GameplayBlockViews {
    private GameplayBlockViews(){}
    // Integer edges shared by the projection, wire and shader. Adjacent
    // subfrusta use the exact same edge even if the split is asymmetric.
    static final int GRID=1024;
    record Tile(Face face,int left,int bottom,int right,int top){
        float x(int edge){return (float)((edge*2.0/GRID-1)*face.tanX()*.05);}
        float y(int edge){return (float)((edge*2.0/GRID-1)*face.tanY()*.05);}
        // A one-unit edge cannot be split on the wire grid, even when a
        // very narrow primary lens gives this side face a large tangent.
        double width(){return right-left<2?0:(right-left)*face.tanX()/256;}
        double height(){return top-bottom<2?0:(top-bottom)*face.tanY()/160;}
        double demand(){return Math.max(width(),height());}
        void split(List<Tile> result){
            if(width()>=height()){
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
        var result=new ArrayList<Tile>(5);
        for(var face:sides(view)){
            var tile=face.crop(cells,view.origin());
            if(tile!=null)result.add(tile);
        }
        // Reallocate unused panels along the least sampled axis, stopping
        // when the panel already matches the central view's angular density.
        double target=GRID*Math.tan(.5*view.verticalFovRadians())/720;
        while(!result.isEmpty()&&result.size()<5){
            int index=0;
            for(int i=1;i<result.size();i++)if(result.get(i).demand()>result.get(index).demand())index=i;
            var tile=result.get(index);
            if(tile.demand()<=target)break;
            result.remove(index).split(result);
        }
        return List.copyOf(result);
    }
    record Face(int column,Vec3d forward,Vec3d right,Vec3d up,double tanX,double tanY){
        Face(int column,Vec3d forward,Vec3d up,double tanX,double tanY){
            this(column,forward,forward.crossProduct(up),up,tanX,tanY);
        }
        Tile crop(Iterable<BlockPos> cells,Vec3d eye){
            double loX=1,loY=1,hiX=-1,hiY=-1;
            for(var cell:cells){
                if(!intersects(cell,eye))continue;
                // Conservative box includes tall walls and fences. If the
                // near plane crosses it we retain the full face. Otherwise
                // projective extrema occur at one of its eight corners.
                double minX=Double.POSITIVE_INFINITY,minY=minX,maxX=-minX,maxY=-minY;
                for(int corner=0;corner<8;corner++){
                    double x=cell.getX()-eye.x+((corner&1)==0?-.01:1.01);
                    double y=cell.getY()-eye.y+((corner&2)==0?-.01:1.51);
                    double z=cell.getZ()-eye.z+((corner&4)==0?-.01:1.01);
                    double d=x*forward.x+y*forward.y+z*forward.z;
                    if(d<=.05)return new Tile(this,0,0,GRID,GRID);
                    double a=(x*right.x+y*right.y+z*right.z)/(d*tanX);
                    double b=(x*up.x+y*up.y+z*up.z)/(d*tanY);
                    minX=Math.min(minX,a);maxX=Math.max(maxX,a);
                    minY=Math.min(minY,b);maxY=Math.max(maxY,b);
                }
                if(minX>1||maxX< -1||minY>1||maxY< -1)continue;
                loX=Math.min(loX,minX);hiX=Math.max(hiX,maxX);
                loY=Math.min(loY,minY);hiY=Math.max(hiY,maxY);
            }
            if(loX>hiX)return null;
            return new Tile(this,low(loX),low(loY),high(hiX),high(hiY));
        }
        private static int low(double edge){return Math.max(0,(int)Math.floor((edge+1)*(GRID/2))-2);}
        private static int high(double edge){return Math.min(GRID,(int)Math.ceil((edge+1)*(GRID/2))+2);}
        Vec3d[] planes(){
            var x=forward.multiply(tanX);var y=forward.multiply(tanY);
            return new Vec3d[]{forward,x.add(right),x.subtract(right),y.add(up),y.subtract(up)};
        }
        // Enclose the complete supported model, including wall/fence tops.
        // A block crossing a frustum boundary must be submitted to both faces.
        boolean intersects(BlockPos cell,Vec3d eye){
            var offset=Vec3d.ofCenter(cell).subtract(eye);
            double d=forward.dotProduct(offset);
            return d>=-1.25 && Math.abs(right.dotProduct(offset))<=d*tanX+1.25*Math.sqrt(1+tanX*tanX)
                && Math.abs(up.dotProduct(offset))<=d*tanY+1.25*Math.sqrt(1+tanY*tanY);
        }
    }
    // Test each plane's farthest box corner. Slabs can be much wider than a
    // block and a slab with its centre outside can still occlude an edge.
    static boolean visible(Vec3d[] planes,GroundPatch.Slab box,Vec3d eye){
        for(var n:planes){
            double x=(n.x>=0?box.maxX():box.minX())-eye.x;
            double y=(n.y>=0?box.maxY():box.minY())-eye.y;
            double z=(n.z>=0?box.maxZ():box.minZ())-eye.z;
            if(x*n.x+y*n.y+z*n.z<-.001)return false;
        }
        return true;
    }
    static Face[] sides(GameplayWorldRenderer.View view){
        var f=view.forward().normalize();
        var r=f.crossProduct(view.up()).normalize();
        var u=r.crossProduct(f);
        double b=Math.tan(view.verticalFovRadians()*.5),a=b*(1280.0/720);
        return new Face[]{
            new Face(0,r,u,1/a,b/a),new Face(1,r.negate(),u,1/a,b/a),
            new Face(2,f.negate(),u,a,b),
            new Face(3,u,f.negate(),a/b,1/b),new Face(4,u.negate(),f,a/b,1/b)
        };
    }
}
