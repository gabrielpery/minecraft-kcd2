package dev.minecome.hud;

import dev.minecome.gameplay.GameplayChunks;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/** Fallback for a missing or unset checkpoint. Never changes an explicit spawn. */
final class GameplayRespawnSite {
    private GameplayRespawnSite(){}

    static Vec3d atOrigin(ServerPlayerEntity player,GroundSurface surface){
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
        var box=player.getBoundingBox().offset(destination.subtract(player.getPos()));
        var world=player.getServerWorld();
        if(!world.getWorldBorder().contains(box)||box.minY<world.getBottomY()||box.maxY>world.getTopY())return null;
        // Dismounting.findRespawnPos, pinned Yarn 1.21.1+build.3 (12,72,
        // 168..206). The captured floor has collision but no vanilla block
        // state. Apply the hazard checks to the entire standing footprint.
        for(var pos:BlockPos.iterate(BlockPos.ofFloored(box.minX,floor-.01,box.minZ),
                BlockPos.ofFloored(box.maxX,box.maxY,box.maxZ))){
            if(!GameplayChunks.loaded(world,pos))return null;
            var state=world.getBlockState(pos);
            if(player.getType().isInvalidSpawn(state)||
                    pos.getY()+1>box.minY&&state.isIn(BlockTags.INVALID_SPAWN_INSIDE))return null;
        }
        if(world.containsFluid(box)||!world.isSpaceEmpty(player,box))return null;
        return destination;
    }
}
