package dev.minecome.terrain;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayWorld;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayCombat;
import dev.minecome.gameplay.GameplayPassengerLanding;
import dev.minecome.gameplay.GameplayLanding;
import net.minecraft.entity.vehicle.MinecartEntity;
import net.minecraft.entity.vehicle.BoatEntity;
import net.minecraft.entity.passive.HorseEntity;
import dev.minecome.gameplay.GameplayCameraCollision;
import dev.minecome.hud.HudInputProtocol;
import dev.minecome.hud.HudMovementViewReader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.*;
import net.minecraft.world.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.*;

/** Ongoing vanilla movement on ephemeral host collision; inventory/mode/player state stay vanilla. */
public final class GameplayMovement {
    private record Observation(Object world,Object player,long seq,long at,long utc,GameplayBoundary.Motion motion,float yaw,float pitch,boolean grounded,boolean flying,boolean falling,float fallDistance,boolean alive,boolean gliding,boolean riptide,boolean minecart,boolean horse,boolean boat,float eyeHeight){}
    private record RespawnStep(long epoch,GameplayBoundary.Motion from,GameplayBoundary.Motion target,long at){}
    private final GameplayWorld save;private volatile GroundSurface surface,serverSurface,committedSurface;
    private final GameplayTerrainBinding binding;private final GameplayTerrainBinding.Position resume;
    private final HudInputProtocol.Identity identity;private final HudMovementViewReader views;
    private final GameplayMotionFiles files;private final GameplayMovementKeys keys;
    private final boolean flight=Boolean.getBoolean("minecome.gameplayFlight");
    private final boolean worldBlocks=Boolean.getBoolean("minecome.gameplayWorldBlocks");
    private GameplayBoundary boundary;private final boolean fixture;
    private final GameplayTerrainAdmission growth;
    private volatile GameplayTerrainAdmission.Pending admission;
    private volatile GameplayTerrainAdmission.Pending serverAdmission;
    private GameplayTerrainAdmission.Pending afterReplacement; // integrated server only
    private boolean admissionSubmitted;private long admissionAt,admissions;
    private final GameplayInputTiming handoffTiming=new GameplayInputTiming();
    private final AtomicReference<Observation> observation=new AtomicReference<>(),lastGrounded=new AtomicReference<>();
    private final AtomicReference<String> failure=new AtomicReference<>();
    private final AtomicLong clientQueries=new AtomicLong(),serverQueries=new AtomicLong();
    private final AtomicBoolean serverInstalled=new AtomicBoolean(),serverReleased=new AtomicBoolean(),teleported=new AtomicBoolean();
    private final long born=System.nanoTime();
    private volatile MinecraftServer server;private volatile Object serverWorld,serverPlayer;
    private Object clientWorld,clientPlayer;private volatile UUID playerId;
    private volatile boolean closing,ready;private boolean clientInstalled,clientReleased,teleportRequested,authority,controlsOwned;
    private volatile boolean joinedDead,retainedDeathPosition;
    private long setupAt,stableAt,sequence,events,heldTicks,boundaryPauses;private double clientWalk,serverWalk;
    private long boundaryFiltered,boundaryResumes,terrainHeldTicks;
    private boolean frontierBlocked;
    private final GameplayTravelHint travelHint=new GameplayTravelHint();
    public String travelHint(){return authority?travelHint.text():null;}
    private final GameplayInputTiming inputTiming=new GameplayInputTiming(),serverStartTiming=new GameplayInputTiming();
    private long inputAt,inputDispatched,startAt;
    private final GameplayInputTiming dispatchTiming=new GameplayInputTiming(),sampleTiming=new GameplayInputTiming();
    record StartRequest(long captureUtc,long at,GameplayBoundary.Motion from){
        boolean live(long utc,long now){
            return utc>=captureUtc&&utc-captureUtc<=200&&now>=at&&now-at<=150_000_000L;
        }
        boolean stationary(GameplayBoundary.Motion client,GameplayBoundary.Motion server){
            return client.ground()&&server.ground()&&distance(from,client)<.001&&
                distance(from,server)<.001&&Math.hypot(client.vx(),client.vz())<.001;
        }
    }
    private final AtomicReference<StartRequest> requestedStart=new AtomicReference<>();
    private volatile long earlyStarts,groundedStarts,acceptedUtc,handoffSteps;
    public record AcceptedStep(long at,long utc,double dx,double dz){}
    private volatile AcceptedStep acceptedStep;
    public AcceptedStep acceptedStep(){return acceptedStep;}
    private long startRequests,retiredStarts,stalledStarts;
    private long lastPublishedMicros=-1,wireSequence;
    private Observation lastAirbornePose,lastWalkingPose;
    private GroundSurface lastWalkingSurface;
    private GameplayBoundary.Motion walkingApproach;
    private volatile int earlyGroundCorrections;
    private volatile long supportedRises,earlyRises,handoffRises;
    private final GameplayWalkRelay walkRelay=new GameplayWalkRelay();
    private final GameplayGlideRelay glideRelay=new GameplayGlideRelay();
    private final boolean acceptedSteps;
    private volatile boolean aerialConfirmed;
    private GameplayBoundary.Motion startFrom;
    private long sourcePauses,heldSourcePauses;private JsonObject lastSourcePause,lastHeldSourcePause;
    private boolean renderReady=true;
    private float heldForward;
    private boolean heldAscent;
    private long viewResumes;
    private long clientFlightTicks,serverFlightTicks,serverRiptideTicks,serverCartTicks,serverHorseTicks,serverBoatTicks;
    private volatile boolean passengerCheckpoint,horseCheckpoint,boatCheckpoint,waterResume;
    private int spinTick=-1;private double maxClientAltitude,maxServerAltitude;
    private volatile boolean resumeFallRestored,resumeFallLanded;
    private volatile float resumeFallDistanceMax,resumeFallLandingHealth;
    private volatile int resumeFallLandingAge;
    private GameplayBoundary.Motion anchor;private String paused="starting";
    private Observation lastAlive;private volatile Observation deathAnchor;
    private volatile RespawnStep respawnStep;
    private record TravelStep(long epoch,Observation origin,GameplayBoundary.Motion target,
                              GameplayCameraCollision.Snapshot collision,long at,boolean pearl){}
    private volatile TravelStep travel;
    private volatile long departureSent,arrivalSent,travelConfirmed,departureAck,arrivalAck;
    private volatile long commandTravels,commandRefusals;
    private volatile long pearlTravels,pearlRefusals,pearlDeaths;
    private volatile String lastRefusal;
    private boolean ordinaryGroundSent;
    private Vec3d previousTrip; // integrated server only, after arrival
    private volatile long lifecycleEpoch,serverRespawns,clientRespawns;
    private final AtomicLong deathAcknowledged=new AtomicLong(),respawnAcknowledged=new AtomicLong();
    private GameplayBlocks blocks;
    private GameplayCombat combat;
    private JsonObject finalGlideSafety;
    private ClientPlayerEntity joiningPlayer;
    private boolean aerialResume(){
        return !joinedDead&&flight&&resume!=null&&(resume.gliding()||resume.flying()||resume.falling());
    }
    /** The server has matched the vanilla teleport ID before this callback. */
    public void confirmedTeleport(ServerPlayerEntity player){
        var trip=travel;
        if(trip!=null){
            var target=trip.target();
            if(ready()&&server.isOnThread()&&player==serverPlayer&&player.getWorld()==serverWorld&&player.isAlive()&&
                    !player.hasVehicle()&&player.squaredDistanceTo(target.x(),target.y(),target.z())<.0001)
                travelConfirmed=trip.epoch();
            return;
        }
        if(closing||ready||aerialConfirmed||!teleported.get()||!aerialResume()||
                player==null||player!=serverPlayer||server==null||!server.isOnThread())return;
        if(player.getWorld()==serverWorld&&player.isAlive()&&!player.hasVehicle()&&
                player.squaredDistanceTo(resume.x(),resume.y(),resume.z())<.0001)
            aerialConfirmed=true;
    }
    /** Aerial reopens must not simulate the saved velocity behind the loading screen. */
    public void onPlayJoin(MinecraftClient client){
        if(closing||!aerialResume())return;
        try{
            var local=client.getServer();
            if(!client.isOnThread()||client.player==null||client.world==null||client.world.getRegistryKey()!=World.OVERWORLD||
                    !client.isIntegratedServerRunning()||local==null||(server!=null&&server!=local)||
                    !save.saveName().equals(local.getSaveProperties().getLevelName())||clientInstalled||joiningPlayer!=null)
                throw new IllegalStateException("Aerial join requires the owned integrated overworld");
            GameplayGlideSafety.installJoining(client.player,surface);
            joiningPlayer=client.player;
        }catch(RuntimeException e){failure.compareAndSet(null,"Gameplay join: "+e);}
    }
    public void controllers(GameplayBlocks blocks,GameplayCombat combat){
        if(clientWorld!=null||serverInstalled.get()||this.blocks!=null||blocks==null)
            throw new IllegalStateException("Install gameplay controllers once before world load");
        this.blocks=blocks;this.combat=combat;
    }
    public GameplayMovement(Path root,GameplayWorld save,Path groundFile,boolean fixture,HudInputProtocol.Identity identity,Path evidenceDirectory)throws IOException{
        String profile=System.getProperty("minecome.gameplayFixture","");
        acceptedSteps=!fixture||(worldBlocks&&(profile.startsWith("walking")||profile.equals("shape-walking")));
        this.save=save;this.fixture=fixture;this.identity=identity;keys=new GameplayMovementKeys(flight);binding=GameplayTerrainBinding.open(save,groundFile,fixture,Boolean.getBoolean("minecome.gameplayBlocks"),Boolean.getBoolean("minecome.gameplayExplore"),flight);surface=binding.currentSurface();serverSurface=committedSurface=surface;resume=binding.resume();
        boundary=new GameplayBoundary(surface,flight);views=new HudMovementViewReader(evidenceDirectory.resolve("host-view.json"),root.resolve("runtime/evidence"),identity,surface.run(),surface.sha256(),fixture);
        files=new GameplayMotionFiles(root,evidenceDirectory,binding,identity.run());views.startGameplay();files.start();
        growth=binding.coverage()==null?null:new GameplayTerrainAdmission(evidenceDirectory,binding.coverage(),identity,save.id().toString());
    }
    public GroundSurface surface(){return surface;}
    public long scenerySamples(){return growth==null?0:growth.scenery.samples();}
    public long scenerySteps(){return growth==null?0:growth.scenery.contacts();}
    public long sceneryServerSteps(){return growth==null?0:growth.scenery.serverContacts();}
    public long sceneryHorseSteps(){return growth==null?0:growth.scenery.horseContacts();}
    public long sceneryFlightSteps(){return growth==null?0:growth.scenery.flightContacts();}
    public long sceneryGlideSteps(){return growth==null?0:growth.scenery.glideContacts();}
    /** Additive collision may already have the next page. Spawn and support
     * decisions still require terrain confirmed on disk and on both owners. */
    public GroundSurface committedSurface(){return committedSurface;}
    public boolean controlHeld(){return authority&&flight&&keys.down(0x11,System.nanoTime());}
    private final GameplayStepClock stepClock=new GameplayStepClock();

    public int walkFrameLimit(MinecraftClient client,int limit,long queued){
        if(!ready()||!authority||!acceptedSteps||!worldBlocks||!flight)return limit;
        long now=System.nanoTime();
        if(queued>0)paceWalk(client,queued,System.currentTimeMillis(),now);
        return stepClock.frameLimit(limit,now);
    }

    private void paceWalk(MinecraftClient client,long edge,long utc,long now){
        if(!acceptedSteps||!worldBlocks||!flight||admission!=null||frontierBlocked||startAt!=0||
                requestedStart.get()!=null||edge<=0||edge>utc+5||utc-edge>55)return;
        var p=client.player;
        if(p!=null&&p==clientPlayer&&p.isAlive()&&p.isOnGround()&&!p.hasVehicle()&&!p.getAbilities().flying&&
                p.getVelocity().horizontalLengthSquared()<1e-6&&stepClock.walking(now))files.startPending(now);
    }

    /** A timing hint cannot create input, bypass its lease, or move the player.
     * All key application stays in the normal beforeTick path. */
    public double tickBudget(MinecraftClient c,int ticks,float fraction,float frame,long queued){
        if(stepClock.paying())return stepClock.adjust(ticks,fraction,frame,false);
        if(!stepClock.eligible(ticks,fraction,frame)||!acceptedSteps||!worldBlocks||!flight||
                !authority||!ready()||c.player!=clientPlayer||c.world!=clientWorld||
                startAt!=0||requestedStart.get()!=null||deathAnchor!=null||respawnStep!=null||travel!=null||
                admission!=null||frontierBlocked||blocks==null)return -1;
        long pressed=inputAt!=0?inputAt:queued;
        if(pressed<=0)return -1;
        long utc=System.currentTimeMillis(),now=System.nanoTime();
        var p=c.player;
        if(pressed>utc+5||utc-pressed>55||!p.isAlive()||!p.isOnGround()||p.hasVehicle()||
                p.isSpectator()||p.isSneaking()||p.isUsingItem()||p.isUsingRiptide()||p.isFallFlying()||
                p.isTouchingWater()||p.isClimbing()||p.getAbilities().flying||p.isInLava()||
                c.world.getTickManager().getTickRate()!=20||c.world.getTickManager().isFrozen()||
                c.currentScreen!=null||c.getOverlay()!=null||c.isPaused()||!blocks.ready()||
                blocks.hasPendingAction()||views.current(utc,now)==null)return -1;
        var o=fresh(readObservation());
        if(o==null||!o.grounded()||!o.alive()||o.minecart()||o.horse()||o.boat()||o.flying()||o.riptide())return -1;
        var at=motion(p);
        if(Math.hypot(at.vx(),at.vz())>=.001||distance(at,o.motion())>=.001)return -1;
        return stepClock.adjust(ticks,fraction,frame,true);
    }
    public boolean ready(){return ready&&!closing;}
    public long respawnEpoch(){return lifecycleEpoch;}
    public boolean deathPending(){return deathAnchor!=null&&respawnStep==null;}
    public boolean respawnPending(){return respawnStep!=null;}
    public boolean nativeRespawnRequired(){return !fixture;}
    public Vec3d respawnFromHost(){var step=respawnStep;var dead=deathAnchor;return step!=null?nativeVector(step.from()):dead==null?null:nativeVector(dead.motion());}
    public Vec3d respawnTargetHost(){var step=respawnStep;return step==null?null:nativeVector(step.target());}
    /** Acknowledgments are admitted by the coordinator's exact run/world/epoch/from/target checks. */
    public void acknowledgeDeath(long epoch){
        if(epoch<=0||epoch!=lifecycleEpoch||deathAnchor==null)throw new IllegalStateException("Unexpected death acknowledgment");
        deathAcknowledged.set(epoch);
    }
    public void acknowledgeRespawn(long epoch){
        var step=respawnStep;
        if(step==null||epoch!=step.epoch()||deathAcknowledged.get()!=epoch||clientRespawns!=serverRespawns)
            throw new IllegalStateException("Unexpected respawn acknowledgment");
        respawnAcknowledged.set(epoch);
    }
    /** Trusted AFTER_RESPAWN admission, after the coordinator selects a safe captured destination.
     * Does not move the player, change survival state or reinstall collision. */
    public void serverRespawn(ServerPlayerEntity oldPlayer,ServerPlayerEntity newPlayer,long epoch){
        if(server==null||!server.isOnThread()||closing||!ready||oldPlayer!=serverPlayer||oldPlayer==newPlayer||oldPlayer==null||newPlayer==null||
                oldPlayer.isAlive()||!newPlayer.isAlive()||oldPlayer.getServer()!=server||newPlayer.getServer()!=server||
                oldPlayer.getWorld()!=serverWorld||newPlayer.getWorld()!=serverWorld||!oldPlayer.getUuid().equals(playerId)||!newPlayer.getUuid().equals(playerId)||
                oldPlayer.networkHandler!=newPlayer.networkHandler||deathAnchor==null||deathAnchor.player()!=oldPlayer||epoch!=lifecycleEpoch||epoch<=0||
                respawnStep!=null||serverRespawns!=clientRespawns||
                !GroundCollision.supports((BlockView)serverWorld,committedSurface,true)||
                !GroundCollision.matches((BlockView)serverWorld,serverSurface,true))throw new IllegalStateException("Gameplay server respawn ownership changed");
        var target=motion(newPlayer);var durable=committedSurface;
        double floor=blocks==null?durable.groundForFeet(target.x(),target.z(),.3):blocks.groundForFeet((BlockView)serverWorld,target.x(),target.y(),target.z(),.3);
        if(!durable.containsFeet(target.x(),target.z(),.31)||!Double.isFinite(floor)||target.y()<floor-.00001||target.y()>floor+.2||
                !newPlayer.getServerWorld().isSpaceEmpty(newPlayer,newPlayer.getBoundingBox()))throw new IllegalStateException("Respawn destination is outside clear captured ground");
        respawnStep=new RespawnStep(epoch,deathAnchor.motion(),target,System.nanoTime());
        observation.set(null);lastGrounded.set(null);lastAlive=null;serverPlayer=newPlayer;serverRespawns++;
        if(afterReplacement!=null){
            var pending=afterReplacement;afterReplacement=null;
            installServerTerrain(pending);
        }
    }
    /** Called before ordinary client ticks, paired with the explicit server replacement. */
    public void clientRespawn(MinecraftClient client,ClientPlayerEntity oldPlayer,long epoch){
        var step=respawnStep;
        if(!client.isOnThread()||closing||!ready||oldPlayer!=clientPlayer||oldPlayer==client.player||oldPlayer==null||oldPlayer.isAlive()||
                client.player==null||!client.player.isAlive()||client.world!=clientWorld||client.getServer()!=server||!client.isIntegratedServerRunning()||
                oldPlayer.getWorld()!=clientWorld||client.player.getWorld()!=clientWorld||!oldPlayer.getUuid().equals(playerId)||!client.player.getUuid().equals(playerId)||
                step==null||epoch!=step.epoch()||serverRespawns!=clientRespawns+1||!GroundCollision.matches(client.world,surface,false))
            throw new IllegalStateException("Gameplay client respawn ownership changed");
        suspend(client);if(flight)GameplayGlideSafety.clear(oldPlayer);clientPlayer=client.player;if(flight)GameplayGlideSafety.install(client.player,committedSurface);clientRespawns=serverRespawns;paused="respawn_pending";
    }
    private void check(){if(views.failure()!=null)failure.compareAndSet(null,views.failure());if(files.failure()!=null)failure.compareAndSet(null,files.failure());if(growth!=null&&growth.failure()!=null)failure.compareAndSet(null,growth.failure());if(failure.get()!=null)throw new IllegalStateException(failure.get());}
    GameplayBlocks commandBlocks(ServerPlayerEntity player)throws com.mojang.brigadier.exceptions.CommandSyntaxException{
        if(server==null||!server.isOnThread()||serverPlayer!=player||player.getWorld()!=serverWorld||
                !player.isAlive()||blocks==null||!blocks.ready()||travel!=null||deathAnchor!=null||respawnStep!=null)
            throw new com.mojang.brigadier.exceptions.SimpleCommandExceptionType(
                    net.minecraft.text.Text.literal("Wait for your world to be ready.")).create();
        return blocks;
    }
    private final GameplayWaypointGuide waypointGuide=new GameplayWaypointGuide();
    GameplayWaypoints waypoints(ServerPlayerEntity player)throws com.mojang.brigadier.exceptions.CommandSyntaxException{
        commandBlocks(player);
        return GameplayWaypoints.decode(server.getDataCommandStorage().get(GameplayWaypoints.ID),save.id(),player.getUuid());
    }
    Vec3d waypointPosition(ServerPlayerEntity player)throws com.mojang.brigadier.exceptions.CommandSyntaxException{
        var pos=player.getPos();
        String reason=travelOriginRefusal(player,player.getServerWorld());
        if(reason==null)reason=GameplayCommandTravel.refusal(player,committedSurface,blocks,pos);
        if(reason!=null)throw GameplayWaypoints.error(reason);
        return pos;
    }
    void selectWaypoint(ServerPlayerEntity player,GameplayWaypoints.Point point)throws com.mojang.brigadier.exceptions.CommandSyntaxException{
        commandBlocks(player);waypointGuide.select(point);
    }
    void removedWaypoint(String name){waypointGuide.removed(name);}
    public String waypointHint(MinecraftClient client){
        if(!waypointGuide.active()||!authority||!ready()||client.player==null||client.player!=clientPlayer||
                client.world!=clientWorld||!client.player.isAlive()||travel!=null||deathAnchor!=null||respawnStep!=null)return null;
        return waypointGuide.text(client.player.getPos(),client.player.getYaw());
    }
    String survey(ServerPlayerEntity player,String kind)throws com.mojang.brigadier.exceptions.CommandSyntaxException{
        return commandBlocks(player).survey(player,kind);
    }
    String encounters(ServerPlayerEntity player,Boolean enabled)throws com.mojang.brigadier.exceptions.CommandSyntaxException{
        return commandBlocks(player).encounters(player,enabled);
    }
    Vec3d travelDestination(ColumnPos column)throws com.mojang.brigadier.exceptions.CommandSyntaxException{
        if(server==null||!server.isOnThread())throw new IllegalStateException("Travel destination requires the owning server");
        if(column==null){
            if(previousTrip==null)throw refuseCommand("No previous trip in this session.");
            return previousTrip;
        }
        double x=column.x()+.5,z=column.z()+.5;
        var ground=committedSurface;
        if(!ground.containsFeet(x,z,.31))throw refuseCommand("Teleport destination is outside the captured area.");
        return new Vec3d(x,ground.groundForFeet(x,z,.3),z);
    }
    /** Both worlds must admit the original pose before a discontinuity.
     * The normal tick continues to observe vanilla at the new position.
     * Only publish() selects the frozen host pose during the handshake. */
    public boolean commandTeleport(ServerPlayerEntity player,net.minecraft.server.world.ServerWorld world,
            Vec3d target,java.util.function.BooleanSupplier vanilla)throws com.mojang.brigadier.exceptions.CommandSyntaxException{
        String reason=travelOriginRefusal(player,world);
        if(reason==null)reason=GameplayCommandTravel.refusal(player,committedSurface,blocks,target);
        if(reason!=null)throw refuseCommand(reason);
        var collision=collisionSnapshot();
        if(!vanilla.getAsBoolean())return false;
        beginTravel(player,collision,false);
        return true;
    }
    private String travelOriginRefusal(ServerPlayerEntity player,net.minecraft.server.world.ServerWorld world){
        if(server==null||!server.isOnThread())throw new IllegalStateException("Teleport outside the owning server");
        if(!worldBlocks||blocks==null||!ready()||!teleported.get()||failure.get()!=null||
                player!=serverPlayer||world!=serverWorld||player.getWorld()!=world||player.getServer()!=server||
                server.getPlayerManager().getPlayer(playerId)!=player||!GroundCollision.matches(world,serverSurface,true))
            return "Teleport requires the active captured Overworld.";
        if(deathAnchor!=null||respawnStep!=null||travel!=null||admission!=null||serverAdmission!=null||
                serverSurface!=committedSurface||surface!=committedSurface||lifecycleEpoch>=10_000_000)
            return "Wait for the current world transition to finish.";
        var origin=lastAlive;
        if(!ordinaryGroundSent||origin==null||origin.player()!=player||!origin.grounded()||
                origin.flying()||origin.falling()||origin.gliding()||origin.riptide()||player.isUsingRiptide()||distance(origin.motion(),motion(player))>.01)
            return "Stand still on the ground before teleporting.";
        return null;
    }
    private void beginTravel(ServerPlayerEntity player,GameplayCameraCollision.Snapshot collision,boolean pearl){
        travel=new TravelStep(++lifecycleEpoch,lastAlive,motion(player),collision,System.nanoTime(),pearl);
        requestedStart.set(null);walkRelay.cancel();lastGrounded.set(null);
    }
    /** Before vanilla EnderPearlEntity can detach, teleport or damage the
     * player. Land on the impacted top face or the previous side of a
     * wall. Never search sideways through an obstacle. */
    public record PearlLanding(ServerPlayerEntity player,Vec3d target,GameplayCameraCollision.Snapshot collision){}
    public PearlLanding preparePearl(ServerPlayerEntity player,Vec3d from,net.minecraft.util.hit.HitResult hit){
        String reason=travelOriginRefusal(player,player.getServerWorld());
        if(reason!=null)return denyPearl(player,reason);
        var contact=hit.getPos();
        var at=hit instanceof net.minecraft.util.hit.BlockHitResult b&&b.getSide()==Direction.UP?contact:from;
        if(!Double.isFinite(at.x)||!Double.isFinite(at.y)||!Double.isFinite(at.z)||
                !Double.isFinite(from.y)||!Double.isFinite(contact.y)||!committedSurface.containsFeet(at.x,at.z,.31))
            return denyPearl(player,"Ender pearl landed outside captured terrain.");
        var world=player.getServerWorld();
        for(int x=(int)Math.floor(at.x-.31);x<=Math.floor(at.x+.31);x++)
            for(int z=(int)Math.floor(at.z-.31);z<=Math.floor(at.z+.31);z++)
                if(!dev.minecome.gameplay.GameplayChunks.loaded(world,BlockPos.ofFloored(x,at.y,z)))
                    return denyPearl(player,"Ender pearl needs loaded ground.");
        double y=blocks.groundForFeet(world,at.x,at.y,at.z,.3);
        if(!Double.isFinite(y)||y>Math.max(at.y,from.y)+.2||y<Math.min(from.y,contact.y)-1.8)
            return denyPearl(player,"Ender pearl needs a nearby landing surface.");
        var target=new Vec3d(at.x,y,at.z);
        reason=GameplayCommandTravel.refusal(player,committedSurface,blocks,target);
        if(reason!=null)return denyPearl(player,reason);
        return new PearlLanding(player,target,collisionSnapshot());
    }
    private PearlLanding denyPearl(ServerPlayerEntity player,String reason){
        pearlRefusals++;
        if(player==serverPlayer&&player.isAlive())player.sendMessage(net.minecraft.text.Text.literal(reason),true);
        return null;
    }
    public boolean keepThrow(ServerPlayerEntity player,Vec3d position,boolean pearl){
        if(server==null||!server.isOnThread()||player!=serverPlayer||player.getWorld()!=serverWorld||!ready())return false;
        if(Double.isFinite(position.x)&&Double.isFinite(position.y)&&Double.isFinite(position.z)&&
                committedSurface.containsFeet(position.x,position.z,0)&&
                position.y>=committedSurface.heightAt(position.x,position.z)-.1&&
                position.y<=GameplayBoundary.ceiling(committedSurface)&&
                dev.minecome.gameplay.GameplayChunks.loaded(player.getWorld(),BlockPos.ofFloored(position)))return true;
        if(pearl)denyPearl(player,"Ender pearl left captured terrain.");
        return false;
    }
    public void finishPearl(PearlLanding landing){
        var p=landing.player();
        if(!server.isOnThread()||p!=serverPlayer||p.getWorld()!=serverWorld)
            throw new IllegalStateException("Ender pearl owner changed during impact");
        // Lethal vanilla fall damage goes straight to death/respawn at
        // the last published host position. Never send a live arrival.
        if(!p.isAlive()){pearlDeaths++;return;}
        if(p.squaredDistanceTo(landing.target())>1e-8)
            throw new IllegalStateException("Ender pearl missed the validated landing");
        beginTravel(p,landing.collision(),true);
    }
    private com.mojang.brigadier.exceptions.CommandSyntaxException refuseCommand(String message){
        lastRefusal=message;commandRefusals++;
        return new com.mojang.brigadier.exceptions.SimpleCommandExceptionType(net.minecraft.text.Text.literal(message)).create();
    }
    public boolean travelPending(){return travel!=null;}
    public long completedTravels(){return commandTravels;}
    public long completedPearls(){return pearlTravels;}
    public long deniedPearls(){return pearlRefusals;}
    public long deniedTravels(){return commandRefusals;}
    public record TravelReceipt(long epoch,Vec3d from,Vec3d target,boolean departed,boolean arrivalSent){}
    public TravelReceipt expectedTravel(){
        var trip=travel;
        if(trip==null||departureSent!=trip.epoch()||arrivalAck==trip.epoch())return null;
        return new TravelReceipt(trip.epoch(),nativeVector(trip.origin().motion()),nativeVector(trip.target()),
                departureAck==trip.epoch(),arrivalSent==trip.epoch());
    }
    public void acknowledgeTravel(long epoch,boolean arrival,MinecraftClient client){
        var trip=travel;
        if(!client.isOnThread()||trip==null||trip.epoch()!=epoch||departureSent!=epoch)
            throw new IllegalStateException("Unexpected teleport acknowledgment");
        requireClient(client);
        if(!arrival){departureAck=epoch;return;}
        if(departureAck!=epoch||arrivalSent!=epoch||travelConfirmed!=epoch)
            throw new IllegalStateException("Premature arrival acknowledgment");
        var to=trip.target();
        if(client.player.isAlive()&&client.player.squaredDistanceTo(to.x(),to.y(),to.z())<.04&&
                dev.minecome.gameplay.GameplayChunks.loaded(client.world,BlockPos.ofFloored(to.x(),to.y(),to.z())))
            arrivalAck=epoch;
    }
    public boolean terrainTransition(){return admission!=null;}
    public void authority(MinecraftClient client,long now,boolean fresh){
        authority(client,now,fresh,true);
    }
    public void authority(MinecraftClient client,long now,boolean connected,boolean renderReady){
        this.renderReady=renderReady;
        authority=connected&&ready()&&client.player!=null&&client.player.isAlive()&&deathAnchor==null&&
                respawnStep==null&&travel==null&&client.currentScreen==null&&client.getOverlay()==null&&!client.isPaused();
        keys.authority(now,authority);
        if(!authority){
            stepClock.cancelFrames();inputAt=startAt=0;walkRelay.cancel();requestedStart.set(null);
            travelHint.reset();release(client);stopFlightDrift(client);
        }
    }
    public void event(MinecraftClient client,HudInputProtocol.Event event,long now){
        if(!flight&&(event.code()==0x10||event.code()==0x11))return;
        if(keys.event(event.kind(),event.code(),now,authority&&renderReady&&ready())){
            events++;
            if(inputAt==0&&event.code()>='A'&&event.code()<='Z'){
                inputAt=event.capturedUtcMs();inputDispatched=System.currentTimeMillis();
                paceWalk(client,inputAt,inputDispatched,now);
            }
        }
    }
    public void suspend(MinecraftClient client){authority=false;stepClock.cancelFrames();travelHint.reset();frontierBlocked=false;inputAt=startAt=0;requestedStart.set(null);walkRelay.cancel();keys.suspend();release(client);stopFlightDrift(client);}
    public void pauseInput(MinecraftClient client){suspend(client);keys.forgetPhysicalState();}
    public void beforeTick(MinecraftClient client,long now){
        walkRelay.cancel();
        if(closing)return;check();if(clientWorld==null)return;requireClient(client);
        if(!client.player.isAlive()||deathAnchor!=null||respawnStep!=null||travel!=null){paused=travel!=null?"teleport_pending":respawnStep!=null?"respawn_pending":"dead";suspend(client);if(blocks!=null)blocks.suspend(client);return;}
        if(!ready()||!authority||client.currentScreen!=null||client.getOverlay()!=null||client.isPaused()){suspend(client);return;}
        var view=views.current(System.currentTimeMillis(),now);var reading=readObservation();var observed=fresh(reading);
        boolean plainMove=worldBlocks&&flight&&!client.player.hasVehicle()&&!client.player.isFallFlying()&&
                !client.player.isUsingRiptide()&&!client.player.isSwimming();
        if(!renderReady||view==null||observed==null){
            recordSourcePause(now,!renderReady||view==null,observed==null,reading);paused="source_stale";
            if(observed==null||!plainMove||observed.riptide()){suspend(client);return;}
            // Do not use the old view or renew a hold. Key-up, loss of input,
            // a menu, a vehicle or the original lease deadline cancel it.
            if(controlsOwned){
                heldForward=client.player.input.movementForward;
                heldAscent=client.player.input.jumping;
            }
            keys.pauseView(now,creativeFlight(client.player));
            stepClock.cancelFrames();inputAt=startAt=0;requestedStart.set(null);travelHint.reset();
            release(client);stopFlightDrift(client);return;
        }
        client.player.setYaw(view.view().yaw());client.player.setPitch(view.view().pitch());
        if(client.player.isFallFlying()&&(!flight||!fixture&&!worldBlocks)||client.player.getAbilities().flying&&(!flight||!creativeFlight(client.player))){paused="flight_not_connected";suspend(client);return;}
        int resumed=keys.resumeView(now,plainMove&&!observed.riptide(),creativeFlight(client.player));
        keys.tick(now);
        var motion=motion(client.player);
        int forward=(keys.down('W',now)?1:0)-(keys.down('S',now)?1:0),side=(keys.down('A',now)?1:0)-(keys.down('D',now)?1:0);
        boolean flying=flight&&creativeFlight(client.player),jump=keys.down(0x20,now),sneak=flight&&keys.down(0x10,now),sprint=flight&&keys.down(0x11,now);
        if(worldBlocks&&flight&&supportedSeat(client.player.getVehicle())){
            boolean horse=client.player.getVehicle() instanceof HorseEntity;
            // ClientPlayerEntity.tick (Yarn 1.21.1+build.3, 60..89) sends
            // seated controls in PlayerInputC2SPacket. AbstractHorseEntity
            // getControlledMovementInput and tickControlled use vanilla
            // steering and charged jumps. ClientPlayerEntity.tickRiding 55
            // sends both lateral and forward inputs to BoatEntity.setInputs.
            // Shift works even at a frontier.
            inputAt=startAt=0;requestedStart.set(null);walkRelay.cancel();travelHint.reset();
            frontierBlocked=false;controlsOwned=true;paused="none";
            client.options.forwardKey.setPressed(forward>0);client.options.backKey.setPressed(forward<0);
            client.options.leftKey.setPressed(side>0);client.options.rightKey.setPressed(side<0);
            client.options.jumpKey.setPressed(horse&&jump);applyModifiers(client,sneak,horse&&sprint);
            if(!keys.neutral(now))heldTicks++;
            return;
        }
        boolean gliding=flight&&client.player.isFallFlying();
        var requested=new GameplayBoundary.Controls(forward,side,jump,sneak);
        var controls=requested;
        if(!gliding&&(flying||!keys.neutral(now))){
            double speed=flying?client.player.getAbilities().getFlySpeed():client.player.getMovementSpeed()*1.3+.00001;
            boolean stroke=false;
            if(!flying&&worldBlocks&&client.player.isTouchingWater()&&client.player.shouldSwimInFluids()&&
                    !client.player.canWalkOnFluid(client.world.getFluidState(client.player.getBlockPos()))){
                double depth=client.player.getFluidHeight(net.minecraft.registry.tag.FluidTags.WATER);
                if(depth>0){
                    speed=GameplayBoundary.waterAcceleration(speed,motion.ground(),
                            client.player.getAttributeValue(net.minecraft.entity.attribute.EntityAttributes.GENERIC_WATER_MOVEMENT_EFFICIENCY));
                    stroke=jump&&GameplayBoundary.swimStroke(motion.ground(),depth,client.player.getSwimHeight());
                }
            }
            controls=boundary.filter(motion,requested,flying,view.view().yaw(),speed,sprint||client.player.isSprinting(),stroke);
            if(controls!=requested&&surface instanceof GameplayTerrain terrain){
                travelHint.update(GameplayTravelHint.refusal(requested,controls,flying,speed,
                        flying&&!boundary.ascentFits(motion,requested.vertical(),speed),terrain.tileCount()>=GameplayTerrain.MAX_TILES));
            }else travelHint.update(null);
        }else if(gliding&&surface instanceof GameplayTerrain terrain){
            travelHint.update(GameplayTravelHint.glide(GameplayGlideSafety.lastRefusal(client.player),
                    terrain.tileCount()>=GameplayTerrain.MAX_TILES));
        }else travelHint.update(null);
        if(controls==null){
            // A frontier only inhibits this simulation step. The live input
            // lease still owns the keys, including releases or a new heading.
            boundaryPauses++;paused="terrain_frontier";frontierBlocked=true;inputAt=0;
            release(client);stopFlightDrift(client);return;
        }
        boolean pressed=inputAt!=0&&controls==requested&&(controls.forward()!=0||controls.side()!=0);
        var earlier=requestedStart.get();
        long sampled=pressed||earlier!=null?System.currentTimeMillis():0;
        if(earlier!=null){
            // A collision can leave a start unclaimed. The packet fast path
            // expires before the 500 ms diagnostic window. Never let that
            // window suppress a held turn or attach the next key to the wall.
            boolean stalled=earlier.stationary(motion,observed.motion());
            if((!earlier.live(sampled,now)||pressed&&stalled&&inputAt>earlier.captureUtc())&&
                    requestedStart.compareAndSet(earlier,null)){
                retiredStarts++;
                if(stalled&&startAt==earlier.captureUtc()){startAt=0;stalledStarts++;}
            }
        }
        if(pressed){
            inputTiming.add(inputAt,sampled);
            dispatchTiming.add(inputAt,inputDispatched);sampleTiming.add(inputDispatched,sampled);
            // A start from rest can also be timed through the first changed
            // integrated-server position. Ignore a turn during existing travel.
            if(!gliding&&!client.player.isUsingRiptide()&&!observed.riptide()&&Math.hypot(motion.vx(),motion.vz())<.001&&distance(motion,observed.motion())<.001&&startAt==0){
                startAt=inputAt;startFrom=motion;
                if(acceptedSteps&&flight&&observed.grounded()&&motion.ground()&&!jump&&!flying&&admission==null){
                    var request=new StartRequest(inputAt,now,motion);
                    if(request.live(sampled,now)){requestedStart.set(request);startRequests++;}
                }
            }
        }
        if(acceptedSteps&&worldBlocks&&flight&&controls==requested&&(forward!=0||side!=0)&&
           !jump&&!sneak&&!flying&&!gliding&&!client.player.isUsingRiptide()&&!observed.riptide()&&
           (motion.ground()||falling(client.player))&&(observed.grounded()||observed.falling())&&
           requestedStart.get()==null&&blocks!=null&&blocks.ready()&&!blocks.hasPendingAction()){
            // The integrated server can finish a tick during this client tick.
            // Match the starting feet against its sample at packet return.
            walkRelay.open(now,committedSurface,motion);
        }
        inputAt=0;
        if(controls!=requested)boundaryFiltered++;
        if(frontierBlocked&&!keys.neutral(now))boundaryResumes++;
        frontierBlocked=false;
        if(admission!=null&&!keys.neutral(now))terrainHeldTicks++;
        if(flight)GameplayGlideSafety.setHeld(client.player,false);
        paused="none";controlsOwned=true;
        client.options.forwardKey.setPressed(controls.forward()>0);client.options.backKey.setPressed(controls.forward()<0);
        client.options.leftKey.setPressed(controls.side()>0);client.options.rightKey.setPressed(controls.side()<0);
        client.options.jumpKey.setPressed(controls.jump());
        if(flight)applyModifiers(client,controls.sneak(),sprint);
        if(resumed!=0){
            // Yarn 1.21.1 ClientPlayerEntity.tickMovement reads the previous
            // jump and walking levels before KeyboardInput.tick replaces them.
            // Carry the two old levels across a missed sample only. Otherwise
            // vanilla sees a false double tap and can cancel Creative flight.
            if(controls.forward()>0&&heldForward>0&&GameplayMovementKeys.resumed(resumed,'W'))
                client.player.input.movementForward=heldForward;
            if(flying&&controls.jump()&&heldAscent&&GameplayMovementKeys.resumed(resumed,0x20))
                client.player.input.jumping=true;
            viewResumes++;
        }
        if(!keys.neutral(now))heldTicks++;
    }
    public void afterTick(MinecraftClient client,long now){
        if(closing)return;check();
        if(clientWorld==null){
            if(client.world==null||client.player==null||client.getServer()==null)return;
            if(client.world.getRegistryKey()!=World.OVERWORLD||!client.isIntegratedServerRunning())throw new IllegalStateException("Gameplay terrain requires owned overworld");
            clientWorld=client.world;clientPlayer=client.player;playerId=client.player.getUuid();setupAt=now;
            if(server!=null&&server!=client.getServer())throw new IllegalStateException("Gameplay server changed");server=client.getServer();
        }
        requireClient(client);
        if(!clientInstalled){
            release(client);if(!serverInstalled.get())return;
            if(!GroundCollision.available(false)||!allAir(client.world))throw new IllegalStateException("Gameplay collision cells already occupied");
            if(aerialResume()&&joiningPlayer!=client.player)throw new IllegalStateException("Missing owned aerial join player");
            GroundCollision.install(client.world,surface,false);clientInstalled=true;
            if(growth!=null)growth.scenery.attach(entity->ready()&&(entity==clientPlayer||entity==serverPlayer));
            if(flight&&joiningPlayer==null)GameplayGlideSafety.install(client.player,surface);
        }
        if(!teleportRequested){
            teleportRequested=true;server.execute(()->{
                try{
                    if(closing)return;var p=server.getPlayerManager().getPlayer(playerId);requireServer(server,p);
                    // A clean stop on DeathScreen intentionally writes no walking
                    // checkpoint. PlayerManager has already loaded the dead player
                    // from vanilla NBT. An older living (even airborne) checkpoint
                    // must not relocate it or require its former abilities.
                    if(!p.isAlive()&&!save.newlyCreated()){
                        double x=p.getX(),y=p.getY(),z=p.getZ();
                        double floor=surface.containsFeet(x,z,.31)?surface.groundForFeet(x,z,.3):Double.NaN;
                        if(Double.isFinite(floor)&&y>=floor-.2&&y<=GameplayBoundary.ceiling(surface)&&
                                p.getServerWorld().isSpaceEmpty(p,p.getBoundingBox())){
                            retainedDeathPosition=true;
                        }else{
                            // Outside the captured area or buried by a block. Only
                            // the frozen camera needs a safe origin until Respawn.
                            var site=dev.minecome.hud.GameplayRespawnSite.atOrigin(p,surface);
                            p.teleport(p.getServerWorld(),site.x,site.y,site.z,p.getYaw(),0);
                        }
                        joinedDead=true;teleported.set(true);return;
                    }
                    if(resume!=null&&resume.gliding()&&(!p.isFallFlying()||p.getAbilities().flying||p.hasVehicle()))throw new IllegalStateException("Gliding checkpoint differs from saved vanilla Elytra state");
                    if(resume!=null&&resume.flying()&&!creativeFlight(p))throw new IllegalStateException("Aerial checkpoint differs from saved vanilla Creative flight abilities");
                    if(resume!=null&&resume.falling()&&(p.getAbilities().flying||p.isFallFlying()||p.hasVehicle()))throw new IllegalStateException("Falling checkpoint differs from saved vanilla abilities");
                    var v=views.current(System.currentTimeMillis(),System.nanoTime());float yaw=resume!=null?resume.yaw():v==null?p.getYaw():v.view().yaw();
                    float pitch=resume!=null?resume.pitch():v==null?p.getPitch():v.view().pitch();
                    double x=resume==null?0:resume.x(),y=resume==null?surface.groundForFeet(0,0,.3)+.05:resume.y(),z=resume==null?0:resume.z();
                    // A stopped rider can be standing just above water.
                    // Keep the normal fall checkpoint and velocity hold. Allow
                    // attachment only where the saved, loaded water still exists.
                    if(resume!=null&&resume.falling()&&worldBlocks&&blocks!=null&&resume.fallDistance()==0){
                        var below=BlockPos.ofFloored(x,y-.001,z);
                        waterResume=blocks.ownedWater(p.getWorld(),below)&&p.getWorld().getBlockState(below).isOf(net.minecraft.block.Blocks.WATER);
                    }
                    p.teleport(server.getOverworld(),x,y,z,yaw,pitch);p.setVelocity(Vec3d.ZERO);p.fallDistance=resume!=null&&resume.falling()?resume.fallDistance():0;
                    if(resume!=null&&resume.falling()){resumeFallDistanceMax=p.fallDistance;resumeFallRestored=true;}teleported.set(true);
                }catch(Exception e){failure.set("Gameplay attachment: "+e);}
            });return;
        }
        var o=fresh(readObservation());var current=motion(client.player);
        if(joiningPlayer!=null&&!joinedDead){
            // A server dispatch can precede the client's position packet by
            // multiple ticks. Holds also cover a fall before the first landing.
            if(!aerialConfirmed||o==null||distance(current,o.motion())>=.01||
                    client.player.squaredDistanceTo(resume.x(),resume.y(),resume.z())>=.0001||
                    client.player.isFallFlying()!=resume.gliding()||
                    client.player.getAbilities().flying!=resume.flying()){
                if(now-setupAt>10_000_000_000L)throw new IllegalStateException("Aerial position acknowledgement did not arrive");
                return;
            }
            if(!waterResume){GameplayGlideSafety.finishJoining(joiningPlayer);joiningPlayer=null;}
        }
        if(!ready){
            boolean aerial=!joinedDead&&resume!=null&&(resume.flying()||resume.gliding());
            // A restored attached rocket may update velocity while the exact
            // client travel hold keeps position stable. Glide readiness is the
            // acknowledged pose/position, not Creative's zero-inertia condition.
            boolean deadAttached=!client.player.isAlive()&&o!=null&&!o.alive()&&surface.containsFeet(current.x(),current.z(),.31)&&client.world.isSpaceEmpty(client.player,client.player.getBoundingBox());
            // Deep water has no stationary grounded pose near the surface.
            // The exact teleport, client block and server position must
            // agree throughout the hold before releasing vanilla swimming.
            boolean waterAttached=waterResume&&joiningPlayer==client.player&&client.player.isAlive()&&o!=null&&o.alive()&&
                    client.world.getBlockState(BlockPos.ofFloored(current.x(),current.y()-.001,current.z())).isOf(net.minecraft.block.Blocks.WATER);
            boolean stable=teleported.get()&&o!=null&&(deadAttached||waterAttached||(aerial?(resume.gliding()?client.player.isFallFlying()&&o.gliding():creativeFlight(client.player)&&o.flying()&&Math.abs(current.vy())<.01&&Math.abs(current.vx())<.01&&Math.abs(current.vz())<.01):grounded(current,(BlockView)clientWorld)&&o.grounded()))&&distance(current,o.motion())<.01&&views.current(System.currentTimeMillis(),now)!=null;
            if(!stable)stableAt=0;else if(stableAt==0)stableAt=now;else if(now-stableAt>=250_000_000L){
                // Publish the anchor before the volatile ready flag exposes it to
                // the integrated server's flight observations and pose writer.
                if(joiningPlayer!=null){GameplayGlideSafety.finishJoining(joiningPlayer);joiningPlayer=null;}
                anchor=o.motion();ready=true;var proof=evidence(client);proof.addProperty("ready",true);files.ready(proof);
            }
            if(now-setupAt>12_000_000_000L)throw new IllegalStateException("Gameplay attachment did not settle");return;
        }
        if(!GroundCollision.matches(client.world,surface,false)||!allAir(client.world))throw new IllegalStateException("Gameplay terrain ownership changed");
        if(travel!=null){suspend(client);return;}
        if(!client.player.isAlive()||deathAnchor!=null||respawnStep!=null){
            suspend(client);
            if(growth!=null)admitTerrain(client,now);
            return;
        }
        if(startAt!=0&&o!=null&&o.utc()>=startAt){
            if(o.utc()-startAt>500){requestedStart.set(null);startAt=0;}
            else if(Math.hypot(o.motion().x()-startFrom.x(),o.motion().z()-startFrom.z())>.005){
                long first=acceptedUtc;
                serverStartTiming.add(startAt,first>=startAt&&first<o.utc()?first:o.utc());
                requestedStart.set(null);startAt=0;
            }
        }
        if(growth!=null)admitTerrain(client,now);
        if(flight&&creativeFlight(client.player)){clientFlightTicks++;maxClientAltitude=Math.max(maxClientAltitude,current.y()-anchor.y());}
        if(o!=null){clientWalk=Math.max(clientWalk,Math.hypot(current.x()-anchor.x(),current.z()-anchor.z()));serverWalk=Math.max(serverWalk,Math.hypot(o.motion().x()-anchor.x(),o.motion().z()-anchor.z()));}
    }
    /** onPlayerMove TAIL already owns the accepted server coordinates. Send
     * supported walking starts, steps and checked glides between observations.
     * Lifecycle, checkpoints and collision ownership stay with END_SERVER_TICK. */
    public void acceptedMotion(ServerPlayerEntity p){
        var request=requestedStart.get();
        var walk=request==null?walkRelay.pending():null;
        if(!ready()||p==null||p!=serverPlayer||server==null||!server.isOnThread()||
           deathAnchor!=null||respawnStep!=null||travel!=null||failure.get()!=null)return;
        try{
            boolean gliding=flight&&worldBlocks&&p.isFallFlying();
            if(serverAdmission!=null&&(gliding||walk==null))return;
            if(!gliding&&request==null&&walk==null)return;
            var previous=observation.get();
            long now=System.nanoTime(),utc=System.currentTimeMillis();
            if(previous==null||previous.player()!=p||!previous.alive()||(!gliding&&!previous.grounded()&&(walk==null||!previous.falling()))||previous.riptide()||p.isUsingRiptide()||
               p.getWorld()!=serverWorld||!p.isAlive()||p.hasVehicle()||p.isSpectator()||(!gliding&&p.isFallFlying())||p.getAbilities().flying||
               server.getPlayerManager().getPlayer(playerId)!=p||!GroundCollision.matches(server.getOverworld(),serverSurface,true)||
               (now-born)/1_000<=lastPublishedMicros)return;
            var m=motion(p);
            if(gliding){
                // Same inspected ServerPlayNetworkHandler.onPlayerMove TAIL
                // as GameplayAcceptedMoveMixin. Only the accepted entity has
                // authority. An update to terrain, geometry or view must go
                // through the regular end-of-tick gate first.
                float eye=(float)(p.getEyeY()-p.getY());
                if(!previous.gliding()||serverSurface!=committedSurface||blocks==null||!blocks.ready()||
                        !glideRelay.accepts(now,p,serverSurface,m,eye))return;
                var collision=collisionSnapshot();
                if(closing||!glideRelay.matchesView(dev.minecome.hud.GameplaySession.requestedPerspective(),collision))return;
                var o=new Observation(p.getWorld(),p,++sequence,now,utc,m,p.getYaw(),p.getPitch(),false,
                        false,false,p.fallDistance,true,true,false,false,false,false,eye);
                publish(o,PoseTiming.GLIDE,collision);
                return;
            }
            if(!serverSurface.containsFeet(m.x(),m.z(),.31))return;
            if(request!=null){
                if(!request.live(utc,now)||
                   !startDisplacement(request.from(),previous.motion(),m))return;
            }else{
                if(blocks==null||!blocks.ready()||blocks.cameraActionPending()||spinTick==server.getTicks())return;
                if(!walk.covered(serverSurface,committedSurface,previous.motion(),m))return;
                if(!walk.admits(now,walk.surface(),previous.motion(),m)){
                    // onPlayerMove TAIL has accepted this position. A short
                    // terrain transition is distinct from a jump, flight,
                    // a placed block or changing collision ownership.
                    if(p.isTouchingWater()||p.isInLava()||p.isClimbing()||
                            !walk.terrainStep(now,walk.surface(),previous.motion(),m,p.getStepHeight()))return;
                }
                if(m.ground() ? !grounded(m,(BlockView)serverWorld) : !falling(p))return;
            }
            var collision=collisionSnapshot();
            if(request!=null){
                if(!requestedStart.compareAndSet(request,null))return;
            }else if(!walkRelay.available(now,collision)||blocks.cameraActionPending()||!walkRelay.claim(walk))return;
            if(closing)return;
            var o=new Observation(p.getWorld(),p,++sequence,now,utc,m,p.getYaw(),p.getPitch(),p.isOnGround(),
                false,falling(p),p.fallDistance,true,false,false,false,false,false,(float)(p.getEyeY()-p.getY()));
            var timing=request!=null?PoseTiming.FIRST:(walk.heightChanged(m)||!m.ground())?PoseTiming.SLOPE:PoseTiming.WALK;
            publish(o,timing,collision);
            if(walk!=null&&walk.surface()!=serverSurface)handoffSteps++;
            if(request!=null){
                acceptedUtc=utc;earlyStarts++;
                if(o.grounded())acceptedStep=new AcceptedStep(now,utc,m.x()-request.from().x(),m.z()-request.from().z());
            }
        }catch(Exception e){failure.compareAndSet(null,"Gameplay accepted pose: "+e);}
    }
    static boolean startDisplacement(GameplayBoundary.Motion from,GameplayBoundary.Motion previous,GameplayBoundary.Motion current){
        if(!from.ground()||!previous.ground()||!(distance(from,previous)<=.001)||!(Math.abs(current.y()-from.y())<=.25))return false;
        double x=current.x()-from.x(),z=current.z()-from.z(),d2=x*x+z*z;
        return d2>.005*.005&&d2<=.32*.32;
    }
    /** A vanilla hit clears isUsingRiptide before END_SERVER_TICK. Keep
     * the contact step marked, without extending the lease into later ticks. */
    public void observeSpin(ServerPlayerEntity p){
        if(flight&&worldBlocks&&ready()&&server!=null&&server.isOnThread()&&p==serverPlayer&&p.isUsingRiptide()&&
                p.isAlive()&&!p.hasVehicle()&&p.getWorld()==serverWorld)spinTick=server.getTicks();
    }
    /** May run before the client joins, preventing a saved player falling before collision appears. */
    public void observe(MinecraftServer source){
        if(closing)return;
        try{
            if(!save.saveName().equals(source.getSaveProperties().getLevelName()))return;
            if(server==null)server=source;if(server!=source)throw new IllegalStateException("Gameplay server identity changed");
            if(!serverInstalled.get()){
                if(!GroundCollision.available(true)||!allAir(source.getOverworld(),serverSurface))throw new IllegalStateException("Gameplay server collision cells occupied");
                serverWorld=source.getOverworld();GroundCollision.install(source.getOverworld(),serverSurface,true);serverInstalled.set(true);
            }
            if(playerId==null)return;var p=source.getPlayerManager().getPlayer(playerId);requireServer(source,p);
            if(!teleported.get())return;
            var m=motion(p);var o=verifiedSample(p,m,spinTick==source.getTicks());observation.set(o);
            var trip=travel;
            if(trip!=null){
                if(!o.alive()||distance(trip.target(),m)>.2||o.at()-trip.at()>8_000_000_000L)
                    throw new IllegalStateException("Teleport interrupted or acknowledgment deadline expired");
                if(arrivalAck==trip.epoch()&&travelConfirmed==trip.epoch()&&o.grounded()){
                    var start=trip.origin().motion();
                    previousTrip=new Vec3d(start.x(),start.y(),start.z());
                    lastAlive=o;if(trip.pearl())pearlTravels++;else commandTravels++;travel=null;
                }
            }
            if(!o.alive()&&deathAnchor==null){
                if(respawnStep!=null)throw new IllegalStateException("Player died during respawn relocation");
                var previous=lastAlive;
                if(previous==null){if(ready||!serverSurface.containsFeet(m.x(),m.z(),.31))throw new IllegalStateException("Death has no owned pose");previous=o;}
                if(++lifecycleEpoch>10_000_000)throw new IllegalStateException("Respawn epoch exhausted");deathAnchor=previous;
                waypointGuide.removed(GameplayDeathDirections.LABEL);
            }
            var transition=respawnStep;
            if(transition!=null){
                if(!o.alive()||System.nanoTime()-transition.at()>10_000_000_000L)throw new IllegalStateException("Respawn acknowledgment deadline");
                if(respawnAcknowledged.get()==transition.epoch()&&clientRespawns==serverRespawns){
                    respawnStep=null;deathAnchor=null;lastAlive=o;
                    // Suggest a route only once the replacement owns both views.
                    if(worldBlocks)GameplayCommandTravel.suggestRecovery(p);
                }
            }
            if(o.alive()&&deathAnchor==null&&respawnStep==null&&travel==null)lastAlive=o;
            if(resumeFallRestored&&!resumeFallLanded){
                resumeFallDistanceMax=Math.max(resumeFallDistanceMax,p.fallDistance);
                if(o.grounded()){resumeFallLandingHealth=p.getHealth();resumeFallLandingAge=p.age;resumeFallLanded=true;}
            }
            if(ready&&o.riptide())serverRiptideTicks++;
            if(ready&&o.minecart())serverCartTicks++;
            if(ready&&o.horse())serverHorseTicks++;
            if(ready&&o.boat())serverBoatTicks++;
            if(ready&&o.flying()){serverFlightTicks++;maxServerAltitude=Math.max(maxServerAltitude,m.y()-anchor.y());}
            if(o.alive()&&o.grounded()&&serverSurface.containsFeet(m.x(),m.z(),.31))lastGrounded.set(o);
            if(ready&&!closing)publish(o,PoseTiming.TICK,collisionSnapshot());
        }catch(Exception e){failure.compareAndSet(null,"Gameplay server observation: "+e);}
    }
    private Observation verifiedSample(ServerPlayerEntity p,GameplayBoundary.Motion m,boolean spin){
        boolean mounted=worldBlocks&&flight&&p.isAlive()&&supportedSeat(p.getVehicle());
        boolean horse=mounted&&p.getVehicle() instanceof HorseEntity;
        boolean boat=mounted&&p.getVehicle() instanceof BoatEntity;
        return new Observation(p.getWorld(),p,++sequence,System.nanoTime(),System.currentTimeMillis(),m,p.getYaw(),p.getPitch(),
                !p.hasVehicle()&&grounded(m,(BlockView)serverWorld),flight&&!mounted&&creativeFlight(p),flight&&falling(p),p.fallDistance,
                p.isAlive(),flight&&!mounted&&p.isFallFlying(),flight&&worldBlocks&&!mounted&&(p.isUsingRiptide()||spin)&&!p.isFallFlying(),
                mounted&&!horse&&!boat,horse,boat,(float)(p.getEyeY()-p.getY()));
    }
    private GameplayCameraCollision.Snapshot collisionSnapshot(){
        if(!worldBlocks)return null;
        if(blocks==null)throw new IllegalStateException("WorldBlocks camera collision owner missing");
        return blocks.cameraCollision(server,(ServerPlayerEntity)serverPlayer);
    }
    private enum PoseTiming { TICK, FIRST, WALK, SLOPE, GLIDE }
    private void publish(Observation o,PoseTiming timing,GameplayCameraCollision.Snapshot collision){
        boolean early=timing!=PoseTiming.TICK,firstStep=timing==PoseTiming.FIRST;
        int perspective=worldBlocks?dev.minecome.hud.GameplaySession.requestedPerspective():0;
        boolean ordinary=worldBlocks&&o.alive()&&!o.flying()&&!o.gliding()&&!o.riptide()&&
                deathAnchor==null&&respawnStep==null&&travel==null;
        var durable=committedSurface;
        boolean level=ordinary&&o.grounded()&&!o.falling()&&serverAdmission==null&&serverSurface==durable;
        // Only an already published, identical pose on this exact server
        // surface can coalesce. Starts and checkpoint ownership still
        // require the complete handoff.
        boolean walking=ordinary&&(o.grounded()&&!o.falling()||flight&&o.falling());
        if(!early&&walkRelay.repeated(walking,o.at(),o.player(),serverSurface,o.motion(),o.eyeHeight(),perspective,collision))return;
        boolean glide=worldBlocks&&flight&&o.alive()&&o.gliding()&&!o.grounded()&&!o.flying()&&!o.falling()&&!o.riptide()&&
                deathAnchor==null&&respawnStep==null&&travel==null&&serverAdmission==null&&serverSurface==committedSurface;
        if(timing==PoseTiming.GLIDE&&(!glide||!glideRelay.matchesView(perspective,collision)))return;
        if(glide&&!early&&glideRelay.repeated(o.at(),o.player(),serverSurface,o.motion(),o.eyeHeight(),perspective,collision))return;
        // The first accepted movement and an ordinary server sample can
        // share a millisecond. Keep measured microseconds in both paths.
        long micros=(o.at()-born)/1_000;
        if(micros<=lastPublishedMicros)return;
        lastPublishedMicros=micros;
        double sourceMs=micros/1000.0;
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_pose_v1");j.addProperty("run",identity.run());j.addProperty("world_id",save.id().toString());
        j.addProperty("target_pid",identity.targetPid());j.addProperty("target_start_filetime",Long.toUnsignedString(identity.targetStart()));j.addProperty("patch_run",surface.run());j.addProperty("patch_sha256",surface.sha256());
        j.addProperty("seq",++wireSequence);j.addProperty("utc_ms",o.utc());j.addProperty("source_ms",sourceMs);
        Observation camera=o;GameplayBoundary.Motion published=o.motion();var transition=respawnStep;var dead=deathAnchor;
        var trip=travel;
        boolean arrival=trip!=null&&departureAck==trip.epoch()&&travelConfirmed==trip.epoch();
        if(trip!=null){
            j.addProperty("lifecycle",arrival?"arrive":"depart");j.addProperty("respawn_epoch",trip.epoch());
            if(arrival){
                j.add("respawn_from",nativePosition(trip.origin().motion()));published=trip.target();
            }else{
                camera=trip.origin();published=camera.motion();collision=trip.collision();
            }
        }else if(transition!=null&&deathAcknowledged.get()==transition.epoch()){
            j.addProperty("lifecycle","respawn");j.addProperty("respawn_epoch",transition.epoch());j.add("respawn_from",nativePosition(transition.from()));published=transition.target();
        }else if(dead!=null){j.addProperty("lifecycle","dead");j.addProperty("respawn_epoch",lifecycleEpoch);published=dead.motion();camera=dead;}
        if(worldBlocks){
            j.addProperty("perspective_request",perspective);
            // Only a normal grounded, server-accepted start may request a
            // partial first step from the accompanying KCD view callback.
            // Creative flight at walking speed must stay on the timer.
            if(firstStep&&level&&flight&&ordinaryGroundSent&&perspective==0&&Math.abs(o.eyeHeight()-1.62)<.0001){
                j.addProperty("grounded_start",true);
                groundedStarts++;
            }
            j.add("camera_collision",collision.json(serverSurface));
        }
        var airborne=lastAirbornePose;
        lastAirbornePose=null;
        if(flight){
            // A reopened death has no live pose to freeze. The dying model's
            // eyes are below the host's accepted range. Use the normal first
            // person camera only for this frozen pose, without flight flags.
            boolean deadJoin=dead!=null&&camera==dead&&!camera.alive();
            j.addProperty("gliding",!deadJoin&&camera.gliding());
            j.addProperty("eyeHeight",deadJoin?1.62f:camera.eyeHeight());
            // Grant a descending-only vertical envelope for ordinary gravity.
            // Leave every other packet, including death/respawn, unchanged.
            if(dead==null&&transition==null&&trip==null&&worldBlocks){
                // Yarn 1.21.1 LivingEntity.tickRiptide clears the tracked flag
                // on completion/contact. Only send the server-observed spin.
                if(camera.minecart())j.addProperty("minecart",true);
                else if(camera.horse())j.addProperty("horse",true);
                else if(camera.boat())j.addProperty("boat",true);
                else if(camera.riptide())j.addProperty("riptide",true);
                else if(camera.falling()){
                    j.addProperty("falling",true);
                    lastAirbornePose=camera;
                }else if(camera.flying()&&!camera.gliding()){
                    // A stationary Creative hover can match the floor within a
                    // few cm. Never lend KCD the controls while flying.
                    j.addProperty("flying",true);
                }else if(airborne!=null&&earlyGround(camera,airborne)){
                    // Only the wire flag changes. Never synthesize an airborne checkpoint,
                    // rewrite vanilla physics, or renew the correction from itself.
                    j.addProperty("falling",true);
                    earlyGroundCorrections++;
                }
            }
        }
        // Check successive published feet on the integrated server thread.
        // A high step only changes interpolation, never movement admission.
        var prior=lastWalkingPose;
        var previousSurface=lastWalkingSurface;
        var approach=walkingApproach;
        lastWalkingPose=ordinary&&o.grounded()&&!o.falling()&&flight&&!j.has("falling")?o:null;
        lastWalkingSurface=lastWalkingPose==null?null:durable;
        boolean continuous=lastWalkingPose!=null&&!firstStep&&prior!=null&&prior.player()==o.player()&&prior.world()==o.world();
        walkingApproach=continuous&&previousSurface==durable&&o.at()>prior.at()&&o.at()-prior.at()<=90_000_000L?
                prior.motion():null;
        if(continuous&&
                o.motion().y()-prior.motion().y()>.30&&o.player() instanceof ServerPlayerEntity player&&
                !player.isTouchingWater()&&!player.isInLava()&&!player.isClimbing()&&
                new GameplayWalkRelay.Permit(prior.at(),previousSurface,prior.motion())
                        .publishedRise(o.at(),serverSurface,durable,o.motion(),player.getStepHeight(),approach)){
            j.addProperty("terrain_rise",true);
            supportedRises++;
            if(early)earlyRises++;
            if(previousSurface!=serverSurface)handoffRises++;
        }
        j.add("position",nativePosition(published));
        files.pose(j,firstStep,early&&walking&&!firstStep);
        ordinaryGroundSent=level;
        if(trip!=null){
            if(arrival)arrivalSent=trip.epoch();else departureSent=trip.epoch();
        }
        glideRelay.published(glide,timing==PoseTiming.GLIDE,o.at(),o.player(),serverSurface,o.motion(),o.eyeHeight(),perspective,collision);
        walkRelay.published(collision);
        if(early&&(firstStep?level:walking))walkRelay.forwarded(new GameplayWalkRelay.Sent(o.at(),o.player(),serverSurface,o.motion(),
                o.eyeHeight(),perspective,collision,firstStep,timing==PoseTiming.SLOPE));
    }
    // On a rapid descent the integrated server can report onGround one
    // observation before its feet reach the collision surface. Retain the
    // fall envelope for that one sample so the actual landing can follow.
    private boolean earlyGround(Observation current,Observation prior){
        var m=current.motion();
        if(!m.ground()||current.grounded()||current.flying()||!current.alive()||current.player()!=prior.player()||
                current.world()!=prior.world()||!(current.player() instanceof ServerPlayerEntity player)||
                player.hasVehicle()||player.isSpectator()||player.getAbilities().flying||
                !serverSurface.containsFeet(m.x(),m.z(),.3))return false;
        double floor=blocks.groundForFeet((BlockView)serverWorld,m.x(),m.y(),m.z(),.3);
        return descendingAboveSupport(prior.motion(),m,floor,current.at()-prior.at());
    }
    static boolean descendingAboveSupport(GameplayBoundary.Motion prior,GameplayBoundary.Motion current,double floor,long elapsed){
        return !prior.ground()&&current.ground()&&elapsed>0&&elapsed<=150_000_000L&&
                Double.isFinite(floor)&&current.y()>floor+.15&&current.y()<prior.y();
    }
    private Vec3d nativeVector(GameplayBoundary.Motion motion){return new Vec3d(surface.centerX()+motion.x(),surface.centerY()-motion.z(),surface.centerZ()+motion.y()-GroundPatch.ANCHOR_Y);}
    private JsonObject nativePosition(GameplayBoundary.Motion motion){var v=nativeVector(motion);var p=new JsonObject();p.addProperty("x",v.x);p.addProperty("y",v.y);p.addProperty("z",v.z);return p;}
    private GameplayObservationLease.Reading<Observation> readObservation(){return GameplayObservationLease.read(observation::get,Observation::at,System::nanoTime);}
    private Observation fresh(GameplayObservationLease.Reading<Observation> reading){var o=reading.observation();return reading.fresh()&&o.world()==serverWorld&&o.player()==serverPlayer?o:null;}
    private void recordSourcePause(long tickAt,boolean viewRejected,boolean serverRejected,GameplayObservationLease.Reading<Observation> reading){
        sourcePauses++;boolean held=keys.heldInput();if(held)heldSourcePauses++;
        var j=new JsonObject();j.addProperty("utc_ms",System.currentTimeMillis());j.addProperty("tick_monotonic_ns",tickAt);
        j.addProperty("held_input",held);j.addProperty("view_rejected",viewRejected);j.addProperty("server_rejected",serverRejected);
        j.addProperty("server_checked_at_ns",reading.checkedAt());j.addProperty("server_max_age_ms",GameplayObservationLease.MAX_AGE_NS/1_000_000);
        var o=reading.observation();j.addProperty("server_sample_present",o!=null);
        if(o!=null){j.addProperty("server_sequence",o.seq());j.addProperty("server_age_ms",(reading.checkedAt()-o.at())/1_000_000.0);j.addProperty("server_identity_matches",o.world()==serverWorld&&o.player()==serverPlayer);}
        // The rejection flags above retain the exact decision; reader diagnostics
        // are a subsequent snapshot and may already show a newer native sample.
        j.add("view_reader",views.diagnostics(System.currentTimeMillis(),System.nanoTime()));
        lastSourcePause=j;if(held)lastHeldSourcePause=j;
    }
    private void requireClient(MinecraftClient c){if(c.world!=clientWorld||c.player!=clientPlayer||c.getServer()!=server||!c.isIntegratedServerRunning())throw new IllegalStateException("Gameplay client world/player changed");}
    private void requireServer(MinecraftServer s,ServerPlayerEntity p){
        if(s!=server||p==null||p.getWorld()!=serverWorld||!GroundCollision.matches(s.getOverworld(),serverSurface,true))throw new IllegalStateException("Gameplay server/player ownership changed");
        if(serverPlayer==null)serverPlayer=p;else if(serverPlayer!=p)throw new IllegalStateException("Gameplay server player changed");
    }
    private static GameplayBoundary.Motion motion(Entity e){var p=e.getPos();var v=e.getVelocity();return new GameplayBoundary.Motion(p.x,p.y,p.z,v.x,v.y,v.z,e.isOnGround());}
    private static boolean creativeFlight(net.minecraft.entity.player.PlayerEntity p){return p.isCreative()&&p.getAbilities().allowFlying&&p.getAbilities().flying&&!p.isFallFlying()&&!p.hasVehicle();}
    private static boolean falling(net.minecraft.entity.player.PlayerEntity p){return !p.isOnGround()&&!p.getAbilities().flying&&!p.isFallFlying()&&!p.hasVehicle()&&!p.isSpectator()&&p.isAlive();}
    /** A UI/lease handoff cancels flight inertia, never position or vanilla abilities. */
    private void stopFlightDrift(MinecraftClient c){if(flight&&c.player==clientPlayer&&clientInstalled)GameplayGlideSafety.setHeld(c.player,true);if(flight&&c.player!=null&&c.player==clientPlayer&&creativeFlight(c.player))c.player.setVelocity(Vec3d.ZERO);}
    private boolean grounded(GameplayBoundary.Motion m,BlockView world){var s=world==serverWorld?serverSurface:surface;return m.ground()&&s.containsFeet(m.x(),m.z(),.3)&&Math.abs(m.y()-(blocks==null?s.groundForFeet(m.x(),m.z(),.3):blocks.groundForFeet(world,m.x(),m.y(),m.z(),.3)))<.15;}
    private static double distance(GameplayBoundary.Motion a,GameplayBoundary.Motion b){
        double x=a.x()-b.x(),y=a.y()-b.y(),z=a.z()-b.z();
        return Math.sqrt(x*x+y*y+z*z);
    }
    private boolean allAir(BlockView w){return allAir(w,w==serverWorld?serverSurface:surface);}
    private boolean allAir(BlockView w,GroundSurface s){
        // Only check cells within the next travel sweep. Looking up every old
        // block in a ServerWorld can synchronously load a distant chunk.
        Entity player=(Entity)(w==serverWorld?serverPlayer:clientPlayer);
        double x=player!=null?player.getX():resume==null?0:resume.x();
        double z=player!=null?player.getZ():resume==null?0:resume.z();
        return clearCells(w,s.cellsNear(x,z,(int)GameplayGlideSafety.MAX_STEP+1));
    }
    private boolean clearCells(BlockView w,java.util.List<GroundPatch.Cell> cells){
        var p=new BlockPos.Mutable();
        for(var c:cells){
            p.set(c.x(),c.y(),c.z());
            if(blocks!=null?!blocks.terrainCellAllowed(w,p,w==serverWorld):!w.getBlockState(p).isAir())return false;
        }
        return true;
    }
    /** Both callbacks run on the owning game thread. During flight, a
     * complete handoff need not wait another 50 ms for the next physics tick. */
    public void frameTerrain(MinecraftClient client){
        if(growth==null||!ready()||admission==null&&growth.pending()==null||
                client.player==null||client.player!=clientPlayer||client.world!=clientWorld)return;
        requireClient(client);check();
        admitTerrain(client,System.nanoTime());
    }
    /** Terrain only grows. Keep travelling on the preceding, durable coverage
     * until the next generation has been installed and persisted by both owners. */
    private void admitTerrain(MinecraftClient client,long now){
        if(travel!=null)return;
        if(admission==null){
            var candidate=growth.pending();if(candidate==null)return;
            if(candidate.expected()!=surface||!(surface instanceof GameplayTerrain))throw new IllegalStateException("Terrain predecessor changed");
            // A tile adds only previously unreachable cells. Pending actions
            // target the last committed surface and keep their original plan.
            admission=candidate;admissionAt=now;admissionSubmitted=false;
            server.execute(()->{
                try{installServerTerrain(candidate);}
                catch(Exception e){failure.compareAndSet(null,"Terrain server handoff: "+e);}
            });
        }
        if(now-admissionAt>5_000_000_000L)throw new IllegalStateException("Terrain handoff deadline");
        if(!admissionSubmitted&&serverAdmission==admission){
            if(!clearCells(client.world,admission.next().addedCells())||!GroundCollision.replace(client.world,admission.expected(),admission.next(),false))throw new IllegalStateException("Client terrain handoff failed");
            surface=admission.next();
            growth.applied(admission);admissionSubmitted=true;
        }
        if(admissionSubmitted&&growth.persistedGeneration()==admission.next().generation()){
            // Publish newly buildable cells only when both owners and the
            // save agree. Held use, mining and combat keep working elsewhere.
            // Render callbacks can finish multiple handoffs between ticks.
            // Publish each durable successor exactly once to both consumers.
            if(blocks!=null)blocks.terrain(surface);
            if(combat!=null)combat.terrain(surface);
            boundary=new GameplayBoundary(surface,flight);if(flight)GameplayGlideSafety.updateSurface(client.player,surface);
            committedSurface=surface;
            handoffTiming.elapsed(admissionAt,now);
            admissions++;admission=null;serverAdmission=null;admissionSubmitted=false;
        }
    }
    private void installServerTerrain(GameplayTerrainAdmission.Pending candidate){
        if(closing)return;
        var p=server.getPlayerManager().getPlayer(playerId);
        // Vanilla can swap player objects before AFTER_RESPAWN is consumed
        // at the end of this tick. Only the verified rebind can resume work.
        if(p!=serverPlayer&&deathAnchor!=null&&serverPlayer==deathAnchor.player()&&
           p!=null&&p.isAlive()&&p.getWorld()==serverWorld&&p.getUuid().equals(playerId)&&afterReplacement==null){
            afterReplacement=candidate;
            return;
        }
        requireServer(server,p);
        if(serverSurface!=candidate.expected())throw new IllegalStateException("Terrain predecessor changed on server");
        var added=candidate.next().addedCells();
        for(var cell:added)if(!server.getOverworld().isChunkLoaded(new BlockPos(cell.x(),cell.y(),cell.z())))throw new IllegalStateException("New terrain chunk not loaded");
        if(!clearCells(server.getOverworld(),added))throw new IllegalStateException("New server terrain occupied");
        if(!GroundCollision.replace(server.getOverworld(),candidate.expected(),candidate.next(),true))throw new IllegalStateException("Server terrain handoff failed");
        serverSurface=candidate.next();serverAdmission=candidate;
    }
    // Minecraft 1.21.1 StickyKeyBinding.setPressed in toggle mode flips
    // on true and ignores false. Translate the desired held state only on
    // transitions, including synthetic releases when a screen takes over.
    private static void applyModifiers(MinecraftClient c,boolean sneak,boolean sprint){
        var options=c.options;
        if(options.sneakKey.isPressed()!=sneak)options.sneakKey.setPressed(sneak||options.getSneakToggled().getValue());
        if(options.sprintKey.isPressed()!=sprint)options.sprintKey.setPressed(sprint||options.getSprintToggled().getValue());
    }
    private void release(MinecraftClient c){
        if(!controlsOwned)return;
        c.options.forwardKey.setPressed(false);c.options.backKey.setPressed(false);
        c.options.leftKey.setPressed(false);c.options.rightKey.setPressed(false);c.options.jumpKey.setPressed(false);
        if(flight)applyModifiers(c,false,false);
        controlsOwned=false;
    }
    private static boolean supportedSeat(Entity seat){
        return seat instanceof MinecartEntity||seat instanceof HorseEntity||seat instanceof BoatEntity;
    }
    public Vec3d passengerLanding(Entity seat,ServerPlayerEntity p){
        if(!ready||!flight||!worldBlocks||p!=serverPlayer||server==null||!server.isOnThread()||
                serverWorld!=p.getWorld()||!GroundCollision.matches(p.getWorld(),serverSurface,true))return null;
        return GameplayPassengerLanding.beside(p,seat,committedSurface,blocks);
    }
    private GameplayTerrainBinding.Position stopPassenger(ServerPlayerEntity p,Entity seat){
        var landing=passengerLanding(seat,p);
        if(landing==null)throw new IllegalStateException("No safe passenger checkpoint near mount");
        boolean inAir=seat instanceof HorseEntity&&
                landing.y>blocks.groundForFeet(p.getWorld(),landing.x,landing.y+.1,landing.z,.3)+.001;
        if(seat instanceof BoatEntity){
            inAir=blocks.ownedWater(p.getWorld(),BlockPos.ofFloored(landing.x,landing.y-.001,landing.z));
            ((BoatEntity)seat).setPaddleMovings(false,false);
        }
        if(seat instanceof MinecartEntity||seat instanceof BoatEntity)seat.setVelocity(Vec3d.ZERO);
        // Yarn 1.21.1+build.3 ServerPlayerEntity.stopRiding and
        // LivingEntity.onDismounted normally choose a position on exit.
        // Verify that exact result before the server saves both entities.
        p.stopRiding();
        if(p.hasVehicle())throw new IllegalStateException("Could not dismount for checkpoint");
        if(p.squaredDistanceTo(landing)>.0001){
            if(!GameplayLanding.clear(p,landing,landing.y))throw new IllegalStateException("Passenger landing changed");
            p.teleport(server.getOverworld(),landing.x,landing.y,landing.z,p.getYaw(),p.getPitch());
        }
        p.setVelocity(Vec3d.ZERO);p.fallDistance=inAir&&seat instanceof HorseEntity?Math.max(p.fallDistance,seat.fallDistance):0;
        if(seat instanceof HorseEntity)horseCheckpoint=true;
        else if(seat instanceof BoatEntity)boatCheckpoint=true;
        else passengerCheckpoint=true;
        return new GameplayTerrainBinding.Position(landing.x,landing.y,landing.z,p.getYaw(),p.getPitch(),false,inAir,p.fallDistance,false);
    }
    public void close(MinecraftClient client){
        if(closing)return;closing=true;authority=false;requestedStart.set(null);walkRelay.cancel();keys.close();release(client);stopFlightDrift(client);views.close();if(growth!=null)growth.close();
        clientQueries.accumulateAndGet(GroundCollision.queries(false),Math::max);serverQueries.accumulateAndGet(GroundCollision.queries(true),Math::max);
        clientReleased=!clientInstalled||GroundCollision.clear((BlockView)clientWorld,surface.run(),surface.sha256(),false);
        if(!serverInstalled.get()){serverReleased.set(true);files.close(null);}
        else server.execute(()->{
            GameplayTerrainBinding.Position position=null;
            try{
                // Capture final abilities on their owning thread. A mode-change
                // packet can precede the next periodic observation by one tick.
                if(ready&&failure.get()==null&&deathAnchor==null&&respawnStep==null&&travel==null){
                    var p=server.getPlayerManager().getPlayer(playerId);requireServer(server,p);
                    if(worldBlocks&&flight&&p.isAlive()&&supportedSeat(p.getVehicle()))
                        position=stopPassenger(p,p.getVehicle());
                    var m=motion(p);
                    var current=verifiedSample(p,m,false);observation.set(current);
                    var stable=lastGrounded.get();
                    if(current.grounded())stable=current;
                    else if(flight&&(current.flying()||current.falling()||current.gliding())&&serverSurface.containsFeet(m.x(),m.z(),.31)&&m.y()>=serverSurface.groundForFeet(m.x(),m.z(),.3)&&m.y()<=GameplayBoundary.ceiling(serverSurface))stable=current;
                    if(position==null&&stable!=null&&System.nanoTime()-stable.at()<=250_000_000L)position=new GameplayTerrainBinding.Position(stable.motion().x(),stable.motion().y(),stable.motion().z(),stable.yaw(),stable.pitch(),stable.flying()&&!stable.grounded(),stable.falling()&&!stable.grounded(),stable.falling()&&!stable.grounded()?stable.fallDistance():0,stable.gliding()&&!stable.grounded());
                }
            }catch(Exception e){failure.compareAndSet(null,"Gameplay final checkpoint: "+e);}
            finally{
                serverQueries.accumulateAndGet(GroundCollision.queries(true),Math::max);
                // Keep the captured floor until vanilla saves and closes the world.
                // Clearing here lets players and drops fall during writer shutdown.
                files.close(failure.get()==null?position:null);
            }
        });
    }
    public void clientDisconnected(MinecraftClient client){
        if(!closing||clientPlayer!=null&&client.player==clientPlayer)throw new IllegalStateException("Glide disposal requires completed client disconnect");
        if(flight&&(clientInstalled||joiningPlayer!=null)&&finalGlideSafety==null){
            var owned=joiningPlayer!=null?joiningPlayer:(ClientPlayerEntity)clientPlayer;
            if(client.player==owned)throw new IllegalStateException("Glide disposal before aerial disconnect");
            finalGlideSafety=GameplayGlideSafety.evidence();
            if(!GameplayGlideSafety.clear(owned))throw new IllegalStateException("Glide cleanup owner changed");
            joiningPlayer=null;finalGlideSafety.addProperty("released",true);
        }
    }
    /** Fabric SERVER_STOPPED runs at MinecraftServer.shutdown TAIL, after final save/world close. */
    public void serverStopped(MinecraftServer source){
        if(source!=server||!serverInstalled.get())return;
        if(!source.isOnThread())throw new IllegalStateException("Gameplay collision disposal requires its server thread");
        if(serverReleased.get())return;
        serverQueries.accumulateAndGet(GroundCollision.queries(true),Math::max);
        if(!GroundCollision.clear((BlockView)serverWorld,serverSurface.run(),serverSurface.sha256(),true))failure.compareAndSet(null,"Gameplay server collision cleanup mismatch");
        else serverReleased.set(true);
    }
    /** Session failures must not replace the last good persistent checkpoint. */
    public void abort(MinecraftClient client,String reason){failure.compareAndSet(null,reason);close(client);}
    /** Writers and controls have drained; vanilla disconnect can now save the supported world. */
    public boolean shutdownPrepared(){return closing&&!controlsOwned&&clientReleased&&files.finished()&&files.failure()==null&&(growth==null||growth.finished()&&growth.failure()==null);}
    public boolean cleanupComplete(){return shutdownPrepared()&&serverReleased.get();}
    public JsonObject evidence(MinecraftClient client){
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_movement_v1");j.addProperty("run",identity.run());j.addProperty("world_id",save.id().toString());
        if(growth!=null)growth.scenery.evidence(j);
        j.addProperty("aerial_join_confirmed",aerialConfirmed);
        j.addProperty("patch_run",surface.run());j.addProperty("patch_sha256",surface.sha256());j.addProperty("fixture",fixture);j.addProperty("ready",ready);j.addProperty("first_attachment",resume==null);j.addProperty("resume_position_restored",!joinedDead&&resume!=null&&teleported.get());
        j.addProperty("joined_dead",joinedDead);j.addProperty("retained_death_position",retainedDeathPosition);
        j.add("capture_to_dispatch",dispatchTiming.json());j.add("dispatch_to_direction_tick",sampleTiming.json());
        j.add("capture_to_direction_tick",inputTiming.json());j.add("capture_to_server_start",serverStartTiming.json());
        j.addProperty("server_start_retired",retiredStarts);j.addProperty("server_stalled_starts",stalledStarts);
        j.addProperty("server_grounded_starts",groundedStarts);
        j.addProperty("server_terrain_rises",supportedRises);
        j.addProperty("server_early_terrain_rises",earlyRises);
        j.addProperty("server_handoff_terrain_rises",handoffRises);
        j.addProperty("client_start_frames",stepClock.quickFrames());
        j.addProperty("client_early_ticks",stepClock.advances());
        j.addProperty("client_total_advance_ms",stepClock.totalLeadMs());
        j.addProperty("client_max_advance_ms",stepClock.maxLeadMs());
        j.addProperty("client_advance_pending",stepClock.paying());
        j.addProperty("server_start_requests",startRequests);j.addProperty("server_start_publications",earlyStarts);j.addProperty("server_walk_wakes",files.strideWakes());walkRelay.evidence(j);
        j.addProperty("server_walk_during_handoff",handoffSteps);
        glideRelay.evidence(j);
        j.addProperty("boundary_filtered",boundaryFiltered);j.addProperty("boundary_resumes",boundaryResumes);j.addProperty("terrain_held_ticks",terrainHeldTicks);
        j.addProperty("travel_hints",travelHint.shown());
        j.addProperty("command_travels",commandTravels);j.addProperty("command_refusals",commandRefusals);
        j.addProperty("pearl_travels",pearlTravels);j.addProperty("pearl_refusals",pearlRefusals);j.addProperty("pearl_deaths",pearlDeaths);
        if(lastRefusal!=null)j.addProperty("last_travel_refusal",lastRefusal);
        j.addProperty("travel_pending",travelPending());j.addProperty("travel_confirmed_epoch",travelConfirmed);
        j.addProperty("departure_ack_epoch",departureAck);j.addProperty("arrival_ack_epoch",arrivalAck);
        j.addProperty("movement_events",events);j.addProperty("held_ticks",heldTicks);j.addProperty("client_walk",clientWalk);j.addProperty("server_walk",serverWalk);j.addProperty("boundary_pauses",boundaryPauses);j.addProperty("paused",paused);
        j.addProperty("respawn_epoch",lifecycleEpoch);j.addProperty("death_pending",deathPending());j.addProperty("respawn_pending",respawnPending());j.addProperty("server_respawns",serverRespawns);j.addProperty("client_respawns",clientRespawns);j.addProperty("death_acknowledged",deathAcknowledged.get());j.addProperty("respawn_acknowledged",respawnAcknowledged.get());
        j.addProperty("camera_hold_resumes",viewResumes);
        j.addProperty("source_pauses",sourcePauses);j.addProperty("held_source_pauses",heldSourcePauses);if(lastSourcePause!=null)j.add("last_source_pause",lastSourcePause.deepCopy());if(lastHeldSourcePause!=null)j.add("last_held_source_pause",lastHeldSourcePause.deepCopy());
        if(flight)j.add("glide_safety",finalGlideSafety==null?GameplayGlideSafety.evidence():finalGlideSafety.deepCopy());
        j.addProperty("server_cart_ticks",serverCartTicks);j.addProperty("cart_checkpoint",passengerCheckpoint);
        j.addProperty("server_boat_ticks",serverBoatTicks);j.addProperty("boat_checkpoint",boatCheckpoint);
        j.addProperty("water_resume",waterResume);
        j.addProperty("server_horse_ticks",serverHorseTicks);j.addProperty("horse_checkpoint",horseCheckpoint);
        j.addProperty("server_riptide_ticks",serverRiptideTicks);j.addProperty("flight_enabled",flight);j.addProperty("client_flying",client.player!=null&&client.player==clientPlayer&&creativeFlight(client.player));j.addProperty("server_flying",observation.get()!=null&&observation.get().flying());j.addProperty("client_flight_ticks",clientFlightTicks);j.addProperty("server_flight_ticks",serverFlightTicks);j.addProperty("max_client_altitude",maxClientAltitude);j.addProperty("max_server_altitude",maxServerAltitude);
        j.addProperty("server_early_ground_corrections",earlyGroundCorrections);
        if(resume!=null&&resume.falling()){j.addProperty("resume_fall_restored",resumeFallRestored);j.addProperty("resume_fall_distance_max",resumeFallDistanceMax);j.addProperty("resume_fall_landed",resumeFallLanded);j.addProperty("resume_fall_landing_health",resumeFallLandingHealth);j.addProperty("resume_fall_landing_age",resumeFallLandingAge);}
        j.addProperty("client_queries",Math.max(clientQueries.get(),GroundCollision.queries(false)));j.addProperty("server_queries",Math.max(serverQueries.get(),GroundCollision.queries(true)));j.addProperty("pose_writes",files.writes());j.addProperty("server_observations",sequence);
        if(anchor!=null)j.add("initial_position",positionJson(anchor));
        if(client.player!=null&&client.player==clientPlayer)j.add("client_position",positionJson(motion(client.player)));
        var observed=observation.get();if(observed!=null)j.add("server_position",positionJson(observed.motion()));
        var checkpoint=binding.resume();j.addProperty("resume_checkpoint_present",checkpoint!=null);
        if(checkpoint!=null){var p=new JsonObject();p.addProperty("x",checkpoint.x());p.addProperty("y",checkpoint.y());p.addProperty("z",checkpoint.z());p.addProperty("flying",checkpoint.flying());p.addProperty("falling",checkpoint.falling());p.addProperty("gliding",checkpoint.gliding());p.addProperty("fall_distance",checkpoint.fallDistance());j.add("resume_checkpoint",p);}
        j.addProperty("controls_released",!controlsOwned);j.addProperty("client_collision_released",clientReleased);j.addProperty("server_collision_released",serverReleased.get());j.addProperty("shutdown_prepared",shutdownPrepared());j.addProperty("cleanup_complete",cleanupComplete());
        j.addProperty("failure",failure.get()!=null?failure.get():files.failure());j.addProperty("blocks_written",0);
        if(surface instanceof GameplayTerrain terrain){j.addProperty("terrain_generation",terrain.generation());j.addProperty("terrain_tiles",terrain.tileCount());j.addProperty("terrain_digest",terrain.digest());j.addProperty("terrain_client_generation",terrain.generation());j.addProperty("terrain_server_generation",((GameplayTerrain)serverSurface).generation());j.addProperty("terrain_admissions",admissions);j.add("terrain_handoff",handoffTiming.json());j.addProperty("terrain_failure",growth.failure());j.addProperty("terrain_transition",admission!=null);}
        j.addProperty("terrain_cells_valid",clientWorld!=null&&allAir((BlockView)clientWorld));
        boolean air=clientWorld!=null&&clientPlayer instanceof Entity;
        if(air){
            var p=(Entity)clientPlayer;
            for(var c:surface.cellsNear(p.getX(),p.getZ(),5))
                if(!((BlockView)clientWorld).getBlockState(new BlockPos(c.x(),c.y(),c.z())).isAir()){air=false;break;}
        }
        j.addProperty("ground_cells_air",air);return j;
    }
    private static JsonObject positionJson(GameplayBoundary.Motion m){var p=new JsonObject();p.addProperty("x",m.x());p.addProperty("y",m.y());p.addProperty("z",m.z());return p;}
}
