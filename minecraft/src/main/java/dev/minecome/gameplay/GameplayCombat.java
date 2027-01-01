package dev.minecome.gameplay;

import com.google.gson.*;
import dev.minecome.hud.HudInputProtocol;
import dev.minecome.terrain.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.TntEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.PersistentProjectileEntity;
import net.minecraft.entity.projectile.ArrowEntity;
import net.minecraft.entity.projectile.FireworkRocketEntity;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.Registries;
import net.minecraft.registry.tag.DamageTypeTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.*;
import net.minecraft.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

/** Real vanilla primary melee and reciprocal native melee damage. The host
 * snapshot creates unsaved invisible LivingEntity targets, never copied NPC AI.
 * All entity calls stay on the client/integrated server threads; the daemon only
 * moves bounded immutable JSON. Bow trajectories use a separate native contract.
 */
public final class GameplayCombat implements GameplayActorEntity.DamageSink {
    private record Plan(long id,int token,int entityId,GameplayBlocks.Aim aim,int slot,String weapon,long at){}
    private record Selection(GameplayActorEntity entity,Vec3d point,double distance,GameplayCombatProtocol.Snapshot sample){}
    private record Accepted(long planId,int token,GameplayCombatProtocol.Snapshot sample,Vec3d point){}
    private record Hit(long seq,long sourceSeq,int token,float damage,String weapon,Vec3d origin,Vec3d target,boolean riptide,
                       Vec3d sweepFeet,List<GameplaySweep.Delta> sweep){}
    private record SpinContact(int token,long sourceSeq,Vec3d from,Vec3d to){}
    private record Rejection(String reason,long planId,int token,long utc,long planAgeMs,long aimAgeMs,long hostAgeMs,long hostSequence,int proxies,Vec3d rayOrigin,Vec3d rayDirection,double obstruction,Box targetBox,boolean intersects){}
    private record HurtReceipt(long seq,int token,long sourceUtc,long utc,float requested,float before,float after,boolean accepted,String result,long life,String kind,String damageType,boolean projectileTag,int blockedTenths,Impact impact,long admittedNanos,long releasedNanos){}
    private record Impact(Vec3d direction,Vec3d velocityChange){}
    private record NativeDamage(boolean accepted,String type,boolean projectileTag,Impact impact){}
    private final HudInputProtocol.Identity identity;private final GameplayWorld save;private volatile GroundSurface surface;private final Path hostFile,guestFile,temporary;private final boolean standalone;
    private final AtomicReference<Plan> intent=new AtomicReference<>();private final AtomicReference<Hit> outgoing=new AtomicReference<>();private final AtomicReference<String> failure=new AtomicReference<>();
    private final Map<Integer,GameplayActorEntity> proxies=new HashMap<>();
    private final GameplayProjectiles projectiles;
    private final GameplayBlasts blasts;
    private volatile long workerSignals;
    private record PlayerState(boolean creative,int outfit){}
    private volatile PlayerState serverState=new PlayerState(false,0),publishedState=serverState;
    private final GameplayIncomingDamage incoming=new GameplayIncomingDamage();
    private final GameplayBurnQueue burns=new GameplayBurnQueue();
    private volatile List<HurtReceipt> hurtReceipts=List.of();private volatile int incomingPending;private volatile long creativeHurts,oldLifeHurts;
    private volatile long incomingArrowsCreated,incomingArrowsRemoved;private volatile int incomingArrowsActive;
    /** Written only by the server's synchronous damage call, never the file/client threads. */
    private Accepted accepted;
    private SpinContact contact;
    private Vec3d spinFeet;
    private long spinAt;
    private boolean spentSpin;
    private int spinHitTick;
    private volatile boolean deferSpin;
    private volatile long spinAttempts,spinHits;
    private volatile JsonObject lastSpin;
    private volatile long sweepAttacks,sweepHits;
    private volatile double sweepDamage;
    private volatile List<GameplaySweep.Delta> lastSweep=List.of();
    private volatile long fireAspectIgnitions,flameIgnitions;
    private volatile GameplayCombatProtocol.Snapshot snapshot;
    private volatile MinecraftServer server;private volatile UUID playerId;private Object clientWorld,clientPlayer;private volatile ServerPlayerEntity serverPlayer;
    private volatile boolean closing,workerClosed,serverClosed,ready,enabled;private boolean leftConsumed;private GameplayBlocks.Aim aim;private double blockingDistance=-1;
    private volatile long admitted,handled,dispatched,hostAck,hurtAck,hits,hurts,serverRespawns,clientRespawns,serverRejected;private long planSeq;private final AtomicInteger rejected=new AtomicInteger();private int attacks;
    private volatile Rejection lastRejection;
    private volatile int proxyCount;private volatile double serverDamage,playerDamage;private volatile long lastHostAt;
    private volatile long indicatorBursts,indicatorCount;
    public GameplayCombat(HudInputProtocol.Identity identity,GameplayWorld save,GroundSurface surface,Path directory,boolean standalone,boolean chainFixture)throws IOException{
        this.identity=identity;this.save=save;this.surface=surface;this.standalone=standalone;
        save.verifyOwnership();var path=directory.toRealPath();hostFile=path.resolve("host-combat.json");guestFile=path.resolve("combat.json");temporary=path.resolve("combat.json.tmp");
        if(Files.exists(guestFile,LinkOption.NOFOLLOW_LINKS)||Files.exists(temporary,LinkOption.NOFOLLOW_LINKS))throw new IOException("Combat publication already exists");
        projectiles=new GameplayProjectiles(this,identity,save,surface,path,standalone);
        blasts=new GameplayBlasts(this,identity,save,surface,path,!standalone||chainFixture||GameplayMode.rocketScenario(System.getProperties()));
        var worker=new Thread(this::files,"MineComeCombatFiles");worker.setDaemon(true);worker.start();
    }
    public List<GameplayCombatProtocol.Actor> knownActors(){var s=snapshot;return s==null?List.of():s.actors();}
    public void terrain(GroundSurface next){
        var before=surface;
        if(!closing&&next==before)return;
        if(closing||next==null||!before.run().equals(next.run())||!before.sha256().equals(next.sha256())||before.centerX()!=next.centerX()||before.centerY()!=next.centerY()||before.centerZ()!=next.centerZ()||
                !(before instanceof GameplayTerrain old)||!(next instanceof GameplayTerrain grown)||(grown!=old&&!grown.isSuccessorOf(old)))throw new IllegalArgumentException("Combat terrain identity/coverage changed");
        surface=next;projectiles.terrain(next);blasts.terrain(next);
    }
    public boolean ready(){return ready&&!closing&&failure.get()==null;}
    /** KCD owns availability. A display hint grants neither a hit nor a conversation. */
    public String dialogueHint(){
        var s=snapshot;
        return enabled&&ready()&&s!=null?s.talkHint(System.currentTimeMillis()):null;
    }
    public void tick(MinecraftClient c,boolean allow,GameplayBlocks.Aim ray,double blockDistance){
        if(closing)return;check();if(c.player==null||c.world==null||c.getServer()==null||c.interactionManager==null)return;
        if(clientPlayer==null){if(!c.isOnThread()||!c.isIntegratedServerRunning()||c.world.getRegistryKey()!=World.OVERWORLD)throw new IllegalStateException("Combat requires owned integrated overworld");clientWorld=c.world;clientPlayer=c.player;playerId=c.player.getUuid();server=c.getServer();}
        requireClient(c);long now=System.nanoTime();var s=snapshot;
        if(lastHostAt>0&&now-lastHostAt>2_000_000_000L)throw new IllegalStateException("Combat host snapshot expired");
        ready=serverPlayer!=null&&s!=null&&s.fresh(System.currentTimeMillis());enabled=allow&&ready&&c.player.isAlive()&&c.currentScreen==null&&c.getOverlay()==null&&!c.isPaused();
        projectiles.client(c,ready());
        blasts.client(c,ready());
        aim=ray;blockingDistance=blockDistance;
        if(!enabled){suspend(c);return;}
        var p=intent.get();if(p!=null){
            if(handled==p.id()){intent.compareAndSet(p,null);dispatched=0;}
            else if(now-p.at()>750_000_000L){reject("packet_not_processed",p);intent.compareAndSet(p,null);dispatched=0;rejected.incrementAndGet();}
        }
    }
    /** A primary actor hit consumes only its own down/up pair, leaving block mining untouched. */
    public boolean event(MinecraftClient c,HudInputProtocol.Event event){
        if(event.code()!=0||(event.kind()!=7&&event.kind()!=8))return false;
        if(event.kind()==8){boolean consumed=leftConsumed;leftConsumed=false;return consumed;}
        if(!enabled||!ready()||c.player==null||c.world==null||c.interactionManager==null||c.currentScreen!=null||c.getOverlay()!=null||c.isPaused())return false;
        if(leftConsumed)return true;
        requireClient(c);
        // Yarn 1.21.1+build.3 MinecraftClient.handleInputEvents 589..682
        // drains attack edges during use. Consume the matching release as
        // well, even if the item finished before the mouse came back up.
        if(c.player.isUsingItem()||c.player.isUsingRiptide()){leftConsumed=true;return true;}
        var selected=select(c.world,c.player,aim,blockingDistance);if(selected==null)return false;
        leftConsumed=true;
        if(intent.get()!=null||outgoing.get()!=null){
            // A previous attack can still be awaiting the KCD acknowledgement.
            // A separate valid press can swing without replacing or retrying it.
            if(c.attackCooldown<=0&&c.player.isAlive()&&!c.player.isSpectator()&&
                    c.player.currentScreenHandler==c.player.playerScreenHandler&&
                    c.player.getMainHandStack().isItemEnabled(c.world.getEnabledFeatures())){
                try{HudInputProtocol.validateEvent(event,System.currentTimeMillis(),true,true,true);}
                catch(IllegalArgumentException invalid){rejected.incrementAndGet();return true;}
                c.player.swingHand(Hand.MAIN_HAND);
            }
            rejected.incrementAndGet();return true;
        }
        var p=new Plan(++planSeq,selected.entity().token(),selected.entity().getId(),aim,c.player.getInventory().selectedSlot,Registries.ITEM.getId(c.player.getMainHandStack().getItem()).toString(),System.nanoTime());
        intent.set(p);dispatched=p.id();
        // Normal vanilla attack packet immediately after client selection. The
        // server's synchronous damage gate below performs every authority check;
        // no additional round trip consumes the original native aim's lifetime.
        c.interactionManager.attackEntity(c.player,selected.entity());c.player.swingHand(Hand.MAIN_HAND);attacks++;return true;
    }
    public double aimedTargetDistance(MinecraftClient c,GameplayBlocks.Aim ray){if(c.world==null||c.player==null)return -1;var s=select(c.world,c.player,ray,-1);return s==null?-1:s.distance();}
    private Selection select(World world,PlayerEntity player,GameplayBlocks.Aim ray,double blockDistance){
        var s=snapshot;if(s==null||s.actors().isEmpty()||!s.fresh(System.currentTimeMillis())||ray==null||!ray.obstructionKnown()||!ray.fresh(System.currentTimeMillis(),System.nanoTime())||ray.origin().distanceTo(player.getEyePos())>.35)return null;
        double range=Math.min(ray.range(),player.getEntityInteractionRange());var end=ray.origin().add(ray.direction().multiply(range));
        double limit=blockDistance>=0?Math.min(range,blockDistance):range;
        var worldHit=world.raycast(new RaycastContext(ray.origin(),end,RaycastContext.ShapeType.OUTLINE,RaycastContext.FluidHandling.NONE,player));
        if(worldHit.getType()==HitResult.Type.BLOCK)limit=Math.min(limit,worldHit.getPos().distanceTo(ray.origin()));
        Selection best=null;
        for(var entity:world.getEntitiesByClass(GameplayActorEntity.class,new Box(ray.origin(),end).expand(4),e->!e.isRemoved())){
            var actor=find(s,entity.token());if(actor==null||!actor.alive())continue;
            Vec3d expected=position(actor);if(entity.getPos().squaredDistanceTo(expected)>.09)continue;
            var hit=entity.getBoundingBox().raycast(ray.origin(),end);if(hit.isEmpty())continue;double distance=hit.get().distanceTo(ray.origin());
            if(distance>=limit-.001||ray.obstructionDistance()>=0&&ray.obstructionDistance()<distance-.08)continue;
            // Third-person camera must see the actual contact point as well.
            var sight=world.raycast(new RaycastContext(ray.cameraOrigin(),hit.get(),RaycastContext.ShapeType.OUTLINE,RaycastContext.FluidHandling.NONE,player));
            if(sight.getType()==HitResult.Type.BLOCK&&sight.getPos().distanceTo(hit.get())>.05)continue;
            if(best==null||distance<best.distance())best=new Selection(entity,hit.get(),distance,s);
        }
        // Give a nearer real mob the same priority as an opaque block.
        // Recheck on both the client and the integrated server so a late
        // proxy hit cannot damage an actor behind it.
        if(best!=null&&GameplayMobActions.target(world,player,surface,ray,best.distance())!=null)return null;
        return best;
    }
    // Commands can change mode between the previous tick and a damage
    // callback. Only the integrated server may read the actual player.
    private void observeMode(ServerPlayerEntity player){
        boolean creative=player.isCreative();
        int outfit=player.isAlive()?GameplayOutfit.read(player):0;
        var previous=serverState;
        if(creative!=previous.creative()||outfit!=previous.outfit()){
            serverState=new PlayerState(creative,outfit);wakeFiles();
        }
    }
    public void observe(MinecraftServer source){
        if(server==null||playerId==null)return;
        try{
            if(source!=server||!source.isOnThread()||!save.saveName().equals(source.getSaveProperties().getLevelName()))throw new IllegalStateException("Combat server ownership changed");
            if(closing){projectiles.closeServer();blasts.closeServer();closeIncoming();removeAll();serverClosed=true;return;}
            check();var player=source.getPlayerManager().getPlayer(playerId);if(player==null||player.getServerWorld()!=source.getOverworld())throw new IllegalStateException("Combat player/world unavailable");
            if(serverPlayer==null)serverPlayer=player;if(serverPlayer!=player)throw new IllegalStateException("Unreconciled combat player replacement");
            observeMode(player);
            // The first contact can occur on the launch tick itself. Check
            // continuity from the previous real feet even if it was grounded.
            spinFeet=player.isAlive()&&!player.hasVehicle()?player.getPos():null;
            spinAt=System.nanoTime();
            if(!player.isUsingRiptide())spentSpin=false;
            // Let the movement worker receive the contact origin before the
            // damage request. The native receipt still checks its own deadline.
            if(deferSpin&&source.getTicks()!=spinHitTick){deferSpin=false;wakeFiles();}
            projectiles.observe(source,player);
            blasts.observe(source,player);
            long utc=System.currentTimeMillis();var s=snapshot;
            if(lastHostAt>0&&System.nanoTime()-lastHostAt>2_000_000_000L)throw new IllegalStateException("Combat host snapshot expired");
            if(s==null||!s.fresh(utc)){burns.discardWaiting();removeAll();admitted=0;applyIncoming(source,player);return;}
            if(s.hitAck()<hostAck||s.hitAck()>hits)throw new IllegalStateException("Combat hit acknowledgment replay/future");
            var out=outgoing.get();
            if(out!=null&&s.hitAck()==out.seq()){
                // Acknowledgement alone includes refused hits. The mask refers
                // to the exact primary and ordered sweep carried by this packet.
                if((s.hitMask() >>> (1+out.sweep().size()))!=0)throw new IllegalStateException("Hit result overrun");
                boolean sword=out.weapon().endsWith("_sword");
                if(sword)confirmSword(out.seq(),out.token(),(s.swordMask()&1)!=0);
                if((s.hitMask()&1)!=0)confirmedImpact(out.token(),out.damage());
                for(int i=0;i<out.sweep().size();i++){
                    var hit=out.sweep().get(i);
                    if(sword)confirmSword(out.seq(),hit.token(),(s.swordMask()&(2<<i))!=0);
                    if((s.hitMask()&(2<<i))!=0)confirmedImpact(hit.token(),hit.damage());
                }
                outgoing.compareAndSet(out,null);hostAck=s.hitAck();
            }
            else if(s.hitAck()!=hostAck)throw new IllegalStateException("Combat hit acknowledgment identity differs");
            if(!player.isAlive())burns.discardWaiting();
            if(burns.flush(s,utc))wakeFiles();
            // Pinned Yarn 1.21.1 LivingEntity.damage sets Entity.timeUntilRegen
            // to 20. Observe it here on the server thread and never reset it.
            incoming.admit(s.hurts(),s.actors(),utc,System.nanoTime(),player.timeUntilRegen<=0);
            incomingPending=incoming.pending();
            var tokens=new HashSet<Integer>();
            for(var a:s.actors()){
                // Retain a dead attacker's adapter until its already-observed
                // native hit is acknowledged, including simultaneous trades.
                if(!a.alive()&&s.hurts().stream().noneMatch(h->h.seq()>hurtAck&&h.attackerToken()==a.token()))continue;Vec3d point=position(a);
                if(point.distanceTo(player.getPos())>64||!surface.containsFeet(point.x,point.z,.001))continue;
                tokens.add(a.token());var proxy=proxies.get(a.token());if(proxy==null){proxy=new GameplayActorEntity(GameplayActorEntity.TYPE,source.getOverworld());proxy.bind(a.token(),a.width(),a.height(),this);proxy.refreshPositionAndAngles(point.x,point.y,point.z,0,0);if(!source.getOverworld().spawnEntity(proxy))throw new IllegalStateException("Combat proxy spawn refused");proxies.put(a.token(),proxy);}
                else{proxy.bind(a.token(),a.width(),a.height(),this);proxy.setPosition(point);}
            }
            for(var entry:incoming.entries())tokens.add(entry.hurt().attackerToken());
            for(var token:new ArrayList<>(proxies.keySet()))if(!tokens.contains(token)&&!projectiles.retains(token)&&!blasts.retains(token)){proxies.remove(token).discard();}proxyCount=proxies.size();
            applyIncoming(source,player);
        }catch(Exception e){failure.compareAndSet(null,e.toString());closeIncoming();removeAll();}
    }
    private void applyIncoming(MinecraftServer source,ServerPlayerEntity player){
        for(var entry=incoming.due(System.nanoTime());entry!=null;entry=incoming.due(System.nanoTime())){
            int blocked=0;Impact impact=null;
            var hurt=entry.hurt();float before=player.getHealth();boolean applied=false;String result,damageType="not_applied";boolean projectileTag=false;
            if(incoming.oldLife(entry)){result="old_life";oldLifeHurts++;}
            else{
                // The native hit already happened. Its captured attacker is valid
                // until ACK even if it has since died or moved beyond current reach.
                // Yarn 1.21.1 LivingEntity.damage awards the server stat in
                // tenths. A vanilla rejection alone can also mean invulnerability.
                int shieldBefore=player.getStatHandler().getStat(Stats.CUSTOM,Stats.DAMAGE_BLOCKED_BY_SHIELD);
                var outcome=applyNativeDamage(source,player,actorProxy(entry.actor()),hurt);applied=outcome.accepted();damageType=outcome.type();projectileTag=outcome.projectileTag();impact=outcome.impact();
                blocked=Math.max(0,player.getStatHandler().getStat(Stats.CUSTOM,Stats.DAMAGE_BLOCKED_BY_SHIELD)-shieldBefore);
                result=player.isCreative()?"creative":player.getHealth()<before?"damaged":blocked>0?"blocked":applied?"absorbed":"vanilla_rejected";
                if(result.equals("creative"))creativeHurts++;
            }
            float after=player.getHealth();playerDamage+=Math.max(0,before-after);recordHurt(entry,before,after,applied,result,serverRespawns,damageType,projectileTag,blocked,impact);
            incoming.retire(entry,System.nanoTime());hurtAck=incoming.ack();hurts++;incomingPending=incoming.pending();wakeFiles();
        }
    }
    private NativeDamage applyNativeDamage(MinecraftServer server,ServerPlayerEntity player,GameplayActorEntity attacker,GameplayCombatProtocol.Hurt hurt){
        if(hurt.kind().equals("melee")){var source=server.getOverworld().getDamageSources().mobAttack(attacker);return new NativeDamage(player.damage(source,hurt.damage()),"minecraft:mob_attack",source.isIn(DamageTypeTags.IS_PROJECTILE),null);}
        if(!hurt.kind().equals("projectile"))throw new IllegalStateException("Unknown incoming damage kind");
        // Inspected pinned1.21.1 DamageSources.arrow and PersistentProjectileEntity
        // onEntityHit: ARROW uses the projectile as direct source and its owner as
        // attacker. This adapter only attributes an already-observed native hit;
        // it never spawns, ticks, renders, or simulates a second projectile.
        // Source: runtime/evidence/incoming-projectile-source-20261109.
        var arrow=new ArrowEntity(EntityType.ARROW,server.getOverworld());incomingArrowsCreated++;incomingArrowsActive++;
        try{
            arrow.setOwner(attacker);
            var direction=hurt.travelDirection();
            if(direction==null)arrow.setPosition(attacker.getPos());
            else{
                // Pinned Yarn 1.21.1 LivingEntity.blockedByShield uses the
                // direct source position. ProjectileEntity.getKnockback uses
                // velocity. The owner may have moved while the arrow flew.
                // Inspected runtime/evidence/latency-20261229/{LivingEntity,
                // ProjectileEntity}.txt and incoming-projectile-source-20261109.
                var path=new Vec3d(direction.x(),direction.y(),direction.z());
                arrow.setPosition(player.getPos().subtract(path));
                arrow.setVelocity(path);
            }
            if(arrow.getOwner()!=attacker||server.getOverworld().getEntityById(arrow.getId())!=null)throw new IllegalStateException("Incoming arrow adapter unexpectedly registered");
            var source=server.getOverworld().getDamageSources().arrow(arrow,attacker);
            if(!source.isOf(DamageTypes.ARROW)||!source.isIn(DamageTypeTags.IS_PROJECTILE)||source.getSource()!=arrow||source.getAttacker()!=attacker)throw new IllegalStateException("Vanilla projectile damage attribution differs");
            Vec3d before=player.getVelocity(),incoming=arrow.getVelocity();
            boolean accepted=player.damage(source,hurt.damage());
            var impact=direction==null?null:new Impact(incoming,player.getVelocity().subtract(before));
            return new NativeDamage(accepted,"minecraft:arrow",true,impact);
        }finally{
            arrow.discard();incomingArrowsActive--;
            if(!arrow.isRemoved()||server.getOverworld().getEntityById(arrow.getId())!=null)throw new IllegalStateException("Incoming arrow adapter cleanup failed");incomingArrowsRemoved++;
        }
    }
    private void recordHurt(GameplayIncomingDamage.Entry entry,float before,float after,boolean accepted,String result,long life,String damageType,boolean projectileTag,int blocked,Impact impact){
        var values=new ArrayList<>(hurtReceipts);var hurt=entry.hurt();values.add(new HurtReceipt(hurt.seq(),hurt.attackerToken(),hurt.sourceUtc(),System.currentTimeMillis(),hurt.damage(),before,after,accepted,result,life,hurt.kind(),damageType,projectileTag,blocked,impact,
                Math.max(0,System.nanoTime()-entry.admittedNano()),entry.releasedNanos()));
        if(values.size()>64)values.removeFirst();hurtReceipts=List.copyOf(values);
    }
    private void closeIncoming(){incoming.close();incomingPending=0;}
    private boolean spinContact(GameplayActorEntity target,DamageSource source){
        spinAttempts++;
        var player=serverPlayer;var state=snapshot;
        var proof=new JsonObject();proof.add("start",point(target.spinStart()));proof.add("end",point(player.getPos()));
        if(spinFeet!=null)proof.add("observed",point(spinFeet));
        proof.addProperty("active",player.isUsingRiptide());proof.addProperty("contact",target.getBoundingBox().intersects(player.getBoundingBox()));
        proof.addProperty("enabled",enabled);proof.addProperty("weapon",player.getWeaponStack().isOf(net.minecraft.item.Items.TRIDENT));
        proof.addProperty("damage_type",source.isOf(DamageTypes.PLAYER_ATTACK));lastSpin=proof;
        if(spinFeet==null||spentSpin||server==null||!server.isOnThread()||!enabled||!ready()||
                !player.isUsingRiptide()||player.isFallFlying()||player.hasVehicle()||!player.isAlive()||
                player.getWorld()!=server.getOverworld()||server.getPlayerManager().getPlayer(playerId)!=player||
                player.currentScreenHandler!=player.playerScreenHandler||source.getSource()!=player||source.getAttacker()!=player||
                !source.isOf(DamageTypes.PLAYER_ATTACK)||!player.getWeaponStack().isOf(net.minecraft.item.Items.TRIDENT)||
                intent.get()!=null||outgoing.get()!=null||target!=proxies.get(target.token())||
                state==null||!state.fresh(System.currentTimeMillis()))return false;
        // Yarn 1.21.1+build.3 LivingEntity.tickRiptide chooses one living entity.
        // Consume even a blocked attempt to prevent a later target in this spin.
        spentSpin=true;
        var actor=find(state,target.token());long age=System.nanoTime()-spinAt;
        var from=target.spinStart();var end=player.getPos();
        if(age<0||age>250_000_000L||actor==null||!actor.alive()||position(actor).squaredDistanceTo(target.getPos())>.01||
                spinFeet.squaredDistanceTo(from)>4.01*4.01||from.squaredDistanceTo(end)>4.01*4.01||!target.getBoundingBox().intersects(player.getBoundingBox()))return false;
        // Limit the bridge to actual body contact. A diagonal broad-phase box
        // or a camera ray alone cannot authorize damage through a solid block.
        var start=from.add(0,.3,0);var finish=end.add(0,.3,0);
        var sight=player.getWorld().raycast(new RaycastContext(start,finish,RaycastContext.ShapeType.COLLIDER,
                RaycastContext.FluidHandling.NONE,player));
        if(sight.getType()==HitResult.Type.BLOCK)return false;
        contact=new SpinContact(target.token(),state.seq(),nativePoint(from),nativePoint(end));
        return true;
    }
    void recordBurn(GameplayActorEntity actor,String source,int remaining,float applied){
        if(!standalone&&ownsBurn(actor,serverPlayer))
            burns.record(snapshot,System.currentTimeMillis(),new GameplayBurnQueue.Tick(actor.token(),source,remaining,applied,server.getTicks()));
    }
    void confirmedFlame(){flameIgnitions++;}
    // The adapter restores HP inside applyDamage, before PlayerEntity.attack
    // can see the delta. Use its vanilla particle recipe once KCD confirms
    // damage. Yarn 1.21.1+build.3 PlayerEntity.attack bytecode 1246..1300
    // (runtime/evidence/airborne-combat-20261230-1646/PlayerEntity.txt).
    void confirmedImpact(int token,float dealt){
        if(!(dealt>2)||!Float.isFinite(dealt)||closing||server==null||!server.isOnThread())return;
        var target=proxies.get(token);
        if(target==null||target.isRemoved()||target.getWorld()!=server.getOverworld())return;
        int count=(int)(dealt*.5);
        if(server.getOverworld().spawnParticles(ParticleTypes.DAMAGE_INDICATOR,target.getX(),target.getBodyY(.5),
                target.getZ(),count,.1,0,.1,.2)>0){
            indicatorBursts++;indicatorCount+=count;
        }
    }
    private void confirmSword(long sequence,int token,boolean damaged){
        var target=proxies.get(token);
        if(target!=null&&target.confirmSword(sequence,damaged))fireAspectIgnitions++;
    }
    boolean ownsBurn(GameplayActorEntity actor,ServerPlayerEntity owner){
        var state=snapshot;
        if(server==null||!server.isOnThread()||closing||failure.get()!=null||owner==null||owner!=serverPlayer||
                !owner.isAlive()||owner.getWorld()!=server.getOverworld()||server.getPlayerManager().getPlayer(playerId)!=owner||
                actor!=proxies.get(actor.token())||!actor.isAlive()||actor.getWorld()!=owner.getWorld()||
                state==null||!state.fresh(System.currentTimeMillis()))return false;
        var nativeActor=find(state,actor.token());
        return nativeActor!=null&&nativeActor.alive();
    }
    private static final Set<String> VANILLA_SWORDS=Set.of("minecraft:wooden_sword","minecraft:stone_sword",
            "minecraft:iron_sword","minecraft:golden_sword","minecraft:diamond_sword","minecraft:netherite_sword");
    SwordAttack swordAttack(GameplayActorEntity primary,ServerPlayerEntity player,DamageSource source){
        if(server==null||!server.isOnThread()||player!=serverPlayer||primary.spinContact(player)||
                !VANILLA_SWORDS.contains(Registries.ITEM.getId(player.getMainHandStack().getItem()).toString()))return null;
        return new SwordAttack(primary,player,source);
    }
    /** One PlayerEntity.attack invocation, held in its own mixin local. A
     * projectile, Riptide contact or recursive attack cannot join its sweep. */
    public final class SwordAttack {
        private final GameplayActorEntity primary;
        private final ServerPlayerEntity player;
        private final DamageSource source;
        private final Plan plan=intent.get();
        private Accepted selected;
        private GameplaySweep sweep;
        private int fireAspect;
        private Map<GameplayActorEntity,Integer> fireBefore;
        private Vec3d feet;
        private float applied;
        private boolean finished,measuring;
        private SwordAttack(GameplayActorEntity primary,ServerPlayerEntity player,DamageSource source){
            this.primary=primary;this.player=player;this.source=source;
        }
        public boolean primary(float amount,BooleanSupplier vanilla){
            if(!server.isOnThread()||finished||selected!=null||plan==null||plan!=intent.get()||plan.id()==admitted||
                    plan.id()==handled||plan.token()!=primary.token()||source.getSource()!=player||source.getAttacker()!=player||
                    !source.isOf(DamageTypes.PLAYER_ATTACK)||player.isUsingRiptide()||player.isUsingItem())return false;
            if(!admitMelee(primary,source,plan)){completeMelee(plan,false);return false;}
            selected=accepted;accepted=null;
            feet=player.getPos();
            var result=primary.measureSword(GameplayCombat.this,source,amount,vanilla);
            if(result.damaged()){
                applied=result.applied();
                sweep=new GameplaySweep(selected.sample(),primary.token());
                for(var entry:player.getMainHandStack().getEnchantments().getEnchantmentEntries()){
                    if(entry.getKey().matchesKey(Enchantments.FIRE_ASPECT)&&entry.getIntValue()>=1&&entry.getIntValue()<=2)
                        fireAspect=entry.getIntValue();
                }
            }else{
                finished=true;
                completeMelee(plan,result.accepted());
            }
            return result.accepted();
        }
        public boolean secondary(GameplayActorEntity other,DamageSource actual,float amount,BooleanSupplier vanilla){
            if(!server.isOnThread()||finished||measuring||sweep==null||actual!=source||plan!=intent.get()||
                    plan.id()!=admitted||plan.id()!=dispatched||plan.id()==handled||outgoing.get()!=null||closing||failure.get()!=null||
                    player!=serverPlayer||!player.isAlive()||player.isUsingRiptide()||player.isUsingItem()||!sameStack(player,plan)||
                    player.getWorld()!=server.getOverworld()||player.getPos().squaredDistanceTo(feet)>1e-8||
                    primary!=proxies.get(plan.token())||!primary.isAlive()||other==primary||other!=proxies.get(other.token())||
                    !other.isAlive()||other.isSpectator()||other.getWorld()!=player.getWorld()||player.isTeammate(other)||
                    !primary.getBoundingBox().expand(1,.25,1).intersects(other.getBoundingBox())||player.squaredDistanceTo(other)>=9)return false;
            measuring=true;
            try{
                return sweep.secondary(other.token(),System.currentTimeMillis(),actor->{
                    if(position(actor).squaredDistanceTo(other.getPos())>.09)return false;
                    var sight=player.getWorld().raycast(new RaycastContext(player.getEyePos(),other.getBoundingBox().getCenter(),
                            RaycastContext.ShapeType.COLLIDER,RaycastContext.FluidHandling.NONE,player));
                    return sight.getType()==HitResult.Type.MISS;
                },()->other.measureSword(GameplayCombat.this,source,amount,vanilla));
            }finally{measuring=false;}
        }
        public void postAttack(GameplayActorEntity actor,DamageSource actual,Runnable vanilla){
            // A sweep calls onTargetDamaged even when damage() returned false.
            // Only admit a positive delta already measured in this attack.
            if(!server.isOnThread()||finished||measuring||fireAspect==0||sweep==null||source!=actual||
                    plan!=intent.get()||!ownsBurn(actor,player)||actor!=primary&&
                    sweep.hits().stream().noneMatch(hit->hit.token()==actor.token())){
                vanilla.run();return;
            }
            int before=actor.getFireTicks();
            actor.duringIgnition(fireAspect*80,vanilla);
            if(actor.getFireTicks()>before){
                if(fireBefore==null)fireBefore=new IdentityHashMap<>();
                fireBefore.putIfAbsent(actor,before);
            }
        }
        public void finish(){
            if(!server.isOnThread()||finished||sweep==null||measuring)return;
            finished=true;
            if(closing||failure.get()!=null||intent.get()!=plan||admitted!=plan.id()||dispatched!=plan.id()||
                    serverPlayer!=player||handled==plan.id())return;
            // Vanilla may already have broken the sword at this point.
            var deltas=sweep.hits();
            publishMelee(plan,selected,primary,applied,deltas.isEmpty()?null:nativePoint(feet),deltas);
            if(fireBefore!=null)fireBefore.forEach((actor,before)->{
                actor.igniteSword(player,hits,fireAspect,before);
            });
            handled=plan.id();
        }
    }
    @Override public boolean accepts(GameplayActorEntity target,DamageSource source,float amount){
        accepted=null;contact=null;
        if(server!=null&&server.isOnThread()&&serverPlayer!=null)observeMode(serverPlayer);
        if(target.spinContact(serverPlayer))return spinContact(target,source);
        if(source.getSource() instanceof PersistentProjectileEntity)return projectiles.accepts(target,source,amount);
        if(source.getSource() instanceof TntEntity||source.getSource() instanceof FireworkRocketEntity)return blasts.accepts(target,source,amount);
        return admitMelee(target,source,intent.get());
    }
    private boolean admitMelee(GameplayActorEntity target,DamageSource source,Plan p){
        var s=snapshot;
        if(server==null||!server.isOnThread()||p==null||source.getAttacker()!=serverPlayer||source.getSource()!=serverPlayer||target.token()!=p.token())return false;
        if(admitted==p.id()||handled==p.id())return false;
        if(closing||failure.get()!=null)return reject("controller_unavailable",p);
        if(serverPlayer==null||!serverPlayer.isAlive()||server.getPlayerManager().getPlayer(playerId)!=serverPlayer||serverPlayer.getWorld()!=server.getOverworld())return reject("player_unavailable",p);
        if(serverPlayer.currentScreenHandler!=serverPlayer.playerScreenHandler)return reject("screen_open",p);
        if(dispatched!=p.id()||target!=proxies.get(p.token())||target.getId()!=p.entityId())return reject("target_or_dispatch_changed",p);
        if(outgoing.get()!=null)return reject("hit_ack_pending",p);
        if(s==null||!s.fresh(System.currentTimeMillis()))return reject("host_snapshot_expired",p);
        if(System.nanoTime()-p.at()>750_000_000L)return reject("plan_expired",p);
        if(!sameStack(serverPlayer,p))return reject("held_stack_changed",p);
        if(!p.aim().fresh(System.currentTimeMillis(),System.nanoTime()))return reject("aim_expired",p);
        if(!p.aim().obstructionKnown())return reject("native_obstruction_unknown",p);
        if(p.aim().origin().distanceTo(serverPlayer.getEyePos())>.35)return reject("eye_position_changed",p);
        var selected=select(server.getOverworld(),serverPlayer,p.aim(),-1);
        if(selected==null)return reject("ray_target_rejected",p);
        if(selected.entity()!=target)return reject("nearest_actor_changed",p);
        admitted=p.id();
        accepted=new Accepted(p.id(),target.token(),selected.sample(),selected.point());
        return true;
    }
    @Override public void applied(GameplayActorEntity target,DamageSource source,float amount){
        if(source.getSource() instanceof PersistentProjectileEntity){projectiles.applied(target,source,amount);return;}
        if(source.getSource() instanceof TntEntity||source.getSource() instanceof FireworkRocketEntity){blasts.applied(target,source,amount);return;}
        var spin=contact;
        if(spin!=null&&target.spinContact(serverPlayer)){
            contact=null;
            if(spin.token()!=target.token()||target!=proxies.get(spin.token())||outgoing.get()!=null||
                    !Float.isFinite(amount)||amount<=0||amount>1000)throw new IllegalStateException("Riptide damage ownership changed");
            spinHitTick=server.getTicks();deferSpin=true;
            outgoing.set(new Hit(++hits,spin.sourceSeq(),spin.token(),amount,"minecraft:trident",spin.from(),spin.to(),true,null,List.of()));
            serverDamage+=amount;spinHits++;return;
        }
        publishMelee(intent.get(),accepted,target,amount,null,List.of());
    }
    private void publishMelee(Plan p,Accepted selected,GameplayActorEntity target,float amount,Vec3d feet,List<GameplaySweep.Delta> sweep){
        if(p==null||selected==null||selected.planId()!=p.id()||selected.token()!=target.token()||target!=proxies.get(selected.token())||!Float.isFinite(amount)||amount<=0||amount>1000||outgoing.get()!=null)throw new IllegalStateException("Combat damage publication ownership changed");
        // Forward the exact snapshot/contact accepted by vanilla damage on the
        // server, not the earlier client-click sample. Never retimestamp it.
        observeMode(serverPlayer);
        outgoing.set(new Hit(++hits,selected.sample().seq(),target.token(),amount,p.weapon(),nativePoint(p.aim().origin()),nativePoint(selected.point()),false,feet,sweep));
        if(!sweep.isEmpty()){
            sweepAttacks++;sweepHits+=sweep.size();lastSweep=sweep;
            for(var hit:sweep)sweepDamage+=hit.damage();
        }
        serverDamage+=amount;wakeFiles();
    }
    @Override public void attempted(GameplayActorEntity target,DamageSource source,boolean wasAccepted){
        var p=intent.get();var selected=accepted;
        accepted=null;contact=null;
        // The wrapped sword owns its admitted plan until PlayerEntity.attack
        // returns. A rejected, nested damage callback cannot complete it.
        if(p==null||admitted==p.id()&&selected==null)return;
        if(target.token()==p.token()&&source.getAttacker()==serverPlayer&&source.getSource()==serverPlayer)
            completeMelee(p,wasAccepted);
    }
    private void completeMelee(Plan p,boolean wasAccepted){
        if(intent.get()!=p||dispatched!=p.id()||handled==p.id())return;
        if(!wasAccepted){var diagnostic=lastRejection;if(diagnostic==null||diagnostic.planId()!=p.id())reject("vanilla_damage_rejected",p);serverRejected++;rejected.incrementAndGet();}
        handled=p.id();
    }
    private boolean reject(String reason,Plan p){
        long utc=System.currentTimeMillis();var s=snapshot;
        var target=server!=null&&server.isOnThread()?proxies.get(p.token()):null;var box=target==null?null:target.getBoundingBox();
        boolean intersects=box!=null&&box.raycast(p.aim().origin(),p.aim().origin().add(p.aim().direction().multiply(p.aim().range()))).isPresent();
        lastRejection=new Rejection(reason,p.id(),p.token(),utc,(System.nanoTime()-p.at())/1_000_000L,utc-p.aim().capturedUtcMs(),s==null?-1:utc-s.utc(),s==null?0:s.seq(),proxyCount,p.aim().origin(),p.aim().direction(),p.aim().obstructionDistance(),box,intersects);
        return false;
    }
    private Vec3d position(GameplayCombatProtocol.Actor a){var p=GameplayCombatProtocol.toMinecraft(new GameplayCombatProtocol.Point(a.x(),a.y(),a.z()),surface);return new Vec3d(p.x(),p.y(),p.z());}
    GameplayActorEntity projectileActor(GameplayCombatProtocol.Actor actor){
        if(closing||server==null||!server.isOnThread()||actor==null||!actor.alive())throw new IllegalStateException("Native projectile actor unavailable");
        return actorProxy(actor);
    }
    private GameplayActorEntity actorProxy(GameplayCombatProtocol.Actor actor){
        if(closing||server==null||!server.isOnThread()||actor==null)throw new IllegalStateException("Native actor unavailable");
        var point=position(actor);var proxy=proxies.get(actor.token());
        if(proxy==null){proxy=new GameplayActorEntity(GameplayActorEntity.TYPE,server.getOverworld());proxy.bind(actor.token(),actor.width(),actor.height(),this);proxy.refreshPositionAndAngles(point.x,point.y,point.z,0,0);
            if(!server.getOverworld().spawnEntity(proxy))throw new IllegalStateException("Native projectile proxy spawn refused");proxies.put(actor.token(),proxy);
        }else{proxy.bind(actor.token(),actor.width(),actor.height(),this);proxy.setPosition(point);}proxyCount=proxies.size();return proxy;
    }
    void wakeFiles(){projectiles.wakeCombat();}
    void projectileFailure(String reason){failure.compareAndSet(null,reason);}
    private Vec3d nativePoint(Vec3d p){var point=GameplayCombatProtocol.toHost(new GameplayCombatProtocol.Point(p.x,p.y,p.z),surface);return new Vec3d(point.x(),point.y(),point.z());}
    private static GameplayCombatProtocol.Actor find(GameplayCombatProtocol.Snapshot s,int token){for(var a:s.actors())if(a.token()==token)return a;return null;}
    private static boolean sameStack(PlayerEntity player,Plan p){return player.getInventory().selectedSlot==p.slot()&&Registries.ITEM.getId(player.getMainHandStack().getItem()).toString().equals(p.weapon());}
    private void requireClient(MinecraftClient c){if(!c.isOnThread()||c.world!=clientWorld||c.player!=clientPlayer||c.getServer()!=server)throw new IllegalStateException("Combat client ownership changed");}
    private void check(){if(failure.get()!=null)throw new IllegalStateException(failure.get());}
    private void removeAll(){accepted=null;proxies.values().forEach(GameplayActorEntity::discard);proxies.clear();proxyCount=0;}
    public void suspend(MinecraftClient c){enabled=false;leftConsumed=false;intent.set(null);admitted=dispatched=0;}
    public void serverRespawn(ServerPlayerEntity oldPlayer,ServerPlayerEntity next){
        if(server==null)return;
        if(closing||!server.isOnThread()||oldPlayer==null||oldPlayer!=serverPlayer||next==null||next==oldPlayer||oldPlayer.isAlive()||!next.isAlive()||
                !oldPlayer.getUuid().equals(playerId)||!next.getUuid().equals(playerId)||oldPlayer.getServer()!=server||next.getServer()!=server||
                oldPlayer.getWorld()!=server.getOverworld()||next.getWorld()!=server.getOverworld()||oldPlayer.networkHandler!=next.networkHandler||serverRespawns!=clientRespawns)
            throw new IllegalStateException("Combat server respawn ownership changed");
        spinFeet=null;contact=null;spentSpin=false;
        burns.discardWaiting();
        proxies.values().forEach(GameplayActorEntity::clearIgnition);
        for(var entry:incoming.newLife(System.currentTimeMillis())){recordHurt(entry,next.getHealth(),next.getHealth(),false,"old_life",serverRespawns+1,"not_applied",false,0,null);oldLifeHurts++;hurts++;}
        hurtAck=incoming.ack();incomingPending=0;
        projectiles.respawn();intent.set(null);admitted=dispatched=0;serverPlayer=next;serverRespawns++;
        observeMode(next);
    }
    public void clientRespawn(MinecraftClient c,ClientPlayerEntity oldPlayer){
        if(clientPlayer==null)return;
        if(closing||!c.isOnThread()||oldPlayer==null||clientPlayer!=oldPlayer||c.player==null||oldPlayer==c.player||oldPlayer.isAlive()||!c.player.isAlive()||
                c.world!=clientWorld||oldPlayer.getWorld()!=clientWorld||c.player.getWorld()!=clientWorld||c.getServer()!=server||!c.isIntegratedServerRunning()||
                !oldPlayer.getUuid().equals(playerId)||!c.player.getUuid().equals(playerId)||serverRespawns!=clientRespawns+1)
            throw new IllegalStateException("Combat client respawn ownership changed");
        suspend(c);clientPlayer=c.player;clientRespawns=serverRespawns;
    }
    public void close(MinecraftClient c){if(closing)return;suspend(c);projectiles.close();blasts.close();closing=true;if(server==null)serverClosed=true;else server.execute(()->{projectiles.closeServer();blasts.closeServer();closeIncoming();removeAll();serverClosed=true;});}
    public boolean cleanupComplete(){return closing&&serverClosed&&workerClosed;}
    public JsonObject evidence(MinecraftClient c){
        var j=new JsonObject();j.addProperty("enabled",true);j.addProperty("standalone",standalone);j.addProperty("ready",ready());j.addProperty("proxy_count",proxyCount);j.addProperty("attacks_dispatched",attacks);j.addProperty("riptide_attempts",spinAttempts);j.addProperty("riptide_hits",spinHits);if(lastSpin!=null)j.add("last_spin",lastSpin);j.addProperty("outgoing_hits",hits);j.addProperty("hit_ack",hostAck);j.addProperty("hurt_ack",hurtAck);j.addProperty("incoming_hurts",hurts);j.addProperty("server_applied_damage",serverDamage);j.addProperty("player_damage_applied",playerDamage);j.addProperty("rejected",rejected.get());j.addProperty("server_rejected",serverRejected);j.addProperty("pending",intent.get()!=null||outgoing.get()!=null);j.addProperty("cleanup_complete",cleanupComplete());j.addProperty("controls_released",!leftConsumed);j.addProperty("server_respawns",serverRespawns);j.addProperty("client_respawns",clientRespawns);j.addProperty("host_sequence",snapshot==null?0:snapshot.seq());
        j.addProperty("hit_indicator_bursts",indicatorBursts);j.addProperty("hit_indicator_count",indicatorCount);
        if(surface instanceof GameplayTerrain coverage)j.addProperty("terrain_generation",coverage.generation());
        j.add("projectiles",projectiles.evidence());
        j.addProperty("sweep_attacks",sweepAttacks);j.addProperty("sweep_hits",sweepHits);
        j.addProperty("sweep_damage",sweepDamage);j.add("last_sweep",GameplaySweep.json(lastSweep));
        j.addProperty("fire_aspect_ignitions",fireAspectIgnitions);j.addProperty("flame_ignitions",flameIgnitions);
        j.add("burns",burns.evidence());
        j.add("blasts",blasts.evidence());
        j.addProperty("host_wake_signals",workerSignals);
        var published=publishedState;
        j.addProperty("published_creative",published.creative());
        j.addProperty("published_outfit",published.outfit());
        j.addProperty("incoming_pending",incomingPending);j.addProperty("incoming_creative_skipped",creativeHurts);j.addProperty("incoming_old_life_skipped",oldLifeHurts);j.addProperty("pending",intent.get()!=null||outgoing.get()!=null||incomingPending!=0||burns.busy());
        j.addProperty("incoming_arrow_adapters_created",incomingArrowsCreated);j.addProperty("incoming_arrow_adapters_removed",incomingArrowsRemoved);j.addProperty("incoming_arrow_adapters_active",incomingArrowsActive);
        var receipts=new JsonArray();
        for(var r:hurtReceipts){
            var v=new JsonObject();v.addProperty("seq",r.seq());v.addProperty("attacker_token",r.token());
            v.addProperty("source_utc_ms",r.sourceUtc());v.addProperty("applied_utc_ms",r.utc());v.addProperty("requested_damage",r.requested());
            v.addProperty("health_before",r.before());v.addProperty("health_after",r.after());v.addProperty("vanilla_accepted",r.accepted());
            v.addProperty("result",r.result());v.addProperty("life",r.life());v.addProperty("kind",r.kind());v.addProperty("damage_type",r.damageType());
            v.addProperty("projectile_tag",r.projectileTag());v.addProperty("blocked_damage",r.blockedTenths()/10.0);
            v.addProperty("admission_to_receipt_ms",r.admittedNanos()/1e6);
            v.addProperty("prior_delay_avoided_ms",r.releasedNanos()/1e6);
            if(r.impact()!=null){
                v.add("incoming_direction",point(r.impact().direction()));
                v.add("velocity_change",point(r.impact().velocityChange()));
            }
            receipts.add(v);
        }
        j.add("incoming_receipts",receipts);
        var r=lastRejection;if(r!=null){var d=new JsonObject();d.addProperty("reason",r.reason());d.addProperty("plan_id",r.planId());d.addProperty("token",r.token());d.addProperty("utc_ms",r.utc());d.addProperty("plan_age_ms",r.planAgeMs());d.addProperty("aim_age_ms",r.aimAgeMs());d.addProperty("host_age_ms",r.hostAgeMs());d.addProperty("host_sequence",r.hostSequence());d.addProperty("proxy_count",r.proxies());d.add("ray_origin",point(r.rayOrigin()));d.add("ray_direction",point(r.rayDirection()));d.addProperty("native_obstruction_distance",r.obstruction());d.addProperty("ray_intersects_target",r.intersects());
            if(r.targetBox()!=null){var b=r.targetBox();var bounds=new JsonObject();bounds.add("min",point(new Vec3d(b.minX,b.minY,b.minZ)));bounds.add("max",point(new Vec3d(b.maxX,b.maxY,b.maxZ)));d.add("target_box",bounds);}j.add("last_rejection",d);}
        if(failure.get()!=null)j.addProperty("failure",failure.get());return j;
    }
    // Suppress only idle repetitions of the complete guest payload. Changes,
    // pending attacks and the first clear after an attack keep the 20 ms poll.
    static final class GuestPublisher {
        private final Path temporary,guestFile;
        private JsonObject lastIdle;
        private long sequence,lastUtc,lastNanos;
        GuestPublisher(Path temporary,Path guestFile){this.temporary=temporary;this.guestFile=guestFile;}
        boolean publish(JsonObject payload,long utc,long nanos)throws IOException{
            boolean idle=payload.get("hit").isJsonNull()&&!payload.has("burn");
            if(idle&&utc>=lastUtc&&utc-lastUtc<100&&nanos-lastNanos<100_000_000L&&payload.equals(lastIdle))return false;
            var packet=payload.deepCopy();
            packet.addProperty("seq",++sequence);packet.addProperty("utc_ms",utc);
            Files.writeString(temporary,packet.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING);
            try{Files.move(temporary,guestFile,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(AccessDeniedException busy){return false;} // Retry from current state on the next poll.
            packet.remove("seq");packet.remove("utc_ms");
            lastIdle=idle?packet:null;lastUtc=utc;lastNanos=nanos;return true;
        }
    }
    private void files(){
        String lastText=null;
        var publisher=new GuestPublisher(temporary,guestFile);
        long signalledHit=0,signalledHurt=0,signalledBurn=0;
        try(var wake=new dev.minecome.hud.GameplayHostWake(identity.run(),!standalone);
            var flight=standalone?null:dev.minecome.hud.GameplayExchange.connect(identity.run(),dev.minecome.hud.GameplayExchange.Lane.PROJECTILES)){
            while(!closing){
                projectiles.filesStep(wake,flight);
                blasts.filesStep(wake);
                String text=GameplayCombatSnapshot.read(hostFile);
                if(text!=null){
                    if(!text.equals(lastText)){
                        var next=GameplayCombatProtocol.parse(text,identity,save.id().toString(),surface);
                        var previous=snapshot;
                        if(!next.follows(previous)||next.utc()>System.currentTimeMillis()+50)throw new IOException("Combat snapshot replay/clock");
                        if(previous==null||next.seq()!=previous.seq())lastHostAt=System.nanoTime();
                        snapshot=next;lastText=text;
                    }
                }
                var j=GameplayCombatProtocol.identity(identity,save.id().toString(),surface,"minecome_gameplay_combat_guest_v1");j.addProperty("hurt_ack",hurtAck);
                var h=outgoing.get();
                var state=serverState;
                if(state.creative())j.addProperty("creative",true);
                if(state.outfit()!=0)j.addProperty("outfit",state.outfit());
                if(h==null||h.riptide()&&deferSpin)j.add("hit",JsonNull.INSTANCE);else{
                    var v=new JsonObject();v.addProperty("seq",h.seq());v.addProperty("source_seq",h.sourceSeq());v.addProperty("token",h.token());v.addProperty("damage_mc",h.damage());v.addProperty("damage_fraction",h.damage()/20.0);v.addProperty("weapon",h.weapon());if(h.riptide())v.addProperty("riptide",true);v.add("origin",point(h.origin()));v.add("target",point(h.target()));
                    if(!h.sweep().isEmpty()){v.add("sweep_feet",point(h.sweepFeet()));v.add("sweep",GameplaySweep.json(h.sweep()));}
                    j.add("hit",v);
                }
                var burn=burns.pending();
                if(burn!=null)j.add("burn",burn.json(false));
                if(publisher.publish(j,System.currentTimeMillis(),System.nanoTime())){
                    long hit=j.get("hit").isJsonNull()?0:h.seq(),ack=j.get("hurt_ack").getAsLong();
                    if(!state.equals(publishedState)||hit>signalledHit||ack>signalledHurt||burn!=null&&burn.seq()>signalledBurn){
                        publishedState=state;
                        if(burn!=null)signalledBurn=burn.seq();
                        wake.signal();signalledHit=Math.max(hit,signalledHit);signalledHurt=Math.max(ack,signalledHurt);
                    }
                }
                workerSignals=wake.sent();
                projectiles.pollUntilCombatUpdate(wake,blasts,flight);
            }
        }catch(Exception e){if(!closing)failure.compareAndSet(null,e.toString());}
        finally{projectiles.filesClosed();blasts.filesClosed();try{Files.deleteIfExists(temporary);}catch(IOException e){failure.compareAndSet(null,e.toString());}workerClosed=true;}
    }
    private static JsonObject point(Vec3d p){var j=new JsonObject();j.addProperty("x",p.x);j.addProperty("y",p.y);j.addProperty("z",p.z);return j;}
}
