package dev.minecome.gameplay;

import com.google.gson.*;
import dev.minecome.hud.GameplayExchange;
import dev.minecome.hud.HudInputProtocol;
import dev.minecome.terrain.GroundSurface;
import dev.minecome.terrain.SurfaceMotion;
import dev.minecome.terrain.mixin.ProjectileOwnerAccessor;
import dev.minecome.terrain.mixin.TridentDamageAccessor;
import dev.minecome.terrain.mixin.RocketBurstInvoker;
import net.minecraft.client.MinecraftClient;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.Entity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.projectile.ArrowEntity;
import net.minecraft.entity.projectile.PersistentProjectileEntity;
import net.minecraft.entity.projectile.SpectralArrowEntity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.entity.projectile.FireworkRocketEntity;
import net.minecraft.entity.MovementType;
import net.minecraft.entity.projectile.thrown.*;
import net.minecraft.entity.projectile.TridentEntity;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.hit.*;
import net.minecraft.util.math.*;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Native swept segments gate player arrows, tridents and thrown items.
 * Pinned Yarn1.21.1+build.3 tick uses pos→pos+velocity before drag/gravity, then
 * raycast/getEntityCollision/hitOrDeflect. Native contacts join those exact calls.
 * Source: runtime/evidence/projectile-impact-source-20261109/.
 */
public final class GameplayProjectiles {
    private static volatile GameplayProjectiles active;
    public interface GroundState {boolean minecome$embedded();}
    private static final class Track {
        final ProjectileEntity arrow;final UUID owner;final String id;final long created=System.nanoTime();
        final List<GameplayProjectileInterpolation.Sample> confirmed=new ArrayList<>();
        GameplayPiercingFlight piercing;
        GameplayActorEntity flameActor;
        float impactDamage;
        List<GameplayPiercingProtocol.Damage> piercingDamage=List.of();
        long missedAt;
        final Vec3d glideMotion;
        int launchTick,launchAge;long deferredAt;
        boolean spent,parkedRocket,burst,offeredOnSpawn,nativeAnchor,volley;
        int segment;boolean embedded,finished,applied,struck;GameplayProjectileProtocol.Reply trace;Vec3d from,to;GameplayActorEntity actor;
        Track(ProjectileEntity arrow){this(arrow,null);}
        Track(ProjectileEntity arrow,Vec3d glideMotion){
            this.arrow=arrow;this.glideMotion=glideMotion;owner=arrow.getOwner().getUuid();
            id=arrow.getUuid().toString().replace("-","");
            confirmed.add(sample(0,created));
        }
        GameplayProjectileInterpolation.Sample sample(int n,long time){
            return new GameplayProjectileInterpolation.Sample(n,time,presentationPoint(arrow.getPos()),glideMotion!=null);
        }
    }
    private record Pose(Vec3d position,Vec3d velocity,float yaw,float pitch,int shake,boolean ground,boolean removed,boolean finished,boolean struck,boolean released,boolean nativePath,long missedAt,List<GameplayProjectileInterpolation.Sample> confirmed){
        boolean settled(){return ground&&shake==0&&!removed&&!finished&&!released;}
    }
    private record Visual(ProjectileEntity arrow,GameplayProjectileInterpolation playback){}
    public record RenderPosition(Vec3d position,boolean visible,boolean intermediate,boolean nativePath,boolean landing){}
    private final GameplayCombat combat;private final HudInputProtocol.Identity identity;private final String worldId,saveName;private volatile GroundSurface surface;
    private final Path hostFile,guestFile,temporary;private final boolean enabled;
    private final Map<UUID,Track> tracks=new LinkedHashMap<>(); // Server thread only.
    // The contact can outlive its visible flight. In particular, Loyalty
    // can take a trident out of tracks before the damage receipt arrives.
    private final Set<Track> confirming=new LinkedHashSet<>(); // Server thread only.
    // Publish one immutable pose per shot. A settled wall of arrows
    // should cost no new pose or snapshot copies on subsequent ticks.
    private final Map<UUID,Pose> poses=new java.util.concurrent.ConcurrentHashMap<>();
    // Server to client, visual permission only. The launcher can reuse a
    // world, so match the current numeric entity id as well as the UUID.
    private final Map<UUID,Integer> returningTridents=new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID,Visual> visuals=new HashMap<>(); // Client/render thread only; exact entity generation.
    private volatile boolean resetVisuals;
    private final GameplayProjectileDispatch dispatch=new GameplayProjectileDispatch();
    private volatile GameplayLaunchProbe launchProbe;
    /** Called only by isolated fixtures, immediately before a known firing action. */
    public static void measureRelease(MinecraftClient client,int rounds){
        var s=active;
        if(s==null||s.closed||!client.isOnThread()||client.world!=s.clientWorld||client.player!=s.clientPlayer)return;
        if(s.launchProbe==null)s.launchProbe=new GameplayLaunchProbe();
        s.launchProbe.release(rounds,System.nanoTime());
    }
    private volatile GameplayProjectileProtocol.Reply lastReply,lastImpact,lastScenery;private volatile boolean closed,workerClosed,serverClosed,ready;
    private Object clientWorld,clientPlayer;private volatile MinecraftServer server;private ServerPlayerEntity player;
    private volatile boolean memoryBridge;
    private volatile long replyWakes,flightMessages,volleyMessages;
    private long published,readSequence;private String readText;private volatile long traces,clear,scenery,actorHits,impacts,rejected,waitTicks,prequeuedSegments,mirroredTicks,removedOnStop,renderedIntermediateSamples,bowArrows,crossbowArrows,tridents,tridentReturns,tridentDrops,tridentsSaved,tridentLandings,peakActive,pearls,pearlContacts;
    private volatile long snowballs,eggs,splashes,bottles,throwContacts,movingLaunches,invalidLaunches;
    private int embeddedCount;
    private volatile long spawnRequests,firstTickReady,spawnHeadstartNs;
    private volatile long launchResumes,glideLaunches,glideTraces,invalidSegments;
    private volatile double longestGlideSegment;
    private volatile long launchWaitTicks,peakEmbedded,releasedArrows,outsideTerrainArrowSamples,landingSamples;
    private volatile long followingWaitTicks,waitPlaybackSamples;
    private volatile long settledRotationCorrections;
    private volatile long outsideTerrainTridentSamples,outsideTerrainLoyaltySamples;
    private volatile long rockets,rocketActorContacts,rocketSceneryContacts,rocketLocalContacts,parkedRockets;
    private volatile long piercingArrows,piercingBatches,piercingHits,piercingContinued;
    private volatile long piercingMoves,piercingWakeups,piercingAckWaits;
    private volatile long harmingHits,harmingIncreases;
    private volatile double harmingBonus;
    private volatile double damage,minecraftDamage;private volatile String failure;
    public GameplayProjectiles(GameplayCombat combat,HudInputProtocol.Identity identity,GameplayWorld save,GroundSurface surface,Path directory,boolean standalone)throws IOException{
        this.combat=combat;this.identity=identity;this.worldId=save.id().toString();this.saveName=save.saveName();this.surface=surface;
        enabled=!standalone||GameplayMode.projectileFixtureEnabled(System.getProperties())||GameplayMode.throwingScenario(System.getProperties())||GameplayMode.piercingScenario(System.getProperties())||GameplayMode.rocketScenario(System.getProperties());
        hostFile=directory.resolve("host-projectiles.json");guestFile=directory.resolve("projectiles.json");temporary=directory.resolve("projectiles.json.tmp");
        if(enabled){if(active!=null&&!active.closed)throw new IOException("Projectile controller already owned");
            if(Files.exists(hostFile)||Files.exists(guestFile)||Files.exists(temporary))throw new IOException("Projectile transport already exists");
            prepareLaunch();
            active=this;
        }
    }
    // The first server trace took 7-17 ms to prepare on a cold JVM.
    // Resolve these bridge classes once during setup, without creating an entity, a
    // request, a flight reservation or a synthetic collision.
    private static void prepareLaunch()throws IOException{
        var lookup=java.lang.invoke.MethodHandles.lookup();
        try{
            for(var type:List.of(Track.class,Pose.class,GameplayProjectileInterpolation.class,
                    GameplayProjectileInterpolation.Point.class,GameplayProjectileInterpolation.Sample.class,
                    GameplayProjectileProtocol.class,GameplayProjectileProtocol.Request.class,
                    GameplayProjectileProtocol.Reply.class,GameplayCombatProtocol.Point.class,
                    GameplayPiercingProtocol.class,GameplayPiercingFlight.class)){
                lookup.ensureInitialized(type);
            }
            GameplayProjectileDispatch.prepareLaunch();
        }catch(IllegalAccessException e){throw new IOException("Cannot initialize projectile types",e);}
    }
    public void client(MinecraftClient c,boolean admitted){
        if(!enabled)return;if(clientWorld==null){clientWorld=c.world;clientPlayer=c.player;server=c.getServer();}
        if(c.world!=clientWorld||c.player!=clientPlayer||c.getServer()!=server)throw new IllegalStateException("Projectile client owner changed");
        if(resetVisuals){visuals.clear();resetVisuals=false;}
        visuals.entrySet().removeIf(entry->entry.getValue().arrow().isRemoved()||entry.getValue().arrow().getWorld()!=clientWorld||entry.getValue().arrow().getOwner()!=clientPlayer);
        ready=admitted&&!closed&&failure==null;
    }
    public static boolean readyForDraw(MinecraftClient c){var s=active;return s!=null&&s.enabled&&s.ready&&!s.closed&&s.clientWorld==c.world&&s.clientPlayer==c.player&&s.server==c.getServer();}
    public void terrain(GroundSurface next){surface=next;}
    public void observe(MinecraftServer source,ServerPlayerEntity owner){
        if(!enabled||closed||server==null)return; // Client admission may not have published its owner yet.
        if(!source.isOnThread()||source!=server||owner.getWorld()!=source.getOverworld()||player!=null&&player!=owner)throw new IllegalStateException("Projectile server owner changed");player=owner;
        if(!returningTridents.isEmpty())returningTridents.entrySet().removeIf(entry->{
            var live=source.getOverworld().getEntity(entry.getKey());
            return !(live instanceof TridentEntity t)||t.getId()!=entry.getValue()||!t.isNoClip()||
                    t.isRemoved()||t.getOwner()!=owner;
        });
        if(dispatch.expired(System.nanoTime()))fail("Native projectile reply expired; no replay");
        consumeImpacts();
        tracks.values().removeIf(track->{
            if(!track.arrow.isRemoved())return false;
            dispatch.removed(track.id);
            forgetPose(track);
            return true;
        });
    }
    // Called only by the integrated server, either at the normal tick
    // boundary or after an exact, still-pending Piercing reply.
    private void consumeImpacts(){
        for(var it=confirming.iterator();it.hasNext();){
            var track=it.next();
            var reply=dispatch.poll(track.id,"impact",System.currentTimeMillis());
            if(reply==null)continue;
            if(track.piercing!=null)completePiercing(track,reply);
            else{
                if(track.flameActor!=null)track.flameActor.confirmFlame(track.id,
                        reply.token()==track.flameActor.token()&&reply.result().equals("damaged")&&reply.before()>reply.after());
                if(reply.result().equals("rejected"))rejected++;
                else{
                    impacts++;damage+=Math.max(0,reply.before()-reply.after());
                    if(reply.result().equals("damaged")&&reply.before()>reply.after())
                        combat.confirmedImpact(reply.token(),track.impactDamage);
                }
                // A non-Loyalty trident must still be able to fall and be retrieved.
                track.finished=!(track.arrow instanceof TridentEntity);
            }
            if(tracks.get(track.arrow.getUuid())==track)publishPose(track);
            lastReply=lastImpact=reply;
            it.remove();
        }
    }
    // Yarn 1.21.1+build.3, runtime/evidence/airborne-combat-20261230-1646:
    // ServerWorld.tickEntity:1584-1606 already reset the position and advanced
    // age. Our cancellable HEAD precedes ProjectileEntity.tick (Persistent-
    // ProjectileEntity:246-249). Only ArrowEntity:121-159 and SpectralArrowEntity:
    // 46-70 have no server work after a cancelled *airborne* super.tick.
    // Resume that one missing body between ticks. Never run tickEntity twice.
    private void wakeLaunch(List<GameplayProjectileProtocol.Request> requests){
        var source=server;
        if(source==null||closed)return;
        boolean pending=false;
        for(var q:requests)if(dispatch.launchPending(q)){pending=true;break;}
        if(!pending)return;
        source.execute(()->{
            try{
                if(closed||!ready||active!=this||server!=source||!source.isOnThread()||
                        player==null||!player.isAlive()||player.getWorld()!=source.getOverworld()||
                        source.getPlayerManager().getPlayer(player.getUuid())!=player)return;
                var world=source.getOverworld();
                for(var q:requests){
                    if(closed||!ready||!dispatch.launchPending(q))continue;
                    var id=q.projectile();
                    var uuid=new UUID(Long.parseUnsignedLong(id,0,16,16),Long.parseUnsignedLong(id,16,32,16));
                    var t=tracks.get(uuid);
                    if(t==null||t.segment!=1||t.deferredAt==0||t.launchTick!=source.getTicks()||
                            t.spent||t.embedded||t.finished||t.trace!=null)continue;
                    long elapsed=System.nanoTime()-t.deferredAt;
                    var a=t.arrow;
                    if(elapsed<0||elapsed>=50_000_000L||a.age!=t.launchAge||a.isRemoved()||
                            a.hasVehicle()||a.hasPassengers()||!eligible(a)||!t.owner.equals(player.getUuid())||
                            world.getEntity(uuid)!=a||!world.shouldTickEntity(a.getBlockPos())||
                            !(a instanceof GroundState state)||state.minecome$embedded()||((PersistentProjectileEntity)a).isNoClip()||
                            !a.getPos().equals(t.from)||!a.getPos().add(a.getVelocity()).equals(t.to))continue;
                    t.deferredAt=0;
                    a.tick(); // normal mixins consume and validate the receipt exactly once
                    launchResumes++;
                }
            }catch(Exception e){fail(e.toString());}
        });
    }
    private void deliver(GameplayProjectileProtocol.Request request,GameplayProjectileProtocol.Reply reply){
        dispatch.deliver(request,reply,System.currentTimeMillis());
        if(request.segment()==1&&request.operation().equals("trace"))
            wakeLaunch(List.of(request));
        if(request.targets().isEmpty()||!dispatch.continuationPending(request))return;
        var source=server;
        if(source==null||closed)return;
        // A hit can be acknowledged just after END_SERVER_TICK. Wake the
        // server to submit the next collision check between ticks. No entity
        // advances here. The ordinary tick still owns movement and is also
        // the fallback if it consumes the reply first.
        source.execute(()->{
            try{
                if(closed||!ready||this!=active||source!=server||!dispatch.continuationPending(request))return;
                if(!source.isOnThread())throw new IllegalStateException("Projectile reply off server thread");
                if(player==null||player.getWorld()!=source.getOverworld()||
                        source.getPlayerManager().getPlayer(player.getUuid())!=player)return;
                piercingWakeups++;
                consumeImpacts();
            }catch(Exception e){fail(e.toString());}
        });
    }
    private void completePiercing(Track t,GameplayProjectileProtocol.Reply reply){
        boolean failed=reply.result().equals("rejected");
        if(failed)rejected++;
        else{
            piercingBatches++;
            int index=0;
            for(var outcome:reply.batch().outcomes()){
                var hit=t.piercingDamage.get(index++);
                if(outcome.result().equals("rejected")){rejected++;failed=true;}
                else{
                    impacts++;damage+=Math.max(0,outcome.before()-outcome.after());
                    if(outcome.result().equals("damaged")&&outcome.token()==hit.token())
                        combat.confirmedImpact(hit.token(),hit.amount());
                }
            }
        }
        t.piercingDamage=List.of();
        if(t.embedded||t.spent||t.arrow.isRemoved()||t.finished||failed){
            dispatch.retire(t.id);
            if(failed&&!t.embedded&&!t.arrow.isRemoved()){t.finished=true;t.arrow.discard();}
            return;
        }
        if(flightReady(t)&&queueTrace(t)){piercingContinued++;prequeuedSegments++;}
        else dispatch.retire(t.id);
    }
    private void forgetPose(Track t){
        if(t.embedded)embeddedCount--;
        poses.remove(t.arrow.getUuid());
    }
    private void publishPose(Track t){publishPose(t,List.of());}
    private void publishPose(Track t,List<GameplayProjectileInterpolation.Sample> landing){
        var a=t.arrow;var id=a.getUuid();
        int shake=a instanceof PersistentProjectileEntity p?p.shake:0;
        boolean released=t.spent&&!t.embedded;
        if(t.embedded){
            var old=poses.get(id);
            // Shake ticks must neither interrupt nor restart the landing.
            // Drop its short-lived snapshot even if the pose no longer changes.
            if(old!=null&&old.ground()&&!a.isRemoved()&&!t.finished&&old.position().equals(a.getPos())&&
                    (old.confirmed().isEmpty()||GameplayProjectileInterpolation.playingAttachment(old.confirmed(),System.nanoTime()))){
                if(old.shake()==shake&&old.yaw()==a.getYaw()&&old.pitch()==a.getPitch())return;
                landing=old.confirmed();
            }
        }
        // The native ray can travel beyond the ground sampled for walking.
        // An offered trace alone does not authorize that visual. Use only
        // completed flight points or an exact, still-embedded scenery hit.
        boolean nativePath=a instanceof PersistentProjectileEntity&&
                !released&&!a.isRemoved()&&!t.finished&&!t.struck&&
                GameplayProjectileInterpolation.checkedBeyondGround(t.confirmed,t.embedded,t.nativeAnchor);
        poses.put(id,new Pose(a.getPos(),a.getVelocity(),a.getYaw(),a.getPitch(),shake,t.embedded,
                a.isRemoved(),t.finished,t.struck,released,nativePath,t.missedAt,t.embedded?landing:released?List.of():List.copyOf(t.confirmed)));
    }
    /** A full wall must not consume every render slot before the next shot. */
    public static boolean inFlight(ProjectileEntity arrow){
        var s=active;
        if(s==null||s.closed||arrow.getWorld()!=s.clientWorld)return false;
        var p=s.poses.get(arrow.getUuid());
        return p!=null&&!p.ground()&&!p.released()&&!p.removed()&&!p.finished();
    }
    /** Broad phase only. The final draw checks the same immutable pose
     * that supplied its interpolated position. */
    public static boolean nativePath(ProjectileEntity arrow){
        var s=active;
        if(s==null||s.closed||arrow.getWorld()!=s.clientWorld||arrow.getOwner()!=s.clientPlayer)return false;
        var p=s.poses.get(arrow.getUuid());
        return p!=null?p.nativePath():confirmedReturn(arrow);
    }
    /** Loyalty moves the real client trident using vanilla interpolation
     * after the integrated server leaves the outbound sweep scheduler. */
    public static boolean confirmedReturn(ProjectileEntity arrow){
        var s=active;
        return arrow instanceof TridentEntity&&s!=null&&!s.closed&&s.clientPlayer!=null&&
                arrow.getWorld()==s.clientWorld&&arrow.getOwner()==s.clientPlayer&&!arrow.isRemoved()&&
                java.util.Objects.equals(s.returningTridents.get(arrow.getUuid()),arrow.getId());
    }
    /** The world renderer uses this translation without changing the client or server entity. */
    public static RenderPosition renderPosition(ProjectileEntity arrow){
        var s=active;var c=MinecraftClient.getInstance();
        if(s==null||s.closed||!c.isOnThread()||c.world!=s.clientWorld||c.player!=s.clientPlayer||c.getServer()!=s.server||arrow.getWorld()!=c.world||arrow.getOwner()!=c.player)return null;
        var visual=s.visuals.get(arrow.getUuid());var pose=s.poses.get(arrow.getUuid());
        if(s.resetVisuals){s.visuals.clear();s.resetVisuals=false;visual=null;}
        if(pose==null){
            // Loyalty and loaded embedded tridents follow the normal entity
            // renderer after leaving the outbound collision scheduler.
            if(arrow instanceof ThrownItemEntity||GameplayCrossbowRockets.shot(arrow))return new RenderPosition(arrow.getPos(),false,false,false,false);
            if(arrow instanceof TridentEntity){if(visual!=null)s.visuals.remove(arrow.getUuid());return null;}
            return visual==null?null:new RenderPosition(arrow.getPos(),false,false,false,false);
        }
        if(pose.released()){
            if(visual!=null)s.visuals.remove(arrow.getUuid());
            return null; // Interpolate the confirmed fall like a returning pickup.
        }
        if(pose.removed()||pose.finished()||pose.ground()&&(!pose.nativePath()||pose.confirmed().isEmpty()||
                !GameplayProjectileInterpolation.playingAttachment(pose.confirmed(),System.nanoTime()))){
            if(visual!=null)s.visuals.remove(arrow.getUuid());
            return new RenderPosition(pose.position(),!pose.removed()&&!pose.finished(),false,pose.nativePath(),false);
        }
        if(visual==null||visual.arrow()!=arrow){visual=new Visual(arrow,new GameplayProjectileInterpolation());s.visuals.put(arrow.getUuid(),visual);}
        if(pose.struck())return null; // normal interpolation during the short gravity-driven fall
        var frame=visual.playback().frame(pose.confirmed(),System.nanoTime(),pose.missedAt());
        var p=frame.point();
        return new RenderPosition(new Vec3d(p.x(),p.y(),p.z()),true,frame.intermediate(),pose.nativePath(),
                pose.ground()&&pose.nativePath()&&frame.newestSegment());
    }
    public static void rendered(ProjectileEntity arrow,RenderPosition position,boolean outsideTerrain){
        var s=active;if(s==null||s.closed)return;
        if(outsideTerrain){
            if(position==null&&confirmedReturn(arrow))s.outsideTerrainLoyaltySamples++;
            else if(position!=null&&position.nativePath()){
                if(arrow instanceof TridentEntity)s.outsideTerrainTridentSamples++;
                else s.outsideTerrainArrowSamples++;
            }
        }
        if(position==null||!position.intermediate())return;
        var visual=s.visuals.get(arrow.getUuid());
        if(visual!=null&&visual.arrow()==arrow){
            s.renderedIntermediateSamples++;
            if(s.launchProbe!=null)s.launchProbe.drawn(arrow.getUuid(),System.nanoTime());
            if(visual.playback().playingThroughWait())s.waitPlaybackSamples++;
            if(position.landing())s.landingSamples++;
        }
    }
    /** Keep the precise integrated-server orientation through packet arrivals
     * between client ticks. Vanilla still handles position, tracking, shake,
     * airborne updates, Loyalty and every projectile outside this mirror. */
    public static void afterTrackedUpdate(PersistentProjectileEntity arrow){
        var s=active;
        if(s==null||!s.enabled||s.closed||!s.ready||!arrow.getWorld().isClient||arrow.getWorld()!=s.clientWorld)return;
        var c=MinecraftClient.getInstance();
        if(!c.isOnThread()||c.world!=s.clientWorld||c.player==null||c.player!=s.clientPlayer||c.getServer()!=s.server||
                arrow.getOwner()!=c.player||arrow.isRemoved()||arrow.isNoClip()||c.world.getEntityById(arrow.getId())!=arrow)return;
        var pose=s.poses.get(arrow.getUuid());
        if(pose==null||!pose.settled()||arrow.shake!=0)return;
        if(arrow.getYaw()!=pose.yaw()||arrow.getPitch()!=pose.pitch())s.settledRotationCorrections++;
        arrow.setYaw(pose.yaw());
        arrow.setPitch(pose.pitch());
        arrow.prevYaw=pose.yaw();
        arrow.prevPitch=pose.pitch();
    }
    public static boolean beforeTick(ProjectileEntity arrow,boolean inGround){
        var s=active;if(s==null||!s.enabled)return false;
        try{
            if(!arrow.getWorld().isClient&&(s.closed||!s.ready||s.player==null)&&
                    (arrow instanceof TridentEntity trident&&!inGround&&!trident.isNoClip()||GameplayThrows.profile(arrow)!=null||GameplayCrossbowRockets.shot(arrow))&&
                    s.heldAcrossTransition(arrow))return true;
            if(s.closed)return false;
            return arrow.getWorld().isClient?s.clientTick(arrow):s.serverTick(arrow,inGround);
        }catch(Exception e){s.fail(e.toString());if(!arrow.getWorld().isClient&&s.owned(arrow)&&!(arrow instanceof TridentEntity))arrow.discard();return true;}
    }
    // The player may not exist yet during chunk load. On exit, the server
    // can keep ticking after transport cleanup until the last chunk save.
    // Guard just the integrated host's weapon across both intervals.
    private boolean heldAcrossTransition(ProjectileEntity arrow){
        var source=arrow.getServer();
        if(source==null||!source.isOnThread()||server!=null&&source!=server||
           source.getOverworld()!=arrow.getWorld()||!saveName.equals(source.getSaveProperties().getLevelName()))return false;
        var profile=source.getHostProfile();
        return profile!=null&&profile.getId().equals(((ProjectileOwnerAccessor)arrow).minecome$storedOwner());
    }
    public static void serverStopped(MinecraftServer source){
        var s=active;
        if(s!=null&&source==s.server)active=null;
    }
    private boolean owned(ProjectileEntity arrow){return server!=null&&server.isOnThread()&&player!=null&&arrow.getWorld()==server.getOverworld()&&arrow.getOwner()==player;}
    // Pinned CrossbowItem.createArrowEntity delegates arrow creation to the same
    // RangedWeaponItem base, retaining this actual weapon stack. Ordinary, tipped
    // and spectral arrows therefore share vanilla tick/impact/rendering; a
    // Multishot volley owns three independent UUIDs. Source:
    // runtime/evidence/crossbow-input-source-20261114/CrossbowItem.txt.
    // Yarn 1.21.1+build.3 TridentEntity.getWeaponStack returns getItemStack.
    private boolean eligible(ProjectileEntity arrow){
        if(!owned(arrow))return false;
        if(GameplayCrossbowRockets.shot(arrow))return GameplayMode.rocketUseEnabled(System.getProperties());
        if(GameplayThrows.profile(arrow)!=null)return true;
        if(!(arrow instanceof PersistentProjectileEntity ranged))return false;
        var weapon=ranged.getWeaponStack();
        if(weapon==null)return false;
        return arrow instanceof TridentEntity?weapon.isOf(Items.TRIDENT):
            weapon.isOf(Items.BOW)||weapon.isOf(Items.CROSSBOW);
    }
    private boolean clientTick(ProjectileEntity arrow){
        var c=MinecraftClient.getInstance();if(!c.isOnThread()||c.world!=clientWorld||c.player!=clientPlayer||arrow.getWorld()!=clientWorld||arrow.getOwner()!=clientPlayer)return false;
        var pose=poses.get(arrow.getUuid());if(pose==null)return GameplayThrows.profile(arrow)!=null||GameplayCrossbowRockets.shot(arrow)&&GameplayMode.rocketUseEnabled(System.getProperties());
        // The integrated server is authoritative while a native segment is in flight.
        // Rendering interpolates these actual server positions; client prediction
        // cannot move an arrow through a wall while waiting for the native result.
        arrow.lastRenderX=arrow.getX();arrow.lastRenderY=arrow.getY();arrow.lastRenderZ=arrow.getZ();
        // Yarn 1.21.1 EntityTrackerEntry.tick 412..438, 723..763 also
        // sends quantized rotations for stationary arrows. The client's
        // PersistentProjectileEntity.updateTrackedPositionAndAngles sets
        // that rotation directly. Interpolating from it to the exact mirror
        // makes ProjectileEntityRenderer (12..47) repeatedly twitch for
        // one tick. Once embedded and done shaking, the two ends agree.
        boolean settled=pose.settled();
        arrow.prevYaw=settled?pose.yaw():arrow.getYaw();
        arrow.prevPitch=settled?pose.pitch():arrow.getPitch();
        arrow.setPosition(pose.position());arrow.setVelocity(pose.velocity());arrow.setYaw(pose.yaw());arrow.setPitch(pose.pitch());if(arrow instanceof PersistentProjectileEntity p)p.shake=pose.shake();
        if(pose.removed())arrow.discard();mirroredTicks++;return true;
    }
    private Track startTrack(ProjectileEntity arrow){
        if(arrow instanceof ThrownItemEntity&&
                (!GameplayThrows.allowedMotion(((GameplayThrows.Motion)arrow).minecome$launchMotion())||
                 arrow instanceof PotionEntity potion&&!GameplayThrows.supportedContents(potion.getStack()))){
            // A stale entity from a previous save has no observed launch.
            // Never guess velocity or issue a native ray on its behalf.
            arrow.discard();invalidLaunches++;return null;
        }
        if(arrow instanceof FireworkRocketEntity rocket&&
                (GameplayCrossbowRockets.stars(rocket.getStack())<0||!validRocketSpeed(rocket))){
            rocket.discard();invalidLaunches++;return null;
        }
        // The launch overload supplies the actual inherited term, including
        // the on-ground Y rule. A loaded shaft or crossbow has no such term.
        Vec3d glideMotion=player.isFallFlying()&&arrow instanceof PersistentProjectileEntity&&
                arrow instanceof GameplayThrows.Motion launch?launch.minecome$launchMotion():null;
        var track=new Track(arrow,glideMotion);
        if(arrow instanceof PersistentProjectileEntity p){
            if(p.isNoClip())throw new IllegalStateException("Noncolliding outbound weapon");
            int level=p.getPierceLevel();
            if(level!=0){
                if(level<1||level>GameplayPiercingProtocol.MAX_LEVEL||!p.getWeaponStack().isOf(Items.CROSSBOW)){
                    arrow.discard();invalidLaunches++;return null;
                }
                track.piercing=new GameplayPiercingFlight(level);piercingArrows++;
            }
        }
        tracks.put(arrow.getUuid(),track);
        if(arrow instanceof FireworkRocketEntity)rockets++;
        else if(arrow instanceof TridentEntity)tridents++;
        else if(arrow instanceof EnderPearlEntity)pearls++;
        else if(arrow instanceof SnowballEntity)snowballs++;
        else if(arrow instanceof EggEntity)eggs++;
        else if(arrow instanceof PotionEntity)splashes++;
        else if(arrow instanceof ExperienceBottleEntity)bottles++;
        else if(arrow instanceof PersistentProjectileEntity p&&p.getWeaponStack().isOf(Items.CROSSBOW)){
            crossbowArrows++;
            // Only ordinary Multishot shafts can share a collision pass. The
            // weapon is inspected once on the server. Piercing, rockets and
            // every damage event retain their individual receipts.
            track.volley=track.piercing==null&&p.getWeaponStack().getEnchantments().getEnchantmentEntries().stream()
                    .anyMatch(e->e.getKey().matchesKey(Enchantments.MULTISHOT)&&e.getIntValue()>0);
        }else bowArrows++;
        publishPose(track);
        return track;
    }

    /** Only after vanilla actually inserts a new projectile with its complete
     * launch velocity. Reopening a chunk or loading a saved arrow never
     * enters this path. The first real tick still checks and consumes
     * the result just like every other server-authoritative segment. */
    public static void launched(ProjectileEntity arrow){
        var s=active;
        if(s==null||!s.enabled||s.closed||!s.ready||arrow.isRemoved()||arrow.getWorld().isClient||
                !s.owned(arrow)||s.tracks.containsKey(arrow.getUuid())||!s.dispatch.roomForLaunch())return;
        try{
            if(!s.eligible(arrow))return;
            var track=s.startTrack(arrow);
            if(track==null||!s.flightReady(track))return;
            if(s.queueTrace(track)){
                track.offeredOnSpawn=true;s.spawnRequests++;
                if(s.launchProbe!=null)s.launchProbe.spawned(arrow.getUuid(),track.created);
            }
        }catch(Exception e){
            s.fail(e.toString());
            if(!(arrow instanceof TridentEntity))arrow.discard();
        }
    }
    private boolean serverTick(ProjectileEntity arrow,boolean inGround){
        if(arrow instanceof FireworkRocketEntity&&server!=null&&server==arrow.getServer()&&server.isOnThread()){
            // Respawn can precede the projectile's owner lookup catching
            // up. This terminal object must never get another vanilla move.
            var hit=tracks.get(arrow.getUuid());
            if(hit!=null&&hit.burst&&hit.arrow==arrow)return true;
        }
        if(arrow instanceof TridentEntity trident){
            if(trident.isNoClip()){
                // Pinned TridentEntity.tick 37..227 sets noClip before calling
                // super.tick on the Loyalty return. It can pass through walls
                // and must be free to enter its owner's inventory normally.
                var previous=tracks.get(arrow.getUuid());
                if(previous!=null&&previous.arrow==arrow){
                    if(player!=null&&!arrow.isRemoved()&&previous.owner.equals(player.getUuid())&&arrow.getOwner()==player)
                        returningTridents.put(arrow.getUuid(),arrow.getId());
                    dispatch.removed(previous.id);tracks.remove(arrow.getUuid());forgetPose(previous);tridentReturns++;
                }
                return false;
            }
        }
        if(!eligible(arrow))return false;
        var track=tracks.get(arrow.getUuid());
        if(track==null){
            if(inGround){
                // The weapon stack survives saving. Remember these spent
                // arrows before a broken support can look like a new shot.
                // Tridents retain their normal return and pickup behavior.
                if(!(arrow instanceof TridentEntity)){
                    track=new Track(arrow);
                    track.spent=true;track.embedded=true;track.confirmed.clear();
                    tracks.put(arrow.getUuid(),track);publishPose(track);
                    peakEmbedded=Math.max(peakEmbedded,++embeddedCount);
                }
                return false;
            }
            track=startTrack(arrow);
            if(track==null)return true;
        }
        if(track.arrow!=arrow||!track.owner.equals(player.getUuid()))throw new IllegalStateException("Projectile entity generation changed");
        if(inGround)return false;
        if(track.embedded){
            embeddedCount--;
            if(track.spent)releasedArrows++;
            track.embedded=false;
        }
        // A released embedded arrow is a spent pickup. Its original native
        // flight cannot be reopened by removing the block under it.
        if(track.spent){
            // Vanilla fall() reuses part of the shaft's incoming velocity.
            // Keep its ray inside sampled ground while preserving gravity.
            var motion=arrow.getVelocity();
            var limited=SurfaceMotion.limit(surface,arrow.getX(),arrow.getZ(),.001,motion);
            if(limited!=motion)arrow.setVelocity(limited);
            return false;
        }
        if(track.finished)return true;
        if(track.piercing!=null&&confirming.contains(track)){
            piercingAckWaits++;markMissedTick(track);return true;
        }
        if(track.parkedRocket)return false;
        if(!flightReady(track))return true;
        // A damaged trident cannot strike again. Native actor contact has
        // consumed the flight, so let vanilla fall onto the sampled geometry.
        if(hasStruck(arrow)){track.struck=true;return false;}
        track.deferredAt=0;
        if(dispatch.has(track.id)){
            var reply=dispatch.poll(track.id,"trace",System.currentTimeMillis());
            if(track.offeredOnSpawn){
                track.offeredOnSpawn=false;spawnHeadstartNs+=System.nanoTime()-track.created;
                if(reply!=null)firstTickReady++;
            }
            if(reply==null){
                waitTicks++;
                if(track.segment>1){followingWaitTicks++;markMissedTick(track);}
                else if(arrow.getClass()==ArrowEntity.class||arrow.getClass()==SpectralArrowEntity.class){
                    track.launchTick=server.getTicks();track.launchAge=arrow.age;track.deferredAt=System.nanoTime();
                }
                return true;
            }
            track.missedAt=0;
            lastReply=reply;
            if(launchProbe!=null&&track.segment==1)launchProbe.checked(arrow.getUuid(),System.nanoTime());
            if(track.glideMotion!=null&&!reply.result().equals("rejected")){
                glideTraces++;longestGlideSegment=Math.max(longestGlideSegment,track.from.distanceTo(track.to));
            }
            if(reply.result().equals("rejected")){rejectFlight(track);return true;}
            if(arrow.getPos().squaredDistanceTo(track.from)>1e-12||arrow.getPos().add(arrow.getVelocity()).squaredDistanceTo(track.to)>1e-12)throw new IllegalStateException("Pending projectile trajectory changed");
            track.trace=reply;track.applied=false;
            if(track.piercing!=null)
                track.piercing.begin((PersistentProjectileEntity)arrow,reply,combat,this::minecraftPoint);
            if(reply.result().equals("actor")&&!track.struck&&arrow instanceof PersistentProjectileEntity)track.actor=combat.projectileActor(reply.actor());
            traces++;if(reply.result().equals("clear"))clear++;
            return false;
        }
        // Hold new launches at their confirmed origin until a wire slot
        // opens. The normal flight deadline still applies while waiting.
        if(track.segment==0&&!dispatch.roomForLaunch()){launchWaitTicks++;return true;}
        if(queueTrace(track))waitTicks++;
        return true;
    }
    private boolean flightReady(Track track){
        if(!ready||server.getPlayerManager().getPlayer(player.getUuid())!=player)throw new IllegalStateException("Projectile authority unavailable");
        // A Survival death can happen between two sweeps. Finish flights
        // already launched by this same server player up to replacement.
        // A corpse cannot initiate a new trace.
        if(track.segment==0&&!player.isAlive()){rejectFlight(track);return false;}
        if(System.nanoTime()-track.created>10_000_000_000L){rejectFlight(track);return false;}
        return true;
    }
    private void rejectFlight(Track track){
        var arrow=track.arrow;
        // Follow TridentEntity.tick 65..96 on an interrupted Survival flight.
        // Keep the exact damaged item at the last confirmed point. The vanilla
        // Creative copy has no pickup entitlement and must not create a drop.
        if(arrow instanceof TridentEntity trident&&!arrow.isRemoved()&&
           trident.pickupType==PersistentProjectileEntity.PickupPermission.ALLOWED){
            if(arrow.dropStack(trident.getItemStack().copy())==null)
                throw new IllegalStateException("Interrupted trident drop failed");
            tridentDrops++;
        }
        track.finished=true;arrow.discard();publishPose(track);rejected++;
    }
    private void markMissedTick(Track track){
        if(track.missedAt!=0||track.confirmed.size()<2||track.embedded||track.finished||
                !(track.arrow instanceof ArrowEntity))return;
        track.missedAt=System.nanoTime();
        publishPose(track);
    }
    private boolean queueTrace(Track track){
        var from=track.arrow.getPos();var to=from.add(track.arrow.getVelocity());double distance=from.distanceTo(to);
        var inherited=track.glideMotion;
        var base=inherited==null||track.segment!=0?null:track.arrow.getVelocity().subtract(inherited);
        if(!finite(from)||!finite(to)||!GameplayProjectileProtocol.validStep(distance,inherited!=null)||
                inherited!=null&&track.segment==0&&
                        (!GameplayProjectileProtocol.validGlideMotion(inherited.x,inherited.y,inherited.z)||
                         !GameplayProjectileProtocol.validGlideBase(base.x,base.y,base.z))){
            // Bad kinematics invalidate one flight, not the player's session.
            // No shortened ray, guessed contact, retransmission or lost trident.
            dispatch.retire(track.id);invalidSegments++;rejectFlight(track);return false;
        }
        track.from=from;track.to=to;track.trace=null;track.actor=null;
        String profile=track.arrow instanceof FireworkRocketEntity?"rocket":
                inherited!=null?"glide":track.piercing==null?GameplayThrows.profile(track.arrow):track.piercing.profile;
        GameplayCombatProtocol.Point motion=null;
        if(track.segment==0&&inherited!=null){
            motion=new GameplayCombatProtocol.Point(inherited.x,-inherited.z,inherited.y);
            glideLaunches++;
        }else if(track.segment==0&&track.arrow instanceof ThrownItemEntity&&profile!=null){
            var v=((GameplayThrows.Motion)track.arrow).minecome$launchMotion();
            // Convert directions without applying the map origin.
            if(v.lengthSquared()!=0){
                motion=new GameplayCombatProtocol.Point(v.x,-v.z,v.y);movingLaunches++;
            }
        }
        var request=new GameplayProjectileProtocol.Request(0,0,"trace",track.id,++track.segment,
                nativePoint(from),nativePoint(to),0,0,profile,motion);
        if(track.volley)dispatch.offerVolley(request,System.nanoTime());
        else dispatch.offer(request,System.nanoTime());
        if(track.segment==1)peakActive=Math.max(peakActive,tracks.values().stream()
                .filter(t->t.segment>0&&!t.embedded&&!t.spent&&!t.finished&&!t.arrow.isRemoved()).count());
        return true;
    }
    private static boolean validRocketSpeed(FireworkRocketEntity rocket){
        double speed=rocket.getVelocity().length();
        return speed>=1.45&&speed<=1.75;
    }
    private static Track rocketTrack(FireworkRocketEntity rocket){
        var s=active;
        if(s==null||s.closed||rocket.getWorld().isClient||!s.owned(rocket))return null;
        var t=s.tracks.get(rocket.getUuid());
        return t!=null&&t.arrow==rocket?t:null;
    }
    public static boolean sweptRocket(FireworkRocketEntity rocket){
        var t=rocketTrack(rocket);
        return t!=null&&(t.trace!=null||t.parkedRocket);
    }
    static boolean holdRocketBurst(FireworkRocketEntity rocket){
        var t=rocketTrack(rocket);
        if(t==null||t.trace==null||t.burst)return false;
        t.burst=t.struck=true;
        return true;
    }
    /** FireworkRocketEntity.tick normally moves before asking ProjectileUtil
     * about *the following* step. The crossbow mixin delays this one move so
     * both worlds test the same segment, including a nearby first block. */
    public static HitResult rocketStep(FireworkRocketEntity rocket,HitResult vanilla){
        var s=active;var t=rocketTrack(rocket);
        if(t==null)throw new IllegalStateException("Unowned rocket sweep");
        var from=rocket.getPos();
        if(t.parkedRocket)return BlockHitResult.createMissed(from,Direction.UP,BlockPos.ofFloored(from));
        if(t.trace==null||from.squaredDistanceTo(t.from)>1e-12)
            throw new IllegalStateException("Rocket left its confirmed origin");
        var to=t.to;var motion=to.subtract(from);var best=vanilla;
        double distance=switch(vanilla.getType()){
            case MISS->Double.POSITIVE_INFINITY;
            case ENTITY->GameplayPiercingFlight.entrySquared(from,to,(EntityHitResult)vanilla);
            case BLOCK->from.squaredDistanceTo(vanilla.getPos());
        };
        var floor=floorBefore(s.surface,from,to,distance);
        if(floor!=null){best=floor;distance=from.squaredDistanceTo(floor.getPos());}
        var reply=t.trace;
        boolean nativeHit=false;
        if(reply.result().equals("scenery")||reply.result().equals("actor")){
            var point=s.minecraftPoint(reply.contact());
            if(from.squaredDistanceTo(point)<distance){
                distance=from.squaredDistanceTo(point);nativeHit=true;
                if(reply.result().equals("actor")){
                    best=new EntityHitResult(s.combat.projectileActor(reply.actor()),point);
                    s.rocketActorContacts++;
                }else{
                    var n=reply.normal();
                    best=new BlockHitResult(point,Direction.getFacing(n.x(),n.z(),-n.y()),BlockPos.ofFloored(point),false);
                    s.rocketSceneryContacts++;
                }
            }
        }
        boolean hit=best.getType()!=HitResult.Type.MISS;
        if(hit&&!nativeHit)s.rocketLocalContacts++;
        // Keep burst rays on the near side of the contacted collider.
        // A rocket cannot steer around a corner via an axis-clipped move.
        var step=hit?motion.normalize().multiply(Math.max(0,Math.min(motion.length(),Math.sqrt(distance))-.002)):motion;
        rocket.move(MovementType.SELF,step);
        var expected=from.add(step);
        if(rocket.getPos().squaredDistanceTo(expected)>1e-10){
            // The physical projectile box may touch an adjacent face before
            // the centre line. Stop at that earlier point on the same ray.
            double ratio=1;
            var moved=rocket.getPos().subtract(from);
            for(var axis:Direction.Axis.values()){
                double delta=step.getComponentAlongAxis(axis);
                if(Math.abs(delta)>1e-8)ratio=Math.min(ratio,moved.getComponentAlongAxis(axis)/delta);
            }
            rocket.setPosition(from.add(step.multiply(Math.max(0,ratio))));
            if(!hit){
                // The box grazed a face which the centre ray did not hit.
                // Never invoke a block's target/redstone callback at a guessed
                // position. Resolve the firework at the actual clipped point.
                s.rocketLocalContacts++;
                if(GameplayCrossbowRockets.stars(rocket.getStack())>0)
                    ((RocketBurstInvoker)rocket).minecome$burst();
                else{t.parkedRocket=t.struck=true;rocket.setVelocity(Vec3d.ZERO);s.parkedRockets++;}
                return vanilla;
            }
        }
        rocket.setVelocity(motion);
        if(hit&&best.getType()==HitResult.Type.BLOCK&&GameplayCrossbowRockets.stars(rocket.getStack())==0){
            // Unstarred rockets do not explode on block contact. Let their
            // own lifetime and status event finish without penetrating it.
            t.parkedRocket=t.struck=true;rocket.setVelocity(Vec3d.ZERO);s.parkedRockets++;
        }
        return best;
    }
    /** Merge the same confirmed host contact as an arrow with the earlier
     * vanilla hit, then test captured ground. A thrown item can hit a native
     * actor, but is never an arrow impact or a native damage request. */
    public static HitResult thrownHit(ThrownItemEntity item,HitResult vanilla,GroundSurface surface){
        var from=item.getPos();var to=from.add(item.getVelocity());
        var best=vanilla;
        double distance=vanilla.getType()==HitResult.Type.MISS?Double.POSITIVE_INFINITY:from.squaredDistanceTo(vanilla.getPos());
        var s=active;
        if(s!=null&&!s.closed&&s.owned(item)){
            var shot=s.tracks.get(item.getUuid());
            if(shot==null||shot.arrow!=item||shot.trace==null)
                throw new IllegalStateException("Thrown item moved without an accepted segment");
            var reply=shot.trace;
            if(reply.result().equals("scenery")||reply.result().equals("actor")){
                var contact=s.minecraftPoint(reply.contact());
                if(from.squaredDistanceTo(contact)<distance){
                    var n=reply.normal();
                    var face=reply.result().equals("actor")?Direction.getFacing(from.x-to.x,from.y-to.y,from.z-to.z):
                            Direction.getFacing(n.x(),n.z(),-n.y());
                    best=new BlockHitResult(contact,face,BlockPos.ofFloored(contact),false);
                    distance=from.squaredDistanceTo(contact);
                }
            }
        }
        var floor=floorBefore(surface,from,to,distance);
        if(floor!=null)return floor;
        if(best!=vanilla){
            if(item instanceof EnderPearlEntity)s.pearlContacts++;else s.throwContacts++;
        }
        return best;
    }
    public static BlockHitResult blockHit(PersistentProjectileEntity arrow,World world,RaycastContext context){
        var vanilla=world.raycast(context);var s=active;if(s==null||world.isClient||s.closed)return vanilla;
        var t=s.tracks.get(arrow.getUuid());if(t==null||t.arrow!=arrow)return vanilla;
        // Once an arrow leaves a broken block it is a falling pickup.
        // The captured terrain has no Minecraft block below it to raycast.
        if(t.struck||t.spent){
            double distance=vanilla.getType()==HitResult.Type.MISS?Double.POSITIVE_INFINITY:
                    context.getStart().squaredDistanceTo(vanilla.getPos());
            var floor=floorBefore(s.surface,context.getStart(),context.getEnd(),distance);
            return floor==null?vanilla:floor;
        }
        if(t.trace==null)return vanilla;
        if(t.trace.result().equals("scenery")){
            var contact=s.minecraftPoint(t.trace.contact());
            if(vanilla.getType()==HitResult.Type.MISS||context.getStart().squaredDistanceTo(vanilla.getPos())>context.getStart().squaredDistanceTo(contact)){
                var n=t.trace.normal();var normal=new Vec3d(n.x(),n.z(),-n.y());
                vanilla=new BlockHitResult(contact,Direction.getFacing(normal.x,normal.y,normal.z),BlockPos.ofFloored(contact),false);
            }
        }
        if(t.piercing!=null)t.piercing.obstacle(vanilla);
        return vanilla;
    }
    private static boolean hasStruck(ProjectileEntity arrow){
        return arrow instanceof TridentEntity&&((TridentDamageAccessor)arrow).minecome$hasStruck();
    }
    // GroundSurface adds virtual collision outside World.raycast.
    // Preserve closer and equidistant vanilla hits. The existing vanilla
    // collision handler still owns the actual effect or in-ground state.
    private static BlockHitResult floorBefore(GroundSurface surface,Vec3d start,Vec3d end,double best){
        if(end.y>=start.y)return null;
        Vec3d hit=null;
        int radius=(int)Math.ceil(Math.max(Math.abs(end.x-start.x),Math.abs(end.z-start.z)));
        for(var slab:surface.slabsNear(start.x,start.z,Math.max(1,Math.min((int)Math.ceil(GameplayProjectileProtocol.GLIDE_STEP),radius)))){
            double y=slab.maxY();
            if(start.y<y||end.y>y)continue;
            var at=start.lerp(end,(start.y-y)/(start.y-end.y));
            if(at.x<slab.minX()||at.x>slab.maxX()||at.z<slab.minZ()||at.z>slab.maxZ())continue;
            double d=start.squaredDistanceTo(at);
            if(d<best){best=d;hit=at;}
        }
        if(hit==null)return null;
        return new BlockHitResult(hit,Direction.UP,BlockPos.ofFloored(hit.add(0,-.0001,0)),false);
    }
    public static boolean allowEntity(PersistentProjectileEntity arrow,Entity candidate){
        // Query vanilla targets independently. A proxy's simplified dimensions
        // must not prevent an actual mob from reaching the distance comparison.
        var s=active;return !(candidate instanceof GameplayActorEntity)||s==null||s.closed||arrow.getWorld().isClient;
    }
    public static EntityHitResult entityHit(PersistentProjectileEntity arrow,Vec3d start,Vec3d end,EntityHitResult vanilla){
        var s=active;if(s==null||s.closed||arrow.getWorld().isClient)return vanilla;var t=s.tracks.get(arrow.getUuid());if(t==null||t.arrow!=arrow||t.trace==null)return vanilla;
        if(vanilla!=null&&vanilla.getEntity() instanceof GameplayActorEntity)vanilla=null;
        if(t.piercing!=null)return t.piercing.next(arrow,start,end,vanilla);
        if(!t.trace.result().equals("actor")||t.actor==null)return vanilla;var contact=s.minecraftPoint(t.trace.contact());
        if(start.squaredDistanceTo(contact)>start.squaredDistanceTo(end)+1e-6)return vanilla;
        if(GameplayPiercingFlight.entrySquared(start,end,vanilla)<=start.squaredDistanceTo(contact))return vanilla;
        return new EntityHitResult(t.actor,contact);
    }
    public static void onBlockHit(PersistentProjectileEntity arrow,BlockHitResult hit){
        var s=active;if(s==null||s.closed||arrow.getWorld().isClient)return;
        var t=s.tracks.get(arrow.getUuid());
        if(t!=null&&t.arrow==arrow&&t.trace!=null&&t.trace.result().equals("scenery")&&
                s.minecraftPoint(t.trace.contact()).squaredDistanceTo(hit.getPos())<1e-10){
            t.nativeAnchor=true;s.scenery++;s.lastScenery=t.trace;
        }
    }
    public static void afterTick(ProjectileEntity arrow,boolean inGround){
        var s=active;if(s==null||s.closed||arrow.getWorld().isClient)return;
        try{
            var t=s.tracks.get(arrow.getUuid());if(t==null||t.arrow!=arrow)return;
            List<GameplayProjectileInterpolation.Sample> landing=List.of();
            if(inGround&&!t.embedded){
                if(t.struck)s.tridentLandings++;
                s.peakEmbedded=Math.max(s.peakEmbedded,++s.embeddedCount);
                // PersistentProjectileEntity.onBlockHit 20..126 and tick 514..854
                // determine the final post-impact position. Only preserve a
                // visual path for a freshly embedded, verified native arrow.
                if(t.nativeAnchor&&t.trace!=null&&t.trace.result().equals("scenery")&&!t.spent&&!t.finished&&
                        !arrow.isRemoved()&&arrow instanceof PersistentProjectileEntity){
                    landing=GameplayProjectileInterpolation.attachment(t.confirmed,presentationPoint(t.from),
                            presentationPoint(s.minecraftPoint(t.trace.contact())),
                            t.sample(t.segment,System.nanoTime()));
                }
                t.confirmed.clear();
            }else if(!inGround&&t.embedded){
                s.embeddedCount--;
                if(t.spent)s.releasedArrows++;
            }
            if(!inGround)t.nativeAnchor=false;
            t.embedded=inGround;
            boolean confirmedClear=t.trace!=null&&t.trace.result().equals("clear");
            boolean completedPiercingMove=false;
            if(t.trace!=null&&t.trace.result().equals("actor")&&!inGround&&arrow instanceof PersistentProjectileEntity){
                // TridentEntity.onEntityHit sets dealtDamage even when damage
                // is blocked. Vanilla prevents a second hit but keeps flying.
                if(!(arrow instanceof TridentEntity)&&!t.applied)s.rejectFlight(t);
            }
            if(!inGround&&hasStruck(arrow))t.struck=true;
            if(inGround&&arrow instanceof PersistentProjectileEntity&&!(arrow instanceof TridentEntity))t.spent=true;
            if(t.piercing!=null&&t.trace!=null){
                var flight=t.piercing;
                if(flight.hasContacts()){
                    if(flight.hasDamage()){
                        t.piercingDamage=List.copyOf(flight.targets());
                        s.dispatch.offer(new GameplayProjectileProtocol.Request(0,0,"impact",t.id,t.segment,
                                s.nativePoint(t.from),s.nativePoint(t.to),0,0,flight.profile,null,List.of(),t.piercingDamage),System.nanoTime());
                        s.confirming.add(t);
                    }else s.dispatch.finishActor(t.id);
                    // The next native sweep must wait for impact consumption.
                    if(!inGround&&!arrow.isRemoved()&&(!flight.hasDamage()||flight.refused()))s.rejectFlight(t);
                    // The impact ACK gates the *next* ray. This tick already
                    // traversed a native-clear segment. Preserve its exact
                    // endpoint so the renderer has no gap before the next
                    // confirmed move or attachment. Never infer a deflection.
                    completedPiercingMove=confirmedClear&&flight.hasDamage()&&!flight.refused()&&
                            !inGround&&!t.struck&&!t.finished&&!arrow.isRemoved()&&
                            arrow.getPos().squaredDistanceTo(t.to)<=1e-12;
                    if(completedPiercingMove)s.piercingMoves++;
                    confirmedClear=false;
                }
                flight.end();
            }
            if(t.trace!=null&&t.trace.result().equals("actor"))s.dispatch.finishActor(t.id);
            t.trace=null;
            if(confirmedClear&&(inGround||t.finished||arrow.isRemoved()||t.struck))
                s.dispatch.retire(t.id);
            if((confirmedClear||completedPiercingMove)&&!inGround&&!t.finished&&!arrow.isRemoved()){
                t.confirmed.add(t.sample(t.segment,System.nanoTime()));
                if(t.confirmed.size()>8)t.confirmed.removeFirst();
            }
            // Only the completed vanilla tick supplies this segment's position and
            // velocity. Queue it now so transport can run between server ticks.
            // The queue grants one segment per projectile, even for Multishot.
            if(confirmedClear&&!inGround&&!t.finished&&!arrow.isRemoved()&&!t.struck&&s.eligible(arrow)&&
                    t.owner.equals(s.player.getUuid())&&s.flightReady(t)){
                // A deflection or an external velocity change loses the
                // authorization to continue this straight rocket flight.
                if(arrow instanceof FireworkRocketEntity rocket&&
                        (!validRocketSpeed(rocket)||rocket.getPos().squaredDistanceTo(t.to)>.03*.03)){
                    s.dispatch.retire(t.id);s.rejectFlight(t);
                }else if(s.queueTrace(t))s.prequeuedSegments++;
            }
            s.publishPose(t,landing);
        }catch(Exception e){s.fail(e.toString());if(s.owned(arrow)&&!(arrow instanceof TridentEntity))arrow.discard();}
    }
    public boolean accepts(GameplayActorEntity target,DamageSource source,float amount){
        if(!enabled||closed||!(source.getSource() instanceof PersistentProjectileEntity arrow)||!owned(arrow)||source.getAttacker()!=player)return false;
        var t=tracks.get(arrow.getUuid());
        if(t==null||t.arrow!=arrow||t.trace==null||System.currentTimeMillis()-t.trace.utc()>300||
                !Float.isFinite(amount)||amount<=0||amount>1000)return false;
        if(t.piercing!=null)return t.piercing.accepts(target,dispatch,t.id,t.segment);
        return !t.applied&&t.actor==target&&t.trace.result().equals("actor")&&dispatch.permits(t.id,t.segment,target.token());
    }
    public void applied(GameplayActorEntity target,DamageSource source,float amount){
        if(!accepts(target,source,amount))throw new IllegalStateException("Projectile damage escaped its native contact");
        var arrow=(PersistentProjectileEntity)source.getSource();var t=tracks.get(arrow.getUuid());t.applied=true;actorHits++;minecraftDamage+=amount;
        var effect=target.harming();
        if(effect!=null&&effect.evaluated()){
            harmingHits++;
            if(effect.bonus()>0){harmingIncreases++;harmingBonus+=effect.bonus();}
        }
        if(t.piercing!=null){t.piercing.damage(target,amount);piercingHits++;return;}
        if(arrow instanceof ArrowEntity plain&&target.flameApplied(plain,t.id))t.flameActor=target;
        t.impactDamage=amount;
        var request=new GameplayProjectileProtocol.Request(0,0,"impact",t.id,t.segment,nativePoint(t.from),nativePoint(t.to),target.token(),amount,t.glideMotion==null?null:"glide",null);
        dispatch.offer(request,System.nanoTime());
        confirming.add(t);
    }
    public boolean retains(int token){return dispatch.retains(token);}
    void wakeCombat(){dispatch.wakeCombat();}
    private void mappedStep(dev.minecome.hud.GameplayHostWake wake,GameplayExchange flight)throws IOException,InterruptedException{
        // Vanilla creates and spawns each sibling separately. Their first
        // offers can span over 1 ms. Wake immediately on a complete volley
        // and allow extra time only while gathering a Multishot launch.
        dispatch.awaitVolley(4_000_000L,750_000L);
        if(closed)return;
        var requests=dispatch.nextFlight(System.currentTimeMillis(),System.nanoTime());
        if(requests.isEmpty())return;
        var first=requests.getFirst();
        boolean volley=requests.size()>1;
        if(published!=first.seq()){
            var patch=surface;
            String payload;
            if(volley){
                var group=new JsonArray();
                for(var request:requests)group.add(GameplayProjectileProtocol.request(request,identity,worldId,patch));
                payload=group.toString();
            }else payload=GameplayProjectileProtocol.request(first,identity,worldId,patch).toString();
            // The transport identifies the packet. Each trace retains its own
            // consecutive request number inside the packet and native receipt.
            if(!flight.writeProjectile(flightMessages+1,payload))return;
            flightMessages++;
            if(volley)volleyMessages++;
            published=first.seq();
            wake.signal();
            // Leave the slot free for the host's zero-timeout read. An
            // immediate probe here can race that read, before the console
            // could have answered. pollUntilCombatUpdate handles both the
            // reply event and missed notifications on its bounded timeout.
            return;
        }
        var text=flight.readProjectileReply();
        if(text==null||closed)return;
        if(volley){
            var replies=GameplayProjectileProtocol.parseVolley(text,requests.size(),identity,worldId,surface);
            dispatch.deliverFlight(requests,replies,System.currentTimeMillis());
            wakeLaunch(requests);
        }else{
            var reply=GameplayProjectileProtocol.parse(text,identity,worldId,surface);
            deliver(first,reply);
        }
    }
    void filesStep(dev.minecome.hud.GameplayHostWake wake,GameplayExchange flight)throws IOException,InterruptedException{
        if(!enabled||closed)return;
        if(flight!=null){
            if(!memoryBridge)memoryBridge=true;
            mappedStep(wake,flight);
            return;
        }
        var request=dispatch.next(System.currentTimeMillis(),System.nanoTime());
        if(request==null)return;
        if(published!=request.seq()){
            String payload=GameplayProjectileProtocol.request(request,identity,worldId,surface).toString();
            Files.writeString(temporary,payload,StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING);
            try{Files.move(temporary,guestFile,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(FileSystemException busy){return;} // Original immutable UTC/deadline remain unchanged.
            published=request.seq();
            wake.signal();
        }
        String text=GameplayCombatSnapshot.read(hostFile);
        if(text==null||text.equals(readText))return;
        var reply=GameplayProjectileProtocol.parse(text,identity,worldId,surface);
        if(reply.seq()<readSequence||reply.seq()==readSequence&&!text.equals(readText)||reply.seq()>request.seq())throw new IOException("Projectile receipt replay/future");
        readText=text;readSequence=reply.seq();
        if(reply.seq()==request.seq()&&!closed)deliver(request,reply);
    }
    void pollUntilCombatUpdate(dev.minecome.hud.GameplayHostWake wake,GameplayBlasts blasts,GameplayExchange flight)throws IOException,InterruptedException{
        long deadline=System.nanoTime()+20_000_000L;
        while(!closed){
            if(flight!=null&&dispatch.waitingFor(published)){
                long left=deadline-System.nanoTime();
                if(left<1_000_000L)return;
                // Notification is a hint only. Always read the current generation
                // even on a timeout, and keep blast/ACK latency bounded.
                if(flight.awaitProjectileReply((int)Math.min(4,left/1_000_000L)))replyWakes++;
            }else if(!dispatch.awaitPoll(deadline,blasts.waitingForReply()))return;
            filesStep(wake,flight);
            if(blasts.waitingForReply())blasts.filesStep(wake);
        }
    }
    public void filesClosed(){if(!enabled){workerClosed=true;return;}try{Files.deleteIfExists(temporary);}catch(IOException e){fail(e.toString());}workerClosed=true;}
    public void closeServer(){releaseServer(false);serverClosed=true;}
    private void releaseServer(boolean respawning){
        if(!enabled)return;
        for(var it=tracks.values().iterator();it.hasNext();){
            var t=it.next();
            // holdRocketBurst marks a terminal hit already owned by
            // GameplayBlasts. Preserve its exact entity and frozen track
            // until that grant resolves. Yarn 1.21.1+build.3
            // ProjectileEntity.getOwner 22..63 rebinds the stored UUID.
            // A real shutdown still discards it like any other rocket.
            if(respawning&&t.burst&&!t.arrow.isRemoved())continue;
            it.remove();
            if(t.embedded||t.arrow.isRemoved())continue;
            // Keep the entity itself for the integrated server's chunk save.
            // Manufacturing a second copy here would duplicate weapons on reload.
            if(t.arrow instanceof TridentEntity){tridentsSaved++;continue;}
            t.arrow.discard();removedOnStop++;
        }
        confirming.clear();poses.clear();returningTridents.clear();embeddedCount=0;
    }
    public void close(){closed=true;ready=false;visuals.clear();dispatch.reset(true);if(server==null){serverClosed=true;if(active==this)active=null;}}
    public void respawn(){if(!enabled)return;releaseServer(true);resetVisuals=true;player=null;clientPlayer=null;clientWorld=null;ready=false;dispatch.reset(false);}
    public JsonObject evidence(){var j=new JsonObject();j.addProperty("enabled",enabled);j.addProperty("memory_bridge",memoryBridge);j.addProperty("reply_wakes",replyWakes);j.addProperty("traces",traces);j.addProperty("clear_segments",clear);j.addProperty("scenery_hits",scenery);j.addProperty("actor_hits",actorHits);j.addProperty("impacts",impacts);j.addProperty("damage",minecraftDamage);j.addProperty("native_damage",damage);j.addProperty("rejected",rejected);j.addProperty("wait_ticks",waitTicks);j.addProperty("prequeued_segments",prequeuedSegments);j.addProperty("client_mirror_ticks",mirroredTicks);j.addProperty("pending",dispatch.busy());j.addProperty("peak_queue",dispatch.peak());j.addProperty("pipelined",dispatch.pipelined());j.addProperty("cleanup_complete",!enabled||closed&&workerClosed&&serverClosed);j.addProperty("removed_on_stop",removedOnStop);if(failure!=null)j.addProperty("failure",failure);
        j.addProperty("rockets",rockets);j.addProperty("rocket_actor_contacts",rocketActorContacts);
        j.addProperty("rocket_scenery_contacts",rocketSceneryContacts);j.addProperty("rocket_local_contacts",rocketLocalContacts);
        j.addProperty("parked_rockets",parkedRockets);
        j.addProperty("spawn_requests",spawnRequests);j.addProperty("first_tick_ready",firstTickReady);
        j.addProperty("launch_resumes",launchResumes);j.addProperty("invalid_segments",invalidSegments);
        j.addProperty("glide_launches",glideLaunches);j.addProperty("glide_traces",glideTraces);
        j.addProperty("longest_glide_segment",longestGlideSegment);
        j.addProperty("spawn_headstart_ms",spawnHeadstartNs/1_000_000.);
        j.addProperty("peak_embedded",peakEmbedded);j.addProperty("launch_wait_ticks",launchWaitTicks);
        j.addProperty("followup_wait_ticks",followingWaitTicks);
        j.addProperty("rendered_wait_samples",waitPlaybackSamples);
        j.addProperty("released_arrows",releasedArrows);
        j.addProperty("settled_rotation_corrections",settledRotationCorrections);
        j.addProperty("piercing_arrows",piercingArrows);j.addProperty("piercing_hits",piercingHits);
        j.addProperty("piercing_batches",piercingBatches);j.addProperty("piercing_continued",piercingContinued);
        j.addProperty("piercing_completed_moves",piercingMoves);j.addProperty("piercing_wakeups",piercingWakeups);
        j.addProperty("piercing_ack_wait_ticks",piercingAckWaits);
        j.addProperty("harming_hits",harmingHits);j.addProperty("harming_increases",harmingIncreases);
        j.addProperty("harming_bonus",harmingBonus);
        j.addProperty("mapped_messages",flightMessages);j.addProperty("mapped_volleys",volleyMessages);
        j.addProperty("rendered_intermediate_samples",renderedIntermediateSamples);
        j.addProperty("outside_terrain_arrow_samples",outsideTerrainArrowSamples);
        j.addProperty("outside_terrain_trident_samples",outsideTerrainTridentSamples);
        j.addProperty("outside_terrain_loyalty_samples",outsideTerrainLoyaltySamples);
        j.addProperty("rendered_landing_samples",landingSamples);
        if(closed){
            if(launchProbe!=null)j.add("sampled_launches",launchProbe.report());
            var recent=new JsonArray();
            for(var t:dispatch.recentTraces()){
                var row=new JsonObject();
                row.addProperty("seq",t.seq());row.addProperty("projectile",t.projectile());row.addProperty("segment",t.segment());row.addProperty("wait_ticks",t.waits());
                row.addProperty("wire_start_ms",t.sent()/1_000_000.);row.addProperty("first_poll_ms",t.firstPoll()/1_000_000.);
                row.addProperty("received_ms",t.ready()/1_000_000.);row.addProperty("consumed_ms",t.consumed()/1_000_000.);
                recent.add(row);
            }
            j.add("recent_traces",recent);
        }
        j.addProperty("snowballs",snowballs);j.addProperty("eggs",eggs);j.addProperty("splashes",splashes);
        j.addProperty("experience_bottles",bottles);j.addProperty("throw_native_contacts",throwContacts);
        j.addProperty("moving_launches",movingLaunches);j.addProperty("invalid_launches",invalidLaunches);
        j.addProperty("pearls",pearls);j.addProperty("pearl_native_contacts",pearlContacts);
        j.addProperty("trident_landings",tridentLandings);
        j.addProperty("tridents",tridents);j.addProperty("trident_returns",tridentReturns);
        j.addProperty("trident_drops",tridentDrops);j.addProperty("tridents_retained",tridentsSaved);
        j.addProperty("bow_arrows",bowArrows);j.addProperty("crossbow_arrows",crossbowArrows);j.addProperty("peak_active",peakActive);
        if(lastReply!=null)j.add("last_reply",replyEvidence(lastReply));if(lastImpact!=null)j.add("last_impact",replyEvidence(lastImpact));if(lastScenery!=null)j.add("last_scenery",replyEvidence(lastScenery));return j;}
    private static JsonObject replyEvidence(GameplayProjectileProtocol.Reply r){var value=new JsonObject();value.addProperty("seq",r.seq());value.addProperty("operation",r.operation());value.addProperty("projectile",r.projectile());value.addProperty("segment",r.segment());value.addProperty("result",r.result());value.addProperty("reason",r.reason());value.addProperty("actor_token",r.token());value.addProperty("before",r.before());value.addProperty("after",r.after());value.add("contact",point(r.contact()));value.add("normal",point(r.normal()));return value;}
    private static JsonObject point(GameplayCombatProtocol.Point p){var j=new JsonObject();j.addProperty("x",p.x());j.addProperty("y",p.y());j.addProperty("z",p.z());return j;}
    private GameplayCombatProtocol.Point nativePoint(Vec3d p){return GameplayCombatProtocol.toHost(new GameplayCombatProtocol.Point(p.x,p.y,p.z),surface);}
    private Vec3d minecraftPoint(GameplayCombatProtocol.Point p){var v=GameplayCombatProtocol.toMinecraft(p,surface);return new Vec3d(v.x(),v.y(),v.z());}
    private static boolean finite(Vec3d p){return Double.isFinite(p.x)&&Double.isFinite(p.y)&&Double.isFinite(p.z);}
    private static GameplayProjectileInterpolation.Point presentationPoint(Vec3d p){return new GameplayProjectileInterpolation.Point(p.x,p.y,p.z);}
    private void fail(String reason){failure=reason;ready=false;combat.projectileFailure(reason);}
}
