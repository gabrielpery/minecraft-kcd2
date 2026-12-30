package dev.minecome.hud;

import dev.minecome.gameplay.GameplayLanding;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.Vec3d;

/** Fallback for a missing or unset checkpoint. Never changes an explicit spawn. */
public final class GameplayRespawnSite {
    private GameplayRespawnSite(){}

    public static Vec3d atOrigin(ServerPlayerEntity player,GroundSurface surface){
        var origin=clearGround(player,surface,0,0);
        if(origin!=null)return origin;
        // The origin is a corner shared by four blocks. Try their centres
        // first, then the closest clear centre in a bounded neighbourhood.
        Vec3d nearest=null;
        double best=Double.POSITIVE_INFINITY;
        for(int x=-4;x<4;x++)for(int z=-4;z<4;z++){
            double cx=x+.5,cz=z+.5,distance=cx*cx+cz*cz;
            if(distance>=best)continue;
            var target=clearGround(player,surface,cx,cz);
            if(target!=null){
                if(distance==.5)return target;
                best=distance;nearest=target;
            }
        }
        if(nearest==null)throw new IllegalStateException("No clear captured ground near respawn origin");
        return nearest;
    }

    private static Vec3d clearGround(ServerPlayerEntity player,GroundSurface surface,double x,double z){
        if(!surface.containsFeet(x,z,.31))return null;
        double floor=surface.groundForFeet(x,z,.3);
        if(!Double.isFinite(floor))return null;
        var destination=new Vec3d(x,floor+.05,z);
        return GameplayLanding.clear(player,destination,floor)?destination:null;
    }
}
