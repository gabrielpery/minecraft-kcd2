package dev.minecome.gameplay;

import dev.minecome.terrain.GroundSurface;
import dev.minecome.terrain.SurfaceMotion;
import net.minecraft.world.RaycastContext;
import net.minecraft.util.hit.HitResult;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.HorseEntity;
import net.minecraft.entity.vehicle.MinecartEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.Vec3d;

/** Search only near the passenger and inside already admitted, loaded terrain. */
public final class GameplayPassengerLanding {
    private GameplayPassengerLanding(){}
    private static final int[][] OFFSETS={{1,0},{-1,0},{0,1},{0,-1},{1,1},{-1,1},{-1,-1},{1,-1}};

    public static Vec3d beside(ServerPlayerEntity p,Entity seat,GroundSurface surface,GameplayBlocks blocks){
        boolean horse=seat instanceof HorseEntity;
        if(!horse&&!(seat instanceof MinecartEntity)||seat.getWorld()!=p.getWorld()||blocks==null||
                !p.isAlive()||p.squaredDistanceTo(seat)>(horse?9:4))return null;
        // Avoid dropping a player off a viaduct or placing a head in the
        // tunnel ceiling. Use actual owned stair/track support at each point.
        double[] ranges=horse?new double[]{1.13,1.55}:new double[]{.95,1.48};
        for(double step:ranges)for(var offset:OFFSETS){
            double x=seat.getX()+offset[0]*step,z=seat.getZ()+offset[1]*step;
            if(!surface.containsFeet(x,z,.31))continue;
            var delta=new Vec3d(x-seat.getX(),0,z-seat.getZ());
            if(SurfaceMotion.limit(surface,seat.getX(),seat.getZ(),.31,delta)!=delta)continue;
            double y=blocks.groundForFeet(p.getWorld(),x,seat.getY()+1,z,.3);
            if(!Double.isFinite(y)||y>seat.getY()+1.2)continue;
            if(y<seat.getY()-1.25){
                // Shift during a jump must not warp the rider to the floor.
                if(!horse||seat.isOnGround())continue;
                y=seat.getY();
            }
            var target=new Vec3d(x,y,z);
            if(p.squaredDistanceTo(target)>2.85*2.85||!GameplayLanding.standing(p,target))continue;
            // The far side of a tunnel wall may look clear. Reject an
            // intervening collision, including walls across a diagonal.
            double chest=Math.max(seat.getY(),y)+.92;
            var origin=new Vec3d(seat.getX(),chest,seat.getZ());
            var hit=p.getServerWorld().raycast(new RaycastContext(origin,origin.add(delta),
                    RaycastContext.ShapeType.COLLIDER,RaycastContext.FluidHandling.NONE,p));
            if(hit.getType()!=HitResult.Type.BLOCK)return target;
        }
        // Enclosed track or a lone support on a bridge. Prefer the floor
        // beneath the seat over an unchecked vanilla search in AIR.
        double x=seat.getX(),z=seat.getZ();
        if(!surface.containsFeet(x,z,.31))return null;
        double y=blocks.groundForFeet(p.getWorld(),x,seat.getY()+.25,z,.3);
        if(horse&&!seat.isOnGround()&&y<seat.getY()-1.25)y=seat.getY();
        if(!Double.isFinite(y)||Math.abs(y-seat.getY())>1.25)return null;
        var center=new Vec3d(x,y,z);
        return p.squaredDistanceTo(center)<=2.85*2.85&&GameplayLanding.standing(p,center)?center:null;
    }
}
