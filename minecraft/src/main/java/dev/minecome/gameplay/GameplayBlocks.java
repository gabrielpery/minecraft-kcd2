package dev.minecome.gameplay;

import com.google.gson.*;
import dev.minecome.hud.HudInputProtocol;
import dev.minecome.terrain.GroundSurface;
import dev.minecome.terrain.GameplayInputTiming;
import dev.minecome.terrain.GameplayTerrain;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.block.BlockState;
import net.minecraft.block.ButtonBlock;
import net.minecraft.block.AbstractPressurePlateBlock;
import net.minecraft.block.AbstractRailBlock;
import net.minecraft.block.DyedCarpetBlock;
import net.minecraft.block.LadderBlock;
import net.minecraft.block.SignBlock;
import net.minecraft.block.WallSignBlock;
import net.minecraft.block.entity.SignBlockEntity;
import net.minecraft.block.LanternBlock;
import net.minecraft.state.property.Properties;
import dev.minecome.terrain.mixin.GameplayTorchInvoker;
import net.minecraft.block.FenceGateBlock;
import net.minecraft.block.DoorBlock;
import net.minecraft.block.BedBlock;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.inventory.DoubleInventory;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.block.TrapdoorBlock;
import net.minecraft.block.WallMountedBlock;
import net.minecraft.block.enums.BlockFace;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.entity.CampfireBlockEntity;
import net.minecraft.block.entity.FurnaceBlockEntity;
import net.minecraft.block.entity.BlastFurnaceBlockEntity;
import net.minecraft.block.entity.SmokerBlockEntity;
import net.minecraft.block.entity.BarrelBlockEntity;
import net.minecraft.block.entity.BrewingStandBlockEntity;
import net.minecraft.screen.BrewingStandScreenHandler;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.block.entity.DropperBlockEntity;
import net.minecraft.block.entity.HopperBlockEntity;
import net.minecraft.screen.Generic3x3ContainerScreenHandler;
import net.minecraft.screen.HopperScreenHandler;
import net.minecraft.block.entity.EnchantingTableBlockEntity;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientChunkManager;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.item.ArmorItem;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.registry.Registries;
import net.minecraft.screen.CraftingScreenHandler;
import net.minecraft.screen.AnvilScreenHandler;
import net.minecraft.screen.GrindstoneScreenHandler;
import net.minecraft.screen.StonecutterScreenHandler;
import net.minecraft.screen.SmithingScreenHandler;
import net.minecraft.screen.EnchantmentScreenHandler;
import net.minecraft.screen.FurnaceScreenHandler;
import net.minecraft.screen.BlastFurnaceScreenHandler;
import net.minecraft.screen.SmokerScreenHandler;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.*;
import net.minecraft.util.math.*;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.*;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.chunk.WorldChunk;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.*;

/** Persistent bounded building through vanilla interaction packets, with server-confirmed block states. */
public final class GameplayBlocks {
    public static final int WORLD_BLOCK_LIMIT=GameplayBlocksLedger.MAX_BLOCKS;
    public static final int EXPLORE_BLOCK_LIMIT=GameplayBlocksLedger.EXPLORE_BLOCKS;
    public int blockLimit(){return ledger.capacity;}
    /** Direct ground hits on a full cube use the closest grid level in
     * Explore. Fixed ground patches retain the original hit cell. */
    public static int fullCubeBaseY(GroundSurface surface,double height){
        int nearest=GameplayBlocksLedger.surfaceBaseY(height);
        return surface instanceof GameplayTerrain?nearest:(int)Math.floor(height);
    }
    // A crosshair miss is the common case on a long route. Keep it out of
    // the exception path without changing any click or rejection feedback.
    private static final int HOVER=-1;
    private static final int BLOCK_USE=2;
    private static final int TNT_IGNITE=3;
    private static final int ITEM_USE=4,POUR=5,SCOOP=6;
    private Plan servingBucket;
    private volatile long bucketDone,waterFlows,lavaFlows,cooledLava,hardenedPowder;
    private boolean fluidChanged;
    private long waterPours,waterPickups,lavaPours,lavaPickups;
    // Existing, owned cells only. Consumed by the same server tick's
    // ledger reconciliation. Newly flowing cells are accounted at flow return.
    private final Map<GameplayBlocksLedger.Cell,String> cooled=new HashMap<>();
    private final Map<GameplayBlocksLedger.Cell,String> hardened=new HashMap<>();
    private long tillings,fertilizations,logsStripped,pathsMade,copperWaxed,copperUnwaxed,copperScraped;
    private Plan admittedEdit; // server thread only, same lifetime as an admitted use
    private long campfireMeals,campfiresLit,campfiresOut;
    // Only the server records the pre-dispatch use counters.
    private long cookingPlan;
    private int cookingUses;
    private long mealPlan;
    private int mealUses;
    public record Aim(long capturedUtcMs,long observedAtNanos,Vec3d origin,Vec3d direction,double range,
                      boolean obstructionKnown,double obstructionDistance,boolean terrainHit,Vec3d cameraOrigin,Vec3d wallNormal) {
        public Aim(long capturedUtcMs,long observedAtNanos,Vec3d origin,Vec3d direction,double range,
                boolean obstructionKnown,double obstructionDistance,boolean terrainHit,Vec3d cameraOrigin){
            this(capturedUtcMs,observedAtNanos,origin,direction,range,obstructionKnown,obstructionDistance,terrainHit,cameraOrigin,null);
        }
        public Aim(long capturedUtcMs,long observedAtNanos,Vec3d origin,Vec3d direction,double range,
                boolean obstructionKnown,double obstructionDistance,boolean terrainHit){
            this(capturedUtcMs,observedAtNanos,origin,direction,range,obstructionKnown,obstructionDistance,terrainHit,origin);
        }
        public Aim {
            if(origin==null||direction==null||cameraOrigin==null||!finite(origin)||!finite(direction)||!finite(cameraOrigin)||cameraOrigin.squaredDistanceTo(origin)>16.00000001||!Double.isFinite(range)||range<=0||range>4.5||
                Math.abs(direction.lengthSquared()-1)>.01||!Double.isFinite(obstructionDistance)||obstructionDistance< -1||obstructionDistance>range||
                (obstructionDistance<0&&obstructionDistance!=-1)||(!obstructionKnown&&obstructionDistance!=-1)||
                (terrainHit&&(!obstructionKnown||obstructionDistance<0))||
                (wallNormal!=null&&!GameplayWall.valid(obstructionKnown,terrainHit,obstructionDistance,direction,wallNormal)))throw new IllegalArgumentException("Invalid gameplay aim");
        }
        public boolean fresh(long utc,long now){return capturedUtcMs>0&&utc>=capturedUtcMs-50&&utc-capturedUtcMs<=300&&now>=observedAtNanos&&now-observedAtNanos<=300_000_000L;}
    }
    private record Selection(BlockPos target,BlockHitResult hit,boolean ground,boolean lava,boolean wall){
        Selection(BlockPos target,BlockHitResult hit,boolean ground,boolean lava){this(target,hit,ground,lava,false);}
        Selection(BlockPos target,BlockHitResult hit,boolean ground){this(target,hit,ground,false);}
    }
    private record Plan(long id,int action,Aim aim,Selection selection,int slot,String item,int count,boolean creative,String expectedState,
                        GameplayBlockTools.Change edit,BlockPos breakMate,GameplayChests.Change chestChange,long at){}
    private record Intent(Plan plan,long dispatchedAt,boolean sendingPlacement){
        Intent(Plan plan,long dispatchedAt){this(plan,dispatchedAt,false);}
    }
    private record Observation(long at,long utc,long planId,boolean admitted,String reason,String targetState,long confirmed,Map<GameplayBlocksLedger.Cell,String> cells){}
    private final GameplayWorld save;private volatile GroundSurface surface;private final HudInputProtocol.Identity identity;
    private final GameplayBlocksLedger ledger;private final GameplayBlocksFiles files;
    private final Map<GameplayBlocksLedger.Cell,String> serverCells=new TreeMap<>();
    // Server thread only. Cache immutable state traits, never a position,
    // chunk or shape. The supporting face is still checked on every tick.
    private record StateInfo(String name,boolean supported,boolean requiresBlockEntity,
                             boolean wire,boolean signalGate){}
    private final java.util.IdentityHashMap<BlockState,StateInfo> stateNames=new java.util.IdentityHashMap<>();
    private StateInfo serverInfo(BlockState state){
        var info=stateNames.get(state);
        if(info!=null)return info;
        String name=stateName(state);
        info=new StateInfo(name,worldBlocks?GameplayBlocksPalette.supportsState(name):state.isOf(Blocks.STONE),
                GameplayBlocksPalette.requiresBlockEntity(name),
                state.isOf(Blocks.REDSTONE_WIRE),signalGate(state));
        // Leave room for the occasional air/candidate state at full capacity.
        if(stateNames.size()>=2*ledger.capacity)stateNames.clear();
        stateNames.put(state,info);
        return info;
    }
    private final Map<GameplayBlocksLedger.Cell,BlockEntity> serverBlockEntities=new HashMap<>();
    private final Set<GameplayBlocksLedger.Cell> unloadedCells=new HashSet<>();
    private volatile GameplayMinerals minerals;
    private volatile GameplayWildlife wildlife;
    private volatile GameplayEncounters encounters;
    private volatile GameplayDeposits deposits;
    private volatile GameplayBuildIndex build;
    private void publishBuild(){
        if(!GameplayBlocksLedger.validPairs(serverCells))throw new IllegalStateException("Unpaired server door, bed, chest, tall plant or piston");
        build=new GameplayBuildIndex(serverCells);
    }
    // Yarn 1.21.1+build.3 ClientChunkManager.getChunk(II,ChunkStatus,Z)
    // checks the loaded ring and exact coordinates. false returns null on
    // a miss (bytecode 43-54), without substituting the empty chunk.
    private final GameplayRenderStates<ClientChunkManager,WorldChunk,BlockState> rendered=new GameplayRenderStates<>(
        (chunks,x,z)->chunks.getChunk(x,z,ChunkStatus.FULL,false),
        WorldChunk::getBlockState,GameplayBlocks::stateName,
        state->state.isOf(Blocks.MOVING_PISTON),GameplayRenderStates::pushed);
    private final boolean worldBlocks;
    private final GameplayCameraCollision cameraCollision=new GameplayCameraCollision();
    private final HashMap<BlockPos,VoxelShape> cameraShapes=new HashMap<>();
    private long cameraRevision=-1;
    private final GameplayFoodUse foodUse=new GameplayFoodUse();
    private final GameplayShieldUse shieldUse=new GameplayShieldUse();
    private final GameplayMobActions mobs=new GameplayMobActions();
    private final GameplayDecorations decorations=new GameplayDecorations();
    private final GameplayCartActions carts=new GameplayCartActions();
    private final GameplayBoatActions boats=new GameplayBoatActions();
    private boolean equipmentPress;
    private long endedAttackAt,finalStrikeAt,swungPlan;
    private long bedUses,bedSpawnRequest,signUses,signPlan;
    private net.minecraft.item.Item signItem;
    private int signUsedBefore;
    private long finalStrikes,partialReleases;
    private long equipmentUses,equipmentRefusals,pearlUses,pearlRefusals,throwUses,throwRefusals;
    private long rodCasts,rodRetrievals,rodRefusals;
    private final GameplayRangedUse rangedUse=new GameplayRangedUse();
    private final GameplayRocketUse rocketUse=new GameplayRocketUse();
    private final GameplayTnt tnt;
    private final GameplayBlockGravity gravity;
    private final GameplayMeadowGrowth meadowGrowth;
    private long reservedPlacement; // integrated server only, scoped to the current plan
    private final AtomicReference<Intent> intent=new AtomicReference<>();private final AtomicReference<Observation> observation=new AtomicReference<>();
    private final AtomicReference<String> failure=new AtomicReference<>();
    private volatile MinecraftServer server;private Object clientWorld,clientPlayer,serverWorld,serverPlayer;
    private volatile UUID playerId;private volatile boolean serverInitialized,closing,serverClosed;private volatile long closeAt;
    private volatile long serverRespawns,clientRespawns;
    private Aim aim;private Plan pending;private boolean actions,ready,left,right,missedPress,dispatched,finalStrike;
    private long airSwings;
    private long ids,serverSequence,revision,confirmed,dispatchedAt,lastDispatch,places,breaks,rejections,cancellations,groundPlaces,wallPlaces,survivalBreaks,survivalPreservedTicks,craftingOpens,furnaceOpens,brewingOpens,hopperOpens,dropperOpens,chestOpens,doubleChestOpens,enderChestOpens,shulkerOpens,barrelOpens,enchantingOpens,anvilOpens,grindstoneOpens,stonecutterOpens,smithingOpens,tntIgnitions;
    private String lastResult="starting";
    private long buttonPresses,leverToggles,wireToggles,repeaterAdjustments,comparatorToggles,gateToggles,trapdoorToggles,doorToggles;
    private final GameplayInputTiming queueToDispatch=new GameplayInputTiming(),queueToConfirmation=new GameplayInputTiming();
    private long lastPlacementHintAt,earlyActions;
    private final GameplayInputTiming queueToWorldFrame=new GameplayInputTiming();
    private Plan waitingForFrame;
    private volatile long confirmedPoweredPlacement;
    private long poweredPlacements;
    private String lastPlacementHint;

    public GameplayBlocks(Path root,GameplayWorld save,GroundSurface surface,HudInputProtocol.Identity identity,Path evidenceDirectory)throws IOException {
        this(root,save,surface,identity,evidenceDirectory,false);
    }
    public GameplayBlocks(Path root,GameplayWorld save,GroundSurface surface,HudInputProtocol.Identity identity,Path evidenceDirectory,boolean worldBlocks)throws IOException {
        this.save=save;this.surface=surface;this.identity=identity;this.worldBlocks=worldBlocks;ledger=new GameplayBlocksLedger(save,surface,worldBlocks);
        serverCells.putAll(ledger.initialStates);publishBuild();revision=ledger.initialRevision;files=new GameplayBlocksFiles(root,evidenceDirectory,ledger,identity);
        meadowGrowth=new GameplayMeadowGrowth(serverCells,ledger);
        tnt=new GameplayTnt(this,save,surface);
        gravity=worldBlocks?new GameplayBlockGravity(this,save):null;
    }
    public void aim(Aim next){aim=next;}
    /** The client publishes durable, additive coverage. Existing plans stay inside its predecessor. */
    public void terrain(GroundSurface next){
        var before=surface;
        if(closing||next==null||!before.run().equals(next.run())||!before.sha256().equals(next.sha256())||
            before.centerX()!=next.centerX()||before.centerY()!=next.centerY()||before.centerZ()!=next.centerZ()||
            !(before instanceof GameplayTerrain old)||!(next instanceof GameplayTerrain grown)||(grown!=old&&!grown.isSuccessorOf(old))||
            build.states.keySet().stream().anyMatch(c->!GameplayBlocksLedger.allowed(next,c)))throw new IllegalArgumentException("Block terrain identity or owned coverage changed");
        ledger.surface=next;surface=next;tnt.terrain(next);
    }
    public boolean ready(){return ready&&!closing&&failure.get()==null;}
    boolean worldBlocksEnabled(){return worldBlocks;}
    public GameplayTnt tnt(){return tnt;}
    public GameplayBlockGravity gravity(){return gravity;}
    UUID tntPlayerId(){return playerId;}
    public boolean ownedWater(World world,BlockPos pos){
        if(world.isClient)return world==clientWorld&&MinecraftClient.getInstance().isOnThread()&&
                GameplayWater.state(build.states.get(cell(pos)));
        return world==serverWorld&&server!=null&&server.isOnThread()&&serverInitialized&&
                GameplayWater.state(serverCells.get(cell(pos)));
    }
    public BlockHitResult boatAim(World world,PlayerEntity p,RaycastContext.FluidHandling handling,Hand hand){
        if(!worldBlocks||world!=(world.isClient?clientWorld:serverWorld))return null;
        if(ready()&&hand==Hand.MAIN_HAND&&handling==RaycastContext.FluidHandling.ANY&&
                (world.isClient?MinecraftClient.getInstance().isOnThread()&&p==clientPlayer:
                        server!=null&&server.isOnThread()&&p==serverPlayer)){
            var approved=boats.verify(this,surface,world,p);
            if(approved!=null)return approved;
        }
        return BlockHitResult.createMissed(p.getEyePos(),Direction.UP,p.getBlockPos());
    }
    boolean tntClientOwned(BlockPos position){return GameplayBlocksPalette.tntState(build.states.get(cell(position)));}
    boolean tntOwnedCell(World source,BlockPos position){return tntOwnedCell(source,position,true);}
    boolean tntOwnedCell(World source,BlockPos position,boolean onlyTnt){
        if(server==null||!server.isOnThread()||source!=serverWorld||!serverInitialized)return false;
        var state=serverCells.get(cell(position));if(state!=null)return !onlyTnt||GameplayBlocksPalette.tntState(state);
        var request=intent.get();
        if(!onlyTnt||request==null)return false;
        var plan=request.plan();
        return pendingTntPlacement(request.sendingPlacement(),request.dispatchedAt(),plan.action(),plan.expectedState(),plan.selection().target(),position);
    }
    static boolean pendingTntPlacement(boolean sending,long dispatchedAt,int action,String expected,BlockPos target,BlockPos position){
        return (sending||dispatchedAt>0)&&action==1&&target.equals(position)&&GameplayBlocksPalette.tntState(expected);
    }
    UUID tntIgniter(World source,BlockPos position,net.minecraft.entity.LivingEntity igniter){
        if(!tntOwnedCell(source,position))return null;
        if(igniter==serverPlayer&&igniter!=null)return igniter.getUuid();
        return null;
    }
    /** Explicit same-world replacement, called only from the owned AFTER_RESPAWN coordinator. */
    public void serverRespawn(ServerPlayerEntity oldPlayer,ServerPlayerEntity newPlayer){
        if(server==null||!server.isOnThread()||closing||!serverInitialized||oldPlayer!=serverPlayer||oldPlayer==newPlayer||
                oldPlayer==null||newPlayer==null||oldPlayer.isAlive()||!newPlayer.isAlive()||oldPlayer.getServer()!=server||newPlayer.getServer()!=server||
                oldPlayer.getWorld()!=serverWorld||newPlayer.getWorld()!=serverWorld||!oldPlayer.getUuid().equals(playerId)||!newPlayer.getUuid().equals(playerId)||
                oldPlayer.networkHandler!=newPlayer.networkHandler||serverRespawns!=clientRespawns)
            throw new IllegalStateException("Block respawn ownership changed");
        intent.set(null);boats.reset();observation.set(null);serverPlayer=newPlayer;serverRespawns++;
        rangedUse.observe(newPlayer); // Never admit a slot snapshot from the previous life.
    }
    /** Does not reload the ledger or reinstall terrain/furnaces. No old action crosses replacement. */
    public void clientRespawn(MinecraftClient client,ClientPlayerEntity oldPlayer){
        if(!client.isOnThread()||closing||oldPlayer!=clientPlayer||oldPlayer==client.player||oldPlayer==null||oldPlayer.isAlive()||
                client.player==null||!client.player.isAlive()||client.world!=clientWorld||client.getServer()!=server||!client.isIntegratedServerRunning()||
                oldPlayer.getWorld()!=clientWorld||client.player.getWorld()!=clientWorld||!oldPlayer.getUuid().equals(playerId)||!client.player.getUuid().equals(playerId)||
                serverRespawns!=clientRespawns+1)throw new IllegalStateException("Block client respawn ownership changed");
        suspendItems(client);actions=false;left=false;right=false;missedPress=false;aim=null;pending=null;intent.set(null);dispatched=false;finalStrike=false;
        ready=false;clientPlayer=client.player;clientRespawns=serverRespawns;lastResult="respawn_rebound";
    }
    public String encounters(ServerPlayerEntity player,Boolean enabled){
        if(server==null||!server.isOnThread()||serverPlayer!=player||player.getWorld()!=serverWorld||!ready())
            throw new IllegalStateException("Encounter settings require the owning server");
        return encounters==null?"Use Play-Survival to start a world with night encounters.":encounters.configure(enabled);
    }
    public String survey(ServerPlayerEntity player,String kind){
        if(server==null||!server.isOnThread()||serverPlayer!=player||player.getWorld()!=serverWorld||!ready())
            throw new IllegalStateException("Survey requires the owning server");
        var world=player.getServerWorld();
        return GameplayMineralSurvey.find(serverCells,player.getX(),player.getY(),player.getZ(),kind,(c,name)->
                GameplayChunks.loaded(world,c.pos())&&name.equals(state(world,c.pos())));
    }
    public int ownedCount(){return build.states.size();}
    public Set<BlockPos> ownedBlocks(){
        var snapshot=build.states;
        if(snapshot.isEmpty())return Set.of();
        var result=new ArrayList<BlockPos>(snapshot.size());
        for(var c:snapshot.keySet())result.add(pos(c));
        return Set.copyOf(result);
    }
    /** Render-thread snapshot: never invent state from a palette or expose predicted unconfirmed blocks. */
    public Map<BlockPos,BlockState> ownedBlockStates(MinecraftClient client){
        if(!ready()||client.world!=clientWorld||client.player!=clientPlayer||!client.isOnThread())return Map.of();
        return rendered.snapshot(build.states,client.world.getChunkManager());
    }
    /** The client-only pending field is not safe to read from the server. */
    public boolean cameraActionPending(){return intent.get()!=null;}
    /** The pose publisher reads this after block reconciliation and on accepted
     * movement. Re-read every nearby shape, including during the early pass. */
    public GameplayCameraCollision.Snapshot cameraCollision(MinecraftServer source,ServerPlayerEntity player){
        if(source==null||!source.isOnThread())throw new IllegalStateException("Camera collision requires server thread");
        if(!worldBlocks||closing||serverClosed||!serverInitialized||source!=server||source.getOverworld()!=serverWorld||
                player==null||player!=serverPlayer||player.getWorld()!=serverWorld)return cameraCollision.unavailable();
        // Reuse the map's nodes on static builds. Every near shape is still
        // queried on this tick, even if its block state did not change.
        if(cameraRevision!=revision){cameraShapes.clear();cameraRevision=revision;}
        var world=source.getOverworld();var context=ShapeContext.of(player);
        double x=player.getX(),y=player.getY(),z=player.getZ();
        if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z))return cameraCollision.unavailable();
        // Drop departures even when their entire chunk is now distant.
        cameraShapes.keySet().removeIf(p->!nearCamera(p,x,y,z));
        for(var group:build.chunks){
            if(!group.near(x,z,16))continue;
            var chunk=loadedChunk(world,group);
            for(var entry:group.entries()){
                var position=pos(entry.getKey());
                if(!nearCamera(position,x,y,z))continue;
                if(chunk==null||unloadedCells.contains(entry.getKey()))return cameraCollision.unavailable();
                var state=chunk.getBlockState(position);
                var held=GameplayPistons.payload(world,position,state);
                if(held==null)return cameraCollision.unavailable();
                var info=serverInfo(held);
                if(!GameplayCane.agrees(info.name,entry.getValue())||!info.supported)return cameraCollision.unavailable();
                cameraShapes.put(position,state.getCameraCollisionShape(world,position,context));
            }
        }
        return surface instanceof GameplayTerrain?cameraCollision.capture(cameraShapes,x,z):cameraCollision.capture(cameraShapes);
    }
    // Keep the full 16 m horizontal margin and a wider height band for a
    // falling player. The 2.5 m KCD camera remains well inside both.
    static boolean nearCamera(BlockPos p,double x,double y,double z){
        return Math.abs(p.getX()+.5-x)<=16&&Math.abs(p.getZ()+.5-z)<=16&&Math.abs(p.getY()+.5-y)<=32;
    }
    /** Read the vanilla stage only for a dispatched, held Survival strike
     * at the same block that passed this frame's normal selection checks. */
    public int miningStage(MinecraftClient client,BlockHitResult hover){
        if(hover==null||!client.isOnThread()||!actions||!left||!dispatched||finalStrike||
                pending==null||pending.action()!=0||pending.creative()||client.interactionManager==null||
                !pending.selection().target().equals(hover.getBlockPos())||
                !client.interactionManager.isBreakingBlock())return -1;
        // Yarn 1.21.1+build.3 ClientPlayerInteractionManager.getBlockBreakingProgress
        // offsets 0..22 converts currentBreakingProgress into the overlay index.
        int stage=client.interactionManager.getBlockBreakingProgress();
        return stage>=0&&stage<10?stage:-1;
    }
    public BlockHitResult pickTarget(MinecraftClient client,GameplayCombat combat){
        return hoveredBlock(client,aim,combat);
    }
    public BlockHitResult hoveredBlock(MinecraftClient client,Aim ray,GameplayCombat combat){
        var hit=hoveredBlock(client,ray);
        return hit!=null&&combat!=null&&combat.aimedTargetDistance(client,ray)>=0?null:hit;
    }
    /** Read-only render selection, with the same reach, shape and obstruction checks as mining. */
    public BlockHitResult hoveredBlock(MinecraftClient client,Aim ray){
        if(!ready()||!actions||ray==null||!client.isOnThread()||client.world!=clientWorld||client.player!=clientPlayer||
            client.getServer()!=server||!client.isIntegratedServerRunning()||client.currentScreen!=null||client.getOverlay()!=null||client.isPaused())return null;
        var observed=observation.get();long now=System.nanoTime();
        if(observed==null||now<observed.at()||now-observed.at()>250_000_000L)return null;
        var confirmed=build.states;
        if(confirmed.isEmpty()||!ray.obstructionKnown())return null;
        try{
            var selected=select(client.world,client.player,ray,HOVER,confirmed.keySet());
            if(selected==null)return null;
            if(worldBlocks&&GameplayMobActions.target(client.world,client.player,surface,ray,
                    selected.hit().getPos().distanceTo(ray.origin()))!=null)return null;
            return GameplayCane.agrees(rendered.name(client.world.getBlockState(selected.target())),confirmed.get(cell(selected.target())))?selected.hit():null;
        }catch(IllegalArgumentException rejected){return null;}
    }
    private void check(){if(files.failure()!=null)failure.compareAndSet(null,files.failure());if(tnt.failure()!=null)failure.compareAndSet(null,tnt.failure());if(failure.get()!=null)throw new IllegalStateException(failure.get());}
    public void tick(MinecraftClient client,boolean enabled){
        if(closing)return;check();if(client.world==null||client.player==null||client.getServer()==null||client.interactionManager==null)return;
        if(clientWorld==null){if(!client.isOnThread()||client.world.getRegistryKey()!=World.OVERWORLD||!client.isIntegratedServerRunning())throw new IllegalStateException("Block controller requires owned overworld");
            clientWorld=client.world;clientPlayer=client.player;playerId=client.player.getUuid();if(server!=null&&server!=client.getServer())throw new IllegalStateException("Block server changed");server=client.getServer();}
        requireClient(client);tnt.client(client);long now=System.nanoTime();var observed=observation.get();
        ready=serverInitialized&&observed!=null&&now-observed.at()<250_000_000L;
        actions=allowInput(client,enabled);
        if(!actions)suspend(client);
        if(pending!=null){
            if(!dispatched){
                if(!actions||(!left&&pending.action()==0&&!pending.creative()))finish(client,"cancelled_before_dispatch",false);
                else if(observed!=null&&observed.planId()==pending.id()&&now-observed.at()<=250_000_000L){
                    if(!observed.admitted())finish(client,observed.reason(),false);else dispatch(client,now);
                }
            }else{
                confirmIfReady(client,observed,now);
                if(pending!=null&&pending.action()==0&&!pending.creative()&&!finalStrike){
                    if(!actions||!left||!sameCurrentTarget(client,pending))releaseMining(client);
                    else{
                        // Yarn 1.21.1+build.3 MinecraftClient.handleBlockBreaking
                        // 91..114. This input path bypasses the vanilla key loop.
                        var target=pending.selection().target();var face=pending.selection().hit().getSide();
                        if(client.interactionManager.updateBlockBreakingProgress(target,face)){
                            client.particleManager.addBlockBreakingParticles(target,face);
                            client.player.swingHand(Hand.MAIN_HAND);
                        }
                        checkFinalStrike(client);
                    }
                }
            }
            if(pending!=null&&actionExpired(pending.action()==0&&!pending.creative(),pending.at(),finalStrike,finalStrikeAt,now))
                finish(client,"vanilla_rejected_or_cancelled",false);
        }
        foodUse.tick(client,actions&&pending==null);
        boolean fresh=actions&&pending==null&&freshClientOwner(client);
        rangedUse.tick(client,fresh);
        shieldUse.tick(client,fresh);
        if(actions&&pending==null&&now-lastDispatch>=250_000_000L){
            if(left){
                // A long Survival break can finish after the repeat interval.
                // Never mine through it in the confirmation tick using the
                // pre-break ray. A new press still dispatches immediately.
                if(!missedPress&&aim!=null&&aim.observedAtNanos()>endedAttackAt&&
                        (!worldBlocks||hoveredBlock(client,aim)!=null))queue(client,0,null);
            }else if(right)queue(client,1,null);
        }
    }
    public void event(MinecraftClient client,HudInputProtocol.Event event){event(client,event,null);}
    public void event(MinecraftClient client,HudInputProtocol.Event event,GameplayCombat combat){
        if(event.kind()!=7&&event.kind()!=8)throw new IllegalArgumentException("Expected world button edge");if(event.code()<0||event.code()>1)throw new IllegalArgumentException("World button");
        if(closing)return;boolean down=event.kind()==7;
        if(event.code()==1&&equipmentPress){
            if(!down)equipmentPress=false;
            return;
        }
        if(down&&event.code()==0){
            // MinecraftClient.handleInputEvents 589..682 drains attacks during
            // item use. An air click must not release a bow or interrupt food.
            if(GameplayShieldUse.using(client)||worldBlocks&&(left||client.player==null||
                    client.player.isUsingItem()||client.player.isUsingRiptide()))return;
        }
        if(worldBlocks&&down&&mobPress(client,event.code()==0,combat))return;
        // Vanilla block use precedes item use unless sneaking with a held item.
        // Valid switch and workstation hits take priority even while holding food.
        boolean blockPress=down&&event.code()==1&&actions&&pending==null&&!left&&blockUseTarget(client);
        if(!blockPress&&down&&event.code()==1&&actions&&pending==null&&!left&&(ediblePlantTarget(client)||toolBeforeOffhand(client)))
            blockPress=true;
        if(!blockPress&&event.code()==1){
            boolean allowed=actions&&pending==null&&!left&&freshClientOwner(client);
            // FireworkRocketItem.use returns PASS outside a glide. A main-hand
            // firework used in air can feed an offhand crossbow. Do not take a
            // rocket away from a block interaction or a flight boost.
            boolean ammunition=down&&allowed&&client.player.getMainHandStack().isOf(Items.FIREWORK_ROCKET)&&
                    GameplayRangedUse.offhandCandidate(client.player)&&GameplayRangedUse.enabled()&&pickTarget(client,combat)==null;
            if((!ammunition&&rocketUse.event(client,event,allowed))||foodUse.event(client,event,allowed)||
                    rangedUse.event(client,event,allowed)||shieldUse.event(client,event,allowed)||
                    (down&&instantItem(client,allowed))){
                right=false;return;
            }
        }
        if(blockPress){suspendItems(client);}
        var press=worldBlocks&&down&&event.code()==0&&!right&&!equipmentPress&&
                (combat==null||combat.ready())?event:null;
        if(down&&event.code()==0){suspendItems(client);}
        if(event.code()==0){left=down;missedPress=false;}else right=down;
        if(down&&actions&&pending==null)queue(client,event.code(),press);
        if(!down&&event.code()==0)releaseMining(client);
    }
    private boolean mobPress(MinecraftClient c,boolean attack,GameplayCombat combat){
        boolean boat=!attack&&c.player!=null&&c.player.getMainHandStack().getItem() instanceof net.minecraft.item.BoatItem;
        boolean cart=!attack&&c.player!=null&&GameplayCartActions.type(c.player.getMainHandStack())!=null;
        boolean display=!attack&&c.player!=null&&GameplayDecorations.item(c.player.getMainHandStack());
        boolean egg=!attack&&c.player!=null&&c.player.getMainHandStack().getItem() instanceof net.minecraft.item.SpawnEggItem;
        if(!actions||pending!=null||left||!freshClientOwner(c)||c.interactionManager==null||
                c.currentScreen!=null||c.getOverlay()!=null||c.isPaused()||!c.player.isAlive()||c.player.isSpectator()||
                c.player.currentScreenHandler!=c.player.playerScreenHandler)
            return boat?boats.refuse("not_ready"):display?decorations.refuse("not_ready"):cart?carts.refuse("not_ready"):egg&&mobs.refuse("not_ready");
        var hit=GameplayMobActions.target(c.world,c.player,surface,aim,-1);
        if(hit!=null){
            if(!attack&&combat!=null&&combat.aimedTargetDistance(c,aim)>=0)return mobs.refuse("actor_in_front");
            if(attack)suspendItems(c);
            if(GameplayDecorations.entity(hit.getEntity()))return decorations.interact(c,hit,attack);
            if(display)return decorations.refuse("mob_in_front");
            if(hit.getEntity() instanceof net.minecraft.entity.vehicle.BoatEntity hull)return boats.interact(c,hull,attack);
            if(boat)return boats.refuse("entity_in_front");
            if(GameplayCartActions.supported(hit.getEntity()))return carts.interact(c,hit.getEntity(),attack);
            return cart?carts.refuse("mob_in_front"):mobs.interact(c,hit,attack);
        }
        if(!attack&&mobs.canHitch(c.player)&&mobs.hitch(c,pickTarget(c,combat)))return true;
        if(boat&&!blockUseTarget(c)){
            if(combat!=null&&aim!=null&&combat.aimedTargetDistance(c,aim)>=0)return boats.refuse("actor_in_front");
            return boats.place(c,this,surface,aim);
        }
        if(cart&&!blockUseTarget(c))return carts.place(c,surface,pickTarget(c,combat));
        if(!(egg||display)||blockUseTarget(c))return false;
        if(display){
            if(aim==null||c.player.isUsingItem())return decorations.refuse("no_target");
            if(combat!=null&&combat.aimedTargetDistance(c,aim)>=0)return decorations.refuse("actor_in_front");
            Selection support;
            try{support=select(c.world,c.player,aim,1,build.states.keySet());}
            catch(IllegalArgumentException rejected){return decorations.refuse(rejected.getMessage());}
            return decorations.place(c,surface,support.hit(),support.ground());
        }
        if(aim==null||c.player.isUsingItem())return mobs.refuse("no_egg_target");
        if(combat!=null&&combat.aimedTargetDistance(c,aim)>=0)return mobs.refuse("actor_in_front");
        Selection chosen;
        try{chosen=select(c.world,c.player,aim,1,build.states.keySet());}
        catch(IllegalArgumentException rejected){return mobs.refuse(rejected.getMessage());}
        return mobs.spawn(c,surface,chosen.hit());
    }
    /** Yarn 1.21.1 ArmorItem.use and ElytraItem.use call Equipment.equipAndSwap.
     * Let the vanilla use packet enforce slots, binding and item components.
     * Holding the same button cannot immediately swap the old item back. */
    private boolean instantItem(MinecraftClient c,boolean allowed){
        if(!worldBlocks||c.player==null)return false;
        var stack=c.player.getMainHandStack();
        // EnderPearlItem.use (1.21.1+build.3, 0..137) owns cooldown,
        // sound, projectile creation, usage stat and Survival decrement.
        boolean pearl=stack.isOf(Items.ENDER_PEARL),throwable=GameplayThrows.usable(stack);
        // Yarn 1.21.1+build.3 FishingRodItem.use 8..90 reels the current
        // hook. 99..215 spawns it on the server using the actual rod.
        boolean rod=stack.isOf(Items.FISHING_ROD);
        if(stack.isEmpty()||!(rod||throwable||stack.isOf(Items.ELYTRA)||
                stack.getItem() instanceof ArmorItem armor&&armor.getSlotType()!=EquipmentSlot.BODY))return false;
        equipmentPress=true;
        if(!allowed||c.interactionManager==null||!c.player.isAlive()||c.player.isSpectator()||c.player.isUsingItem()||
                c.currentScreen!=null||c.getOverlay()!=null||c.isPaused()||
                throwable&&(!GameplayProjectiles.readyForDraw(c)||
                c.player.getItemCooldownManager().isCoolingDown(stack.getItem()))){
            if(rod)rodRefusals++;else if(pearl)pearlRefusals++;else if(throwable)throwRefusals++;else equipmentRefusals++;
            return true;
        }
        if(throwable){
            var v=c.player.getMovement();
            boolean supported=GameplayThrows.supportedContents(stack);
            if(!supported||!GameplayThrows.allowedMotion(c.player.isOnGround()?new Vec3d(v.x,0,v.z):v)){
                c.player.sendMessage(Text.literal(supported?"Slow down before throwing.":"That splash potion is not supported."),true);
                if(pearl)pearlRefusals++;else throwRefusals++;
                return true;
            }
        }
        var hook=rod?c.player.fishHook:null;
        if(rod&&(c.player.getItemCooldownManager().isCoolingDown(stack.getItem())||
                hook!=null&&(hook.isRemoved()||hook.getWorld()!=c.world||hook.getPlayerOwner()!=c.player||
                        c.world.getEntityById(hook.getId())!=hook))){
            rodRefusals++;return true;
        }
        var result=GameplayItemUse.interact(c,Hand.MAIN_HAND);
        if(rod){
            if(!result.isAccepted())rodRefusals++;
            else if(hook==null)rodCasts++;else rodRetrievals++;
        }else if(pearl){if(result.isAccepted())pearlUses++;else pearlRefusals++;}
        else if(throwable){if(result.isAccepted())throwUses++;else throwRefusals++;}
        else if(result.isAccepted())equipmentUses++;else equipmentRefusals++;
        return true;
    }
    private void suspendItems(MinecraftClient client){
        equipmentPress=false;
        foodUse.suspend(client);rangedUse.suspend(client);rocketUse.suspend();shieldUse.suspend(client);
    }
    public boolean itemKeyReady(MinecraftClient client){
        return worldBlocks&&actions&&pending==null&&!left&&!right&&!equipmentPress&&freshClientOwner(client);
    }
    public boolean hasPendingAction(){return pending!=null;}
    public void suspend(MinecraftClient client){
        actions=false;left=false;right=false;missedPress=false;suspendItems(client);releaseMining(client);
    }
    /** Do not dispatch a queued click across a focus change. An already sent
     * placement or final strike must still reconcile with the server ledger. */
    public void pauseInput(MinecraftClient client){
        suspend(client);
        if(pending!=null&&!dispatched)finish(client,"cancelled_before_dispatch",false);
    }
    /** A render-frame press may arrive before the next client tick. Restore
     * only admission, never a held action, mining progress or a queued click. */
    public void resumeInput(MinecraftClient client){
        actions=freshClientOwner(client)&&client.interactionManager!=null&&!client.player.isSpectator()&&
                client.player.currentScreenHandler==client.player.playerScreenHandler&&
                client.player.currentScreenHandler.getCursorStack().isEmpty()&&
                allowInput(client,dev.minecome.hud.GameplaySession.freshBlockInput(client,this));
    }
    private boolean allowInput(MinecraftClient client,boolean enabled){
        return allowInput(ready(),enabled,client.player.isAlive(),client.currentScreen!=null,client.getOverlay()!=null,client.isPaused());
    }
    static boolean allowInput(boolean ready,boolean enabled,boolean alive,boolean screen,boolean overlay,boolean paused){
        return ready&&enabled&&alive&&!screen&&!overlay&&!paused;
    }
    /** Recheck ownership before vanilla continues an active item. */
    public void beforeTick(MinecraftClient client,boolean enabled){boolean allowed=enabled&&actions&&pending==null&&freshClientOwner(client);foodUse.tick(client,allowed);rangedUse.tick(client,allowed);shieldUse.tick(client,allowed);}
    public boolean interceptVanillaItemStop(MinecraftClient client,boolean authorityFresh){boolean allowed=authorityFresh&&actions&&pending==null&&freshClientOwner(client);return rangedUse.interceptVanillaStop(client,allowed)||shieldUse.preserve(client,allowed)||foodUse.preserve(client,allowed);}
    private boolean freshClientOwner(MinecraftClient client){
        if(closing||!ready()||!client.isOnThread()||client.world!=clientWorld||client.player!=clientPlayer||client.getServer()!=server||!client.isIntegratedServerRunning())return false;
        var observed=observation.get();long now=System.nanoTime();return observed!=null&&now>=observed.at()&&now-observed.at()<=250_000_000L;
    }
    // Keep transient aim races and empty-hand clicks silent. The player can
    // act on these specific refusals without having to inspect a log.
    static String placementHint(String reason){
        if(reason==null)return null;
        return switch(reason){
            case "solid_bucket_face_required" -> "Use a solid face or a dry slab, stair, wall, pane, bar or fence.";
            case "water_source_required" -> "Collect water or lava from a source block.";
            case "clear_water_cell_required" -> "Pour into clear space above the ground.";
            case "plant_requires_soil" -> "Plant on a Minecraft dirt or grass block.";
            case "plant_needs_space" -> "Clear both spaces for a tall plant.";
            case "clear_tall_plant" -> "Break the tall plant first.";
            case "sapling_requires_dirt" -> "Plant saplings on a Minecraft dirt block.";
            case "tree_space_required" -> "Leave clear space above and around the sapling.";
            case "bed_too_far" -> "Move closer to set your respawn point.";
            case "bed_obstructed" -> "Clear the space above both halves of the bed.";
            case "bed_not_loaded" -> "Wait for both halves of the bed to load.";
            case "bed_space_blocked" -> "A bed needs two clear spaces.";
            case "bed_needs_support" -> "Place both ends of the bed on level ground or solid blocks.";
            case "door_headroom_blocked" -> "A door needs two clear blocks of height.";
            case "door_requires_support" -> "Place a door on solid ground or a Minecraft block.";
            case "block_capacity" -> "Build limit reached. Break a block to free a space.";
            case "unsupported_block_item" -> "MineCome cannot place this block yet.";
            case "unsupported_placement_state" -> "Try a different orientation or support.";
            case "wire_requires_owned_solid_support" -> "Place redstone dust on a solid Minecraft block.";
            case "comparator_requires_owned_support" -> "Place the comparator on a solid Minecraft block.";
            case "repeater_requires_owned_support" -> "Place the repeater on a solid Minecraft block.";
            case "scaffold_support" -> "Extend scaffolding from a supported piece or place it on the ground.";
            case "sign_requires_support" -> "Place the sign on the ground or against a solid Minecraft block.";
            case "light_requires_support" -> "Use the ground or a solid face for this light.";
            case "chest_lid_blocked" -> "Clear the space above the chest.";
            case "chest_partner_unavailable" -> "Wait for the other chest to load.";
            case "ladder_requires_support" -> "Attach a ladder to the side of a solid block.";
            case "unowned_floor_support" -> "Place this on the ground or on a solid block.";
            case "unowned_switch_support" -> "Mount this switch on a solid block or the ground.";
            case "terrain_covers_placement" -> "The ground covers that spot. Aim higher.";
            case "terrain_hit_outside_capture", "outside_build_coverage_or_reach" -> "Move closer or wait for the ground to load.";
            case "wall_angle" -> "Face the wall more directly.";
            case "wall_cube_required" -> "Place a full block against the wall first.";
            case "occupied_target" -> "That space is occupied.";
            case "vanilla_placement_collision" -> "Check the support and leave room for the block.";
            default -> null;
        };
    }
    private void placementRejected(MinecraftClient client,String reason){
        if(!worldBlocks||client.currentScreen!=null||client.player==null||
                !("chest_lid_blocked".equals(reason)||reason!=null&&reason.startsWith("bed_")||client.player.getMainHandStack().getItem() instanceof BlockItem))return;
        var message=placementHint(reason);
        if(message==null)return;
        long now=System.nanoTime();
        if(message.equals(lastPlacementHint)&&now-lastPlacementHintAt<1_500_000_000L)return;
        lastPlacementHintAt=now;lastPlacementHint=message;
        client.player.sendMessage(Text.literal(message),true);
    }
    // Pinned Yarn 1.21.1+build.3 MinecraftClient.doAttack 0..9,46..84,
    // 215..245. With no attackable target a known KCD wall or ground hit is a
    // Minecraft MISS. ClientPlayerEntity.swingHand 0..20 sends only the swing.
    // Vanilla owns the countdown and release (tick 366..380, handleBlockBreaking 0..13).
    static int missCooldown(HudInputProtocol.Event press,Aim ray,long utc,long now,int cooldown,boolean limited){
        if(press==null||press.kind()!=7||press.code()!=0||cooldown>0||ray==null||
                !ray.fresh(utc,now)||!ray.obstructionKnown())return -1;
        try{HudInputProtocol.validateEvent(press,utc,true,true,true);}
        catch(IllegalArgumentException invalid){return -1;}
        return limited?10:0;
    }
    private int swingCooldown(MinecraftClient client,HudInputProtocol.Event press,Aim ray){
        if(press==null||!freshClientOwner(client)||!dev.minecome.hud.GameplaySession.freshBlockInput(client,this)||
                client.interactionManager==null||client.currentScreen!=null||client.getOverlay()!=null||client.isPaused())return -1;
        var player=client.player;
        if(!player.isAlive()||player.isSpectator()||player.isRiding()||player.isUsingItem()||player.isUsingRiptide()||
                player.currentScreenHandler!=player.playerScreenHandler||
                !player.getMainHandStack().isItemEnabled(client.world.getEnabledFeatures()))return -1;
        return missCooldown(press,ray,System.currentTimeMillis(),System.nanoTime(),client.attackCooldown,
                client.interactionManager.hasLimitedAttackSpeed());
    }
    private boolean swingAtMiss(MinecraftClient client,HudInputProtocol.Event press,Aim ray){
        int cooldown=swingCooldown(client,press,ray);
        if(cooldown<0)return false;
        var player=client.player;
        if(cooldown>0)client.attackCooldown=cooldown;
        player.resetLastAttackedTicks();
        player.swingHand(Hand.MAIN_HAND);airSwings++;return true;
    }
    private void queue(MinecraftClient client,int action,HudInputProtocol.Event press){
        var current=aim;long now=System.nanoTime();lastDispatch=now;if(current==null||!current.fresh(System.currentTimeMillis(),now)){rejections++;lastResult="aim_stale";return;}
        try{
            if(action==1&&blockUseTarget(client))action=BLOCK_USE;
            else if(action==1&&tntTarget(client))action=TNT_IGNITE;
            else if(action==1&&worldBlocks&&bucketAction(client.player)!=0)action=bucketAction(client.player);
            else if(action==1&&worldBlocks&&(farmTool(client.player)||blockTool(client.player)!=null))action=ITEM_USE;
            var snapshot=build.states;
            var selected=select(client.world,client.player,current,action,snapshot.keySet(),press!=null);
            if(selected==null){
                // Consume the whole press before a held repeat can mine a
                // different target. No block intent, attack packet or damage.
                missedPress=true;
                if(swingAtMiss(client,press,current))lastResult="air_swing";
                else{rejections++;lastResult="no_owned_block_hit";}
                return;
            }
            if(action==BLOCK_USE&&!chestLidClear(client.world,selected.target()))
                throw new IllegalArgumentException("chest_lid_blocked");
            int reserved=gravity==null?0:gravity.visible().size();
            boolean paired=client.player.getMainHandStack().getItem() instanceof BlockItem item&&
                    (item.getBlock() instanceof DoorBlock||item.getBlock() instanceof BedBlock||item.getBlock() instanceof net.minecraft.block.TallPlantBlock);
            if((action==1||action==POUR)&&!snapshot.containsKey(cell(selected.target()))&&!hasBuildingRoom(ledger.capacity,snapshot.size(),reserved,paired?2:1)){
                rejections++;lastResult="block_capacity";placementRejected(client,lastResult);return;
            }
            var expected=action==1?placementState(client.player,selected):
                    (action==BLOCK_USE||action==ITEM_USE)?state(client.world,selected.target()):
                    fluidResult(client.world,selected,action);
            if(action==BLOCK_USE&&GameplayBeds.supported(expected)){
                right=false;
                GameplayBedAccess.checkUse(client.player,selected.target(),expected);
            }
            // ButtonBlock.onUse consumes an already-powered click without
            // extending the pulse. Never dispatch an adjacent placement here.
            if(action==BLOCK_USE&&GameplayBlocksPalette.buttonState(expected)&&client.world.getBlockState(selected.target()).get(ButtonBlock.POWERED)){
                lastResult="button_already_pressed";return;
            }
            int slot=client.player.getInventory().selectedSlot;var stack=client.player.getInventory().getStack(slot);
            pending=new Plan(++ids,action,current,selected,slot,Registries.ITEM.getId(stack.getItem()).toString(),stack.getCount(),client.player.isCreative(),expected,
                    action==ITEM_USE?GameplayBlockTools.use(blockTool(client.player),expected):null,
                    breakMate(selected.target(),snapshot.get(cell(selected.target()))),
                    action==0||action==1?GameplayChests.change(selected.target(),action==0?snapshot.get(cell(selected.target())):expected,action==1):null,now);
            var request=new Intent(pending,0);
            dispatched=false;finalStrike=false;intent.set(request);lastResult="awaiting_server";
            // Animate a valid down edge even if the matching up edge arrives
            // before server admission. Only the packet and mining need the plan.
            if(action==0&&swingCooldown(client,press,current)>=0){
                swungPlan=pending.id();
                client.player.swingHand(Hand.MAIN_HAND);
            }
            if(worldBlocks)requestAdmission(client,request);
        }catch(IllegalArgumentException rejected){
            rejections++;lastResult=rejected.getMessage();
            if(action==1||action==ITEM_USE||bucket(action)||action==BLOCK_USE)placementRejected(client,lastResult);
        }
    }
    /** The same read-only preflight is used by the server tick and by an
     * immediate request on its own executor. Never simulate a tick, predict
     * a successful result or write the ledger from the early path. */
    private boolean admits(World world,ServerPlayerEntity player,Plan plan,String targetState){
        if(!sameStack(player,plan))return false;
        var selected=select(world,player,plan.aim(),plan.action(),serverCells.keySet());
        if(!same(selected,plan.selection())||!chestChangeReady(world,plan)||!fluidMatches(world,plan)||
           (plan.action()==1&&!GameplayBlocksPalette.samePlacementRequest(plan.expectedState(),placementState(player,selected)))||
           ((plan.action()==BLOCK_USE||plan.action()==ITEM_USE)&&!useTargetMatches(plan,targetState)))return false;
        if(plan.edit()!=null){
            if(!plan.edit().equals(GameplayBlockTools.use(blockTool(player),targetState)))return false;
            admittedEdit=plan;
        }
        if(plan.action()==BLOCK_USE&&GameplaySigns.supported(targetState)&&signPlan!=plan.id()){
            signPlan=plan.id();
            var held=player.getMainHandStack().getItem();
            signItem=held instanceof net.minecraft.item.SignChangingItem?held:null;
            if(signItem!=null)signUsedBefore=player.getStatHandler().getStat(net.minecraft.stat.Stats.USED,signItem);
        }
        if(plan.action()==BLOCK_USE&&GameplayCampfires.supported(targetState)&&cookingPlan!=plan.id()){
            cookingPlan=plan.id();
            cookingUses=campfireUses(player);
        }
        if(plan.action()==ITEM_USE&&"minecraft:bone_meal".equals(plan.item())&&mealPlan!=plan.id()){
            mealPlan=plan.id();
            mealUses=player.getStatHandler().getStat(net.minecraft.stat.Stats.USED,Items.BONE_MEAL);
        }
        if((plan.action()==1||plan.action()==POUR)&&!serverCells.containsKey(cell(selected.target()))){
            // A saved falling block can enter simulation between the render
            // thread's queue check and this authoritative observation.
            if(!hasBuildingRoom(ledger.capacity,serverCells.size(),gravity==null?0:gravity.activeCount(),
                    placementCells(plan.expectedState())))return false;
            reservedPlacement=plan.id();
        }
        return true;
    }
    // A hotbar edge and click can arrive between client ticks. Yarn 1.21.1
    // ClientPlayerInteractionManager.tick syncs the slot on the next tick
    // (runtime/evidence/crafting-source-20261108/ClientPlayerInteractionManager.txt).
    // Allow two normal ticks for that packet. The next observation must
    // still admit the complete selection and stack before dispatch.
    static boolean awaitingSlotSync(int selected,int requested,boolean requestedStackMatches,long elapsedNanos){
        return selected!=requested&&requestedStackMatches&&elapsedNanos>=0&&elapsedNanos<100_000_000L;
    }
    private void requestAdmission(MinecraftClient client,Intent request){
        var owner=server;
        if(owner==null||!serverInitialized||closing)return;
        owner.execute(()->{
            if(!owner.isOnThread()||owner!=server||closing||serverClosed||intent.get()!=request||
                    failure.get()!=null||owner.getOverworld()!=serverWorld||playerId==null)return;
            var player=owner.getPlayerManager().getPlayer(playerId);
            if(player==null||player!=serverPlayer||!player.isAlive()||player.getWorld()!=serverWorld)return;
            var plan=request.plan();
            try{
                var world=owner.getOverworld();
                if(!admits(world,player,plan,state(world,plan.selection().target())))return;
            }catch(IllegalArgumentException changed){
                // A pending selected-slot packet may still be on the way.
                // The regular observer makes the final refusal decision.
                return;
            }catch(Exception failureHere){failure.compareAndSet(null,failureHere.toString());return;}
            client.execute(()->{
                if(!client.isOnThread()||intent.get()!=request||pending!=plan||dispatched||!actions||
                        !ready()||!freshClientOwner(client)||client.player==null||!client.player.isAlive()||
                        client.interactionManager==null||client.isPaused()||client.currentScreen!=null||
                        client.getOverlay()!=null||(plan.action()==0&&!plan.creative()&&!left)||
                        !dev.minecome.hud.GameplaySession.immediateBlockInput(client,this))return;
                var seen=observation.get();
                if(seen!=null&&seen.planId()==plan.id()&&!seen.admitted())return;
                try{
                    dispatch(client,System.nanoTime());
                    if(dispatched)earlyActions++;
                }catch(Exception failureHere){failure.compareAndSet(null,failureHere.toString());}
            });
        });
    }
    private void confirmIfReady(MinecraftClient client,Observation observed,long now){
        if(observed!=null&&observed.confirmed()==pending.id()){
            String actual=state(client.world,pending.selection().target());
            boolean exact=bucket(pending.action())||pending.action()==1||pending.action()==ITEM_USE||GameplayBlocksPalette.wireState(pending.expectedState())||
                    GameplayBlocksPalette.repeaterState(pending.expectedState())||GameplayBlocksPalette.comparatorState(pending.expectedState())||
                    GameplayHinges.manual(pending.expectedState());
            boolean powered=pending.id()==confirmedPoweredPlacement&&poweredPlacement(pending.action(),pending.expectedState(),actual);
            if((powered||expectedStateMatches(pending,actual))&&(!exact||GameplayCane.agrees(actual,observed.targetState()))&&
                    pairedCellsConfirmed(client.world,pending,actual)){
                if(pending.action()==1){
                    places++;if(pending.selection().ground())groundPlaces++;else if(pending.selection().wall())wallPlaces++;
                    if(powered)poweredPlacements++;
                }
                else if(pending.action()==POUR){if(pending.selection().lava())lavaPours++;else waterPours++;}
                else if(pending.action()==SCOOP){if(pending.selection().lava())lavaPickups++;else waterPickups++;}
                else if(pending.action()==ITEM_USE){
                    if(pending.edit()!=null){
                        switch(pending.edit().kind()){
                            case STRIP -> logsStripped++;
                            case PATH -> pathsMade++;
                            case LIGHT -> campfiresLit++;
                            case EXTINGUISH -> campfiresOut++;
                            case WAX -> copperWaxed++;
                            case UNWAX -> copperUnwaxed++;
                            case SCRAPE -> copperScraped++;
                        }
                    }else if("minecraft:bone_meal".equals(pending.item()))fertilizations++;
                    else tillings++;
                }else if(pending.action()==BLOCK_USE){
                    if(GameplayBlocksPalette.buttonState(pending.expectedState()))buttonPresses++;
                    else if(GameplayBlocksPalette.leverState(pending.expectedState()))leverToggles++;
                    else if(GameplayBlocksPalette.wireState(pending.expectedState()))wireToggles++;
                    else if(GameplayBlocksPalette.repeaterState(pending.expectedState()))repeaterAdjustments++;
                    else if(GameplayBlocksPalette.comparatorState(pending.expectedState()))comparatorToggles++;
                    else if(GameplayBeds.supported(pending.expectedState())){
                        bedUses++;right=false;
                        client.player.sendMessage(Text.literal("Respawn point set. MineCome keeps the current time."),true);
                    }
                    else if(GameplayHinges.door(pending.expectedState()))doorToggles++;
                    else if(GameplayHinges.gate(pending.expectedState()))gateToggles++;
                    else if(GameplayHinges.manual(pending.expectedState()))trapdoorToggles++;
                    else if(GameplaySigns.supported(pending.expectedState())){signUses++;right=false;}
                    else if(GameplayCampfires.supported(pending.expectedState()))campfireMeals++;
                    else if(GameplayBlocksPalette.furnaceState(pending.expectedState()))furnaceOpens++;
                    else if(GameplayBlocksPalette.brewingState(pending.expectedState()))brewingOpens++;
                    else if(GameplayBlocksPalette.hopperState(pending.expectedState()))hopperOpens++;
                    else if(GameplayBlocksPalette.dropperState(pending.expectedState()))dropperOpens++;
                    else if(GameplayPortableStorage.enderChest(pending.expectedState()))enderChestOpens++;
                    else if(GameplayPortableStorage.shulker(pending.expectedState()))shulkerOpens++;
                    else if(GameplayChests.joined(pending.expectedState()))doubleChestOpens++;
                    else if(GameplayChests.supported(pending.expectedState()))chestOpens++;
                    else if(GameplayBlocksPalette.barrelState(pending.expectedState()))barrelOpens++;
                    else if(pending.expectedState().equals("minecraft:enchanting_table"))enchantingOpens++;
                    else if(GameplayBlocksPalette.anvilState(pending.expectedState()))anvilOpens++;
                    else if(GameplayBlocksPalette.grindstoneState(pending.expectedState()))grindstoneOpens++;
                    else if(GameplayBlocksPalette.stonecutterState(pending.expectedState()))stonecutterOpens++;
                    else if(pending.expectedState().equals("minecraft:smithing_table"))smithingOpens++;
                    else craftingOpens++;
                }else if(pending.action()==TNT_IGNITE)tntIgnitions++;
                else{breaks++;if(!pending.creative())survivalBreaks++;}
                // A held Survival break can take many seconds by design.
                if(pending.action()!=0||pending.creative())queueToConfirmation.elapsed(pending.at(),now);
                if(worldBlocks&&!powered&&renderChange(pending))waitingForFrame=pending;
                finish(client,"confirmed",true);
            }
        }
    }
    private static boolean renderChange(Plan plan){
        return bucket(plan.action())||plan.action()==1||plan.action()==ITEM_USE||plan.action()==0&&plan.creative()||plan.action()==BLOCK_USE&&
                GameplayBlocksPalette.circuitUse(plan.expectedState());
    }
    /** Observe a result between ticks without advancing mining or issuing
     * another action. Survival breaking and workstation screens stay on tick. */
    public void frameConfirmation(MinecraftClient client){
        if(!dispatched||pending==null||!ready()||client.world!=clientWorld||client.player!=clientPlayer||
                !client.isOnThread()||client.interactionManager==null||
                !renderChange(pending))return;
        confirmIfReady(client,observation.get(),System.nanoTime());
    }
    /** Completion of the first guest world layer with the confirmed change.
     * This excludes transport and monitor presentation. */
    public void worldFrame(Map<BlockPos,BlockState> states){
        var plan=waitingForFrame;
        if(plan==null)return;
        long now=System.nanoTime();
        var actual=states.get(plan.selection().target());
        if(actual==null?"minecraft:air".equals(plan.expectedState()):expectedStateMatches(plan,rendered.name(actual))){
            queueToWorldFrame.elapsed(plan.at(),now);waitingForFrame=null;
        }else if(now-plan.at()>=500_000_000L)waitingForFrame=null;
    }
    private void dispatch(MinecraftClient client,long now){
        Intent sending=null;
        try{
            var p=pending;if(!p.aim().fresh(System.currentTimeMillis(),now))throw new IllegalArgumentException("aim_expired_before_dispatch");
            var selected=select(client.world,client.player,p.aim(),p.action(),build.states.keySet());
            if(!same(selected,p.selection())||!sameStack(client.player,p)||!chestChangeReady(client.world,p)||!fluidMatches(client.world,p)||
                (p.action()==1&&!GameplayBlocksPalette.samePlacementRequest(p.expectedState(),placementState(client.player,selected)))||
                ((p.action()==BLOCK_USE||p.action()==ITEM_USE)&&!useTargetMatches(p,state(client.world,selected.target()))))throw new IllegalArgumentException("selection_or_stack_changed");
            // Pinned CraftingTableBlock/AbstractFurnaceBlock/BarrelBlock.onUse return SUCCESS
            // on the client and open their actual server handlers. interactBlock
            // sends the ordinary packet. ButtonBlock.onUse starts its own
            // pulse and schedules its release on the same vanilla path.
            // Yarn 1.21.1+build.3 LeverBlock.onUse delegates to the server's
            // togglePower, which cycles POWERED and updates both neighbors.
            // Source: runtime/evidence/{crafting,furnace}-source-20261108/
            // and runtime/evidence/barrel-source-20261117/.
            // interactBlock sends before returning (Yarn 1.21.1, runtime/evidence/
            // crafting-source-20261108/ClientPlayerInteractionManager.txt:544-560,651-679).
            // Protect this TNT cell from automatic priming or the exact partner
            // of a joining chest from premature reconciliation during send.
            // A zero dispatchedAt still forbids ledger confirmation.
            boolean tntPlacement=p.action()==1&&GameplayBlocksPalette.tntState(p.expectedState());
            boolean scaffold=p.action()==1&&GameplayScaffolding.supported(p.expectedState());
            String sendCancelled=bucket(p.action())?"bucket_cancelled":tntPlacement?"tnt_placement_cancelled":
                    scaffold?"scaffold_placement_cancelled":"chest_placement_cancelled";
            if(bucket(p.action())||tntPlacement||scaffold||p.action()==1&&p.chestChange()!=null){
                var before=intent.get();
                sending=new Intent(p,0,true);
                if(before==null||before.plan()!=p||!intent.compareAndSet(before,sending))
                    throw new IllegalArgumentException(sendCancelled);
            }
            // MinecraftClient.doAttack 191..245 ignores attackBlock's boolean
            // for the swing. Item use still requires an accepted ActionResult.
            var stack=client.player.getMainHandStack();
            int count=stack.getCount();
            boolean accepted;
            ActionResult use=null;
            if(p.action()==0){
                accepted=client.interactionManager.attackBlock(p.selection().target(),p.selection().hit().getSide());
                if(p.id()!=swungPlan)client.player.swingHand(Hand.MAIN_HAND);
            }else{
                use=bucket(p.action())?client.interactionManager.interactItem(client.player,Hand.MAIN_HAND):
                        client.interactionManager.interactBlock(client.player,Hand.MAIN_HAND,p.selection().hit());
                accepted=use.isAccepted();
            }
            if(!accepted){finish(client,"vanilla_dispatch_rejected",false);return;}
            dispatchedAt=System.nanoTime();
            var sent=new Intent(p,dispatchedAt);
            if(sending==null)intent.set(sent);
            else if(!intent.compareAndSet(sending,sent)){finish(client,sendCancelled,false);return;}
            dispatched=true;
            if(use!=null){
                if(bucket(p.action()))GameplayItemUse.feedback(client,Hand.MAIN_HAND,use);
                else GameplayItemUse.blockFeedback(client,Hand.MAIN_HAND,use,stack,count);
            }
            if(p.action()==0&&!p.creative())checkFinalStrike(client);
            queueToDispatch.elapsed(p.at(),dispatchedAt);lastDispatch=dispatchedAt;lastResult="awaiting_confirmation";
        }catch(IllegalArgumentException rejected){finish(client,rejected.getMessage(),false);}
        finally{if(sending!=null)intent.compareAndSet(sending,null);}
    }
    private boolean sameCurrentTarget(MinecraftClient client,Plan p){try{return aim!=null&&aim.fresh(System.currentTimeMillis(),System.nanoTime())&&select(client.world,client.player,aim,0,build.states.keySet()).target().equals(p.selection().target());}catch(IllegalArgumentException e){return false;}}
    // Yarn 1.21.1+build.3 ClientPlayerInteractionManager.method_41930
    // (81..154) breaks an instant block or starts breaking. A final
    // updateBlockBreakingProgress clears breakingBlock (280..314) and
    // method_41932 sends STOP_DESTROY_BLOCK. Check on this client thread
    // before vanilla can cancel the key or the predicted target disappears.
    private void checkFinalStrike(MinecraftClient client){
        if(!client.interactionManager.isBreakingBlock()){
            finalStrike=true;finalStrikeAt=System.nanoTime();finalStrikes++;
        }
    }
    private void releaseMining(MinecraftClient client){
        if(pending==null||pending.action()!=0||pending.creative()||finalStrike)return;
        // A release and a second press can share one input packet. Retire
        // the old plan on this edge so its callback cannot see the new hold.
        if(!dispatched){finish(client,"cancelled_before_dispatch",false);return;}
        // An unfinished strike can be aborted immediately. A completed one
        // must stay attached to its original target until both sides agree.
        partialReleases++;
        finish(client,"cancelled_partial_break",false);
    }
    static boolean actionExpired(boolean survivalMining,long started,boolean struck,long strikeAt,long now){
        if(!survivalMining)return now-started>2_000_000_000L;
        return struck?now-strikeAt>2_000_000_000L:now-started>30_000_000_000L;
    }

    /** Preserve this admitted hold across MinecraftClient's ordinary attack-key cancellation. */
    public boolean needsVanillaBreakPreserved(MinecraftClient client){
        if(closing||!actions||!left||!dispatched||finalStrike||pending==null||pending.action()!=0||pending.creative()||clientWorld==null||
            client.world!=clientWorld||client.player!=clientPlayer||client.getServer()!=server||!client.isOnThread()||client.currentScreen!=null||client.getOverlay()!=null||client.isPaused())return false;
        var observed=observation.get();long now=System.nanoTime();
        if(observed==null||now<observed.at()||now-observed.at()>250_000_000L||!sameStack(client.player,pending)||!sameCurrentTarget(client,pending))return false;
        survivalPreservedTicks++;return true;
    }
    private void finish(MinecraftClient client,String reason,boolean success){
        if(pending!=null&&pending.action()==0){
            endedAttackAt=System.nanoTime();
            if(client.interactionManager!=null)client.interactionManager.cancelBlockBreaking();
        }
        if(!success){
            rejections++;if(reason.contains("cancel"))cancellations++;
            if(pending!=null&&pending.action()==1)placementRejected(client,reason);
        }
        lastResult=reason;pending=null;intent.set(null);dispatched=false;finalStrike=false;
    }
    private Selection select(World world,PlayerEntity player,Aim ray,int action,Set<GameplayBlocksLedger.Cell> cells){
        return select(world,player,ray,action,cells,false);
    }
    private Selection select(World world,PlayerEntity player,Aim ray,int action,Set<GameplayBlocksLedger.Cell> cells,boolean reportAttackMiss){
        if(action==BLOCK_USE&&(!worldBlocks||!blockUseAllowed(player)||player.currentScreenHandler!=player.playerScreenHandler))throw new IllegalArgumentException("block_use_unavailable");
        if(action==TNT_IGNITE&&(!worldBlocks||!tnt.canPrime()||!ignitionItem(player)||player.currentScreenHandler!=player.playerScreenHandler))throw new IllegalArgumentException("tnt_ignition_unavailable");
        if(!ray.obstructionKnown()||!ray.fresh(System.currentTimeMillis(),System.nanoTime()))throw new IllegalArgumentException("aim_unavailable");
        boolean attackPress=reportAttackMiss&&action==0;
        if(ray.origin().distanceTo(player.getEyePos())>.35){
            // A fresh input can outpace its camera sample while sprinting or
            // gliding. This press may swing but cannot act on either position.
            if(attackPress)return null;
            throw new IllegalArgumentException("eye_disagrees");
        }
        var end=ray.origin().add(ray.direction().multiply(ray.range()));
        var hit=world.raycast(new RaycastContext(ray.origin(),end,RaycastContext.ShapeType.OUTLINE,
                action==SCOOP?RaycastContext.FluidHandling.SOURCE_ONLY:RaycastContext.FluidHandling.NONE,player));
        double distance=hit.getType()==HitResult.Type.BLOCK?hit.getPos().distanceTo(ray.origin()):-1;
        // A fresh primary press can animate without a mining plan. Neither a
        // hidden block nor an unowned surface is a target for this press, even
        // if the player holds the button and later looks past the obstruction.
        if(worldBlocks&&action==1&&ray.wallNormal()!=null&&(distance<0||ray.obstructionDistance()<distance-.05))
            return wallPlacement(world,player,ray,cells);
        if(distance>=0&&!terrainPrecedesBlock(action,ray,distance)){
            if(!cells.contains(cell(hit.getBlockPos()))||!supported(world.getBlockState(hit.getBlockPos()))){
                if(attackPress)return null;
                throw new IllegalArgumentException("unowned_target");
            }
            if(ray.obstructionDistance()>=0&&ray.obstructionDistance()<distance-.05){
                if(action==HOVER||attackPress)return null;
                throw new IllegalArgumentException("native_obstruction");
            }
            if(!cameraVisible(world,player,ray,hit.getPos(),cells)){
                if(attackPress)return null;
                throw new IllegalArgumentException("camera_obstruction");
            }
            var hitState=world.getBlockState(hit.getBlockPos());
            if(bucket(action))return bucketSelection(world,player,hit,false,action,cells);
            if(action==ITEM_USE){
                if(farmTool(player))requireFarmUse(world,player,hit,hitState);
                else requireBlockTool(world,player,hit,hitState);
            }
            if(action==BLOCK_USE){
                if(campfire(hitState)){
                    var fire=fireEntity(world,hit.getBlockPos(),hitState);
                    if(fire==null||player.getMainHandStack().isEmpty()||fire.getRecipeFor(player.getMainHandStack()).isEmpty())
                        throw new IllegalArgumentException("campfire_no_space_or_recipe");
                }else if(signBlock(hitState)){
                    var sign=signEntity(world,hit.getBlockPos(),hitState);
                    if(sign==null||!player.canModifyBlocks()||
                            sign.getEditor()!=null&&!player.getUuid().equals(sign.getEditor())||
                            sign.getFrontText().hasRunCommandClickEvent(player)||sign.getBackText().hasRunCommandClickEvent(player))
                        throw new IllegalArgumentException("sign_not_editable");
                }else if(!interactiveBlock(hitState))throw new IllegalArgumentException("not_interactive_block");
            }
            // RedstoneWireBlock.onUse may PASS even on a cross that stays
            // connected. ClientPlayerInteractionManager.interactBlockInternal
            // would then use the held item without an admitted placement.
            // Yarn 1.21.1+build.3 RepeaterBlock.onUse (0..39) and
            // ComparatorBlock.onUse (0..15) return PASS without build rights.
            // Do not let that fall through to an unadmitted item placement.
            if(action==BLOCK_USE&&signalGate(hitState)&&!player.getAbilities().allowModifyWorld)
                throw new IllegalArgumentException(hitState.isOf(Blocks.COMPARATOR)?"comparator_use_unavailable":"repeater_use_unavailable");
            if(action==BLOCK_USE&&hitState.isOf(Blocks.REDSTONE_WIRE)&&
                    (!player.getMainHandStack().isEmpty()||!player.getAbilities().allowModifyWorld||
                            !GameplayBlocksPalette.wireShapeEditable(stateName(hitState))))
                throw new IllegalArgumentException("wire_requires_empty_hand_and_dot_or_cross");
            if(action==TNT_IGNITE&&!world.getBlockState(hit.getBlockPos()).isOf(Blocks.TNT))throw new IllegalArgumentException("not_owned_tnt");
            if(action==1&&worldBlocks&&interactiveBlock(hitState)&&blockUseAllowed(player))throw new IllegalArgumentException("block_action_changed");
            // Vanilla chooses the replaceable hit cell for a slab merge, otherwise
            // its adjacent cell. Never assume every placement offsets a full cube.
            var target=action==1?resolvePlacement(player,hit).getBlockPos():hit.getBlockPos();
            if(attackPress&&!player.canInteractWithBlockAt(target,0))return null;
            // An extension can be farther away than the clicked base.
            // resolvePlacement checks reach on that base and the full route.
            if(action!=1||!player.getMainHandStack().isOf(Items.SCAFFOLDING))
                validateTarget(world,player,target,action,cells);
            return new Selection(target.toImmutable(),hit,false);
        }
        if(action==HOVER||attackPress&&hit.getType()==HitResult.Type.MISS)return null;
        if((action!=1&&action!=POUR)||!ray.terrainHit()||ray.obstructionDistance()<0)throw new IllegalArgumentException("no_owned_block_hit");
        var point=ray.origin().add(ray.direction().multiply(ray.obstructionDistance()));
        requireCameraVisibility(world,player,ray,point,cells);
        if(!surface.containsFeet(point.x,point.z,.001)||Math.abs(surface.heightAt(point.x,point.z)-point.y)>.65)throw new IllegalArgumentException("terrain_hit_outside_capture");
        var target=BlockPos.ofFloored(point);
        if(action==POUR){
            int y=GameplayBlocksLedger.surfaceBaseY(surface.heightAt(target.getX()+.5,target.getZ()+.5));
            // BucketItem.use offsets from the clicked block. On captured
            // terrain the virtual support is one cell below the surface.
            var floor=new BlockHitResult(new Vec3d(point.x,y,point.z),Direction.UP,target.withY(y-1),false);
            return bucketSelection(world,player,floor,true,action,cells);
        }
        var groundHit=new BlockHitResult(point,Direction.UP,target,false);
        if(worldBlocks&&player.getMainHandStack().getItem() instanceof BlockItem item){
            boolean upright=lightItem(item.getBlock())||item.getBlock() instanceof SignBlock;
            boolean scaffold=item.getBlock()==Blocks.SCAFFOLDING;
            if(scaffold||upright||mountedSwitch(item.getBlock())||floorCover(item.getBlock())){
                if(!GameplayBlocksLedger.allowed(surface,cell(target)))throw new IllegalArgumentException("outside_build_coverage_or_reach");
                double base=surface.heightAt(target.getX()+.5,target.getZ()+.5);
                int y=upright||scaffold?GameplayBlocksLedger.surfaceBaseY(base):floorComponentY(item.getBlock(),base);
                target=target.withY(y);
                groundHit=new BlockHitResult(new Vec3d(point.x,y,point.z),Direction.UP,target,false);
            }
            var context=new ItemPlacementContext(player,Hand.MAIN_HAND,player.getMainHandStack(),groundHit);
            var candidate=item.getBlock().getPlacementState(context);
            var component=player.getMainHandStack().get(DataComponentTypes.BLOCK_STATE);
            if(candidate!=null&&component!=null)candidate=component.applyToState(candidate);
            if(candidate!=null&&supported(candidate)){
                // In Explore, flooring a downhill hit can bury the centre of
                // a cube (and its buttons) below the real surface. Choose the
                // nearest grid base. Only direct ground hits use this branch.
                boolean full=!scaffold&&surface instanceof GameplayTerrain&&
                        Block.isShapeFullCube(candidate.getOutlineShape(world,target,ShapeContext.of(player)));
                if(full||falling(candidate)||candidate.getBlock() instanceof BedBlock||candidate.getBlock() instanceof DoorBlock||candidate.getBlock() instanceof FenceGateBlock||
                        candidate.getBlock() instanceof TrapdoorBlock||candidate.isOf(Blocks.GRINDSTONE)||candidate.isOf(Blocks.STONECUTTER)||candidate.isOf(Blocks.BREWING_STAND)||candidate.isOf(Blocks.HOPPER)||candidate.getBlock() instanceof ChestBlock||GameplayPortableInventory.block(candidate.getBlock())||candidate.isOf(Blocks.SMITHING_TABLE)){
                    // Match the virtual contact used by falling blocks. Real
                    // block-face placement above returns before this branch.
                    double height=candidate.isOf(Blocks.GRINDSTONE)||candidate.getBlock() instanceof DoorBlock||candidate.getBlock() instanceof BedBlock?
                            surface.heightAt(target.getX()+.5,target.getZ()+.5):surface.heightAt(point.x,point.z);
                    int y=full?fullCubeBaseY(surface,height):GameplayBlocksLedger.surfaceBaseY(height);
                    target=target.withY(y);
                    groundHit=new BlockHitResult(new Vec3d(point.x,y,point.z),Direction.UP,target,false);
                }
                var shape=candidate.getOutlineShape(world,target,ShapeContext.of(player));
                // A fractional heightfield can cover an entire bottom slab in
                // the floored cell. Keep vanilla half/facing and obstruction
                // rules; use the next grid cell only for a buried candidate.
                double ground=Math.max(point.y,surface.heightAt(point.x,point.z));
                if(!upright&&!mountedSwitch(item.getBlock())&&!floorCover(item.getBlock())&&!shape.isEmpty()&&shape.getMax(Direction.Axis.Y)<1&&target.getY()+shape.getMax(Direction.Axis.Y)<=ground+.05){
                    target=target.up();
                    if(target.getY()+shape.getMax(Direction.Axis.Y)<=ground+.05)throw new IllegalArgumentException("terrain_covers_placement");
                    groundHit=new BlockHitResult(new Vec3d(point.x,target.getY(),point.z),Direction.UP,target,false);
                }
            }
        }
        validateTarget(world,player,target,1,cells);
        // Inspected Yarn1.21.1 ItemPlacementContext replaces a clicked AIR cell;
        // PlayerInteractBlock's usual reach/collision/mode checks remain vanilla.
        // This user-placed block can overlap the sampled slab; breaking it restores AIR.
        return new Selection(target,groundHit,true);
    }
    private Selection wallPlacement(World world,PlayerEntity player,Aim ray,Set<GameplayBlocksLedger.Cell> cells){
        if(!(player.getMainHandStack().getItem() instanceof BlockItem))throw new IllegalArgumentException("no_owned_block_hit");
        var hit=GameplayWall.hit(ray);
        var target=hit.getBlockPos();
        validateTarget(world,player,target,1,cells);
        if(!world.getBlockState(target).isAir()||cells.contains(cell(target)))throw new IllegalArgumentException("occupied_target");
        if(!GameplayBlocksLedger.aboveFloor(surface,cell(target)))throw new IllegalArgumentException("terrain_covers_placement");
        var end=ray.origin().add(ray.direction().multiply(ray.obstructionDistance()));
        requireCameraVisibility(world,player,ray,end,cells);
        // A repeat click must not build through a mob or a pending native actor.
        var volume=new Box(target);
        var path=new Box(ray.origin(),end).union(volume).expand(.01);
        for(var entity:world.getEntitiesByClass(net.minecraft.entity.LivingEntity.class,path,
                e->e!=player&&e.isAlive()&&!e.isSpectator())){
            var bounds=entity.getBoundingBox();
            if(bounds.contains(ray.origin())||bounds.raycast(ray.origin(),end).isPresent()||bounds.intersects(volume))
                throw new IllegalArgumentException("vanilla_placement_collision");
        }
        // Use the same replaceable AIR contact as ground placement. No
        // placeholder support is inserted and nothing is written into KCD2.
        return new Selection(target,hit,false,false,true);
    }

    /** Placement uses the nearest known surface. A farther Minecraft block must
     * not hide captured ground; the normal ground branch still validates its
     * coverage, height, camera visibility, reach and placement collision. */
    static boolean terrainPrecedesBlock(int action,Aim ray,double blockDistance){
        return (action==1||action==POUR)&&ray.terrainHit()&&ray.obstructionKnown()&&ray.obstructionDistance()>=0&&
            Double.isFinite(blockDistance)&&ray.obstructionDistance()<blockDistance-.05;
    }
    private static boolean bucket(int action){return action==POUR||action==SCOOP;}
    private static int bucketAction(PlayerEntity player){
        var stack=player.getMainHandStack();
        return stack.isOf(Items.WATER_BUCKET)||stack.isOf(Items.LAVA_BUCKET)?POUR:stack.isOf(Items.BUCKET)?SCOOP:0;
    }
    // Yarn 1.21.1+build.3 ClientPlayerInteractionManager.breakBlock (122..142)
    // and ServerPlayerInteractionManager.tryBreakBlock (119..130) via
    // World.removeBlock (2..27) leave the fluid behind when a block breaks.
    // Waterloggable.tryDrainFluid (21..45) only clears WATERLOGGED.
    // CampfireBlock.tryFillWithFluid (76..109) also clears LIT on a pour.
    private static BlockState filled(BlockState state){
        var wet=state.with(Properties.WATERLOGGED,true);
        return campfire(state)?wet.with(Properties.LIT,false):wet;
    }
    private static String fluidResult(World world,Selection selected,int action){
        var state=world.getBlockState(selected.target());
        if(bucket(action)){
            if(selected.lava())return action==POUR?GameplayLava.SOURCE:"minecraft:air";
            if(state.contains(Properties.WATERLOGGED))
                return stateName(action==POUR?filled(state):state.with(Properties.WATERLOGGED,false));
            return action==POUR?GameplayWater.SOURCE:"minecraft:air";
        }
        return action==0?stateName(state.getFluidState().getBlockState()):"minecraft:air";
    }
    private static boolean fluidMatches(World world,Plan plan){
        return !bucket(plan.action())&&plan.action()!=0||
                plan.expectedState().equals(fluidResult(world,plan.selection(),plan.action()));
    }
    private Selection bucketSelection(World world,PlayerEntity player,BlockHitResult hit,boolean ground,int action,
                                      Set<GameplayBlocksLedger.Cell> owned){
        if(!worldBlocks||!player.getAbilities().allowModifyWorld||player.currentScreenHandler!=player.playerScreenHandler||
                bucketAction(player)!=action)throw new IllegalArgumentException("bucket_unavailable");
        var anchor=hit.getBlockPos();
        if(!GameplayChunks.loaded(world,anchor))throw new IllegalArgumentException("bucket_unloaded");
        var support=world.getBlockState(anchor);
        if(action==SCOOP){
            validateTarget(world,player,anchor,SCOOP,owned);
            boolean lava=support.isOf(Blocks.LAVA);
            if(!(lava||support.isOf(Blocks.WATER)||GameplayWater.wet(stateName(support)))||!support.getFluidState().isStill())
                throw new IllegalArgumentException("water_source_required");
            return new Selection(anchor.toImmutable(),hit,false,lava);
        }
        // BucketItem.use (261..292) prefers the hit FluidFillable for
        // water. Require its exact supported outcome up front, since
        // BucketItem.placeFluid may retry a failed pour on an adjacent cell.
        boolean lava=player.getMainHandStack().isOf(Items.LAVA_BUCKET);
        if(!lava&&!ground&&support.getBlock() instanceof net.minecraft.block.FluidFillable fillable){
            validateTarget(world,player,anchor,POUR,owned);
            if(!support.contains(Properties.WATERLOGGED)||!GameplayBlocksLedger.aboveFloor(surface,cell(anchor))||
                    !fillable.canFillWithFluid(player,world,anchor,support,net.minecraft.fluid.Fluids.WATER)||
                    !GameplayWater.wet(stateName(filled(support))))
                throw new IllegalArgumentException("solid_bucket_face_required");
            return new Selection(anchor.toImmutable(),hit,false);
        }
        if(ground&&!support.isAir())
            throw new IllegalArgumentException("solid_bucket_face_required");
        var dest=anchor.offset(hit.getSide());
        if(!GameplayBlocksLedger.aboveFloor(surface,cell(dest))||!GameplayChunks.loaded(world,dest)||
                !player.canInteractWithBlockAt(dest,0))throw new IllegalArgumentException("clear_water_cell_required");
        // BucketItem.placeFluid 46,369 and AbstractBlock.canBucketPlace
        // 0..19 permit a source bucket to replace a flowing water cell.
        // Reject existing sources, lava, and changes outside the ledger.
        var existing=world.getBlockState(dest);
        boolean refill=!lava&&existing.isOf(Blocks.WATER)&&!existing.getFluidState().isStill()&&
                existing.canBucketPlace(net.minecraft.fluid.Fluids.WATER)&&owned.contains(cell(dest))&&ownedWater(world,dest);
        if(!refill&&(!existing.isAir()||owned.contains(cell(dest))))throw new IllegalArgumentException("clear_water_cell_required");
        return new Selection(dest.toImmutable(),hit,ground,lava);
    }

    // Never let the hidden client's camera choose a cell. Both the sending
    // client and integrated server re-select the approved hit against the
    // current world. A stale or mismatched click becomes a vanilla miss.
    public BlockHitResult bucketAim(World world,PlayerEntity player,RaycastContext.FluidHandling handling){
        boolean remote=!world.isClient;
        if(!worldBlocks||(remote?world!=serverWorld:world!=clientWorld))return null;
        var miss=BlockHitResult.createMissed(player.getEyePos(),Direction.UP,player.getBlockPos());
        if(remote?(server==null||!server.isOnThread()||player!=serverPlayer):
                (!MinecraftClient.getInstance().isOnThread()||player!=clientPlayer))return miss;
        if(remote)servingBucket=null;
        var r=intent.get();
        if(closing||failure.get()!=null||r==null||(!r.sendingPlacement()&&r.dispatchedAt()==0))return miss;
        var plan=r.plan();
        if(!bucket(plan.action())||plan.id()<=bucketDone||!sameStack(player,plan)||
                handling!=(plan.action()==SCOOP?RaycastContext.FluidHandling.SOURCE_ONLY:RaycastContext.FluidHandling.NONE))
            return miss;
        try{
            var selected=select(world,player,plan.aim(),plan.action(),remote?serverCells.keySet():build.states.keySet());
            if(!same(plan.selection(),selected)||!fluidMatches(world,plan))return miss;
            if(remote)servingBucket=plan;
            return selected.hit();
        }catch(IllegalArgumentException stale){return miss;}
    }

    public void bucketResult(World world,PlayerEntity player,boolean accepted){
        if(world!=serverWorld||server==null||!server.isOnThread()||player!=serverPlayer)return;
        var plan=servingBucket;servingBucket=null;
        if(plan==null||!accepted)return;
        var target=plan.selection().target();
        String actual=state(world,target);
        if(!expectedStateMatches(plan,actual)){
            failure.compareAndSet(null,"Vanilla bucket changed a different cell");
            return;
        }
        if(!"minecraft:air".equals(actual))serverCells.put(cell(target),actual);
        else serverCells.remove(cell(target));
        if(plan.action()==POUR&&plan.selection().lava()&&GameplayLava.solidifies(GameplayLava.SOURCE,actual))cooledLava++;
        revision++;publishBuild();bucketDone=plan.id();
    }

    private volatile int caneGrown,caneRefusals;
    /** Preserve SugarCaneBlock's own age and three-high growth rule.
     * Only the tip can add a new owned cell, and only on the server. */
    public void tickCane(ServerWorld world,BlockPos pos,BlockState state,Runnable tick){
        if(world!=serverWorld){tick.run();return;}
        if(!worldUpdatesReady(world)||currentPiston!=null||world.getBlockState(pos)!=state||
                !GameplayCane.isCane(serverCells.get(cell(pos)))||reservedForAction(pos))return;
        if(state.get(net.minecraft.block.SugarCaneBlock.AGE)<15){
            tick.run();return;
        }
        var above=pos.up();
        if(!world.isAir(above))return;
        var next=cell(above);
        int falling=gravity==null?0:gravity.activeCount();
        if(!world.isInBuildLimit(above)||!world.getWorldBorder().contains(above)||
            !GameplayBlocksLedger.aboveFloor(surface,next)||serverCells.containsKey(next)||
            !world.getBlockState(above).isOf(Blocks.AIR)||reservedForAction(above)||
            !hasRoomForGrowth(falling)||!GameplayCane.support(world,pos,serverCells)){
            caneRefusals++;return;
        }
        tick.run();
        var shoot=world.getBlockState(above);
        if(shoot.isAir())return; // Includes the vanilla height cap.
        var stem=world.getBlockState(pos);
        if(shoot!=Blocks.SUGAR_CANE.getDefaultState()||stem!=Blocks.SUGAR_CANE.getDefaultState()){
            failure.compareAndSet(null,"Unexpected sugar cane growth at "+pos);return;
        }
        String fresh=serverInfo(shoot).name;
        serverCells.put(cell(pos),fresh);
        serverCells.put(next,fresh);
        caneGrown++;revision++;publishBuild();
    }

    // Only allow candidates from the active server-admitted meal use.
    // GrassBlock.grow makes at most 127/16 = 7 random walk steps.
    private boolean plantRequest(ServerWorld world,BlockPos pos,boolean seed){
        if(!worldUpdatesReady(world)||currentPiston!=null)return false;
        var request=intent.get();
        if(request==null)return false;
        var plan=request.plan();
        if(plan.id()!=mealPlan||plan.id()<=confirmed||plan.action()!=ITEM_USE||
                !"minecraft:bone_meal".equals(plan.item())||System.nanoTime()-plan.at()>2_000_000_000L)return false;
        var target=plan.selection().target();
        int held=gravity==null?0:gravity.activeCount();
        if(!hasRoomForGrowth(held+(seed?1:0)))return false;
        if(!GameplayCrops.GRASS.equals(plan.expectedState()))
            return !seed&&target.equals(pos)&&GameplayMeadow.upgrade(plan.expectedState())!=null;
        return Math.abs(target.getX()-pos.getX())<=7&&Math.abs(target.getZ()-pos.getZ())<=7&&
                Math.abs(target.getY()+1-pos.getY())<=7&&GameplayCrops.GRASS.equals(serverCells.get(cell(target)));
    }
    public boolean seedGrass(ServerWorld world,BlockPos pos,net.minecraft.world.gen.feature.PlacedFeature feature,
                             java.util.function.BooleanSupplier original){
        if(world!=serverWorld)return original.getAsBoolean();
        return plantRequest(world,pos,true)&&meadowGrowth.seed(world,pos,feature,original);
    }
    public void raisePlant(ServerWorld world,BlockPos pos,BlockState lower,Runnable original){
        if(world!=serverWorld){original.run();return;}
        if(plantRequest(world,pos,false))meadowGrowth.raise(world,pos,lower,original);
    }

    private int treesGrown,treeCells,treeRefusals;
    public boolean growTree(ServerWorld world,BlockPos root,net.minecraft.world.gen.feature.ConfiguredFeature<?,?> feature,
                            java.util.function.BooleanSupplier generate){
        if(world!=serverWorld)return generate.getAsBoolean();
        if(!worldUpdatesReady(world)||currentPiston!=null)return false;
        var sapling=serverCells.get(cell(root));
        var room=GameplayTrees.selected(world,feature,sapling);
        var request=intent.get();
        boolean usingMeal=request!=null&&request.plan().action()==ITEM_USE&&request.plan().selection().target().equals(root)&&
                GameplayTreeParts.growable(request.plan().expectedState());
        int held=gravity==null?0:gravity.activeCount();
        if(request!=null&&request.plan().id()==reservedPlacement&&confirmed<reservedPlacement)
            held+=placementCells(request.plan().expectedState());
        // SaplingGenerator already lifted the root. Permit a natural tick
        // or the approved bone meal action, never a competing edit.
        if(room==null||!room.fits(ledger.capacity,serverCells.size(),held)||
                (!usingMeal&&reservedForAction(root))||!world.getBlockState(root).isAir()||
                !GameplayTrees.clear(world,root,surface,room,serverCells,this::reservedForAction)){
            treeRefusals++;return false;
        }
        if(!generate.getAsBoolean())return false;
        try{
            var actual=GameplayTrees.grown(world,root,room,sapling);
            serverCells.putAll(actual);treesGrown++;treeCells+=actual.size();
            revision++;publishBuild();
        }catch(RuntimeException error){
            // The structure has already been placed. Never ask vanilla
            // to recreate the sapling inside a successfully grown log.
            failure.compareAndSet(null,"Tree ownership: "+error);
        }
        return true;
    }

    private final Set<BlockPos> pistonRefresh=new HashSet<>();
    private GameplayPistons.Move currentPiston;
    private int extensions,retractions,blocksPushed,pistonRefusals;
    private boolean reservedForAction(BlockPos pos){
        var request=intent.get();
        if(request==null||request.plan().id()<=confirmed)return false;
        var plan=request.plan();
        return placementAt(plan,pos)!=null||pos.equals(plan.breakMate());
    }
    public boolean pistonEvent(ServerWorld level,BlockPos pos,BlockState state,int type,int data,
                               java.util.function.BooleanSupplier original){
        if(level!=serverWorld)return original.getAsBoolean();
        if(!worldUpdatesReady(level)||currentPiston!=null)return false;
        // A power update may precede confirmation of the piston placement
        // itself. Ask vanilla to check power again at the end of that tick.
        if(reservedForAction(pos)){
            pistonRefresh.add(pos.toImmutable());return false;
        }
        var move=new GameplayPistons.Move(level,pos,state,type==0,serverCells,surface,this::reservedForAction);
        if(!move.allowed(state,type,data,canResumeFall(gravity==null?0:gravity.activeCount()))){
            pistonRefusals++;return false;
        }
        currentPiston=move;
        try {
            if(!original.getAsBoolean())return false;
            move.commit();
            if(move.extend)extensions++;else retractions++;
            blocksPushed+=move.pushed;
            revision++;publishBuild();
            return true;
        }catch(RuntimeException error){
            failure.compareAndSet(null,"Piston event: "+error);return false;
        }finally{currentPiston=null;}
    }
    public boolean pistonPath(ServerWorld level,net.minecraft.block.piston.PistonHandler handler){
        if(level!=serverWorld)return true;
        if(!worldUpdatesReady(level)||currentPiston==null||!currentPiston.path(handler)){
            pistonRefusals++;return false;
        }
        return true;
    }
    private void refreshPistons(ServerWorld world){
        if(pistonRefresh.isEmpty()||closing)return;
        // Inspected Yarn 1.21.1+build.3 ServerWorld.updateNeighbor and
        // PistonBlock.neighborUpdate (0..14) re-evaluate real power. Never
        // replay a stale extend event after the switch has changed.
        for(var pending=pistonRefresh.iterator();pending.hasNext();){
            var pos=pending.next();
            if(reservedForAction(pos))continue;
            pending.remove();
            if(!GameplayChunks.loaded(world,pos))continue;
            var actual=world.getBlockState(pos);
            if(actual.getBlock() instanceof net.minecraft.block.PistonBlock&&
                stateName(actual).equals(serverCells.get(cell(pos))))world.updateNeighbor(pos,actual.getBlock(),pos);
        }
    }

    public boolean worldUpdatesReady(World level){
        return worldBlocks&&level==serverWorld&&server!=null&&server.isOnThread()&&serverInitialized&&
                !closing&&!serverClosed&&failure.get()==null;
    }
    public boolean fluidSpace(BlockView level,BlockPos pos,BlockState existing,boolean lava){
        if(level!=serverWorld)return true;
        if(!worldUpdatesReady((World)level)||!GameplayChunks.loaded((World)level,pos))return false;
        var c=cell(pos);
        if(!GameplayBlocksLedger.aboveFloor(surface,c))return false;
        if(existing.isOf(Blocks.WATER))return GameplayWater.state(serverCells.get(c));
        if(existing.isOf(Blocks.LAVA))return lava&&GameplayLava.state(serverCells.get(c));
        if(!existing.isAir()||serverCells.containsKey(c))return false;
        var pending=intent.get();
        if(pending!=null){
            var plan=pending.plan();
            if(plan.action()==POUR&&plan.selection().target().equals(pos)||
                    plan.action()==1&&placementAt(plan,pos)!=null)return false;
        }
        return canResumeFall(gravity==null?0:gravity.activeCount());
    }
    private boolean ownsFlowOrigin(BlockPos pos,Direction direction,boolean lava){
        var source=serverCells.get(cell(pos.offset(direction.getOpposite())));
        return lava?GameplayLava.state(source):GameplayWater.carrier(source);
    }
    public boolean fluidFlow(WorldAccess level,BlockPos pos,BlockState existing,Direction direction,boolean lava){
        if(level!=serverWorld)return true;
        if(lava&&existing.isOf(Blocks.WATER)&&direction!=Direction.DOWN)return false;
        return fluidSpace(level,pos,existing,lava)&&ownsFlowOrigin(pos,direction,lava);
    }
    public void fluidAdded(WorldAccess level,BlockPos pos,Direction direction,boolean lava,BlockState incoming){
        if(level!=serverWorld||!worldUpdatesReady((World)level)||!ownsFlowOrigin(pos,direction,lava))return;
        var actual=level.getBlockState(pos);
        // A new lava flow may have hardened inside FluidBlock.onBlockAdded,
        // before FlowableFluid.flow even returns to the caller.
        var name=stateName(actual);
        boolean changed=lava&&!actual.isOf(Blocks.LAVA)&&GameplayLava.solidifies(stateName(incoming),name);
        if(!changed&&!actual.isOf(lava?Blocks.LAVA:Blocks.WATER))return;
        if(serverCells.putIfAbsent(cell(pos),name)==null){
            fluidChanged=true;
            if(lava)lavaFlows++;else waterFlows++;
            if(changed)cooledLava++;
        }
    }
    /** Only accept a solid replacing existing liquid when the vanilla
     * reaction just ran at the exact owned position. A loaded save or
     * independent block edit cannot claim this allowance. */
    public void fluidSolidified(WorldAccess level,BlockPos pos,BlockState before){
        if(level!=serverWorld||!worldUpdatesReady((World)level))return;
        var c=cell(pos);
        String tracked=serverCells.get(c);
        if(tracked==null)return;
        String result=state(level,pos);
        if(GameplayLava.solidifies(tracked,result)&&GameplayLava.solidifies(stateName(before),result))
            cooled.put(c,result);
    }

    /** A live neighbour update may replace one dry, owned block. Never
     * infer hydration from a changed save or from a nearby bucket alone. */
    public void powderReaction(WorldAccess level,BlockPos pos,BlockState before,BlockState after){
        if(before==after||level!=serverWorld||!worldUpdatesReady((World)level))return;
        var c=cell(pos);
        var tracked=serverCells.get(c);
        if(tracked!=null&&tracked.equals(stateName(before))&&level.getBlockState(pos)==before){
            var result=stateName(after);
            if(GameplayBlocksPalette.hardens(tracked,result))hardened.put(c,result);
        }
    }

    private static GameplayBlockTools.Tool blockTool(PlayerEntity player){
        var stack=player.getMainHandStack();
        if(ignitionItem(player))return GameplayBlockTools.Tool.IGNITER;
        if(stack.isOf(Items.HONEYCOMB))return GameplayBlockTools.Tool.HONEYCOMB;
        if(stack.getItem() instanceof net.minecraft.item.ShovelItem)return GameplayBlockTools.Tool.SHOVEL;
        // Yarn 1.21.1+build.3 AxeItem.shouldCancelStripAttempt gives a
        // main-hand axe priority over the offhand shield only when sneaking.
        if(stack.getItem() instanceof net.minecraft.item.AxeItem&&
                GameplayBlockTools.axeTakesPriority(player.getOffHandStack().isOf(Items.SHIELD),player.shouldCancelInteraction()))
            return GameplayBlockTools.Tool.AXE;
        return null;
    }
    private boolean toolBeforeOffhand(MinecraftClient client){
        if(!worldBlocks||aim==null||client.player==null||client.world==null||
                !farmTool(client.player)&&blockTool(client.player)==null)return false;
        // Vanilla tries a compatible main-hand block action before the
        // offhand item, including a drink or meal held beside a tool.
        var off=client.player.getOffHandStack();
        if(!off.isOf(Items.SHIELD)&&!(client.player.isFallFlying()&&off.isOf(Items.FIREWORK_ROCKET))&&
                !GameplayFoodUse.offhandCandidate(client.player)&&
                !(GameplayRangedUse.offhandCandidate(client.player)&&GameplayRangedUse.enabled()))return false;
        try{select(client.world,client.player,aim,ITEM_USE,build.states.keySet());return true;}
        catch(IllegalArgumentException miss){return false;}
    }
    private void requireBlockTool(World world,PlayerEntity player,BlockHitResult hit,BlockState state){
        if(!worldBlocks||player.currentScreenHandler!=player.playerScreenHandler||!player.getAbilities().allowModifyWorld)
            throw new IllegalArgumentException("tool_use_unavailable");
        var edit=GameplayBlockTools.use(blockTool(player),stateName(state));
        if(edit==null)throw new IllegalArgumentException("incompatible_tool_target");
        // ShovelItem.useOnBlock (18..25,97..166) rejects the underside
        // for both operations. Only a path requires air above the hit.
        if(edit.kind()==GameplayBlockTools.Kind.EXTINGUISH&&hit.getSide()==Direction.DOWN)
            throw new IllegalArgumentException("campfire_underside");
        var above=hit.getBlockPos().up();
        if(edit.kind()==GameplayBlockTools.Kind.PATH&&(hit.getSide()==Direction.DOWN||
                !GameplayChunks.loaded(world,above)||!world.getBlockState(above).isAir()))
            throw new IllegalArgumentException("clear_dirt_required");
    }
    private static boolean farmTool(PlayerEntity player){
        var stack=player.getMainHandStack();
        return stack.getItem() instanceof net.minecraft.item.HoeItem||stack.isOf(Items.BONE_MEAL);
    }
    /** Carrot and potato are both food and planting items. Let vanilla use
     * the item as a plant only when the actual block ray finds farmland. */
    private boolean ediblePlantTarget(MinecraftClient client){
        if(!worldBlocks||aim==null||client.player==null||client.world==null)return false;
        var stack=client.player.getMainHandStack();
        if(!stack.isOf(Items.CARROT)&&!stack.isOf(Items.POTATO))return false;
        try{
            var selection=select(client.world,client.player,aim,1,build.states.keySet());
            var below=selection.target().down();
            return !selection.ground()&&build.states.containsKey(cell(below))&&
                    GameplayChunks.loaded(client.world,below)&&client.world.getBlockState(below).isOf(Blocks.FARMLAND);
        }catch(IllegalArgumentException miss){return false;}
    }
    private boolean openPlantSpace(World world,BlockPos pos,Map<GameplayBlocksLedger.Cell,String> owners){
        var c=cell(pos);
        return GameplayBlocksLedger.aboveFloor(surface,c)&&GameplayChunks.loaded(world,pos)&&
                !owners.containsKey(c)&&world.getBlockState(pos).isOf(Blocks.AIR);
    }
    // Yarn 1.21.1+build.3 HoeItem.canTillFarmland/useOnBlock and
    // BoneMealItem.useOnFertilizable. Only touch owned soil and crops.
    private void requireFarmUse(World world,PlayerEntity player,BlockHitResult hit,BlockState state){
        if(!worldBlocks||player.currentScreenHandler!=player.playerScreenHandler||
                !player.getAbilities().allowModifyWorld||!farmTool(player))
            throw new IllegalArgumentException("farm_use_unavailable");
        var pos=hit.getBlockPos();
        if(player.getMainHandStack().isOf(Items.BONE_MEAL)){
            if(GameplayMeadow.fertilizable(stateName(state))){
                var owners=world.isClient?build.states:serverCells;
                if(GameplayMeadow.mate(stateName(state))!=null)return; // Tall flowers drop a copy.
                int held=gravity==null?0:world.isClient?gravity.visible().size():gravity.activeCount();
                boolean spread=state.isOf(Blocks.GRASS_BLOCK);
                if(!hasBuildingRoom(ledger.capacity,owners.size(),held,spread?2:1))
                    throw new IllegalArgumentException("block_capacity");
                if(!openPlantSpace(world,pos.up(),owners)||spread&&!openPlantSpace(world,pos.up(2),owners)||
                        !spread&&!owners.containsKey(cell(pos.down())))
                    throw new IllegalArgumentException("plant_needs_space");
                return;
            }
            if(GameplayTreeParts.growable(stateName(state))){
                var owners=world.isClient?build.states:serverCells;
                int held=gravity==null?0:world.isClient?gravity.visible().size():gravity.activeCount();
                var room=GameplayTreeRoom.small(stateName(state));
                if(!room.fits(ledger.capacity,owners.size(),held))throw new IllegalArgumentException("block_capacity");
                if(!GameplayTrees.clear(world,pos,surface,room,owners,p->false))throw new IllegalArgumentException("tree_space_required");
                return;
            }
            if(!GameplayCrops.canGrow(stateName(state))||!GameplayChunks.loaded(world,pos.down())||
                    !world.getBlockState(pos.down()).isOf(Blocks.FARMLAND))
                throw new IllegalArgumentException("growing_crop_required");
        }else if(!GameplayCrops.tillable(stateName(state))||hit.getSide()==Direction.DOWN||
                !GameplayChunks.loaded(world,pos.up())||!world.getBlockState(pos.up()).isAir()){
            throw new IllegalArgumentException("clear_dirt_required");
        }
    }
    private boolean blockUseTarget(MinecraftClient client){
        if(!worldBlocks||aim==null||client.player==null||client.world==null)return false;
        try{select(client.world,client.player,aim,BLOCK_USE,build.states.keySet());return true;}
        catch(IllegalArgumentException rejected){return false;}
    }
    private boolean tntTarget(MinecraftClient client){
        if(!worldBlocks||aim==null||client.player==null||client.world==null||!ignitionItem(client.player))return false;
        try{select(client.world,client.player,aim,TNT_IGNITE,build.states.keySet());return true;}
        catch(IllegalArgumentException rejected){return false;}
    }
    private static boolean ignitionItem(PlayerEntity player){var stack=player.getMainHandStack();return stack.isOf(Items.FLINT_AND_STEEL)||stack.isOf(Items.FIRE_CHARGE);}
    private static boolean campfire(BlockState state){
        return state.isOf(Blocks.CAMPFIRE)||state.isOf(Blocks.SOUL_CAMPFIRE);
    }
    private static CampfireBlockEntity fireEntity(World world,BlockPos pos,BlockState state){
        return campfire(state)&&world.getBlockEntity(pos) instanceof CampfireBlockEntity fire&&
                !fire.isRemoved()&&fire.getWorld()==world&&pos.equals(fire.getPos())&&fire.getCachedState()==state?fire:null;
    }
    // Yarn 1.21.1+build.3 CampfireBlock.onUseWithItem (32..100) calls
    // CampfireBlockEntity.getRecipeFor (0..45, including available slots)
    // and increments this stat only on a successful addItem. Comparing
    // inventory size instead can miss a click as another portion finishes.
    private static int campfireUses(ServerPlayerEntity player){
        return player.getStatHandler().getStat(net.minecraft.stat.Stats.CUSTOM,net.minecraft.stat.Stats.INTERACT_WITH_CAMPFIRE);
    }
    private static boolean furnace(BlockState state){
        return state.isOf(Blocks.FURNACE)||state.isOf(Blocks.BLAST_FURNACE)||state.isOf(Blocks.SMOKER);
    }
    public static boolean granular(BlockState state){
        return state.isOf(Blocks.SAND)||state.isOf(Blocks.RED_SAND)||state.isOf(Blocks.GRAVEL)||
                state.getBlock() instanceof net.minecraft.block.ConcretePowderBlock&&GameplayBlocksPalette.powder(stateName(state));
    }
    public static boolean falling(BlockState state){return granular(state)||anvil(state);}
    static boolean anvil(BlockState state){
        return state.isOf(Blocks.ANVIL)||state.isOf(Blocks.CHIPPED_ANVIL)||state.isOf(Blocks.DAMAGED_ANVIL);
    }
    // Server only. A scheduled tick may run before the first observation on reload.
    GroundSurface gravitySurface(){return surface;}
    boolean gravityReady(World world){return world==serverWorld&&serverInitialized&&!closing&&failure.get()==null;}
    boolean fallingOwned(BlockPos pos,BlockState state){
        var expected=serverCells.get(cell(pos));
        var request=intent.get();
        if(expected==null&&request!=null&&request.dispatchedAt()>0&&request.plan().action()==1&&
                request.plan().selection().target().equals(pos))expected=request.plan().expectedState();
        return GameplayBlocksPalette.fallingState(expected)&&GameplayBlocksLedger.canReconcileChange(expected,stateName(state),true);
    }
    static boolean hasBuildingRoom(int capacity,int owned,int falling,boolean reserved){
        return hasBuildingRoom(capacity,owned,falling,reserved?2:1);
    }
    static boolean hasBuildingRoom(int capacity,int owned,int falling,int required){
        return required>0&&owned+(long)falling+required<=capacity;
    }
    boolean canResumeFall(int falling){return hasRoomForGrowth(falling);}
    private boolean hasRoomForGrowth(int falling){
        var request=intent.get();
        boolean reserved=request!=null&&request.plan().id()==reservedPlacement&&confirmed<reservedPlacement;
        int held=reserved?placementCells(request.plan().expectedState()):0;
        return hasBuildingRoom(ledger.capacity,serverCells.size(),falling,held+1);
    }
    boolean fallDestination(BlockPos pos){
        var c=cell(pos);
        var request=intent.get();
        if(request!=null&&request.plan().action()==1&&placementCells(request.plan().expectedState())==2&&
                placementAt(request.plan(),pos)!=null)return false;
        return canResumeFall(0)&&!serverCells.containsKey(c)&&GameplayBlocksLedger.allowed(surface,c);
    }
    boolean powderWaterDestination(BlockPos pos){
        var c=cell(pos);
        var request=intent.get();
        return GameplayWater.state(serverCells.get(c))&&GameplayBlocksLedger.aboveFloor(surface,c)&&
                (request==null||confirmed>=request.plan().id()||placementAt(request.plan(),pos)==null);
    }
    void landedBlock(BlockPos pos,BlockState state,boolean solidified){
        if(solidified)hardenedPowder++;
        serverCells.put(cell(pos),stateName(state));
        revision++;
        publishBuild();
    }
    /** Captured cells contain AIR. Emulate the clicked top only for this
     * player's item on the active collision grid. Real block faces
     * already receive vanilla placement priority and bypass this path. */
    public boolean directGroundHit(ItemPlacementContext context){
        var world=context.getWorld();var player=context.getPlayer();var pos=context.getBlockPos();
        var grid=surface;boolean host=world instanceof net.minecraft.server.world.ServerWorld;
        if(!worldBlocks||closing||failure.get()!=null||player==null||context.getHand()!=Hand.MAIN_HAND||
                (host?server==null||!server.isOnThread()||world!=serverWorld||player!=serverPlayer:
                        !MinecraftClient.getInstance().isOnThread()||world!=clientWorld||player!=clientPlayer))return false;
        return dev.minecome.terrain.GroundCollision.supports(world,grid,host)&&
                GameplayBlocksLedger.allowed(grid,cell(pos))&&GameplayChunks.loaded(world,pos)&&world.getBlockState(pos).isAir()&&
                pos.getY()==GameplayBlocksLedger.surfaceBaseY(grid.heightAt(pos.getX()+.5,pos.getZ()+.5));
    }
    private static boolean signBlock(BlockState state){
        return state.getBlock() instanceof SignBlock||state.getBlock() instanceof WallSignBlock;
    }
    private static boolean validSign(SignBlockEntity sign,World world,BlockPos pos,BlockState state){
        return !sign.isRemoved()&&sign.getWorld()==world&&pos.equals(sign.getPos())&&sign.getCachedState()==state;
    }
    private static SignBlockEntity signEntity(World world,BlockPos pos,BlockState state){
        return signBlock(state)&&world.getBlockEntity(pos) instanceof SignBlockEntity sign&&
                validSign(sign,world,pos,state)?sign:null;
    }
    /** SignItem.postPlacement can open the editor before the next build
     * snapshot. Only that exact pending placement may precede ownership. */
    public boolean ownsEditor(MinecraftClient client,SignBlockEntity sign){
        if(!worldBlocks||closing||!client.isOnThread()||client.world!=clientWorld||client.player!=clientPlayer||
                client.world==null||client.player==null||client.player.currentScreenHandler!=client.player.playerScreenHandler)
            return false;
        var pos=sign.getPos();
        if(!GameplayChunks.loaded(client.world,pos)||signEntity(client.world,pos,client.world.getBlockState(pos))!=sign)
            return false;
        String name=stateName(sign.getCachedState());
        return GameplaySigns.supported(name)&&(name.equals(build.states.get(cell(pos)))||
                pending!=null&&pending.action()==1&&pending.selection().target().equals(pos)&&pending.expectedState().equals(name));
    }
    private static boolean lightItem(Block block){
        return block==Blocks.TORCH||block==Blocks.SOUL_TORCH||block==Blocks.REDSTONE_TORCH||block instanceof LanternBlock;
    }
    private static boolean standingLight(BlockState state){
        return lightItem(state.getBlock())&&(!(state.getBlock() instanceof LanternBlock)||!state.get(LanternBlock.HANGING));
    }
    /** A virtual floor supports only upright lights and standing signs.
     * Leave real support, ceilings and walls to the vanilla neighbor checks. */
    public boolean fixtureFloor(BlockState state,WorldView world,BlockPos pos){
        var grid=surface;boolean host=world instanceof ServerWorld;
        boolean sign=state.getBlock() instanceof SignBlock;
        if(!worldBlocks||closing||failure.get()!=null||!(sign||standingLight(state))||
                (host?server==null||!server.isOnThread()||world!=serverWorld:
                    !MinecraftClient.getInstance().isOnThread()||world!=clientWorld))return false;
        if(!dev.minecome.terrain.GroundCollision.supports(world,grid,host)||!GameplayBlocksLedger.allowed(grid,cell(pos))||
                !GameplayChunks.loaded(world,pos)||pos.getY()!=GameplayBlocksLedger.surfaceBaseY(grid.heightAt(pos.getX()+.5,pos.getZ()+.5))||
                !world.getBlockState(pos.down()).isAir())return false;
        var here=world.getBlockState(pos);
        if(here.isAir()){
            var player=host?serverPlayer:clientPlayer;
            return player instanceof PlayerEntity owner&&owner.getMainHandStack().getItem() instanceof BlockItem item&&item.getBlock()==state.getBlock();
        }
        if(!here.isOf(state.getBlock())||!sign&&!standingLight(here))return false;
        var saved=build.states.get(cell(pos));
        if(sign?GameplaySigns.supported(saved):GameplayLights.supported(saved))return true;
        var p=intent.get();
        if(p==null||p.plan().action()!=1)return false;
        var planned=placementAt(p.plan(),pos);
        return sign?GameplaySigns.supported(planned):GameplayLights.supported(planned);
    }
    /** Only the lower half may stand on virtual ground. Upper halves
     * always need their real matching lower, including during a reload. */
    public boolean doorFloor(BlockState state,WorldView world,BlockPos pos){
        boolean host=world instanceof ServerWorld;
        if(!worldBlocks||closing||failure.get()!=null||!(state.getBlock() instanceof DoorBlock)||
                state.get(DoorBlock.HALF)!=DoubleBlockHalf.LOWER||
                (host?server==null||!server.isOnThread()||world!=serverWorld:
                    !MinecraftClient.getInstance().isOnThread()||world!=clientWorld))return false;
        var grid=surface;
        if(!dev.minecome.terrain.GroundCollision.supports(world,grid,host)||!GameplayBlocksLedger.allowed(grid,cell(pos))||
                !GameplayBlocksLedger.allowed(grid,cell(pos.up()))||!GameplayChunks.loaded(world,pos)||
                pos.getY()!=GameplayBlocksLedger.surfaceBaseY(grid.heightAt(pos.getX()+.5,pos.getZ()+.5))||
                !world.getBlockState(pos.down()).isAir())return false;
        var here=world.getBlockState(pos);
        if(here.isAir()){
            var player=host?serverPlayer:clientPlayer;
            return player instanceof PlayerEntity owner&&owner.getMainHandStack().getItem() instanceof BlockItem item&&item.getBlock()==state.getBlock();
        }
        if(!here.isOf(state.getBlock())||here.get(DoorBlock.HALF)!=DoubleBlockHalf.LOWER)return false;
        if(GameplayHinges.lower(build.states.get(cell(pos))))return true;
        var p=intent.get();
        return p!=null&&p.plan().action()==1&&GameplayHinges.lower(placementAt(p.plan(),pos));
    }
    /** The sampled KCD floor has collision, but its Minecraft support cell
     * is AIR. Never supply side or ceiling support, or override a real block. */
    public boolean buttonFloor(WorldView world,BlockPos pos){
        return componentFloor(world,pos,null);
    }
    private static boolean floorCover(Block block){
        return block instanceof AbstractPressurePlateBlock||block instanceof DyedCarpetBlock||block instanceof AbstractRailBlock;
    }
    private static int floorComponentY(Block block,double height){
        return block instanceof AbstractPressurePlateBlock?GameplayBlocksLedger.plateBaseY(height):
                GameplayBlocksLedger.buttonBaseY(height);
    }
    public boolean coverFloor(BlockState state,WorldView world,BlockPos pos){
        return floorCover(state.getBlock())&&componentFloor(world,pos,state.getBlock());
    }
    private boolean componentFloor(WorldView world,BlockPos pos,Block cover){
        boolean host=world instanceof net.minecraft.server.world.ServerWorld;
        if(!worldBlocks||closing||failure.get()!=null||
                (host?server==null||!server.isOnThread()||world!=serverWorld:
                        !MinecraftClient.getInstance().isOnThread()||world!=clientWorld))return false;
        var grid=surface;
        if(!dev.minecome.terrain.GroundCollision.supports(world,grid,host)||!GameplayBlocksLedger.allowed(grid,cell(pos))||
                !GameplayChunks.loaded(world,pos)||pos.getY()!=floorComponentY(cover,grid.heightAt(pos.getX()+.5,pos.getZ()+.5))||
                !world.getBlockState(pos.down()).isAir())return false;
        var state=world.getBlockState(pos);
        if(state.isAir())return true;
        if(cover!=null?!state.isOf(cover):!mountedSwitch(state.getBlock()))return false;
        // A rail can notify its neighbours before its pending cell has
        // reached the published ownership snapshot.
        return build.states.containsKey(cell(pos))||cover instanceof AbstractRailBlock&&terrainCellAllowed(world,pos,host);
    }
    private static boolean mountedSwitch(Block block){return block instanceof ButtonBlock||block==Blocks.LEVER;}
    private static boolean signalGate(BlockState state){return state.isOf(Blocks.REPEATER)||state.isOf(Blocks.COMPARATOR);}
    private static boolean interactiveBlock(BlockState state){
        return signBlock(state)||state.getBlock() instanceof BedBlock||state.getBlock() instanceof DoorBlock&&!state.isOf(Blocks.IRON_DOOR)||
            state.getBlock() instanceof FenceGateBlock||
            state.getBlock() instanceof TrapdoorBlock&&!state.isOf(Blocks.IRON_TRAPDOOR)||
            mountedSwitch(state.getBlock())||state.isOf(Blocks.REDSTONE_WIRE)||signalGate(state)||state.isOf(Blocks.CRAFTING_TABLE)||state.isOf(Blocks.SMITHING_TABLE)||state.isOf(Blocks.ENCHANTING_TABLE)||anvil(state)||state.isOf(Blocks.GRINDSTONE)||state.isOf(Blocks.STONECUTTER)||furnace(state)||state.isOf(Blocks.BREWING_STAND)||state.isOf(Blocks.HOPPER)||state.isOf(Blocks.DROPPER)||state.getBlock() instanceof ChestBlock||GameplayPortableInventory.block(state.getBlock())||state.isOf(Blocks.BARREL);
    }
    // Yarn 1.21.1+build.3 EnchantingTableBlock.createScreenHandlerFactory
    // requires a live table entity. The handler creates its own temporary slots.
    private static boolean enchantingEntity(World world,BlockPos position,BlockEntity entity){
        return entity instanceof EnchantingTableBlockEntity table&&!table.isRemoved()&&table.getWorld()==world&&
                table.getPos().equals(position)&&table.getCachedState().isOf(Blocks.ENCHANTING_TABLE);
    }
    // Yarn 1.21.1+build.3. Each AbstractFurnaceBlock has a distinct block
    // entity and screen handler. Only the burning flag may change across use.
    private static boolean furnaceEntity(BlockState state,BlockEntity entity){
        return state.isOf(Blocks.FURNACE)&&entity instanceof FurnaceBlockEntity ||
               state.isOf(Blocks.BLAST_FURNACE)&&entity instanceof BlastFurnaceBlockEntity ||
               state.isOf(Blocks.SMOKER)&&entity instanceof SmokerBlockEntity;
    }
    private static boolean furnaceHandler(BlockState state,ScreenHandler handler){
        return state.isOf(Blocks.FURNACE)&&handler instanceof FurnaceScreenHandler ||
               state.isOf(Blocks.BLAST_FURNACE)&&handler instanceof BlastFurnaceScreenHandler ||
               state.isOf(Blocks.SMOKER)&&handler instanceof SmokerScreenHandler;
    }
    // Yarn 1.21.1+build.3 ChestBlock.getFacing (0..35) points at
    // the other half. getInventory(...,false) rejects a blocked lid on
    // either side, including the normal obstruction and cat checks.
    private static boolean chestLidClear(World world,BlockPos target){
        var state=world.getBlockState(target);
        if(GameplayPortableInventory.block(state.getBlock()))return GameplayPortableInventory.lid(world,target,state);
        return !(state.getBlock() instanceof ChestBlock chest)||
                ChestBlock.getInventory(chest,state,world,target,false)!=null;
    }
    private static boolean chestEntity(World world,BlockPos pos,BlockState state,BlockEntity entity){
        return entity instanceof ChestBlockEntity chest&&!chest.isRemoved()&&chest.getWorld()==world&&
                chest.getPos().equals(pos)&&chest.getCachedState().getBlock()==state.getBlock()&&chest.size()==27;
    }
    private boolean chestChangeReady(World world,Plan plan){
        if(plan.action()==BLOCK_USE)return chestLidClear(world,plan.selection().target());
        var change=plan.chestChange();
        if(change==null)return true;
        var pos=change.pos();
        return GameplayChunks.loaded(world,pos)&&change.before().equals(build.states.get(cell(pos)))&&
                change.before().equals(state(world,pos))&&chestEntity(world,pos,world.getBlockState(pos),world.getBlockEntity(pos));
    }
    private boolean chestHandler(World world,ServerPlayerEntity player,Plan plan,ScreenHandler handler){
        if(!(handler instanceof GenericContainerScreenHandler menu)||menu.syncId<=0||!menu.canUse(player))return false;
        var target=plan.selection().target();
        var inventory=menu.getInventory();
        var entity=serverBlockEntities.get(cell(target));
        if(!(entity instanceof ChestBlockEntity chest)||entity!=world.getBlockEntity(target)||
                !chestEntity(world,target,world.getBlockState(target),entity))return false;
        var part=GameplayChests.part(plan.expectedState());
        if(!part.joined())return menu.getRows()==3&&inventory==chest;
        var other=part.neighbor(target);
        var mate=serverBlockEntities.get(cell(other));
        // Vanilla creates a new DoubleInventory wrapper when a pair opens.
        // Check both original halves rather than comparing wrapper identity.
        return menu.getRows()==6&&inventory instanceof DoubleInventory pair&&pair.size()==54&&
                GameplayChunks.loaded(world,other)&&mate instanceof ChestBlockEntity neighbor&&mate!=entity&&
                mate==world.getBlockEntity(other)&&chestEntity(world,other,world.getBlockState(other),mate)&&
                part.mate().equals(state(world,other))&&pair.isPart(chest)&&pair.isPart(neighbor);
    }
    private static boolean brewingEntity(World world,BlockPos pos,BlockEntity entity){
        return entity instanceof BrewingStandBlockEntity stand&&!stand.isRemoved()&&stand.getWorld()==world&&
                stand.getPos().equals(pos)&&stand.getCachedState().isOf(Blocks.BREWING_STAND)&&stand.size()==5;
    }
    // Yarn 1.21.1+build.3 ComparatorBlock.getOutputLevel (0..27) reads
    // ComparatorBlockEntity.getOutputSignal. Its readNbt (0..16) loads
    // the integer without a range check. Keep the vanilla entity intact.
    private static boolean comparatorEntity(World world,BlockPos pos,BlockEntity entity){
        return entity instanceof net.minecraft.block.entity.ComparatorBlockEntity gate&&!gate.isRemoved()&&
            gate.getWorld()==world&&gate.getPos().equals(pos)&&gate.getCachedState().isOf(Blocks.COMPARATOR)&&
            gate.getOutputSignal()>=0&&gate.getOutputSignal()<=15;
    }
    private static boolean hopperEntity(World world,BlockPos pos,BlockEntity entity){
        return entity instanceof HopperBlockEntity hopper&&!hopper.isRemoved()&&hopper.getWorld()==world&&
                hopper.getPos().equals(pos)&&hopper.getCachedState().isOf(Blocks.HOPPER)&&hopper.size()==5;
    }
    // Yarn 1.21.1+build.3 DropperBlock.createBlockEntity and
    // DropperBlockEntity.<init> use DROPPER. Its dispenser superclass
    // has the same menu, so a menu type alone cannot prove ownership.
    private static boolean dropperEntity(World world,BlockPos pos,BlockEntity entity){
        return entity instanceof DropperBlockEntity dropper&&dropper.getType()==BlockEntityType.DROPPER&&
                !dropper.isRemoved()&&dropper.getWorld()==world&&dropper.getPos().equals(pos)&&
                dropper.getCachedState().isOf(Blocks.DROPPER)&&dropper.size()==9;
    }
    private boolean openedWorkstation(World world,ServerPlayerEntity player,Plan plan){
        var target=plan.selection().target();
        var handler=player.currentScreenHandler;
        if(plan.expectedState().equals("minecraft:crafting_table"))return handler instanceof CraftingScreenHandler;
        if(plan.expectedState().equals("minecraft:smithing_table")){
            // Yarn 1.21.1+build.3 SmithingTableBlock creates a SmithingScreenHandler.
            // Its inherited canUse checks the world context and player reach.
            return plan.expectedState().equals(serverCells.get(cell(target)))&&
                    world.getBlockState(target).isOf(Blocks.SMITHING_TABLE)&&
                    handler instanceof SmithingScreenHandler smith&&smith.syncId>0&&smith.canUse(player);
        }
        if(GameplayBlocksPalette.stonecutterState(plan.expectedState())){
            // Yarn 1.21.1+build.3 StonecutterBlock.createScreenHandlerFactory and
            // StonecutterScreenHandler.canUse keep the input in a temporary handler.
            return plan.expectedState().equals(serverCells.get(cell(target)))&&
                    handler instanceof StonecutterScreenHandler saw&&saw.syncId>0&&saw.canUse(player);
        }
        if(GameplayBlocksPalette.grindstoneState(plan.expectedState())){
            // Yarn GrindstoneBlock.createScreenHandlerFactory and GrindstoneScreenHandler.canUse.
            // The handler owns the inputs. No persistent inventory lives in the block.
            return plan.expectedState().equals(serverCells.get(cell(target)))&&
                    handler instanceof GrindstoneScreenHandler grind&&grind.syncId>0&&grind.canUse(player);
        }
        if(GameplayBlocksPalette.anvilState(plan.expectedState())){
            // Yarn 1.21.1+build.3 AnvilBlock.onUse/createScreenHandlerFactory
            // creates temporary input slots. ForgingScreenHandler.canUse checks
            // the context block and player reach. No inventory lives in the block.
            return plan.expectedState().equals(serverCells.get(cell(target)))&&
                    handler instanceof AnvilScreenHandler smith&&smith.syncId>0&&smith.canUse(player);
        }
        if(plan.expectedState().equals("minecraft:enchanting_table")){
            // EnchantmentScreenHandler.canUse checks its original context and reach.
            var entity=serverBlockEntities.get(cell(target));
            return handler instanceof EnchantmentScreenHandler enchanting&&enchanting.syncId>0&&
                    enchantingEntity(world,target,entity)&&entity==world.getBlockEntity(target)&&enchanting.canUse(player);
        }
        if(GameplayPortableStorage.supported(plan.expectedState()))
            return GameplayPortableInventory.menu(world,target,player,serverBlockEntities.get(cell(target)),handler);
        if(GameplayChests.supported(plan.expectedState()))return chestHandler(world,player,plan,handler);
        if(GameplayBlocksPalette.dropperState(plan.expectedState())){
            // DispenserBlockEntity.createScreenHandler (0..10) supplies
            // this inventory to Generic3x3ContainerScreenHandler. Its
            // constructor adds slots 0..8, then 36 player slots.
            var entity=serverBlockEntities.get(cell(target));
            if(!(handler instanceof Generic3x3ContainerScreenHandler)||handler.syncId<=0||handler.slots.size()!=45||
                    !dropperEntity(world,target,entity)||entity!=world.getBlockEntity(target)||!handler.canUse(player))return false;
            for(int slot=0;slot<9;slot++)if(handler.getSlot(slot).inventory!=entity)return false;
            return true;
        }
        boolean hopper=GameplayBlocksPalette.hopperState(plan.expectedState());
        if(hopper||GameplayBlocksPalette.brewingState(plan.expectedState())){
            // Yarn 1.21.1+build.3 HopperBlockEntity / BrewingStandBlockEntity
            // createScreenHandler and the matching handlers' constructors,
            // canUse and slot order. Both use five real inventory slots.
            var entity=serverBlockEntities.get(cell(target));
            if(hopper){
                if(!(handler instanceof HopperScreenHandler)||!hopperEntity(world,target,entity))return false;
            }else if(!(handler instanceof BrewingStandScreenHandler)||!brewingEntity(world,target,entity))return false;
            if(handler.syncId<=0||entity!=world.getBlockEntity(target)||!handler.canUse(player)||handler.slots.size()!=41)return false;
            for(int slot=0;slot<5;slot++)if(handler.getSlot(slot).inventory!=entity)return false;
            return true;
        }
        if(GameplayBlocksPalette.furnaceState(plan.expectedState()))return furnaceHandler(world.getBlockState(target),handler);
        return GameplayBlocksPalette.barrelState(plan.expectedState())&&handler instanceof GenericContainerScreenHandler container&&
                container.getRows()==3&&container.getInventory()==world.getBlockEntity(target);
    }
    public boolean ownsBedHead(ServerPlayerEntity player,BlockPos head){
        if(!worldBlocks||server==null||!server.isOnThread()||player==null||player.getWorld()!=serverWorld||
                !player.getUuid().equals(playerId)||head==null)return false;
        String state=serverCells.get(cell(head));
        if(!GameplayBeds.supported(state)||GameplayBeds.foot(state))return false;
        var foot=GameplayBeds.other(head,state);
        var world=player.getWorld();
        var mate=GameplayBeds.mate(state);
        return GameplayChunks.loaded(world,head)&&GameplayChunks.loaded(world,foot)&&
                state.equals(state(world,head))&&mate.equals(serverCells.get(cell(foot)))&&mate.equals(state(world,foot));
    }

    private static boolean bedSpawnMatches(ServerPlayerEntity player,Plan plan){
        String state=plan.expectedState();
        var target=plan.selection().target();
        var head=GameplayBeds.foot(state)?GameplayBeds.other(target,state):target;
        return head!=null&&head.equals(player.getSpawnPointPosition())&&!player.isSpawnForced()&&
                player.getSpawnPointDimension()==World.OVERWORLD;
    }

    // Yarn 1.21.1+build.3 BedBlock.onUse (18..56,188) resolves a foot
    // click to the head. ServerPlayerEntity.trySleep checks range and
    // headroom, sets the spawn at 106, then checks sleep time at 113.
    // Fabric entity events 1.8.0+2b27e0a419 ServerPlayerEntityMixin
    // (105..128) invokes ALLOW_SLEEP_TIME at that last check.
    public boolean bedSpawnOnly(PlayerEntity player,BlockPos head){
        if(!worldBlocks||server==null||!server.isOnThread()||player!=serverPlayer||
                !(player instanceof ServerPlayerEntity owner)||player.getWorld()!=serverWorld||head==null)return false;
        String state=serverCells.get(cell(head));
        if(!GameplayBeds.supported(state)||GameplayBeds.foot(state))return false;
        var request=intent.get();
        if(request!=null){
            var plan=request.plan();
            if(plan.action()==BLOCK_USE&&GameplayBeds.supported(plan.expectedState())&&
                    head.equals(owner.getSpawnPointPosition())&&bedSpawnMatches(owner,plan))bedSpawnRequest=plan.id();
        }
        // A respawn marker is safe here. Sleeping would silently move
        // the guest and advance only one of the two game clocks.
        return true;
    }

    private static int placementCells(String state){
        return GameplayBeds.foot(state)||GameplayMeadow.lower(state)?2:GameplayHinges.cells(state);
    }
    private static BlockPos breakMate(BlockPos pos,String before){
        if(GameplayBeds.supported(before))return GameplayBeds.other(pos,before);
        var piston=GameplayPistonParts.link(before);
        if(piston!=null)return piston.at(pos);
        if(GameplayMeadow.mate(before)!=null)return GameplayMeadow.lower(before)?pos.up():pos.down();
        if(!GameplayHinges.door(before))return null;
        return GameplayHinges.lower(before)?pos.up():pos.down();
    }
    private static String placementAt(Plan plan,BlockPos position){
        var target=plan.selection().target();
        if(target.equals(position))return plan.expectedState();
        if(GameplayBeds.foot(plan.expectedState())&&position.equals(GameplayBeds.other(target,plan.expectedState())))
            return GameplayBeds.mate(plan.expectedState());
        if(GameplayMeadow.lower(plan.expectedState())&&target.up().equals(position))return GameplayMeadow.mate(plan.expectedState());
        return GameplayHinges.lower(plan.expectedState())&&target.up().equals(position)?GameplayHinges.mate(plan.expectedState()):null;
    }
    private static boolean pairedCellsConfirmed(World world,Plan plan,String actual){
        var target=plan.selection().target();
        var change=plan.chestChange();
        if(change!=null&&(!GameplayChunks.loaded(world,change.pos())||!change.after().equals(state(world,change.pos()))))return false;
        if(plan.breakMate()!=null&&plan.action()==0)
            return GameplayChunks.loaded(world,plan.breakMate())&&world.getBlockState(plan.breakMate()).isAir();
        if(GameplayBeds.supported(actual)){
            var other=GameplayBeds.other(target,actual);
            return GameplayChunks.loaded(world,other)&&GameplayBeds.mate(actual).equals(state(world,other));
        }
        if(GameplayMeadow.mate(actual)!=null){
            var other=GameplayMeadow.lower(actual)?target.up():target.down();
            return GameplayChunks.loaded(world,other)&&GameplayMeadow.mate(actual).equals(state(world,other));
        }
        if(!GameplayHinges.door(actual))return true;
        var mate=GameplayHinges.lower(actual)?target.up():target.down();
        return GameplayHinges.mate(actual).equals(state(world,mate));
    }
    private static boolean useTargetMatches(Plan plan,String actual){
        return plan.expectedState().equals(actual)||GameplayBlocksPalette.sameContainer(plan.expectedState(),actual)||
                GameplayBlocksPalette.sameRepeater(plan.expectedState(),actual)||GameplayBlocksPalette.sameComparator(plan.expectedState(),actual);
    }
    static boolean poweredPlacement(int action,String expected,String actual){
        return action==1&&GameplayBlocksPalette.tntState(expected)&&"minecraft:air".equals(actual);
    }
    // Redstone may immediately replace a newly placed block with a
    // live fuse. Air alone is never sufficient evidence of placement.
    private boolean serverResult(World world,Plan plan,String actual){
        if(!pairedCellsConfirmed(world,plan,actual))return false;
        if(poweredPlacement(plan.action(),plan.expectedState(),actual))
            return tnt.primedAt(world,plan.selection().target(),plan.at(),true);
        return expectedStateMatches(plan,actual)&&(plan.action()!=TNT_IGNITE||
                tnt.primedAt(world,plan.selection().target(),plan.at(),false));
    }
    private static boolean expectedStateMatches(Plan plan,String actual){
        if(plan.action()==1)return GameplayBlocksPalette.placementMatches(plan.expectedState(),actual);
        if(plan.edit()!=null)return plan.edit().after().equals(actual);
        if(plan.action()==ITEM_USE){
            if("minecraft:bone_meal".equals(plan.item())&&GameplayMeadow.fertilizable(plan.expectedState()))
                return GameplayMeadow.mealResult(plan.expectedState(),actual);
            return GameplayCrops.useResult(plan.expectedState(),actual)||GameplayTreeParts.useResult(plan.expectedState(),actual);
        }
        if(plan.action()==POUR&&plan.selection().lava()&&GameplayLava.solidifies(GameplayLava.SOURCE,actual))return true;
        if(plan.action()!=BLOCK_USE)return plan.expectedState().equals(actual);
        if(GameplayHinges.supported(plan.expectedState()))
            return GameplayHinges.toggled(plan.expectedState(),actual);
        if(GameplayBlocksPalette.comparatorState(plan.expectedState()))
            return GameplayBlocksPalette.comparatorCycle(plan.expectedState(),actual);
        if(GameplayBlocksPalette.repeaterState(plan.expectedState()))
            return GameplayBlocksPalette.repeaterCycle(plan.expectedState(),actual);
        if(GameplayBlocksPalette.wireState(plan.expectedState()))
            return GameplayBlocksPalette.wireToggle(plan.expectedState(),actual);
        if(GameplayBlocksPalette.switchState(plan.expectedState()))
            return GameplayBlocksPalette.switchToggle(plan.expectedState(),actual);
        return useTargetMatches(plan,actual);
    }
    /** Pinned interactBlockInternal cancels block use only while sneaking with
     * an item in either hand; sneaking with both hands empty still uses a workstation. */
    private static boolean blockUseAllowed(PlayerEntity player){
        return !player.shouldCancelInteraction()||(player.getMainHandStack().isEmpty()&&player.getOffHandStack().isEmpty());
    }
    private void requireCameraVisibility(World world,PlayerEntity player,Aim ray,Vec3d target,Set<GameplayBlocksLedger.Cell> cells){
        if(!cameraVisible(world,player,ray,target,cells))throw new IllegalArgumentException("camera_obstruction");
    }
    private boolean cameraVisible(World world,PlayerEntity player,Aim ray,Vec3d target,Set<GameplayBlocksLedger.Cell> cells){
        if(!worldBlocks||ray.cameraOrigin().squaredDistanceTo(ray.origin())<1e-12)return true;
        var context=ShapeContext.of(player);
        // Cull only cells whose padded extents miss the entire segment.
        // The exact outline raycast below still decides all near hits.
        var from=ray.cameraOrigin();
        double minX=Math.min(from.x,target.x)-2,maxX=Math.max(from.x,target.x)+1;
        double minY=Math.min(from.y,target.y)-2,maxY=Math.max(from.y,target.y)+1;
        double minZ=Math.min(from.z,target.z)-2,maxZ=Math.max(from.z,target.z)+1;
        for(var cell:cells){
            if(cell.x()<minX||cell.x()>maxX||cell.y()<minY||cell.y()>maxY||cell.z()<minZ||cell.z()>maxZ)continue;
            var position=pos(cell);
            if(!GameplayChunks.loaded(world,position))continue;
            var shape=world.getBlockState(position).getOutlineShape(world,position,context);
            if(cameraOccludes(ray,target,position,shape))return false;
        }
        return true;
    }
    /** Pinned Yarn1.21.1 VoxelShape.raycast tests the actual voxel boxes and
     * reports a start inside solid geometry. Use the same outline shape as the
     * renderer, not a cell-sized cube (slabs/fence gaps must remain visible).
     * This rejects hidden eye hits; it never extends the 4.5m eye interaction ray. */
    static boolean cameraOccludes(Aim ray,Vec3d target,BlockPos position,VoxelShape shape){
        if(ray.cameraOrigin().squaredDistanceTo(ray.origin())<1e-12)return false;
        var hit=shape.raycast(ray.cameraOrigin(),target,position);
        return hit!=null&&(hit.isInsideBlock()||hit.getPos().distanceTo(ray.cameraOrigin())<target.distanceTo(ray.cameraOrigin())-.0001);
    }
    private void validateTarget(World world,PlayerEntity player,BlockPos target,int action,Set<GameplayBlocksLedger.Cell> cells){
        if(!GameplayBlocksLedger.allowed(surface,cell(target))||!GameplayChunks.loaded(world,target)||!player.canInteractWithBlockAt(target,0))throw new IllegalArgumentException("outside_build_coverage_or_reach");
        if(action==1){if(!world.getBlockState(target).isAir()&&(!cells.contains(cell(target))||!supported(world.getBlockState(target))))throw new IllegalArgumentException("occupied_target");}
        else if(!cells.contains(cell(target))||!supported(world.getBlockState(target)))throw new IllegalArgumentException("unowned_target");
        var state=world.getBlockState(target);
        if(action!=1&&(state.isOf(Blocks.PISTON_HEAD)||state.getBlock() instanceof net.minecraft.block.PistonBlock)){
            var link=GameplayPistonParts.link(stateName(state));
            if(link!=null){
                var other=link.at(target);
                if(!cells.contains(cell(other))||!GameplayChunks.loaded(world,other)||!link.other().equals(state(world,other)))
                    throw new IllegalArgumentException("piston_still_moving");
            }
        }
        if(action!=1&&state.getBlock() instanceof BedBlock){
            var actual=stateName(state);
            var other=GameplayBeds.other(target,actual);
            if(other==null||!cells.contains(cell(other))||!GameplayChunks.loaded(world,other)||
                    !GameplayBeds.mate(actual).equals(state(world,other))||
                    !GameplayBedAccess.entity(world,target,state,world.getBlockEntity(target))||
                    !GameplayBedAccess.entity(world,other,world.getBlockState(other),world.getBlockEntity(other)))
                throw new IllegalArgumentException("incomplete_bed");
        }
        if(state.getBlock() instanceof net.minecraft.block.TallPlantBlock){
            if(action==1)throw new IllegalArgumentException("clear_tall_plant");
            var actual=stateName(state);
            var other=breakMate(target,actual);
            if(other==null||!cells.contains(cell(other))||!GameplayChunks.loaded(world,other)||
                    !GameplayMeadow.mate(actual).equals(state(world,other)))
                throw new IllegalArgumentException("incomplete_plant");
        }
        if(action!=1&&state.getBlock() instanceof DoorBlock){
            var actual=stateName(state);
            var other=breakMate(target,actual);
            if(other==null||!cells.contains(cell(other))||!GameplayHinges.mate(actual).equals(state(world,other)))
                throw new IllegalArgumentException("incomplete_door");
        }
        if(state.isOf(Blocks.BREWING_STAND)&&!brewingEntity(world,target,world.getBlockEntity(target)))throw new IllegalArgumentException("missing_vanilla_brewing_stand");
        if(state.isOf(Blocks.COMPARATOR)&&!comparatorEntity(world,target,world.getBlockEntity(target)))
            throw new IllegalArgumentException("missing_vanilla_comparator");
        if(state.isOf(Blocks.HOPPER)&&!hopperEntity(world,target,world.getBlockEntity(target)))throw new IllegalArgumentException("missing_vanilla_hopper");
        if(state.isOf(Blocks.DROPPER)&&!dropperEntity(world,target,world.getBlockEntity(target)))throw new IllegalArgumentException("missing_vanilla_dropper");
        if(GameplayPortableInventory.block(state.getBlock())&&
           !GameplayPortableInventory.entity(world,target,state,world.getBlockEntity(target)))
            throw new IllegalArgumentException("missing_vanilla_portable_storage");
        if(state.getBlock() instanceof ChestBlock){
            if(!chestEntity(world,target,state,world.getBlockEntity(target)))throw new IllegalArgumentException("missing_vanilla_chest");
            var part=GameplayChests.part(stateName(state));
            if(part==null)throw new IllegalArgumentException("unsupported_chest_state");
            if(part.joined()){
                var other=part.neighbor(target);
                if(!cells.contains(cell(other))||!GameplayChunks.loaded(world,other)||!part.mate().equals(state(world,other))||
                        !chestEntity(world,other,world.getBlockState(other),world.getBlockEntity(other)))
                    throw new IllegalArgumentException("chest_partner_unavailable");
            }
        }
        if(signBlock(state)&&signEntity(world,target,state)==null)throw new IllegalArgumentException("missing_vanilla_sign");
        if(campfire(state)&&fireEntity(world,target,state)==null)throw new IllegalArgumentException("missing_vanilla_campfire");
        if(furnace(state)&&!furnaceEntity(state,world.getBlockEntity(target)))throw new IllegalArgumentException("missing_vanilla_furnace");
        if(state.isOf(Blocks.BARREL)&&!(world.getBlockEntity(target) instanceof BarrelBlockEntity))throw new IllegalArgumentException("missing_vanilla_barrel");
        if(state.isOf(Blocks.ENCHANTING_TABLE)&&!enchantingEntity(world,target,world.getBlockEntity(target)))throw new IllegalArgumentException("missing_vanilla_enchanting_table");
    }
    /** Called only on END_SERVER_TICK, including the short orderly-shutdown drain. */
    public void observe(MinecraftServer source){
        if(serverClosed)return;
        try{
            if(!source.isOnThread())throw new IllegalStateException("Block observation requires server thread");
            if(!source.getSaveProperties().getLevelName().equals(save.saveName()))return;
            if(server==null)server=source;if(server!=source)throw new IllegalStateException("Block server changed");
            var world=source.getOverworld();if(serverWorld==null)serverWorld=world;if(serverWorld!=world)throw new IllegalStateException("Block world changed");
            if(!serverInitialized){
                reconcile(world,true,null);
                if(worldBlocks){
                    var sites=GameplaySurvivalSites.open(world,save);
                    if(sites!=null){
                        minerals=new GameplayMinerals(sites,save.id());
                        wildlife=new GameplayWildlife(sites);
                    encounters=new GameplayEncounters(sites);
                        deposits=new GameplayDeposits(sites);
                    }
                }
                serverInitialized=true;
            }
            save.onServerTick(source);
            var request=intent.get();long planId=0;boolean admitted=false;String reason="no_request",targetState="unknown";
            if(playerId!=null){var player=source.getPlayerManager().getPlayer(playerId);if(player==null||player.getWorld()!=world)throw new IllegalStateException("Block player changed");
                if(serverPlayer==null)serverPlayer=player;if(serverPlayer!=player)throw new IllegalStateException("Block player identity changed");
                foodUse.observe(player);
                rangedUse.observe(player);rocketUse.observe(player);
                if(request!=null){var plan=request.plan();planId=plan.id();targetState=state(world,plan.selection().target());
                    if(request.dispatchedAt()==0){
                        if(awaitingSlotSync(player.getInventory().selectedSlot,plan.slot(),requestedStackMatches(player,plan),System.nanoTime()-plan.at())){
                            // No admission or refusal yet. Keep the observer heartbeat live.
                            planId=0;reason="awaiting_slot_sync";
                        }else try{
                            admitted=admits(world,player,plan,targetState);
                            reason=admitted?"admitted":"server_selection_or_stack_changed";
                        }catch(IllegalArgumentException rejected){reason=rejected.getMessage();}
                    }
                    else if(confirmed<plan.id()&&serverResult(world,plan,targetState)){
                        if(bucket(plan.action())){
                            if(bucketDone==plan.id())confirmed=plan.id();
                        }else if(plan.action()==ITEM_USE){
                            // ItemStack.useOnBlock increments Stats.USED on an
                            // accepted interaction. Natural ageing alone is not
                            // a bone meal receipt. Reconcile records any change.
                            if(plan.edit()!=null||GameplayCrops.tillable(plan.expectedState())&&!"minecraft:bone_meal".equals(plan.item())||
                                    mealPlan==plan.id()&&player.getStatHandler().getStat(net.minecraft.stat.Stats.USED,Items.BONE_MEAL)>mealUses)
                                confirmed=plan.id();
                        }else if(plan.action()==BLOCK_USE){
                            if(GameplayBeds.supported(plan.expectedState())){
                                if(bedSpawnRequest==plan.id()&&bedSpawnMatches(player,plan))confirmed=plan.id();
                            }else if(GameplaySigns.supported(plan.expectedState())){
                                // Yarn 1.21.1+build.3 AbstractSignBlock.onUse opens
                                // an editor (149). onUseWithItem increments USED
                                // for dyes, ink and wax only on success (197..207).
                                var at=plan.selection().target();
                                var sign=signEntity(world,at,world.getBlockState(at));
                                if(sign!=null&&signPlan==plan.id()&&(player.getUuid().equals(sign.getEditor())||sign.isWaxed()||
                                        signItem!=null&&player.getStatHandler().getStat(net.minecraft.stat.Stats.USED,signItem)>signUsedBefore))
                                    confirmed=plan.id();
                            }else if(GameplayCampfires.supported(plan.expectedState())){
                                if(cookingPlan==plan.id()&&campfireUses(player)>cookingUses)confirmed=plan.id();
                            }else if(GameplayBlocksPalette.circuitUse(plan.expectedState())||
                                    openedWorkstation(world,player,plan))confirmed=plan.id();
                        }else{
                            var target=plan.selection().target();
                            if(poweredPlacement(plan.action(),plan.expectedState(),targetState)){
                                confirmedPoweredPlacement=plan.id();
                                serverCells.remove(cell(target));
                                serverBlockEntities.remove(cell(target));
                            }else if(plan.action()==1){
                                serverCells.put(cell(target),targetState);
                                if(GameplayBlocksPalette.hardens(plan.item(),targetState))hardenedPowder++;
                                if(GameplayHinges.lower(targetState)||GameplayMeadow.lower(targetState))
                                    serverCells.put(cell(target.up()),state(world,target.up()));
                                if(GameplayBeds.foot(targetState)){
                                    var head=GameplayBeds.other(target,targetState);
                                    serverCells.put(cell(head),state(world,head));
                                }
                            }else{
                                if(GameplayWater.SOURCE.equals(targetState))serverCells.put(cell(target),targetState);
                                else serverCells.remove(cell(target));
                                serverBlockEntities.remove(cell(target));
                                if(plan.breakMate()!=null){
                                    serverCells.remove(cell(plan.breakMate()));
                                    serverBlockEntities.remove(cell(plan.breakMate()));
                                }
                            }
                            // A joined chest still owns two independent inventories.
                            // Publish both actual states as a single ledger revision.
                            var change=plan.chestChange();
                            if(change!=null)serverCells.put(cell(change.pos()),state(world,change.pos()));
                            revision++;confirmed=plan.id();publishBuild();
                        }
                    }
                }
            }
            // Vanilla remains authoritative even if another allowed action (for
            // example a command) removes or changes an already-owned block.
            // The server can receive interactBlock before the client exits
            // that call. The neighbor already joined, but the new half has no
            // ownership until dispatch succeeds and both halves are confirmed.
            GameplayChests.Change joining=null;
            if(request!=null&&request.sendingPlacement()&&request.plan().chestChange()!=null&&
                    request.plan().expectedState().equals(targetState))joining=request.plan().chestChange();
            if(meadowGrowth.changed){
                meadowGrowth.changed=false;
                revision++;publishBuild();
            }
            reconcile(world,false,joining);
            if(minerals!=null&&ready()&&serverPlayer instanceof ServerPlayerEntity owner&&request==null&&currentPiston==null&&intent.get()==null){
                var movement=dev.minecome.hud.GameplaySession.commandMovement();
                if(movement!=null&&movement.ready()&&surface==movement.surface()){
                    var generated=minerals.grow(world,owner,surface,serverCells,
                            ledger.capacity,gravity==null?0:gravity.activeCount());
                    if(!generated.isEmpty()){
                        serverCells.putAll(generated);revision++;publishBuild();
                    }
                    if(surface instanceof GameplayTerrain terrain){
                        int inFlight=gravity==null?0:gravity.activeCount();
                        var bank=deposits.tick(world,owner,terrain,serverCells,ledger.capacity,inFlight);
                        if(!bank.isEmpty()){
                            serverCells.putAll(bank);revision++;publishBuild();
                        }
                        var meadow=wildlife.tick(world,owner,terrain,serverCells,ledger.capacity,inFlight);
                        if(!meadow.isEmpty()){
                            serverCells.putAll(meadow);revision++;publishBuild();
                        }
                        encounters.tick(world,owner,terrain,serverCells);
                    }
                }
            }
            refreshPistons(world);
            if(gravity!=null)gravity.observe();
            tnt.observe(source);
            // All server mutations above replace the immutable ownership map.
            // Keep a fresh observation for input even on an unchanged build.
            long utc=System.currentTimeMillis(),now=System.nanoTime();
            var cells=build.states;
            observation.set(new Observation(now,utc,planId,admitted,reason,targetState,confirmed,cells));
            boolean last=closing&&now-closeAt>=150_000_000L;
            if(files.needsSnapshot(revision,last))publish(utc,cells);
            if(last){serverClosed=true;files.close();}
        }catch(Exception error){failure.compareAndSet(null,error.toString());if(closing){serverClosed=true;files.close();}}
    }
    // Pinned Yarn 1.21.1+build.3 ServerChunkManager.getWorldChunk (0..154)
    // checks the FULL cache or ChunkHolder.getOrNull. No ticket or chunk
    // creation. Check the live holder level too, even for cached entries.
    private static WorldChunk loadedChunk(ServerWorld world,GameplayBuildIndex.Chunk group){
        var manager=world.getChunkManager();
        return manager.isChunkLoaded(group.x(),group.z())?manager.getWorldChunk(group.x(),group.z()):null;
    }
    private void reconcile(ServerWorld world,boolean reopening,GameplayChests.Change joining){
        // A use packet can reach the server while interactBlock is still
        // returning on the client. Only accept its exact, recently admitted
        // transition once. Never reuse it on reload or chunk return.
        if(admittedEdit!=null&&(reopening||System.nanoTime()-admittedEdit.at()>2_000_000_000L))
            admittedEdit=null;
        boolean reconciled=fluidChanged;fluidChanged=false;
        for(var group:build.chunks){
            var chunk=loadedChunk(world,group);
            for(var entry:group.entries()){
                var c=entry.getKey();var position=pos(c);
                // Never forget distant builds or retain mutable block entities
                // across unload. A returning block gets strict reopen checks.
                if(chunk==null){
                    if(admittedEdit!=null&&position.equals(admittedEdit.selection().target()))admittedEdit=null;
                    if(unloadedCells.add(c))serverBlockEntities.remove(c);
                    continue;
                }
                boolean returned=unloadedCells.remove(c);
                var actual=chunk.getBlockState(position);
                var held=GameplayPistons.payload(world,position,actual);
                if(held==null)throw new IllegalStateException("Missing piston payload");
                if((reopening||returned)&&actual.getBlock() instanceof net.minecraft.block.PistonBlock)
                    pistonRefresh.add(position);
                var info=serverInfo(held);
                var value=info.name;
                if(value.equals("minecraft:air")){
                    if(admittedEdit!=null&&position.equals(admittedEdit.selection().target()))admittedEdit=null;
                    serverCells.remove(c);serverBlockEntities.remove(c);reconciled=true;continue;
                }
                if(!info.supported)throw new IllegalStateException("Owned block changed to unsupported block");
                boolean changed=!value.equals(entry.getValue());
                if(changed&&joining!=null&&joining.matches(position,entry.getValue(),value)){
                    retainBlockEntity(world,c);
                    continue;
                }
                boolean edited=false;
                if(admittedEdit!=null&&position.equals(admittedEdit.selection().target())&&(changed||returned)){
                    edited=!returned&&admittedEdit.expectedState().equals(entry.getValue())&&admittedEdit.edit().after().equals(value);
                    admittedEdit=null;
                }
                if(changed&&!cooled.isEmpty()&&!reopening&&!returned&&value.equals(cooled.get(c))&&
                        GameplayLava.solidifies(entry.getValue(),value)){
                    edited=true;cooledLava++;
                }
                if(changed&&!hardened.isEmpty()&&!reopening&&!returned&&value.equals(hardened.get(c))&&
                        GameplayBlocksPalette.hardens(entry.getValue(),value)){
                    edited=true;hardenedPowder++;
                }
                if(changed&&!edited&&!GameplayBlocksLedger.canReconcileChange(entry.getValue(),value,reopening||returned))
                    throw new IllegalStateException("Invalid owned block type, orientation or wear transition");
                if((info.signalGate||info.wire)&&!circuitSupport(world,position,serverCells,info.signalGate))
                    throw new IllegalStateException("Owned circuit component lost its confirmed support");
                if(info.requiresBlockEntity)retainBlockEntity(world,c);
                if(changed){serverCells.put(c,value);reconciled=true;}
            }
        }
        if(!cooled.isEmpty())cooled.clear();
        if(!hardened.isEmpty())hardened.clear();
        if(reconciled){revision++;publishBuild();}
    }
    private void retainBlockEntity(World world,GameplayBlocksLedger.Cell cell){
        var position=pos(cell);var entity=world.getBlockEntity(position);var state=world.getBlockState(position);
        if(!(state.getBlock() instanceof ChestBlock&&chestEntity(world,position,state,entity)||
                GameplayPortableInventory.entity(world,position,state,entity)||
                GameplayBedAccess.entity(world,position,state,entity)||
                signBlock(state)&&entity instanceof SignBlockEntity sign&&validSign(sign,world,position,state)||
                fireEntity(world,position,state)!=null||furnaceEntity(state,entity)||state.isOf(Blocks.BREWING_STAND)&&brewingEntity(world,position,entity)||
                state.isOf(Blocks.COMPARATOR)&&comparatorEntity(world,position,entity)||
                state.isOf(Blocks.HOPPER)&&hopperEntity(world,position,entity)||
                state.isOf(Blocks.DROPPER)&&dropperEntity(world,position,entity)||
                state.isOf(Blocks.BARREL)&&entity instanceof BarrelBlockEntity||
                state.isOf(Blocks.ENCHANTING_TABLE)&&enchantingEntity(world,position,entity)))throw new IllegalStateException("Owned block entity missing");
        var previous=serverBlockEntities.putIfAbsent(cell,entity);
        if(previous!=null&&previous!=entity)throw new IllegalStateException("Owned block entity replaced");
    }
    private void publish(long utc,Map<GameplayBlocksLedger.Cell,String> cells){
        files.publish(revision,cells,++serverSequence,utc);
    }
    public boolean terrainCellAllowed(BlockView world,BlockPos position,boolean serverSide){
        if(world.getBlockState(position).isAir())return true;if(!supported(world.getBlockState(position)))return false;
        if(build.states.containsKey(cell(position)))return true;
        var p=intent.get();
        return p!=null&&p.plan().action()==1&&GameplayBlocksPalette.placementMatches(placementAt(p.plan(),position),state(world,position));
    }
    public double groundForFeet(BlockView world,double x,double y,double z,double half){
        double result=surface.groundForFeet(x,z,half);
        // The regular player footprint spans at most four columns. Take
        // one revision for those reads and the following prediction check.
        var index=build;
        var current=index.states;
        if(!current.isEmpty()){
            int x1=(int)Math.ceil(x+half),z1=(int)Math.ceil(z+half);
            for(int ix=(int)Math.floor(x-half);ix<x1;ix++)for(int iz=(int)Math.floor(z-half);iz<z1;iz++){
                var column=index.column(ix,iz);
                for(int i=0;i<column.size();i++){
                    var c=column.get(i);
                    if(c.y()<=y+.2)result=supportAt(world,c.pos(),x,y,z,half,result);
                }
            }
        }
        // A predicted placement contributes at most one other position.
        // Never clone the entire build just to consider that position.
        var p=intent.get();
        if(p!=null&&p.plan().action()==1){
            var target=p.plan().selection().target();
            if(x+half>target.getX()&&x-half<target.getX()+1&&z+half>target.getZ()&&z-half<target.getZ()+1&&
                    !current.containsKey(cell(target)))result=supportAt(world,target,x,y,z,half,result);
        }
        return result;
    }
    private double supportAt(BlockView world,BlockPos position,double x,double y,double z,double half,double result){
        var state=world.getBlockState(position);
        if(!supported(state))return result;
        // Use vanilla collision boxes. Stair heights vary across the cell.
        for(var box:state.getCollisionShape(world,position).getBoundingBoxes())
            if(position.getY()+box.maxY<=y+.2&&x+half>position.getX()+box.minX&&x-half<position.getX()+box.maxX&&
                    z+half>position.getZ()+box.minZ&&z-half<position.getZ()+box.maxZ)
                result=Math.max(result,position.getY()+box.maxY);
        return result;
    }
    public void close(MinecraftClient client){if(closing)return;suspend(client);tnt.close();closing=true;closeAt=System.nanoTime();if(server==null||!serverInitialized){serverClosed=true;files.close();}}
    public boolean cleanupComplete(){return closing&&serverClosed&&files.finished()&&files.failure()==null&&tnt.cleanupComplete();}
    public JsonObject evidence(MinecraftClient client){var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_blocks_controller_v1");j.addProperty("run",identity.run());j.addProperty("world_id",save.id().toString());
        j.addProperty("piston_extensions",extensions);j.addProperty("piston_retractions",retractions);
        j.addProperty("piston_cargo",blocksPushed);j.addProperty("piston_refusals",pistonRefusals);
        j.addProperty("render_owned_samples",rendered.ownedSamples());
        j.addProperty("render_chunk_probes",rendered.chunkProbes());
        j.addProperty("render_state_reads",rendered.stateReads());
        j.addProperty("ready",ready);j.addProperty("revision",revision);j.addProperty("owned_count",build.states.size());j.addProperty("block_limit",ledger.capacity);j.add("blocks",GameplayBlocksLedger.blocks(build.states));
        j.addProperty("air_swings",airSwings);
        j.addProperty("places",places);j.addProperty("breaks",breaks);j.addProperty("ground_places",groundPlaces);j.addProperty("wall_places",wallPlaces);j.addProperty("rejections",rejections);j.addProperty("cancellations",cancellations);j.addProperty("last_result",lastResult);
        j.addProperty("survival_breaks",survivalBreaks);j.addProperty("survival_preserved_ticks",survivalPreservedTicks);
        j.addProperty("sign_uses",signUses);
        j.addProperty("bed_uses",bedUses);j.addProperty("final_strikes",finalStrikes);j.addProperty("partial_releases",partialReleases);
        j.addProperty("crafting_opens",craftingOpens);j.addProperty("furnace_opens",furnaceOpens);j.addProperty("brewing_opens",brewingOpens);j.addProperty("hopper_opens",hopperOpens);j.addProperty("dropper_opens",dropperOpens);j.addProperty("ender_chest_opens",enderChestOpens);j.addProperty("shulker_opens",shulkerOpens);j.addProperty("chest_opens",chestOpens);j.addProperty("double_chest_opens",doubleChestOpens);j.addProperty("barrel_opens",barrelOpens);
        j.addProperty("enchanting_opens",enchantingOpens);
        j.addProperty("anvil_opens",anvilOpens);
        j.addProperty("grindstone_opens",grindstoneOpens);
        j.addProperty("stonecutter_opens",stonecutterOpens);
        j.addProperty("smithing_opens",smithingOpens);
        j.addProperty("button_presses",buttonPresses);
        j.addProperty("lever_toggles",leverToggles);
        j.addProperty("wire_toggles",wireToggles);
        j.addProperty("repeater_adjustments",repeaterAdjustments);
        j.addProperty("comparator_toggles",comparatorToggles);
        j.addProperty("door_toggles",doorToggles);
        j.addProperty("gate_toggles",gateToggles);
        j.addProperty("trapdoor_toggles",trapdoorToggles);
        j.addProperty("early_actions",earlyActions);
        j.add("queue_to_dispatch",queueToDispatch.json());
        j.add("queue_to_confirmation",queueToConfirmation.json());
        j.add("queue_to_world_frame",queueToWorldFrame.json());
        if(gravity!=null)gravity.evidence(j);
        j.addProperty("tnt_ignitions",tntIgnitions);j.addProperty("powered_tnt_placements",poweredPlacements);j.add("tnt",tnt.evidence());
        j.addProperty("server_respawns",serverRespawns);j.addProperty("client_respawns",clientRespawns);
        j.addProperty("equipment_uses",equipmentUses);j.addProperty("equipment_refusals",equipmentRefusals);
        j.addProperty("deposit_sites",deposits==null?0:deposits.visited());
        j.addProperty("new_deposit_sites",deposits==null?0:deposits.generated());
        j.addProperty("deposit_blocks",deposits==null?0:deposits.blocks());
        if(encounters!=null)encounters.evidence(j);
        j.addProperty("pastures",wildlife==null?0:wildlife.visited());
        j.addProperty("herds_created",wildlife==null?0:wildlife.pairs());
        j.addProperty("cane_grown",caneGrown);j.addProperty("cane_refusals",caneRefusals);
        j.addProperty("pasture_blocks_created",wildlife==null?0:wildlife.grassPlaced());
        j.addProperty("mineral_sites",minerals==null?0:minerals.visited());
        j.addProperty("new_mineral_sites",minerals==null?0:minerals.generated());
        j.addProperty("mineral_blocks",minerals==null?0:minerals.blocks());
        j.addProperty("mineral_attempts_deferred",minerals==null?0:minerals.deferred());
        j.addProperty("rod_casts",rodCasts);j.addProperty("rod_retrievals",rodRetrievals);j.addProperty("rod_refusals",rodRefusals);
        j.addProperty("throw_uses",throwUses);j.addProperty("throw_refusals",throwRefusals);
        j.addProperty("pearl_uses",pearlUses);j.addProperty("pearl_refusals",pearlRefusals);
        j.addProperty("equipment_press",equipmentPress);mobs.evidence(j);carts.evidence(j);boats.evidence(j);decorations.evidence(j);
        j.addProperty("water_pours",waterPours);j.addProperty("water_pickups",waterPickups);
        j.addProperty("water_flows",waterFlows);
        j.addProperty("lava_pours",lavaPours);j.addProperty("lava_pickups",lavaPickups);
        j.addProperty("lava_flows",lavaFlows);j.addProperty("fluid_solids",cooledLava);
        j.addProperty("powder_hardened",hardenedPowder);
        j.addProperty("logs_stripped",logsStripped);j.addProperty("paths_made",pathsMade);
        j.addProperty("copper_waxed",copperWaxed);j.addProperty("copper_unwaxed",copperUnwaxed);
        j.addProperty("copper_scraped",copperScraped);
        j.addProperty("campfire_meals",campfireMeals);j.addProperty("campfires_lit",campfiresLit);j.addProperty("campfires_out",campfiresOut);
        j.addProperty("plants_grown",meadowGrowth.grown);j.addProperty("plants_doubled",meadowGrowth.doubled);
        j.addProperty("tillings",tillings);j.addProperty("fertilizations",fertilizations);
        j.addProperty("trees_grown",treesGrown);j.addProperty("tree_cells",treeCells);j.addProperty("tree_refusals",treeRefusals);
        j.add("food_use",foodUse.evidence(client));j.add("shield_use",shieldUse.evidence());
        j.add("ranged_use",rangedUse.evidence());j.add("rocket_use",rocketUse.evidence());
        j.addProperty("world_blocks",worldBlocks);
        j.addProperty("pending",pending!=null);j.addProperty("snapshot_writes",files.writes());j.addProperty("persisted_revision",files.persistedRevision());j.addProperty("cleanup_complete",cleanupComplete());j.addProperty("controls_released",!left&&!right);
        j.addProperty("minecraft_blocks_removed_on_stop",0);j.addProperty("failure",failure.get()!=null?failure.get():files.failure());return j;}
    private void requireClient(MinecraftClient c){if(!c.isOnThread()||c.world!=clientWorld||c.player!=clientPlayer||c.getServer()!=server||!c.isIntegratedServerRunning())throw new IllegalStateException("Block client owner changed");}
    private static boolean same(Selection a,Selection b){return a.target().equals(b.target())&&a.hit().getBlockPos().equals(b.hit().getBlockPos())&&a.hit().getSide()==b.hit().getSide()&&a.ground()==b.ground()&&a.lava()==b.lava()&&a.wall()==b.wall()&&a.hit().getPos().squaredDistanceTo(b.hit().getPos())<1e-8;}
    private static boolean sameStack(PlayerEntity p,Plan plan){return p.getInventory().selectedSlot==plan.slot()&&requestedStackMatches(p,plan);}
    private static boolean requestedStackMatches(PlayerEntity p,Plan plan){
        var stack=p.getInventory().getStack(plan.slot());
        return stack.getCount()==plan.count()&&Registries.ITEM.getId(stack.getItem()).toString().equals(plan.item());
    }
    private static boolean finite(Vec3d v){return Double.isFinite(v.x)&&Double.isFinite(v.y)&&Double.isFinite(v.z);}
    private boolean supported(BlockState state){return worldBlocks?GameplayBlocksPalette.supportsState(stateName(state)):state.isOf(Blocks.STONE);}
    /** RedstoneWireBlock.canRunOnTop checks the full top face. Both
     * repeaters and comparators use AbstractRedstoneGateBlock.canPlaceAt
     * (Yarn 1.21.1+build.3) for their rigid top. Require a real foundation. */
    private static boolean circuitSupport(World world,BlockPos component,Map<GameplayBlocksLedger.Cell,String> cells,boolean gate){
        var support=component.down();
        if(!GameplayChunks.loaded(world,support)||!cells.containsKey(cell(support)))return false;
        return gate?Blocks.REPEATER.getDefaultState().canPlaceAt(world,component):
                world.getBlockState(support).isSideSolidFullSquare(world,support,Direction.UP);
    }
    // Yarn 1.21.1+build.3 ScaffoldingItem.getPlacementContext (0..270)
    // follows an existing column or row. Keep the original click for
    // the packet, but reserve, confirm and persist the resolved cell.
    private ItemPlacementContext resolvePlacement(PlayerEntity player,BlockHitResult hit){
        var stack=player.getMainHandStack();
        var initial=new ItemPlacementContext(player,Hand.MAIN_HAND,stack,hit);
        if(!(stack.getItem() instanceof net.minecraft.item.ScaffoldingItem item))return initial;
        if(stack.get(DataComponentTypes.BLOCK_STATE)!=null||stack.get(DataComponentTypes.BLOCK_ENTITY_DATA)!=null)
            throw new IllegalArgumentException("invalid_scaffold_override");
        var world=player.getWorld();
        var origin=initial.getBlockPos();
        if(!GameplayBlocksLedger.allowed(surface,cell(origin))||!GameplayChunks.loaded(world,origin)||
                !player.canInteractWithBlockAt(hit.getBlockPos(),0))throw new IllegalArgumentException("outside_build_coverage_or_reach");
        var resolved=item.getPlacementContext(initial);
        if(resolved==null)throw new IllegalArgumentException("scaffold_support");
        var target=resolved.getBlockPos();
        var owned=world.isClient?build.states:serverCells;
        if(!GameplayBlocksLedger.aboveFloor(surface,cell(target))||!GameplayChunks.loaded(world,target)||
                !GameplayScaffolding.route(origin,target,pos->GameplayBlocksLedger.aboveFloor(surface,cell(pos))&&
                        GameplayChunks.loaded(world,pos)&&GameplayScaffolding.supported(owned.get(cell(pos)))&&
                        world.getBlockState(pos).isOf(Blocks.SCAFFOLDING)))
            throw new IllegalArgumentException("outside_build_coverage_or_reach");
        var existing=world.getBlockState(target);
        if(existing.isAir()?owned.containsKey(cell(target)):
                !existing.isOf(Blocks.WATER)||!GameplayWater.state(owned.get(cell(target))))
            throw new IllegalArgumentException("occupied_target");
        return resolved;
    }

    /** The tower can change between admission and execution on the server.
     * Never let a second vanilla search place a block at a different cell. */
    public boolean admittedScaffold(ItemPlacementContext actual){
        var world=actual.getWorld();
        boolean remote=!world.isClient;
        if(!worldBlocks||(remote?world!=serverWorld:world!=clientWorld))return true;
        var player=actual.getPlayer();
        if(remote?server==null||!server.isOnThread()||player!=serverPlayer:
                !MinecraftClient.getInstance().isOnThread()||player!=clientPlayer)return false;
        var request=intent.get();
        if(closing||failure.get()!=null||player==null||actual.getHand()!=Hand.MAIN_HAND||request==null||
                !request.sendingPlacement()&&request.dispatchedAt()==0)return false;
        var plan=request.plan();
        if(plan.action()!=1||!GameplayScaffolding.supported(plan.expectedState())||
                !plan.selection().target().equals(actual.getBlockPos())||!sameStack(player,plan))return false;
        try{
            return placementState(player,plan.selection()).equals(plan.expectedState());
        }catch(IllegalArgumentException stale){return false;}
    }

    /** Only substitute the missing support where the captured surface
     * actually meets this cell. Higher layers use vanilla propagation. */
    public boolean scaffoldFloor(BlockView level,BlockPos pos){
        if(!(level instanceof World world)||!worldBlocks||closing||failure.get()!=null)return false;
        boolean host=!world.isClient;
        if(host?server==null||!server.isOnThread()||world!=serverWorld:
                !MinecraftClient.getInstance().isOnThread()||world!=clientWorld)return false;
        var grid=surface;
        if(!dev.minecome.terrain.GroundCollision.supports(world,grid,host)||!GameplayBlocksLedger.allowed(grid,cell(pos))||
                !GameplayChunks.loaded(world,pos)||pos.getY()!=GameplayBlocksLedger.surfaceBaseY(grid.heightAt(pos.getX()+.5,pos.getZ()+.5))||
                !world.getBlockState(pos.down()).isAir())return false;
        var existing=world.getBlockState(pos);
        if(existing.isAir())return true;
        var held=(host?serverCells:build.states).get(cell(pos));
        if(existing.isOf(Blocks.WATER))return GameplayWater.state(held);
        if(!existing.isOf(Blocks.SCAFFOLDING))return false;
        var request=intent.get();
        return GameplayScaffolding.supported(held)||request!=null&&request.plan().action()==1&&
                pos.equals(request.plan().selection().target())&&GameplayScaffolding.supported(request.plan().expectedState());
    }

    private String placementState(PlayerEntity player,Selection selected){
        var stack=player.getMainHandStack();
        if(!(stack.getItem() instanceof BlockItem item)||(!worldBlocks&&!stack.isOf(Items.STONE))||
            (worldBlocks&&!GameplayBlocksPalette.supportsBlock(Registries.BLOCK.getId(item.getBlock()).toString())))throw new IllegalArgumentException("unsupported_block_item");
        if(item.getBlock()==Blocks.BREWING_STAND||item.getBlock()==Blocks.HOPPER||item.getBlock()==Blocks.DROPPER||
                item.getBlock() instanceof net.minecraft.block.CampfireBlock||item.getBlock() instanceof ChestBlock||
           GameplayPortableInventory.block(item.getBlock())){
            // Even a factory-fresh container can carry inventory metadata.
            // Compare against the registered stack, including its empty slots.
            var defaults=stack.getDefaultComponents();
            for(var type:List.of(DataComponentTypes.BLOCK_STATE,DataComponentTypes.BLOCK_ENTITY_DATA,
                    DataComponentTypes.LOCK,DataComponentTypes.CONTAINER,DataComponentTypes.CONTAINER_LOOT))
                if(type==DataComponentTypes.CONTAINER&&item.getBlock() instanceof net.minecraft.block.ShulkerBoxBlock){
                    if(!GameplayPortableInventory.regularBoxContents(stack))
                        throw new IllegalArgumentException("invalid_shulker_contents");
                }else if(!Objects.equals(stack.get(type),defaults.get(type)))
                    throw new IllegalArgumentException("invalid_container_override");
        }
        if(GameplayMeadow.IDS.contains(Registries.BLOCK.getId(item.getBlock()).toString())){
            if(stack.get(DataComponentTypes.BLOCK_STATE)!=null||stack.get(DataComponentTypes.BLOCK_ENTITY_DATA)!=null)
                throw new IllegalArgumentException("invalid_plant_override");
            var world=player.getWorld();
            var owners=world.isClient?build.states:serverCells;
            var pos=selected.target();
            // Vanilla canPlaceAt below checks the actual substrate. A
            // sampled host floor has no plantable Minecraft soil.
            if(selected.ground()||!owners.containsKey(cell(pos.down()))||!GameplayChunks.loaded(world,pos.down())||
                    !GameplayBlocksLedger.aboveFloor(surface,cell(pos)))
                throw new IllegalArgumentException("plant_requires_soil");
            if(item.getBlock() instanceof net.minecraft.block.TallPlantBlock){
                if(!world.getBlockState(pos).isAir()||owners.containsKey(cell(pos))||
                        !openPlantSpace(world,pos.up(),owners))
                    throw new IllegalArgumentException("plant_needs_space");
            }
        }
        if(item.getBlock()==Blocks.SUGAR_CANE){
            if(!stack.isOf(Items.SUGAR_CANE)||stack.get(DataComponentTypes.BLOCK_STATE)!=null||
                    stack.get(DataComponentTypes.BLOCK_ENTITY_DATA)!=null)
                throw new IllegalArgumentException("invalid_cane_override");
            var target=selected.target();
            if(selected.ground()||!GameplayBlocksLedger.aboveFloor(surface,cell(target))||
                    !GameplayCane.support(player.getWorld(),target,player.getWorld().isClient?build.states:serverCells))
                throw new IllegalArgumentException("cane_needs_owned_support_and_water");
        }
        if(item.getBlock() instanceof net.minecraft.block.SaplingBlock){
            if(selected.ground()||!GameplayTrees.soil(player.getWorld(),selected.target(),build.states))
                throw new IllegalArgumentException("sapling_requires_dirt");
            if(stack.get(DataComponentTypes.BLOCK_STATE)!=null)throw new IllegalArgumentException("invalid_sapling_override");
        }
        if(item.getBlock() instanceof net.minecraft.block.LeavesBlock&&stack.get(DataComponentTypes.BLOCK_STATE)!=null)
            throw new IllegalArgumentException("invalid_leaves_override");
        if(item.getBlock() instanceof net.minecraft.block.CropBlock){
            var below=selected.target().down();
            if(selected.ground()||!build.states.containsKey(cell(below))||!GameplayChunks.loaded(player.getWorld(),below)||
                    !player.getWorld().getBlockState(below).isOf(Blocks.FARMLAND))
                throw new IllegalArgumentException("owned_farmland_required");
        }
        if((item.getBlock() instanceof net.minecraft.block.CropBlock||item.getBlock()==Blocks.FARMLAND)&&
                stack.get(DataComponentTypes.BLOCK_STATE)!=null)
            throw new IllegalArgumentException("invalid_garden_override");
        // ObserverBlock.getPlacementState and DispenserBlock.getPlacementState
        // establish facing from the player. Do not manufacture power or
        // a different facing through command-supplied block components.
        if(item.getBlock()==Blocks.OBSERVER&&(!stack.isOf(Items.OBSERVER)||
                stack.get(DataComponentTypes.BLOCK_STATE)!=null||stack.get(DataComponentTypes.BLOCK_ENTITY_DATA)!=null))
            throw new IllegalArgumentException("invalid_observer_override");
        if(item.getBlock()==Blocks.TARGET&&(!stack.isOf(Items.TARGET)||
                stack.get(DataComponentTypes.BLOCK_STATE)!=null||stack.get(DataComponentTypes.BLOCK_ENTITY_DATA)!=null))
            throw new IllegalArgumentException("invalid_target_override");
        if(item.getBlock()==Blocks.DROPPER&&!stack.isOf(Items.DROPPER))
            throw new IllegalArgumentException("invalid_dropper_item");
        if(item.getBlock() instanceof net.minecraft.block.PistonBlock){
            if(stack.get(DataComponentTypes.BLOCK_STATE)!=null)throw new IllegalArgumentException("invalid_piston_override");
            if(!GameplayBlocksLedger.aboveFloor(surface,cell(selected.target())))
                throw new IllegalArgumentException("piston_below_floor");
        }
        if(item.getBlock()==Blocks.LADDER){
            if(selected.ground())throw new IllegalArgumentException("ladder_requires_support");
            if(stack.get(DataComponentTypes.BLOCK_STATE)!=null)throw new IllegalArgumentException("invalid_ladder_override");
        }
        if(item.getBlock() instanceof DoorBlock){
            // Yarn 1.21.1+build.3 TallBlockItem.place (0..57) clears the
            // upper cell before BlockItem.place. Never replace a different
            // object there or allow a state component to split the pair.
            var base=selected.target();var above=base.up();var world=player.getWorld();
            var cells=build.states;
            if(!GameplayBlocksLedger.allowed(surface,cell(above))||!GameplayChunks.loaded(world,above))
                throw new IllegalArgumentException("outside_build_coverage_or_reach");
            if(!world.getBlockState(above).isAir()||cells.containsKey(cell(above)))
                throw new IllegalArgumentException("door_headroom_blocked");
            if(!world.getBlockState(base).isAir()||cells.containsKey(cell(base)))
                throw new IllegalArgumentException("occupied_target");
            if(!selected.ground()&&(!cells.containsKey(cell(base.down()))||
                    !world.getBlockState(base.down()).isSideSolidFullSquare(world,base.down(),Direction.UP)))
                throw new IllegalArgumentException("door_requires_support");
            if(stack.get(DataComponentTypes.BLOCK_STATE)!=null)throw new IllegalArgumentException("invalid_door_override");
        }
        // Yarn 1.21.1+build.3 Items registers REDSTONE as an AliasedBlockItem
        // for REDSTONE_WIRE. Keep the vanilla stack and placement packet.
        boolean comparator=item.getBlock()==Blocks.COMPARATOR;
        boolean gate=item.getBlock()==Blocks.REPEATER||comparator;
        if(gate||item.getBlock()==Blocks.REDSTONE_WIRE){
            var world=player.getWorld();var target=selected.target();var confirmed=build.states;
            if(!stack.isOf(comparator?Items.COMPARATOR:gate?Items.REPEATER:Items.REDSTONE)||selected.ground()||!world.getBlockState(target).isAir()||
                    !circuitSupport(world,target,confirmed,gate)||!state(world,target.down()).equals(confirmed.get(cell(target.down()))))
                throw new IllegalArgumentException(comparator?"comparator_requires_owned_support":gate?"repeater_requires_owned_support":"wire_requires_owned_solid_support");
            if(stack.get(DataComponentTypes.BLOCK_STATE)!=null||comparator&&stack.get(DataComponentTypes.BLOCK_ENTITY_DATA)!=null)
                throw new IllegalArgumentException(comparator?"invalid_comparator_override":gate?"invalid_repeater_override":"invalid_wire_override");
        }
        // Pinned ItemPlacementContext/BlockItem placement: replacement, half,
        // facing, stair neighbors and collision stay under vanilla control.
        // See runtime/evidence/block-shapes-source-20261106.
        var context=resolvePlacement(player,selected.hit());
        if(!context.canPlace())throw new IllegalArgumentException("occupied_target");
        boolean light=lightItem(item.getBlock());
        if(light&&stack.get(DataComponentTypes.BLOCK_STATE)!=null)throw new IllegalArgumentException("invalid_light_override");
        boolean sign=item.getBlock() instanceof SignBlock;
        if(sign&&(stack.get(DataComponentTypes.BLOCK_STATE)!=null||stack.get(DataComponentTypes.BLOCK_ENTITY_DATA)!=null))
            throw new IllegalArgumentException("invalid_sign_override");
        // Yarn SignItem extends VerticallyAttachableBlockItem. Resolve
        // the real wall/standing choice using the same vanilla entry as torches.
        var state=(light||sign)&&item instanceof GameplayTorchInvoker attachable?
                attachable.minecome$torchState(context):item.getBlock().getPlacementState(context);
        if(light&&state==null)throw new IllegalArgumentException("light_requires_support");
        if(item.getBlock()==Blocks.SCAFFOLDING&&(state==null||!GameplayScaffolding.supported(stateName(state))))
            throw new IllegalArgumentException("scaffold_support");
        if(state==null||!state.canPlaceAt(player.getWorld(),context.getBlockPos())||!player.getWorld().canPlace(state,context.getBlockPos(),ShapeContext.of(player)))throw new IllegalArgumentException("vanilla_placement_collision");
        if(sign&&(!signBlock(state)||!GameplaySigns.supported(stateName(state))))
            throw new IllegalArgumentException("invalid_sign_state");
        if(sign||light){
            // VerticallyAttachableBlockItem.getPlacementState (Yarn 1.21.1+build.3,
            // 24..119) can select the adjacent wall even for a floor hit.
            // Validate the winning support, never infer it from the click.
            var world=player.getWorld();var target=selected.target();
            boolean upright=state.getBlock() instanceof SignBlock||standingLight(state);
            if(!upright||!fixtureFloor(state,world,target)){
                var support=state.contains(Properties.HORIZONTAL_FACING)?
                        target.offset(state.get(Properties.HORIZONTAL_FACING).getOpposite()):
                        upright?target.down():target.up();
                var owned=world.isClient?build.states:serverCells;
                var owner=owned.get(cell(support));
                if(owner==null||!GameplayChunks.loaded(world,support)||!owner.equals(state(world,support)))
                    throw new IllegalArgumentException(sign?"sign_requires_support":"light_requires_support");
            }
        }
        if(state.isOf(Blocks.LADDER)){
            // Inspected LadderBlock.canPlaceAt and getPlacementState in
            // Yarn 1.21.1+build.3. A side other than the one clicked can
            // win the vanilla direction search, so check the actual backing.
            var backing=selected.target().offset(state.get(LadderBlock.FACING).getOpposite());
            var owned=build.states.get(cell(backing));
            if(owned==null||!GameplayChunks.loaded(player.getWorld(),backing)||
                    !owned.equals(state(player.getWorld(),backing)))
                throw new IllegalArgumentException("ladder_requires_support");
        }
        if(state.getBlock() instanceof BedBlock)
            GameplayBedAccess.checkPlacement(player,selected.target(),state,surface,build.states);
        if(state.getBlock() instanceof DoorBlock){
            // DoorBlock.onPlaced (0..23) writes a copy with only HALF
            // changed. Check collisions with both panels before dispatch.
            if(state.get(DoorBlock.HALF)!=DoubleBlockHalf.LOWER||
                    !player.getWorld().canPlace(state.with(DoorBlock.HALF,DoubleBlockHalf.UPPER),selected.target().up(),ShapeContext.of(player)))
                throw new IllegalArgumentException("door_headroom_blocked");
        }
        // Pinned BlockItem.placeFromNbt applies BLOCK_STATE after ordinary
        // placement (runtime/evidence/world-blocks-source-20261106/BlockItem.txt).
        // Predict that same vanilla override, including command-created log axes.
        var component=stack.get(DataComponentTypes.BLOCK_STATE);
        if(component!=null){
            var overridden=component.applyToState(state);
            // A command-supplied component cannot manufacture water, remove
            // it, or turn a wet half into an unsupported double slab.
            if(state.contains(Properties.WATERLOGGED)&&
                    !state.get(Properties.WATERLOGGED).equals(overridden.get(Properties.WATERLOGGED)))
                throw new IllegalArgumentException("invalid_water_override");
            // Overrides must not bypass vanilla support selection or power updates.
            if((mountedSwitch(state.getBlock())||floorCover(state.getBlock())||state.isOf(Blocks.REDSTONE_LAMP)||
                    state.getBlock() instanceof FenceGateBlock||state.getBlock() instanceof TrapdoorBlock)&&overridden!=state)
                throw new IllegalArgumentException("invalid_power_override");
            state=overridden;
        }
        if(!context.getBlockPos().equals(selected.target())||state==null||!supported(state))throw new IllegalArgumentException("unsupported_placement_state");
        if(!state.getFluidState().isEmpty()){
            var target=selected.target();
            if(!GameplayBlocksLedger.aboveFloor(surface,cell(target))||
                    !GameplayWater.carrier(build.states.get(cell(target)))||
                    player.getWorld().getFluidState(target).isEmpty())
                throw new IllegalArgumentException("invalid_water_override");
        }
        if(selected.wall()){
            var world=player.getWorld();var pos=selected.target();
            if(state.hasBlockEntity()||falling(state)||!state.getFluidState().isEmpty()||
                    !Block.isShapeFullCube(state.getOutlineShape(world,pos,ShapeContext.of(player)))||
                    !Block.isShapeFullCube(state.getCollisionShape(world,pos,ShapeContext.of(player))))
                throw new IllegalArgumentException("wall_cube_required");
        }
        if(floorCover(state.getBlock())){
            // A click on the host floor uses only the current sampled column.
            // An ordinary block placement must be supported by owned geometry.
            BlockPos below=selected.target().down();
            if(selected.ground()?!coverFloor(state,player.getWorld(),selected.target()):
                    !build.states.containsKey(cell(below))||!GameplayChunks.loaded(player.getWorld(),below)||
                            player.getWorld().getBlockState(below).isAir()||!state.canPlaceAt(player.getWorld(),selected.target()))
                throw new IllegalArgumentException("unowned_floor_support");
        }
        if(mountedSwitch(state.getBlock())){
            var support=switch(state.get(WallMountedBlock.FACE)){
                case FLOOR -> selected.target().down();
                case CEILING -> selected.target().up();
                case WALL -> selected.target().offset(state.get(WallMountedBlock.FACING).getOpposite());
            };
            if(selected.ground()?state.get(WallMountedBlock.FACE)!=BlockFace.FLOOR||!buttonFloor(player.getWorld(),selected.target()):
                    !build.states.containsKey(cell(support)))throw new IllegalArgumentException("unowned_switch_support");
        }
        // Command-created state components can change geometry after vanilla's
        // initial collision check; never admit an overridden shape inside an entity.
        if(!player.getWorld().canPlace(state,selected.target(),ShapeContext.of(player)))throw new IllegalArgumentException("vanilla_placement_collision");
        return stateName(state);
    }
    private static String state(BlockView world,BlockPos p){return stateName(world.getBlockState(p));}
    public static String stateName(BlockState state){
        if(state.isAir())return "minecraft:air";
        var name=new StringBuilder(Registries.BLOCK.getId(state.getBlock()).toString());
        if(!state.getEntries().isEmpty()){
            var values=new TreeMap<String,String>();
            for(var entry:state.getEntries().entrySet())values.put(entry.getKey().getName(),propertyName(entry.getKey(),entry.getValue()));
            name.append('[');boolean first=true;for(var entry:values.entrySet()){if(!first)name.append(',');first=false;name.append(entry.getKey()).append('=').append(entry.getValue());}name.append(']');
        }
        return name.toString();
    }
    @SuppressWarnings({"rawtypes","unchecked"})
    private static String propertyName(net.minecraft.state.property.Property property,Comparable value){return property.name(value);}
    private static GameplayBlocksLedger.Cell cell(BlockPos p){return new GameplayBlocksLedger.Cell(p);}
    private static BlockPos pos(GameplayBlocksLedger.Cell c){return c.pos();}
}
