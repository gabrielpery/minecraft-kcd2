package dev.minecome.gameplay;

import net.minecraft.registry.tag.BlockTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/** Validate a landing on the server without loading terrain or creating a ticket. */
public final class GameplayLanding {
    private GameplayLanding(){}

    public static boolean clear(ServerPlayerEntity player,Vec3d destination,double floor){
        var box=player.getBoundingBox().offset(destination.subtract(player.getPos()));
        return clear(player,box,floor);
    }
    static boolean standing(ServerPlayerEntity player,Vec3d p){
        // Dismount may run while the passenger is crouched. Reserve an
        // upright player even when the current entity box is shorter.
        var standing=net.minecraft.entity.EntityType.PLAYER.getSpawnBox(p.x,p.y,p.z);
        return clear(player,standing,p.y);
    }
    private static boolean clear(ServerPlayerEntity player,net.minecraft.util.math.Box box,double floor){
        var world=player.getServerWorld();
        if(!world.getWorldBorder().contains(box)||box.minY<world.getBottomY()||box.maxY>world.getTopY())return false;
        // Dismounting.findRespawnPos, pinned Yarn 1.21.1+build.3 (12,72,
        // 168..206). The captured floor has collision but no vanilla block
        // state. Apply the hazard checks to the entire standing footprint.
        for(var pos:BlockPos.iterate(BlockPos.ofFloored(box.minX,floor-.01,box.minZ),
                BlockPos.ofFloored(box.maxX,box.maxY,box.maxZ))){
            if(!GameplayChunks.loaded(world,pos))return false;
            var state=world.getBlockState(pos);
            if(player.getType().isInvalidSpawn(state)||
                    pos.getY()+1>box.minY&&state.isIn(BlockTags.INVALID_SPAWN_INSIDE))return false;
        }
        if(world.containsFluid(box)||!world.isSpaceEmpty(player,box))return false;
        return true;
    }
}
