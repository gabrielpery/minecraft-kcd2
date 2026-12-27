package dev.minecome.gameplay;

import net.minecraft.client.world.ClientWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldView;

/** A non-loading presence check on the owning game thread.
 * Pinned Yarn 1.21.1+build.3 ClientWorld.isChunkLoaded(II) returns true
 * unconditionally, even for a distant position. ChunkManager.isChunkLoaded
 * calls getChunk(x,z,FULL,false), which rejects absent and recycled slots.
 * Keep ServerWorld's original check. Inspected with javap -c in
 * runtime/evidence/runner-20261227/{WorldView,ClientWorld,ChunkManager,ClientChunkManager}.javap.
 */
public final class GameplayChunks {
    private GameplayChunks(){}
    public static boolean loaded(WorldView world,BlockPos pos){
        return world instanceof ClientWorld client
                ?client.getChunkManager().isChunkLoaded(pos.getX()>>4,pos.getZ()>>4)
                :world.isChunkLoaded(pos);
    }
}
