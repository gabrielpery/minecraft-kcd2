package dev.minecome.gameplay;

import dev.minecome.terrain.GroundSurface;
import dev.minecome.terrain.SurfaceMotion;
import net.minecraft.world.RaycastContext;
import net.minecraft.util.hit.HitResult;
import net.minecraft.entity.vehicle.MinecartEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.Vec3d;

/** Search only near the passenger and inside already admitted, loaded terrain. */
public final class GameplayCartLanding {
    private GameplayCartLanding(){}
    private static final int[][] OFFSETS={{1,0},{-1,0},{0,1},{0,-1},{1,1},{-1,1},{-1,-1},{1,-1}};

    public static Vec3d beside(ServerPlayerEntity p,MinecartEntity cart,GroundSurface surface,GameplayBlocks blocks){
        if(cart.getWorld()!=p.getWorld()||blocks==null||!p.isAlive()||p.squaredDistanceTo(cart)>4)return null;
        // Avoid dropping a player off a viaduct or placing a head in the
        // tunnel ceiling. Use actual owned stair/track support at each point.
        for(double step:new double[]{.95,1.48})for(var offset:OFFSETS){
            double x=cart.getX()+offset[0]*step,z=cart.getZ()+offset[1]*step;
            if(!surface.containsFeet(x,z,.31))continue;
            var delta=new Vec3d(x-cart.getX(),0,z-cart.getZ());
            if(SurfaceMotion.limit(surface,cart.getX(),cart.getZ(),.31,delta)!=delta)continue;
            double y=blocks.groundForFeet(p.getWorld(),x,cart.getY()+1,z,.3);
            if(!Double.isFinite(y)||y<cart.getY()-1.25||y>cart.getY()+1.2)continue;
            var target=new Vec3d(x,y,z);
            if(p.squaredDistanceTo(target)>2.85*2.85||!GameplayLanding.standing(p,target))continue;
            // The far side of a tunnel wall may look clear. Reject an
            // intervening collision, including walls across a diagonal.
            double chest=Math.max(cart.getY(),y)+.92;
            var origin=new Vec3d(cart.getX(),chest,cart.getZ());
            var hit=p.getServerWorld().raycast(new RaycastContext(origin,origin.add(delta),
                    RaycastContext.ShapeType.COLLIDER,RaycastContext.FluidHandling.NONE,p));
            if(hit.getType()!=HitResult.Type.BLOCK)return target;
        }
        // Enclosed track or a lone support on a bridge. Prefer the floor
        // beneath the cart over an unchecked vanilla search in AIR.
        double x=cart.getX(),z=cart.getZ();
        if(!surface.containsFeet(x,z,.31))return null;
        double y=blocks.groundForFeet(p.getWorld(),x,cart.getY()+.25,z,.3);
        if(!Double.isFinite(y)||Math.abs(y-cart.getY())>1.25)return null;
        var center=new Vec3d(x,y,z);
        return p.squaredDistanceTo(center)<=2.85*2.85&&GameplayLanding.standing(p,center)?center:null;
    }
}
