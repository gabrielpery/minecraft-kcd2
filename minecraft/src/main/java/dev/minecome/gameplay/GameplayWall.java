package dev.minecome.gameplay;

import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

/** Snap one verified static surface to the same integer grid used for floor placement. */
final class GameplayWall {
    private GameplayWall(){}

    static boolean valid(boolean known,boolean terrain,double distance,Vec3d d,Vec3d normal){
        return known&&!terrain&&distance>=.10&&distance<=4.5&&
                Math.abs(normal.lengthSquared()-1)<=.01&&Math.abs(normal.y)<=.20&&
                Math.max(Math.abs(normal.x),Math.abs(normal.z))>=.94&&normal.dotProduct(d)<=-.15;
    }

    static BlockHitResult hit(GameplayBlocks.Aim ray){
        var n=ray.wallNormal();
        if(n==null)throw new IllegalArgumentException("native_obstruction");
        var d=ray.direction();var o=ray.origin();
        double range=ray.obstructionDistance();
        var point=o.add(d.multiply(range));
        boolean x=Math.abs(n.x)>Math.abs(n.z);
        int sign=(x?n.x:n.z)<0?-1:1;
        double along=x?d.x:d.z;
        if(sign*along>-.10||ray.cameraOrigin().subtract(point).dotProduct(n)<-.05)
            throw new IllegalArgumentException("wall_angle");
        // Snap the back of the cube to the nearest grid plane. At an
        // exact half block prefer an embedded back to a floating gap.
        double at=x?point.x:point.z;
        int plane=(int)(sign<0?Math.floor(at+.5):Math.ceil(at-.5));
        double t=(plane-(x?o.x:o.z))/along;
        if(t<.10)throw new IllegalArgumentException("wall_angle");
        // If the snapped plane is on the near side, use the tangent and
        // height where the ray exits the cube. Never trace through the wall
        // to choose a different row on its far side.
        var visible=t<range?o.add(d.multiply(t)):point;
        var pos=x?new Vec3d(plane,visible.y,visible.z):new Vec3d(visible.x,visible.y,plane);
        var side=x?(sign<0?Direction.WEST:Direction.EAST):(sign<0?Direction.NORTH:Direction.SOUTH);
        var target=BlockPos.ofFloored(pos);
        if(sign<0)target=target.offset(side);
        return new BlockHitResult(pos,side,target,false);
    }
}
