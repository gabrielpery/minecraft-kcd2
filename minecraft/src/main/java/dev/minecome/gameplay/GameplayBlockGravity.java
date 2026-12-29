package dev.minecome.gameplay;

import com.google.gson.JsonObject;
import dev.minecome.terrain.GroundCollision;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.ConcretePowderBlock;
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
public final class GameplayBlockGravity {
    public record Tracked(int id,UUID uuid,boolean granular){}
    private final GameplayBlocks blocks;
    private final GameplayWorld save;
    private static final class Counts {
        final String prefix;
        volatile long groundChecks,started,landed,resumed;
        volatile UUID lastFall;
        long frames; // render thread
        Counts(String kind,UUID world){prefix="minecome."+kind+".v1:"+world+":";}
    }
    private final Counts anvils,granular;
    private final Map<UUID,FallingBlockEntity> falling=new HashMap<>(); // server only
    private volatile List<Tracked> visible=List.of();
    private Counts counts(BlockState state){return GameplayBlocks.granular(state)?granular:anvils;}

    GameplayBlockGravity(GameplayBlocks blocks,GameplayWorld save){
        this.blocks=blocks;
        this.save=save;
        // Preserve exact tags for existing in-flight anvils.
        anvils=new Counts("anvil",save.id());
        granular=new Counts("granular",save.id());
    }
    private boolean owns(World world){
        if(!(world instanceof ServerWorld w)||!w.getServer().isOnThread()||w!=w.getServer().getOverworld())return false;
        // Scheduled block and saved entity ticks can precede the first server
        // observation. Check the path, not a common display name or seed.
        return save.directory().equals(w.getServer().getSavePath(WorldSavePath.ROOT).toAbsolutePath().normalize());
    }
    private boolean ready(World world){
        return blocks.gravityReady(world)&&GroundCollision.matches(world,blocks.gravitySurface(),true);
    }
    private boolean supported(BlockPos pos){
        // Match direct placement. Previously saved, lower cells remain valid.
        double x=pos.getX()+.5,z=pos.getZ()+.5;
        var surface=blocks.gravitySurface();
        return surface.containsFeet(x,z,.5)&&pos.getY()<=GameplayBlocksLedger.surfaceBaseY(surface.heightAt(x,z));
    }
    public boolean holdBlock(ServerWorld world,BlockPos pos,BlockState state){
        if(!GameplayBlocks.falling(state)||!owns(world)||world.getBlockState(pos)!=state||
                !blocks.fallingOwned(pos,state)||!FallingBlock.canFallThrough(world.getBlockState(pos.down())))return false;
        if(supported(pos)){counts(state).groundChecks++;return true;}
        if(ready(world))return false;
        world.scheduleBlockTick(pos,state.getBlock(),2);
        return true;
    }
    /** Called synchronously after vanilla swaps the source block for the entity,
     * before the server observer retires the old cell. */
    public void spawned(FallingBlockEntity entity){
        var world=entity.getWorld();
        if(!owns(world)||!blocks.fallingOwned(entity.getFallingBlockPos(),entity.getBlockState()))return;
        var group=counts(entity.getBlockState());
        if(!entity.addCommandTag(group.prefix+entity.getUuid())){
            throw new IllegalStateException("Could not tag the owned falling block");
        }
        falling.put(entity.getUuid(),entity);
        group.lastFall=entity.getUuid();
        group.started++;
    }
    int activeCount(){return falling.size();}
    /** Pause only our own saved falling blocks during terrain attach, handoff or exit. */
    public boolean pause(FallingBlockEntity entity){
        if(!GameplayBlocks.falling(entity.getBlockState())||!owns(entity.getWorld()))return false;
        var id=entity.getUuid();
        if(falling.get(id)!=entity){
            var group=counts(entity.getBlockState());
            if(!entity.getCommandTags().contains(group.prefix+id))return false;
            // A saved entity can stream back into a different build. Hold it
            // until there is space in the ledger for its eventual landing.
            if(!ready(entity.getWorld())||!blocks.canResumeFall(falling.size()))return true;
            falling.put(id,entity);
            group.lastFall=id;
            group.resumed++;
        }
        return !ready(entity.getWorld());
    }
    /** Only a real contact with the virtual slab may raise the landing cell.
     * A collision on top of a Minecraft support keeps the vanilla cell. */
    public BlockPos landingCell(FallingBlockEntity entity,BlockPos original){
        if(!entity.isOnGround()||falling.get(entity.getUuid())!=entity)return original;
        double x=original.getX()+.5,z=original.getZ()+.5;
        var surface=blocks.gravitySurface();
        if(!surface.containsFeet(x,z,.5))return original;
        double ground=surface.heightAt(x,z);
        if(Math.abs(entity.getY()-ground)>1e-5)return original;
        return original.withY(GameplayBlocksLedger.surfaceBaseY(ground));
    }
    /** Yarn FallingBlockEntity.tick calls canFallThrough just before it tries
     * placement. Returning true uses vanilla's normal blocked-landing branch
     * (including gamerules) instead of replacing a foreign or occupied cell. */
    public boolean canFallThrough(FallingBlockEntity entity,boolean vanilla){
        if(falling.get(entity.getUuid())!=entity)return vanilla;
        var pos=landingCell(entity,entity.getBlockPos());
        var world=entity.getWorld();
        if(!ready(world)||!world.isChunkLoaded(pos)||!world.getBlockState(pos).isAir()||
                !blocks.fallDestination(pos))return true;
        return vanilla&&!supported(pos);
    }
    /** Concrete powder can intercept water along a fast swept ray. Validate
     * the position vanilla actually chose, including when it ignores support. */
    public boolean allowPowderLanding(World world,BlockPos pos,BlockState state,FallingBlockEntity entity){
        if(!(state.getBlock() instanceof ConcretePowderBlock)||falling.get(entity.getUuid())!=entity)return true;
        if(entity.getWorld()!=world||!ready(world)||!world.isChunkLoaded(pos))return false;
        var existing=world.getBlockState(pos);
        return existing.isAir()?blocks.fallDestination(pos):
                existing.isOf(Blocks.WATER)&&blocks.powderWaterDestination(pos);
    }
    public void landed(World world,BlockPos pos,BlockState state,FallingBlockEntity entity){
        if(falling.get(entity.getUuid())!=entity||entity.getWorld()!=world||!owns(world)||
                !GameplayBlocks.falling(state))return;
        var actual=world.getBlockState(pos);
        boolean solid=actual!=state&&state.getBlock() instanceof ConcretePowderBlock&&
                GameplayBlocksPalette.hardens(GameplayBlocks.stateName(state),GameplayBlocks.stateName(actual));
        if(actual!=state&&!solid||!blocks.fallDestination(pos)&&!(solid&&blocks.powderWaterDestination(pos)))return;
        blocks.landedBlock(pos,actual,solid);
        falling.remove(entity.getUuid());
        counts(state).landed++;
    }
    void observe(){
        if(falling.isEmpty()&&visible.isEmpty())return;
        falling.values().removeIf(FallingBlockEntity::isRemoved);
        visible=falling.values().stream().map(e->new Tracked(e.getId(),e.getUuid(),GameplayBlocks.granular(e.getBlockState()))).toList();
    }
    public List<Tracked> visible(){return visible;}
    public void rendered(boolean hasAnvils,boolean hasGranular){
        if(hasAnvils)anvils.frames++;
        if(hasGranular)granular.frames++;
    }
    void evidence(JsonObject j){
        var tracked=visible;
        long grains=tracked.stream().filter(Tracked::granular).count();
        evidence(j,"anvil",anvils);
        evidence(j,"granular",granular);
        j.addProperty("anvil_fall_frames",anvils.frames);
        j.addProperty("granular_rendered_frames",granular.frames);
        j.addProperty("falling_anvils",tracked.size()-grains);
        j.addProperty("falling_granular",grains);
    }
    private static void evidence(JsonObject j,String family,Counts c){
        j.addProperty(family+"_ground_checks",c.groundChecks);
        j.addProperty(family+"_falls",c.started);
        j.addProperty(family+"_landings",c.landed);
        j.addProperty(family+"_resumed_falls",c.resumed);
        if(c.lastFall!=null)j.addProperty(family+"_last_fall_id",c.lastFall.toString());
    }
}
