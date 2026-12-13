package dev.minecome.hud;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import dev.minecome.terrain.GroundPatch;

/** The rays through the six faces of a box with half extents (a,b,1)
 * cover all directions. The ordinary Minecraft view owns its front face.
 * See McWarpVS for the inverse mapping, including the vertical tile order. */
final class GameplayBlockViews {
    private GameplayBlockViews(){}
    record Face(int column,Vec3d forward,Vec3d right,Vec3d up,double tanX,double tanY){
        Face(int column,Vec3d forward,Vec3d up,double tanX,double tanY){
            this(column,forward,forward.crossProduct(up),up,tanX,tanY);
        }
        boolean hasBlocks(Iterable<BlockPos> cells,Vec3d eye){
            for(var cell:cells)if(intersects(cell,eye))return true;
            return false;
        }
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
