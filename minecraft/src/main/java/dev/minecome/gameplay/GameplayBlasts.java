package dev.minecome.gameplay;

import com.google.gson.*;
import dev.minecome.hud.HudInputProtocol;
import dev.minecome.terrain.GroundSurface;
import dev.minecome.terrain.mixin.TntBlastInvoker;
import dev.minecome.terrain.mixin.RocketBurstInvoker;
import net.minecraft.entity.projectile.FireworkRocketEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.TntEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.explosion.Explosion;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/** Coordinates owned TNT and crossbow rockets with the single native blast prepare/commit channel. */
public final class GameplayBlasts {
    private static volatile GameplayBlasts active;
    private static final class Track {
        final Entity source;
        final ServerPlayerEntity igniter;
        final int stars;
        final String id,owner;final Vec3d center;final long utc=System.currentTimeMillis(),at=System.nanoTime();
        final Map<Integer,Bound> actors=new LinkedHashMap<>();final Map<Integer,Float> damage=new LinkedHashMap<>();
        long prepareSeq;boolean detonated,finished,empty,previousLife;
        Track(TntEntity tnt,ServerPlayerEntity igniter){
            source=tnt;stars=0;id=compact(tnt.getUuid());this.igniter=igniter;owner=compact(igniter.getUuid());
            center=new Vec3d(tnt.getX(),tnt.getBodyY(.0625),tnt.getZ());
        }
        Track(FireworkRocketEntity rocket,int stars,ServerPlayerEntity igniter){
            source=rocket;this.stars=stars;id=compact(rocket.getUuid());this.igniter=igniter;owner=compact(igniter.getUuid());
            center=rocket.getPos();
        }
    }
    private record Bound(GameplayActorEntity proxy,float exposure){}
    private record Pending(GameplayBlastProtocol.Request request,Track track,long at){}
    private record Receipt(String explosion,long prepareSeq,int token,float damage,String result,String reason,Double before,Double after){}
    private record Proof(String explosion,long prepareSeq,boolean prepared,boolean committed,boolean empty,int targets,boolean previousLife){}
    private final GameplayCombat combat;private final HudInputProtocol.Identity identity;private final String worldId;private volatile GroundSurface surface;
    private final Path hostFile,guestFile,temporary;private final boolean enabled;
    // Server thread only. A receipt may free the native channel in
    // the same tick that it blocked a second charge. Keep just the
    // cancelled HEAD calls, never replay work across server ticks.
    static final class FinalTicks<T> {
        private final LinkedHashMap<UUID,T> due=new LinkedHashMap<>();
        private int frame;
        private long at;
        void defer(int tick,long now,UUID id,T source){
            if(tick!=frame){
                // Earlier charges should not lose to a fresh one just
                // because the world visits the fresh entity first.
                // Carry only UUID order for one tick. A value is set
                // exclusively by a cancelled call in this exact tick.
                if(tick==frame+1){
                    due.values().removeIf(Objects::isNull);
                    due.replaceAll((key,value)->null);
                }else clear();
                frame=tick;
                at=now;
            }
            if(due.isEmpty())at=now;
            // An old rank must never consume the last live slot. Evict
            // the newest unused rank, never a current cancellation.
            if(due.size()>=GameplayTntOwnership.MAX_ACTIVE&&!due.containsKey(id)&&
                    !due.reversed().values().remove(null))return;
            due.putIfAbsent(id,source);
        }
        T take(int tick,long now){
            if(tick!=frame||now-at<0||now-at>=50_000_000L)clear();
            for(var it=due.values().iterator();it.hasNext();){
                T value=it.next();
                if(value!=null){it.remove();return value;}
            }
            return null;
        }
        void forget(UUID id){due.remove(id);}
        void clear(){due.clear();}
    }
    private final FinalTicks<TntEntity> deferred=new FinalTicks<>();
    private volatile long resumedFinalTicks;
    private final Map<UUID,Track> tracks=new LinkedHashMap<>(); // Server thread only.
    private final Set<UUID> failedSources=new HashSet<>(); // Sources stay frozen even if admission fails before Track creation.
    private final AtomicReference<Pending> pending=new AtomicReference<>();private final AtomicReference<GameplayBlastProtocol.Reply> delivered=new AtomicReference<>();
    private volatile Set<UUID> held=Set.of();private volatile List<Receipt> receipts=List.of();private volatile List<Proof> proofs=List.of();
    private volatile MinecraftServer server;private ServerPlayerEntity player;private volatile Object clientWorld;private volatile UUID playerId;private Track applying;
    private volatile boolean ready,closed,workerClosed,serverClosed,ownershipStopped;private volatile String failure;
    private long sequence,published,readSequence;private String readText;private volatile long prepared,committed,emptyCompleted,rejected,blockedTargets,channelWaitTicks,receiptWakes;private volatile double damageMc,nativeDamage;
    private volatile long rocketBursts,localRocketBursts;
    public GameplayBlasts(GameplayCombat combat,HudInputProtocol.Identity identity,GameplayWorld save,GroundSurface surface,Path directory,boolean connect)throws IOException{
        this.combat=combat;this.identity=identity;worldId=save.id().toString();this.surface=surface;enabled=connect;
        hostFile=directory.resolve("host-blasts.json");guestFile=directory.resolve("blasts.json");temporary=directory.resolve("blasts.json.tmp");
        if(enabled){if(active!=null&&!active.closed)throw new IOException("Blast controller already owned");if(Files.exists(hostFile)||Files.exists(guestFile)||Files.exists(temporary))throw new IOException("Blast transport already exists");active=this;}
    }
    public void client(MinecraftClient client,boolean admitted){
        if(!enabled)return;if(clientWorld==null){clientWorld=client.world;playerId=client.player.getUuid();server=client.getServer();}
        if(client.world!=clientWorld||client.getServer()!=server||!client.player.getUuid().equals(playerId))throw new IllegalStateException("Blast client owner changed");ready=admitted&&!closed&&failure==null;
    }
    public void terrain(GroundSurface next){surface=next;}
    /** TNT has performed its actual gravity/movement and decremented the fuse, but has not discarded/exploded. */
    public static boolean prepare(TntEntity tnt){
        var s=active;if(s==null||!s.enabled||s.closed||tnt.getWorld().isClient)return false;
        UUID owner=GameplayTnt.explosionOwner(tnt);
        // Vanilla does not persist TNT causingEntity. A tag grants lifetime
        // ownership, never permission to invent native attacker attribution.
        if(owner==null||s.player==null||tnt.getOwner()!=s.player||!owner.equals(s.player.getUuid()))return false;
        try{
            s.requireServer(tnt);if(!s.ready||tnt.isRemoved()||tnt.getFuse()>0)throw new IllegalStateException("Blast source not ready at detonation tail");
            var old=s.tracks.get(tnt.getUuid());if(old!=null){if(old.source!=tnt||old.detonated)throw new IllegalStateException("Blast source replay");return true;}
            if(s.tracks.values().stream().filter(t->!t.finished).count()>=16)throw new IllegalStateException("Blast pending source capacity exceeded");
            var track=new Track(tnt,s.player);s.tracks.put(tnt.getUuid(),track);s.publishHeld();s.queueNext();return true;
        }catch(Exception e){s.failedSources.add(tnt.getUuid());s.publishHeld();s.fail(e.toString());return true;}
    }
    /** The flight has already selected its terminal point. Hold only the
     * remove/status/area-damage operation until the matching visibility reply.
     * A booster, plain rocket or another player's item stays fully vanilla. */
    public static boolean prepareRocket(FireworkRocketEntity rocket){
        var s=active;
        if(s==null||!s.enabled||s.closed||rocket.getWorld().isClient||rocket.isRemoved()||
                s.player==null||rocket.getOwner()!=s.player||!rocket.wasShotAtAngle())return false;
        if(s.applying!=null&&s.applying.source==rocket)return false;
        if(s.held.contains(rocket.getUuid()))return true;
        int stars=GameplayCrossbowRockets.stars(rocket.getStack());
        if(stars<=0||!s.ready||s.failure!=null)return false;
        try{
            s.requireServer(rocket);
            if(s.tracks.containsKey(rocket.getUuid()))throw new IllegalStateException("Rocket replay");
            if(s.tracks.values().stream().filter(t->!t.finished).count()>=16){
                s.localRocketBursts++;return false;
            }
            if(!GameplayProjectiles.holdRocketBurst(rocket))return false;
            var t=new Track(rocket,stars,s.player);
            s.tracks.put(rocket.getUuid(),t);s.publishHeld();s.queueNext();return true;
        }catch(Exception e){s.fail(e.toString());return true;}
    }
    public static boolean holdTick(TntEntity tnt){
        var s=active;
        if(s==null)return false;
        boolean client=tnt.getWorld().isClient;
        if(client?tnt.getWorld()!=s.clientWorld:s.server==null||tnt.getWorld()!=s.server.getOverworld())return false;
        if(s.held.contains(tnt.getUuid()))return true;
        if(s.closed||s.failure!=null||tnt.isRemoved()||tnt.getFuse()>1)return false;
        // The integrated server owns removal. Do not let a local prediction
        // discard an admitted charge while its final tick is waiting.
        if(client)return GameplayTnt.managedClientFuse(tnt);
        // A source timestamp and center become immutable at the discard
        // hook. Serialize BEFORE that final vanilla tick, never refresh
        // a stale prepare or make a second native grant for one blast.
        // Other charges, including ownerless reloads, tick normally.
        if(s.pending.get()==null){
            if(s.server.isOnThread())s.deferred.forget(tnt.getUuid());
            return false;
        }
        if(s.player==null||tnt.getOwner()!=s.player||
            !s.player.getUuid().equals(GameplayTnt.explosionOwner(tnt)))return false;
        s.channelWaitTicks++;
        if(tnt.getFuse()==1&&s.server.isOnThread())
            s.deferred.defer(s.server.getTicks(),System.nanoTime(),tnt.getUuid(),tnt);
        return true;
    }
    private void requireServer(Entity source){if(server==null||!server.isOnThread()||player==null||source.getWorld()!=server.getOverworld()||server.getPlayerManager().getPlayer(playerId)!=player)throw new IllegalStateException("Blast server/world owner changed");}
    private void publishHeld(){var ids=new HashSet<>(failedSources);for(var t:tracks.values())if(!t.detonated&&!t.finished)ids.add(t.source.getUuid());held=Set.copyOf(ids);}
    private void queueNext(){
        if(pending.get()!=null||closed||failure!=null)return;
        for(var track:tracks.values())if(!track.finished&&!track.detonated&&track.prepareSeq==0){
            if(System.currentTimeMillis()-track.utc>500){
                if(track.stars>0){localBurst(track);continue;}
                throw new IllegalStateException("Queued blast source expired; no retimestamp");
            }
            var request=new GameplayBlastProtocol.Request(++sequence,track.utc,"prepare",track.id,track.owner,0,nativePoint(track.center),List.of(),track.stars);track.prepareSeq=request.seq();pending.set(new Pending(request,track,System.nanoTime()));combat.wakeFiles();return;
        }
    }
    private void resumeFinalTick(MinecraftServer source,ServerPlayerEntity owner){
        if(!ready||closed||failure!=null||!combat.ready()||pending.get()!=null||!tracks.isEmpty())return;
        var tnt=deferred.take(source.getTicks(),System.nanoTime());
        if(tnt==null)return;
        var world=source.getOverworld();
        if(tnt.getWorld()!=world||tnt.isRemoved()||world.getEntityById(tnt.getId())!=tnt||
                !world.isChunkLoaded(tnt.getBlockPos())||tnt.hasVehicle()||tnt.getFuse()!=1||
                tnt.getOwner()!=owner||!playerId.equals(GameplayTnt.explosionOwner(tnt)))return;
        // Yarn 1.21.1+build.3 TntEntity.tick 0..94. GroundTntMixin
        // cancelled at HEAD before any gravity, movement or decrement.
        // Consume the slot first and re-enter through the same guards.
        // Only vanilla reaches discard at 77 and prepares a new UUID.
        tnt.tick();
        if(tracks.containsKey(tnt.getUuid()))resumedFinalTicks++;
    }
    public void observe(MinecraftServer source,ServerPlayerEntity owner){
        if(!enabled||closed||server==null)return;
        if(source!=server||!source.isOnThread()||owner.getWorld()!=source.getOverworld()||!owner.getUuid().equals(playerId))throw new IllegalStateException("Blast server owner changed");player=owner;
        try{
            var task=pending.get();var reply=delivered.get();
            boolean received=task!=null&&reply!=null&&reply.seq()==task.request().seq();
            if(received){
                verify(task,reply);delivered.compareAndSet(reply,null);pending.compareAndSet(task,null);
                if(reply.result().equals("rejected")){
                    rejected++;
                    if(task.track().stars==0)throw new IllegalStateException("Native blast rejected: "+reply.reason());
                    // A missed native grant never suppresses the vanilla
                    // burst, or creates a second burst after a refused commit.
                    if(!task.track().detonated)localBurst(task.track());
                    else task.track().finished=true;
                }else if(task.request().operation().equals("prepare"))detonate(task.track(),reply);
                else complete(task,reply);
            }else if(task!=null&&System.nanoTime()-task.at()>1_500_000_000L)throw new IllegalStateException("Native blast reply expired; no replay");
            tracks.entrySet().removeIf(entry->entry.getValue().finished);publishHeld();queueNext();
            if(received)resumeFinalTick(source,owner);
        }catch(Exception e){fail(e.toString());}
    }
    private void verify(Pending task,GameplayBlastProtocol.Reply reply){
        var request=task.request();long now=System.currentTimeMillis();
        if(reply.fireworkStars()!=request.fireworkStars()||reply.seq()!=request.seq()||reply.requestUtc()!=request.utc()||!reply.operation().equals(request.operation())||!reply.explosion().equals(request.explosion())||!reply.owner().equals(request.owner())||reply.utc()>now+50||now-reply.utc()>300||reply.utc()<request.utc()-50||distanceSquared(reply.center(),request.center())>1e-10||
            !reply.result().equals("rejected")&&reply.prepareSeq()!=(request.operation().equals("prepare")?request.seq():request.prepareSeq()))throw new IllegalStateException("Blast receipt source/identity/freshness differs");
    }
    private void confirmSource(Track track){
        requireServer(track.source);
        if(!ready||track.source.isRemoved()||track.detonated||!compact(playerId).equals(track.owner))
            throw new IllegalStateException("Prepared blast owner changed");
        // GameplayCombat.serverRespawn validates the replacement before it
        // can reach observe(). Yarn 1.21.1 TntEntity.getOwner reads the
        // original causingEntity even after a same-UUID respawn.
        track.previousLife=track.igniter!=player;
        if(track.previousLife&&(track.igniter.isAlive()||!track.igniter.getUuid().equals(playerId)||
                track.igniter.getWorld()!=player.getWorld()||track.igniter.networkHandler!=player.networkHandler))
            throw new IllegalStateException("Unreconciled prepared igniter");
        if(track.source instanceof FireworkRocketEntity rocket){
            if(rocket.getOwner()!=player)throw new IllegalStateException("Prepared rocket owner changed");
            if(!rocket.wasShotAtAngle()||GameplayCrossbowRockets.stars(rocket.getStack())!=track.stars)
                throw new IllegalStateException("Prepared rocket payload changed");
            if(rocket.getPos().squaredDistanceTo(track.center)>1e-12)
                throw new IllegalStateException("Prepared rocket moved by "+rocket.getPos().distanceTo(track.center));
        }else{
            var tnt=(TntEntity)track.source;var owner=GameplayTnt.explosionOwner(tnt);
            if(owner==null||!compact(owner).equals(track.owner)||tnt.getOwner()!=track.igniter||tnt.getFuse()>0||
                    new Vec3d(tnt.getX(),tnt.getBodyY(.0625),tnt.getZ()).squaredDistanceTo(track.center)>1e-12)
                throw new IllegalStateException("Prepared TNT changed");
        }
    }
    private void burst(Track track){
        applying=track;
        try{
            track.detonated=true;
            if(track.stars>0){((RocketBurstInvoker)track.source).minecome$burst();rocketBursts++;}
            else{track.source.discard();((TntBlastInvoker)track.source).minecome$explode();}
        }finally{applying=null;publishHeld();}
    }
    private void localBurst(Track track){
        confirmSource(track);
        if(track.stars<=0||!track.actors.isEmpty())throw new IllegalStateException("Unexpected local blast fallback");
        burst(track);track.finished=true;localRocketBursts++;
    }
    // FireworkRocketEntity.explode 162..259 accepts a ray to feet OR
    // half-height. The same ray must be clear in both games.
    private static float rocketExposure(Track t,GameplayActorEntity proxy,String mask){
        for(int i=0;i<2;i++){
            if(mask.charAt(i)!='1')continue;
            var to=new Vec3d(proxy.getX(),proxy.getBodyY(.5*i),proxy.getZ());
            var ray=new RaycastContext(t.center,to,RaycastContext.ShapeType.COLLIDER,RaycastContext.FluidHandling.NONE,t.source);
            if(proxy.getWorld().raycast(ray).getType()==HitResult.Type.MISS)return 1;
        }
        return 0;
    }
    private void detonate(Track track,GameplayBlastProtocol.Reply reply){
        confirmSource(track);
        // Finish vanilla detonation exactly once. The new life cannot
        // claim a native kill for a charge held across its replacement.
        // Empty commits still retire an outstanding native grant.
        if(!track.previousLife)for(var grant:reply.actors()){
            var proxy=combat.projectileActor(grant.actor());var b=proxy.getBoundingBox();
            float exposure;
            if(track.stars>0){
                exposure=rocketExposure(track,proxy,grant.exposure());
            }else{
                var samples=GameplayBlastExposure.samples(b.minX,b.minY,b.minZ,b.maxX,b.maxY,b.maxZ);
                exposure=GameplayBlastExposure.combine(samples,grant.exposure(),p->{
                    var point=new Vec3d(p.x(),p.y(),p.z());
                    return proxy.getWorld().raycast(new RaycastContext(point,track.center,RaycastContext.ShapeType.COLLIDER,
                            RaycastContext.FluidHandling.NONE,proxy)).getType()==HitResult.Type.MISS;
                });
                if(proxy.getPos().squaredDistanceTo(track.center)>64.000001)throw new IllegalStateException("Native blast actor outside vanilla radius");
            }
            if(exposure==0)blockedTargets++;track.actors.put(proxy.token(),new Bound(proxy,exposure));
        }
        prepared++;proof(track,false);burst(track);
        if(reply.result().equals("empty")){
            // The native scan has consumed this UUID without issuing a
            // grant. No proxy can have acquired damage in this explosion.
            if(!track.actors.isEmpty()||!track.damage.isEmpty())
                throw new IllegalStateException("Empty blast unexpectedly affected a native proxy");
            track.empty=true;track.finished=true;emptyCompleted++;proof(track,false);return;
        }
        var targets=new ArrayList<GameplayBlastProtocol.Target>();track.damage.forEach((token,damage)->targets.add(new GameplayBlastProtocol.Target(token,damage)));
        var request=new GameplayBlastProtocol.Request(++sequence,System.currentTimeMillis(),"commit",track.id,track.owner,track.prepareSeq,nativePoint(track.center),targets,track.stars);
        if(pending.get()!=null)throw new IllegalStateException("Blast commit slot already occupied");pending.set(new Pending(request,track,System.nanoTime()));combat.wakeFiles();
    }
    public static Float exposure(Vec3d center,Entity entity){
        var s=active;if(s==null||s.applying==null||!(entity instanceof GameplayActorEntity actor)||s.server==null||!s.server.isOnThread()||entity.getWorld()!=s.server.getOverworld()||center.squaredDistanceTo(s.applying.center)>1e-12)return null;
        var bound=s.applying.actors.get(actor.token());return bound!=null&&bound.proxy()==actor?bound.exposure():0f;
    }
    public static boolean shouldDamage(Explosion explosion,Entity entity,boolean vanilla){
        if(!vanilla||!(entity instanceof GameplayActorEntity))return vanilla;var s=active;
        if(s==null||s.applying==null||s.applying.stars>0||explosion.getEntity()!=s.applying.source)return vanilla;
        var exposure=exposure(explosion.getPosition(),entity);return exposure!=null&&exposure>0;
    }
    public boolean accepts(GameplayActorEntity target,DamageSource source,float amount){
        var t=applying;if(!enabled||closed||t==null||server==null||!server.isOnThread()||source.getSource()!=t.source||target.getWorld()!=server.getOverworld()||!Float.isFinite(amount)||amount<=0||amount>1000)return false;
        if(t.stars>0&&(source.getAttacker()!=player||amount>5+2*t.stars))return false;
        var bound=t.actors.get(target.token());return bound!=null&&bound.proxy()==target&&bound.exposure()>0&&!t.damage.containsKey(target.token());
    }
    public void applied(GameplayActorEntity target,DamageSource source,float amount){
        if(!accepts(target,source,amount))throw new IllegalStateException("Blast damage escaped its exact native preparation");applying.damage.put(target.token(),amount);damageMc+=amount;
    }
    public boolean retains(int token){return tracks.values().stream().anyMatch(t->!t.finished&&t.actors.containsKey(token));}
    private void complete(Pending task,GameplayBlastProtocol.Reply reply){
        var requested=new HashMap<Integer,Float>();for(var target:task.request().targets())requested.put(target.token(),target.damage());
        if(reply.outcomes().size()!=requested.size())throw new IllegalStateException("Blast outcome target count differs");
        var next=new ArrayList<>(receipts);
        for(var outcome:reply.outcomes()){
            Float damage=requested.remove(outcome.token());if(damage==null)throw new IllegalStateException("Blast outcome target identity differs");
            if(outcome.result().equals("rejected"))rejected++;else nativeDamage+=Math.max(0,outcome.before()-outcome.after());
            next.add(new Receipt(task.track().id,task.track().prepareSeq,outcome.token(),damage,outcome.result(),outcome.reason(),outcome.before(),outcome.after()));
        }
        if(next.size()>32)next=new ArrayList<>(next.subList(next.size()-32,next.size()));receipts=List.copyOf(next);task.track().finished=true;committed++;proof(task.track(),true);
    }
    private void proof(Track track,boolean commit){var next=new ArrayList<>(proofs);next.removeIf(p->p.explosion().equals(track.id));next.add(new Proof(track.id,track.prepareSeq,true,commit,track.empty,track.damage.size(),track.previousLife));if(next.size()>32)next.removeFirst();proofs=List.copyOf(next);}
    boolean waitingForReply(){return enabled&&!closed&&pending.get()!=null&&delivered.get()==null;}
    void filesStep(dev.minecome.hud.GameplayHostWake wake)throws IOException{
        if(!enabled||closed)return;var task=pending.get();if(task==null)return;
        if(published!=task.request().seq()){
            Files.writeString(temporary,GameplayBlastProtocol.request(task.request(),identity,worldId,surface).toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING);
            try{Files.move(temporary,guestFile,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);published=task.request().seq();wake.signal();}catch(FileSystemException busy){return;}
        }
        var text=GameplayCombatSnapshot.read(hostFile);if(text==null||text.equals(readText))return;var reply=GameplayBlastProtocol.parse(text,identity,worldId,surface);
        if(reply.seq()<readSequence||reply.seq()==readSequence&&!text.equals(readText)||reply.seq()>task.request().seq())throw new IOException("Blast receipt replay/future");
        readText=text;readSequence=reply.seq();
        if(reply.seq()!=task.request().seq()||closed||pending.get()!=task)return;
        delivered.set(reply);
        // A full burst would otherwise pay as many as two extra 50 ms
        // server ticks per charge. The worker only posts a notification.
        // The end-of-tick observer remains the fallback and can win the
        // race. Both paths verify and consume on the owning server thread.
        var target=server;
        if(target!=null&&pending.get()==task)target.execute(()->{
            if(active!=this||target!=server||!target.isOnThread()||closed||failure!=null||
                pending.get()!=task||delivered.get()!=reply||!ready||!combat.ready())return;
            var owner=player;
            if(owner==null||target.getPlayerManager().getPlayer(playerId)!=owner||
                owner.getWorld()!=target.getOverworld())return;
            receiptWakes++;
            observe(target,owner);
        });
    }
    public void close(){closed=true;ready=false;pending.set(null);delivered.set(null);if(server==null){serverClosed=true;if(active==this)active=null;}}
    public void closeServer(){if(server!=null&&!server.isOnThread())throw new IllegalStateException("Blast close requires owning server thread");deferred.clear();tracks.clear();failedSources.clear();applying=null;serverClosed=true;releaseStopped();}
    /** Client marks TNT ownership closed before releasing this controller's held-fuse tombstone. */
    public static void ownershipStopped(UUID world){var s=active;if(s!=null&&s.worldId.equals(world.toString())){s.ownershipStopped=true;s.releaseStopped();}}
    private void releaseStopped(){if(closed&&serverClosed&&ownershipStopped){held=Set.of();if(active==this)active=null;}}
    public void filesClosed(){try{Files.deleteIfExists(temporary);}catch(IOException e){fail(e.toString());}workerClosed=true;}
    private void fail(String reason){failure=reason;ready=false;combat.projectileFailure(reason);}
    public JsonObject evidence(){
        var j=new JsonObject();j.addProperty("enabled",enabled);j.addProperty("prepared",prepared);j.addProperty("committed",committed);j.addProperty("empty_completed",emptyCompleted);j.addProperty("pending",pending.get()!=null||!held.isEmpty());j.addProperty("damage_mc",damageMc);j.addProperty("native_damage",nativeDamage);j.addProperty("blocked_targets",blockedTargets);j.addProperty("channel_wait_ticks",channelWaitTicks);j.addProperty("receipt_wakes",receiptWakes);j.addProperty("rejected",rejected);j.addProperty("cleanup_complete",!enabled||closed&&serverClosed&&workerClosed);if(failure!=null)j.addProperty("failure",failure);
        j.addProperty("resumed_final_ticks",resumedFinalTicks);
        j.addProperty("rocket_bursts",rocketBursts);j.addProperty("local_rocket_bursts",localRocketBursts);
        var rs=new JsonArray();for(var r:receipts){var v=new JsonObject();v.addProperty("explosion",r.explosion());v.addProperty("prepare_seq",r.prepareSeq());v.addProperty("actor_token",r.token());v.addProperty("damage_mc",r.damage());v.addProperty("damage_fraction",r.damage()/20d);v.addProperty("result",r.result());v.addProperty("reason",r.reason());v.addProperty("before",r.before());v.addProperty("after",r.after());rs.add(v);}j.add("receipts",rs);
        var ps=new JsonArray();for(var p:proofs){var v=new JsonObject();v.addProperty("explosion",p.explosion());v.addProperty("prepare_seq",p.prepareSeq());v.addProperty("prepared",p.prepared());v.addProperty("committed",p.committed());v.addProperty("empty",p.empty());v.addProperty("targets",p.targets());v.addProperty("previous_life",p.previousLife());ps.add(v);}j.add("explosions",ps);return j;
    }
    private GameplayCombatProtocol.Point nativePoint(Vec3d p){return GameplayCombatProtocol.toHost(new GameplayCombatProtocol.Point(p.x,p.y,p.z),surface);}
    private static double distanceSquared(GameplayCombatProtocol.Point a,GameplayCombatProtocol.Point b){double x=a.x()-b.x(),y=a.y()-b.y(),z=a.z()-b.z();return x*x+y*y+z*z;}
    private static String compact(UUID id){return id.toString().replace("-","");}
}
