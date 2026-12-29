package dev.minecome.gameplay;

import dev.minecome.terrain.SurfaceMotion;

import com.google.gson.JsonObject;
import dev.minecome.terrain.GroundCollision;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.TntEntity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.mob.CreeperEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.TypeFilter;
import net.minecraft.world.World;
import net.minecraft.world.explosion.Explosion;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Owns real vanilla TNT entities; fuse, physics, explosion power, drops and damage stay vanilla.
 * Hooks inspected in pinned Yarn1.21.1 TntBlock/TntEntity/Explosion/AbstractBlock.
 * The persisted tag freezes a fuse whenever its exact gameplay world is detached.
 */
public final class GameplayTnt {
    private static volatile GameplayTnt active;
    private static final class Entry {
        final TntEntity entity;final UUID originalOwner;boolean ground=true,paused;
        Prime ignition;
        Entry(TntEntity entity,UUID originalOwner){this.entity=entity;this.originalOwner=originalOwner;}
    }
    private final GameplayBlocks blocks;private final GameplayWorld save;private final boolean enabled;
    private volatile GroundSurface surface;private volatile MinecraftServer server;private volatile ServerWorld world;
    private Object clientWorld;private UUID playerId;private volatile Set<UUID> visible=Set.of(),known=Set.of(),suspended=Set.of();
    private volatile long nextResumeScan;
    private final Map<UUID,Entry> entities=new LinkedHashMap<>(); // Server thread only.
    private volatile boolean closing,serverClosed;private volatile String failure;
    private volatile long primed,chainPrimed,poweredPrimed,explosions,creeperExplosions,resumed,ownerlessResumed,frozenOnStop,groundRecoveries,affectedOwnedBlocks;
    private volatile long boundaryClips,boundaryRecoveries;
    public GameplayTnt(GameplayBlocks blocks,GameplayWorld save,GroundSurface surface){
        this.blocks=blocks;this.save=save;this.surface=surface;enabled=blocks.worldBlocksEnabled();
        if(enabled){if(active!=null&&!active.closing)throw new IllegalStateException("TNT controller already owned");active=this;}
    }
    public void client(MinecraftClient client){
        if(!enabled||closing)return;
        if(!client.isOnThread()||client.world==null||client.player==null||client.getServer()==null)throw new IllegalStateException("TNT client unavailable");
        if(clientWorld==null){clientWorld=client.world;playerId=client.player.getUuid();}
        if(client.world!=clientWorld||!client.player.getUuid().equals(playerId)||server!=null&&client.getServer()!=server)throw new IllegalStateException("TNT client owner changed");
    }
    public void terrain(GroundSurface next){surface=next;}
    // Explore installs the server collision page before its save is
    // durable. Existing charges and their children still use committed
    // cells during that gap. A sibling or unrelated page cannot own them.
    private boolean collisionReady(World source){
        var committed=surface;
        return committed instanceof dev.minecome.terrain.GameplayTerrain
                ?GroundCollision.supports(source,committed,true)
                :GroundCollision.matches(source,committed,true);
    }
    enum SavedFuse { MALFORMED, FOREIGN, WRONG_CAUSE, DEFER, RESUME }
    static SavedFuse savedFuse(GameplayTntOwnership.Owner tag,UUID world,UUID player,UUID cause,int activeCount){
        if(tag==null)return SavedFuse.MALFORMED;
        if(!tag.world().equals(world)||!tag.player().equals(player))return SavedFuse.FOREIGN;
        if(cause!=null&&!cause.equals(tag.player()))return SavedFuse.WRONG_CAUSE;
        return activeCount>=GameplayTntOwnership.MAX_ACTIVE?SavedFuse.DEFER:SavedFuse.RESUME;
    }
    public void observe(MinecraftServer source){
        if(!enabled){if(closing)serverClosed=true;return;}
        if(!source.isOnThread()||!source.getSaveProperties().getLevelName().equals(save.saveName())||server!=null&&server!=source)throw new IllegalStateException("TNT server owner changed");
        server=source;world=source.getOverworld();var owner=blocks.tntPlayerId();
        if(owner==null){if(closing){visible=Set.of();serverClosed=true;}return;}
        // A bounded spatial/type query is needed only for saved/chunk-loaded TNT;
        // new priming is admitted synchronously by the vanilla spawn hook.
        long now=System.nanoTime();var saved=new ArrayList<TntEntity>();
        var player=now>=nextResumeScan?source.getPlayerManager().getPlayer(owner):null;
        if(player!=null&&player.getWorld()==world){
            nextResumeScan=now+1_000_000_000L;
            // Search the loaded player neighborhood, independent of how far
            // the route spans. Already tracked TNT remains in entities.
            var nearby=new Box(player.getX()-208,world.getBottomY(),player.getZ()-208,
                player.getX()+208,world.getTopY(),player.getZ()+208);
            world.collectEntitiesByType(TypeFilter.instanceOf(TntEntity.class),nearby,
            tnt->!tnt.isRemoved()&&hasOwnershipTag(tnt)&&!entities.containsKey(tnt.getUuid()),saved,GameplayTntOwnership.MAX_ACTIVE+1);}
        boolean supported=collisionReady(world);
        for(var tnt:saved){
            var tag=tagOwner(tnt);var cause=tnt.getOwner();
            var decision=savedFuse(tag,save.id(),owner,cause==null?null:cause.getUuid(),liveCount());
            if(decision==SavedFuse.MALFORMED){fail("Malformed or contradictory TNT ownership tags");break;}
            if(decision==SavedFuse.WRONG_CAUSE){fail("TNT saved causing entity differs from ownership");break;}
            // beforeTick freezes tagged entities without a registered entry.
            // Revisit them on the next neighborhood scan after a slot opens.
            if(decision!=SavedFuse.RESUME||entities.containsKey(tnt.getUuid()))continue;
            if(!covered(tnt)&&(closing||failure!=null||!supported||!recoverBoundary(tnt)))continue;
            entities.put(tnt.getUuid(),new Entry(tnt,tag.player()));resumed++;if(cause==null)ownerlessResumed++;
        }
        entities.entrySet().removeIf(entry->entry.getValue().entity.isRemoved());
        known=Set.copyOf(entities.keySet());
        var paused=new HashSet<UUID>();
        for(var entry:entities.values())if(!supported||!covered(entry.entity))paused.add(entry.entity.getUuid());
        suspended=Set.copyOf(paused);
        if(closing){for(var entry:entities.values())if(!entry.paused){entry.paused=true;frozenOnStop++;}visible=Set.of();serverClosed=true;}
        else if(failure==null&&supported)visible=Set.copyOf(entities.keySet());
        else visible=Set.of();
    }
    public boolean canPrime(){return enabled&&!closing&&failure==null&&visible.size()<GameplayTntOwnership.MAX_ACTIVE;}
    private record Prime(BlockPos position,long at,boolean powered){}
    public boolean primedAt(World world,BlockPos position,long after,boolean powered){
        if(!ownsWorld(world))return false;
        // Several reactions can happen in one tick. A later ignition must
        // never replace the receipt for another position or another cause.
        for(var entry:entities.values()){
            var receipt=entry.ignition;
            if(receipt!=null&&!entry.entity.isRemoved()&&receipt.powered()==powered&&
                    receipt.position().equals(position)&&receipt.at()>=after)return true;
        }
        return false;
    }

    public static boolean denyPowered(World source,BlockPos position){
        var s=active;
        if(s==null)return false;
        if(source.isClient)return source==s.clientWorld&&!s.canPrime();
        if(!s.blocks.tntOwnedCell(source,position))return false;
        return s.lifetimeOwner(source,position)==null||s.liveCount()>=GameplayTntOwnership.MAX_ACTIVE;
    }
    private UUID lifetimeOwner(World source,BlockPos position){
        if(!ownsWorld(source)||closing||failure!=null||!blocks.worldUpdatesReady(source)||
                !collisionReady(source)||
                !surface.containsFeet(position.getX()+.5,position.getZ()+.5,.5))return null;
        return blocks.tntPlayerId();
    }
    /** Called before vanilla ignition mutates a block or consumes the held item. */
    public static boolean denyPrime(World source,BlockPos position,net.minecraft.entity.LivingEntity igniter){
        var s=active;if(s==null)return false;
        if(source.isClient)return source==s.clientWorld&&s.blocks.tntClientOwned(position)&&!s.canPrime();
        return s.blocks.tntOwnedCell(source,position)&&(!s.ownsWorld(source)||s.closing||s.failure!=null||s.liveCount()>=GameplayTntOwnership.MAX_ACTIVE||
            !s.collisionReady(source)||s.blocks.tntIgniter(source,position,igniter)==null);
    }
    /** Wrapped at the actual vanilla spawn call, while the original TNT block is still ledger-owned. */
    public static boolean spawn(World source,BlockPos position,TntEntity tnt,Explosion chain,BooleanSupplier original){
        var s=active;if(source.isClient||s==null||!s.blocks.tntOwnedCell(source,position))return original.getAsBoolean();
        if(!s.ownsWorld(source)||s.closing||s.failure!=null||!s.collisionReady(source)||!s.covered(tnt))return false;
        // Redstone has no vanilla attacker. Its tag permits continuation in
        // this save only. Never supply an attacker for native NPC damage.
        boolean powered=chain==null&&tnt.getOwner()==null&&source.isReceivingRedstonePower(position);
        UUID owner;
        if(chain!=null){
            var parent=s.explosionEntry(source,chain);
            if(parent!=null)owner=parent.originalOwner;
            else{
                // TntBlock.onDestroyedByExplosion 37..80 keeps the real
                // causing entity. Never substitute the player for the mob.
                if(!s.creeperSource(source,chain)||tnt.getOwner()!=chain.getEntity())return false;
                owner=s.lifetimeOwner(source,position);
                if(owner==null)return false;
            }
        }
        else{
            owner=powered?s.lifetimeOwner(source,position):s.blocks.tntIgniter(source,position,tnt.getOwner());
            if(owner==null)return false;
        }
        if(s.liveCount()>=GameplayTntOwnership.MAX_ACTIVE){s.fail("TNT priming capacity exceeded");return false;}
        String tag=GameplayTntOwnership.tag(s.save.id(),owner);if(!tnt.addCommandTag(tag)){s.fail("TNT ownership tag refused");return false;}
        if(!original.getAsBoolean()){tnt.removeCommandTag(tag);return false;}
        var entry=new Entry(tnt,owner);
        if(chain==null)entry.ignition=new Prime(position.toImmutable(),System.nanoTime(),powered);
        s.entities.put(tnt.getUuid(),entry);s.primed++;
        if(chain!=null)s.chainPrimed++;else if(powered)s.poweredPrimed++;
        s.publishLive();return true;
    }
    // A discarded parent must remain available for chain attribution until
    // onDestroyedByExplosion returns. Never include it in client counts or
    // draw it alongside a child that has just taken its place.
    private void publishLive(){
        var ids=new HashSet<UUID>();
        for(var e:entities.entrySet())if(!e.getValue().entity.isRemoved())ids.add(e.getKey());
        known=Set.copyOf(ids);
        visible=closing||failure!=null?Set.of():known;
    }
    /** Tagged saved entities pause before their first vanilla tick, including before session attach. */
    public static boolean beforeTick(TntEntity tnt){
        var s=active;
        if(tnt.getWorld().isClient){
            if(s==null||s.clientWorld!=tnt.getWorld()||!s.known.contains(tnt.getUuid()))return false;
            if(s.closing||s.failure!=null||s.suspended.contains(tnt.getUuid()))return true;
            // Match the local prediction to the owned server's boundary.
            // Only the server may correct an old position or count clips.
            if(s.covered(tnt))s.limitMotion(tnt,false);
            return false;
        }
        var tag=tagOwner(tnt);if(tag==null)return hasOwnershipTag(tnt);
        if(s==null||s.closing||s.failure!=null||!s.ownsWorld(tnt.getWorld())||!tag.world().equals(s.save.id())||!tag.player().equals(s.blocks.tntPlayerId()))return true;
        var entry=s.entities.get(tnt.getUuid());if(entry==null||entry.entity!=tnt)return true;
        try{
            if(!s.collisionReady(tnt.getWorld())||!s.covered(tnt)&&!s.recoverBoundary(tnt)){
                s.suspend(tnt.getUuid(),true);return true;
            }
            s.suspend(tnt.getUuid(),false);
            if(entry.ground){s.recoverGround(entry);entry.ground=false;}
            s.limitMotion(tnt,true);
            return false;
        }
        catch(Exception error){s.fail(error.toString());return true;}
    }
    // Pinned Yarn 1.21.1+build.3 TntEntity.tick 5..16 applies gravity,
    // then calls move(SELF,getVelocity()) before fuse handling 60..91.
    // Keep that tick intact, including vanilla drag, bounce and discard.
    private void limitMotion(TntEntity tnt,boolean count){
        var velocity=tnt.getVelocity();
        if(velocity.x==0&&velocity.z==0)return;
        var box=tnt.getBoundingBox();
        var safe=SurfaceMotion.limit(surface,tnt.getX(),tnt.getZ(),Math.max(box.getLengthX(),box.getLengthZ())*.5,velocity);
        if(safe!=velocity){
            tnt.setVelocity(safe);
            if(count)boundaryClips++;
        }
    }
    private boolean recoverBoundary(TntEntity tnt){
        var box=tnt.getBoundingBox();
        double radius=Math.max(box.getLengthX(),box.getLengthZ())*.5;
        for(var spot:SurfaceMotion.inward(surface,tnt.getX(),tnt.getY(),tnt.getZ(),radius)){
            if(!clearCorrection(tnt,box,spot.x-tnt.getX(),spot.y-tnt.getY(),spot.z-tnt.getZ()))continue;
            tnt.setPosition(spot.x,spot.y,spot.z);
            boundaryRecoveries++;return true;
        }
        return false;
    }
    private void recoverGround(Entry entry){
        var tnt=entry.entity;var box=tnt.getBoundingBox();double radius=Math.max(box.getLengthX(),box.getLengthZ())/2;
        double floor=surface.groundForFeet(tnt.getX(),tnt.getZ(),radius),lift=floor-box.minY;
        if(!Double.isFinite(floor)||lift<=.000001||lift>.999)return;
        // Vanilla priming uses the integer block's bottom. A fractional native
        // surface may intersect it; move only this fresh entity to the same floor,
        // without modifying its velocity/fuse or passing through any real block.
        if(!clearCorrection(tnt,box,0,lift+.00001,0))return;
        tnt.setPosition(tnt.getX(),tnt.getY()+lift+.00001,tnt.getZ());groundRecoveries++;
    }
    private boolean clearCorrection(TntEntity tnt,Box box,double dx,double dy,double dz){
        var swept=box.stretch(dx,dy,dz);var context=net.minecraft.block.ShapeContext.of(tnt);
        for(var pos:BlockPos.iterate((int)Math.floor(swept.minX),(int)Math.floor(swept.minY),(int)Math.floor(swept.minZ),(int)Math.floor(swept.maxX),(int)Math.floor(swept.maxY),(int)Math.floor(swept.maxZ))){
            if(!world.isChunkLoaded(pos))return false;
            var shape=world.getBlockState(pos).getCollisionShape(world,pos,context);
            for(var obstacle:shape.getBoundingBoxes())if(obstacle.offset(pos).intersects(swept))return false;
        }
        return world.isSpaceEmpty(tnt,box.offset(dx,dy,dz));
    }
    /** affectWorld follows vanilla entity damage. Filter before onExploded removes or chain-primes blocks. */
    public static void beforeAffectWorld(World source,Explosion explosion){
        var s=active;if(s==null||source.isClient||!s.ownsWorld(source))return;
        boolean creeper=s.creeperSource(source,explosion);
        boolean admitted=creeper||s.explosionEntry(source,explosion)!=null;
        if(admitted&&!creeper)s.publishLive();
        int chainSlots=GameplayTntOwnership.MAX_ACTIVE-s.liveCount();
        var affected=explosion.getAffectedBlocks();
        GameplayTntOwnership.filterAffected(affected,admitted,chainSlots,
            position->s.blocks.tntOwnedCell(source,position,false),position->source.getBlockState(position).isOf(Blocks.TNT));
        if(admitted){
            if(creeper)s.creeperExplosions++;else s.explosions++;
            s.affectedOwnedBlocks+=affected.size();
        }
    }
    // Yarn 1.21.1+build.3 CreeperEntity.explode 25..71 sets dead,
    // creates a MOB explosion at its feet and only then discards it.
    // This also covers naturally charged fuses without a player interaction.
    private boolean creeperSource(World source,Explosion explosion){
        if(!(explosion.getEntity() instanceof CreeperEntity mob)||mob.getType()!=EntityType.CREEPER||
                mob.isRemoved()||mob.getWorld()!=source||source.getEntityById(mob.getId())!=mob||
                explosion.getCausingEntity()!=mob||!mob.getPos().equals(explosion.getPosition()))return false;
        return lifetimeOwner(source,mob.getBlockPos())!=null;
    }
    private Entry explosionEntry(World source,Explosion explosion){
        if(!ownsWorld(source)||!(explosion.getEntity() instanceof TntEntity tnt)||tnt.getWorld()!=source)return null;
        // TntEntity.tick deliberately discards itself immediately BEFORE explode().
        var entry=entities.get(tnt.getUuid());return entry!=null&&entry.entity==tnt?entry:null;
    }
    public static UUID explosionOwner(TntEntity tnt){
        var s=active;if(s==null||s.closing||s.failure!=null||!s.ownsWorld(tnt.getWorld()))return null;
        var entry=s.entities.get(tnt.getUuid());var owner=tagOwner(tnt);
        return entry!=null&&entry.entity==tnt&&owner!=null&&owner.world().equals(s.save.id())&&owner.player().equals(entry.originalOwner)?entry.originalOwner:null;
    }
    static boolean managedClientFuse(TntEntity tnt){
        var s=active;
        return s!=null&&s.clientWorld==tnt.getWorld()&&s.known.contains(tnt.getUuid());
    }
    public static boolean renderAllowed(TntEntity tnt){
        var s=active;var c=MinecraftClient.getInstance();return s!=null&&!s.closing&&s.failure==null&&c.isOnThread()&&c.world==s.clientWorld&&tnt.getWorld()==c.world&&
            c.getServer()==s.server&&c.player!=null&&c.player.getUuid().equals(s.playerId)&&!tnt.isRemoved()&&s.visible.contains(tnt.getUuid())&&!s.suspended.contains(tnt.getUuid());
    }
    private boolean ownsWorld(World source){return enabled&&server!=null&&server.isOnThread()&&world==source&&source instanceof ServerWorld;}
    private boolean covered(TntEntity tnt){var box=tnt.getBoundingBox();return surface.containsFeet(tnt.getX(),tnt.getZ(),Math.max(box.getLengthX(),box.getLengthZ())/2)&&Double.isFinite(tnt.getY());}
    private int liveCount(){return (int)entities.values().stream().filter(e->!e.entity.isRemoved()).count();}
    private void suspend(UUID id,boolean value){if(suspended.contains(id)==value)return;var next=new HashSet<>(suspended);if(value)next.add(id);else next.remove(id);suspended=Set.copyOf(next);}
    private static GameplayTntOwnership.Owner tagOwner(TntEntity tnt){return GameplayTntOwnership.owner(tnt.getCommandTags());}
    private static boolean hasOwnershipTag(TntEntity tnt){return tnt.getCommandTags().stream().anyMatch(GameplayTntOwnership::managed);}
    private void fail(String reason){failure=reason;visible=Set.of();}
    public String failure(){return failure;}
    public void close(){closing=true;GameplayBlasts.ownershipStopped(save.id());if(server==null){visible=Set.of();serverClosed=true;}}
    public boolean cleanupComplete(){return closing&&serverClosed;}
    public JsonObject evidence(){var j=new JsonObject();j.addProperty("enabled",enabled);j.addProperty("primed",primed);j.addProperty("chain_primed",chainPrimed);j.addProperty("powered_primed",poweredPrimed);j.addProperty("explosions",explosions);j.addProperty("creeper_explosions",creeperExplosions);j.addProperty("active",visible.size());j.addProperty("paused_fuses",suspended.size());j.addProperty("resumed",resumed);j.addProperty("ownerless_resumed",ownerlessResumed);j.addProperty("frozen_on_stop",frozenOnStop);j.addProperty("ground_recoveries",groundRecoveries);j.addProperty("boundary_clips",boundaryClips);j.addProperty("boundary_recoveries",boundaryRecoveries);j.addProperty("affected_owned_blocks",affectedOwnedBlocks);j.addProperty("cleanup_complete",cleanupComplete());j.addProperty("failure",failure);return j;}
}
