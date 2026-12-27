package dev.minecome.gameplay;

import com.google.gson.JsonObject;
import dev.minecome.terrain.GroundCollision;
import net.minecraft.block.BlockState;
import net.minecraft.block.FallingBlock;
import net.minecraft.entity.FallingBlockEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Keep the ordinary FallingBlockEntity, including impact damage, wear and
 * drop rules. Captured terrain contributes collision shapes but its cells are
 * AIR, so the two vanilla support tests need the same extra ground predicate.
 * Only tracked entities originating in an owned cell may transfer ownership.
 * See Yarn 1.21.1+build.3 FallingBlock, FallingBlockEntity and AnvilBlock. */
public final class GameplayAnvilGravity {
    public record Tracked(int id,UUID uuid){}
    private final GameplayBlocks blocks;
    private final GameplayWorld save;
    private final String prefix;
    private final Map<UUID,FallingBlockEntity> falling=new HashMap<>(); // server only
    private volatile List<Tracked> visible=List.of();
    private volatile long groundChecks,started,landed,resumed;
    private volatile UUID lastFall;
    private long frames; // render thread

    GameplayAnvilGravity(GameplayBlocks blocks,GameplayWorld save){
        this.blocks=blocks;
        this.save=save;
        this.prefix="minecome.anvil.v1:"+save.id()+":";
    }
    private boolean owns(World world){
        if(!(world instanceof ServerWorld w)||!w.getServer().isOnThread()||w!=w.getServer().getOverworld())return false;
        // Scheduled block and saved entity ticks can precede the first server
        // observation. Check the path, not a common display name or seed.
        return save.directory().equals(w.getServer().getSavePath(WorldSavePath.ROOT).toAbsolutePath().normalize());
    }
    private boolean ready(World world){
        return blocks.anvilReady(world)&&GroundCollision.matches(world,blocks.anvilSurface(),true);
    }
    private boolean supported(BlockPos pos){
        // Match direct placement. Previously saved, lower cells remain valid.
        double x=pos.getX()+.5,z=pos.getZ()+.5;
        var surface=blocks.anvilSurface();
        return surface.containsFeet(x,z,.5)&&pos.getY()<=GameplayBlocksLedger.workstationBaseY(surface.heightAt(x,z));
    }
    public boolean holdBlock(ServerWorld world,BlockPos pos,BlockState state){
        if(!GameplayBlocks.anvil(state)||!owns(world)||world.getBlockState(pos)!=state||
                !blocks.anvilOwned(pos,state)||!FallingBlock.canFallThrough(world.getBlockState(pos.down())))return false;
        if(supported(pos)){groundChecks++;return true;}
        if(ready(world))return false;
        world.scheduleBlockTick(pos,state.getBlock(),2);
        return true;
    }
    /** Called synchronously after vanilla swaps the source block for the entity,
     * before the server observer retires the old cell. */
    public void spawned(FallingBlockEntity entity){
        var world=entity.getWorld();
        if(!owns(world)||!blocks.anvilOwned(entity.getFallingBlockPos(),entity.getBlockState()))return;
        entity.addCommandTag(prefix+entity.getUuid());
        falling.put(entity.getUuid(),entity);
        lastFall=entity.getUuid();
        started++;
    }
    int activeCount(){return falling.size();}
    /** Pause only our own saved anvils during terrain attach, handoff or exit. */
    public boolean pause(FallingBlockEntity entity){
        if(!GameplayBlocks.anvil(entity.getBlockState())||!owns(entity.getWorld()))return false;
        var id=entity.getUuid();
        if(falling.get(id)!=entity){
            if(!entity.getCommandTags().contains(prefix+id))return false;
            // A saved entity can stream back into a different build. Hold it
            // until there is space in the ledger for its eventual landing.
            if(!ready(entity.getWorld())||!blocks.canResumeAnvil(falling.size()))return true;
            falling.put(id,entity);
            lastFall=id;
            resumed++;
        }
        return !ready(entity.getWorld());
    }
    /** Only a real contact with the virtual slab may raise the landing cell.
     * A collision on top of a Minecraft support keeps the vanilla cell. */
    public BlockPos landingCell(FallingBlockEntity entity,BlockPos original){
        if(!entity.isOnGround()||falling.get(entity.getUuid())!=entity)return original;
        double x=original.getX()+.5,z=original.getZ()+.5;
        var surface=blocks.anvilSurface();
        if(!surface.containsFeet(x,z,.5))return original;
        double ground=surface.heightAt(x,z);
        if(Math.abs(entity.getY()-ground)>1e-5)return original;
        return original.withY(GameplayBlocksLedger.workstationBaseY(ground));
    }
    /** Yarn FallingBlockEntity.tick calls canFallThrough just before it tries
     * placement. Returning true uses vanilla's normal blocked-landing branch
     * (including gamerules) instead of replacing a foreign or occupied cell. */
    public boolean canFallThrough(FallingBlockEntity entity,boolean vanilla){
        if(falling.get(entity.getUuid())!=entity)return vanilla;
        var pos=landingCell(entity,entity.getBlockPos());
        var world=entity.getWorld();
        if(!ready(world)||!world.isChunkLoaded(pos)||!world.getBlockState(pos).isAir()||
                !blocks.anvilDestination(pos))return true;
        return vanilla&&!supported(pos);
    }
    public void landed(World world,BlockPos pos,BlockState state,FallingBlockEntity entity){
        if(falling.get(entity.getUuid())!=entity||entity.getWorld()!=world||!owns(world)||
                !GameplayBlocks.anvil(state)||world.getBlockState(pos)!=state||!blocks.anvilDestination(pos))return;
        blocks.landedAnvil(pos,state);
        falling.remove(entity.getUuid());
        landed++;
    }
    void observe(){
        if(falling.isEmpty()&&visible.isEmpty())return;
        falling.values().removeIf(FallingBlockEntity::isRemoved);
        visible=falling.values().stream().map(e->new Tracked(e.getId(),e.getUuid())).toList();
    }
    public List<Tracked> visible(){return visible;}
    public void rendered(){frames++;}
    void evidence(JsonObject j){
        j.addProperty("anvil_ground_checks",groundChecks);
        j.addProperty("anvil_falls",started);
        j.addProperty("anvil_landings",landed);
        j.addProperty("anvil_resumed_falls",resumed);
        if(lastFall!=null)j.addProperty("anvil_last_fall_id",lastFall.toString());
        j.addProperty("anvil_fall_frames",frames);
        j.addProperty("falling_anvils",visible.size());
    }
}
