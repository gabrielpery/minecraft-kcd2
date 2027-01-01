package dev.minecome.hud;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.minecome.gameplay.GameplayWorld;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayCombat;
import dev.minecome.gameplay.GameplayProjectiles;
import dev.minecome.gameplay.GameplayAimReader;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import dev.minecome.terrain.GameplayMovement;
import dev.minecome.terrain.GameplayStepClock;
import dev.minecome.terrain.GameplayMovementKeys;
import dev.minecome.terrain.GameplayInputTiming;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.DeathScreen;
import net.minecraft.text.Text;
import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.option.GraphicsMode;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Persistent vanilla guest/HUD, optionally attached to captured host terrain. */
public final class GameplaySession {
    private static final Logger LOG=LoggerFactory.getLogger("MineComeGameplay");
    private static volatile GameplaySession active;
    private final Path root,directory,stopFile;
    private final HudStreamProducer.Identity identity;
    private final boolean standalone=Boolean.getBoolean("minecome.gameplayStandalone");
    private final String fixtureMode=System.getProperty("minecome.gameplayFixture","");
    private final GameplayAudio audio=new GameplayAudio(!standalone&&fixtureMode.isEmpty()&&Boolean.getBoolean("minecome.gameplaySounds"));
    static GameplayAudio audio(){var s=active;return s==null?null:s.audio;}
    private final boolean nativeWalkingCheck=Boolean.getBoolean("minecome.gameplayThirdPersonWalkingCheck");
    private final boolean scriptedWorld=Boolean.getBoolean("minecome.gameplayScriptedWorld");
    private final int travelMetres=Integer.getInteger("minecome.gameplayTravelMetres",0);
    private GameplayTravelCheck travelCheck;
    private GameplaySavedTripCheck savedTrip;
    private final boolean chatMode=Boolean.getBoolean("minecome.gameplayChat");
    private final boolean flightMode=Boolean.getBoolean("minecome.gameplayFlight");
    private final boolean handsMode=Boolean.getBoolean("minecome.gameplayHands"); private final boolean worldBlocksMode=Boolean.getBoolean("minecome.gameplayWorldBlocks");
    private final boolean blocksMode=Boolean.getBoolean("minecome.gameplayBlocks");
    private final boolean movementMode=blocksMode||Boolean.getBoolean("minecome.gameplayMovement");
    private final HudStreamLayout layout=HudStreamLayout.configured();
    private final HudReadback readback=new HudReadback();
    private GameplayCaptureCadence captureCadence;
    private boolean rawLayers;
    private long postFlushCompletions,idlePolls,idleCompletions,thirdPolls,thirdCompletions;
    private long preDrawPolls,preDrawCompletions;
    private final GameplayWorldLayers worldLayers=new GameplayWorldLayers();
    private JsonObject frameWorldCamera;
    private GameplayPortrait portrait;
    private long nextPortraitCheck,portraitFrames;
    private int dialogueShots,lastPortrait;
    private final HudInputGate gate=new HudInputGate(movementMode,blocksMode,chatMode);
    private long worldLoadStarted=System.nanoTime();
    private volatile GameplayWorld save;
    private HudStreamProducer output;
    private final java.util.List<java.util.function.Consumer<HudReadback.Completed>> captureObservers=new java.util.ArrayList<>();
    private HudLayerPixels.ReadbackPool readbackPool;
    private HudInputReader input;
    private long travelHintFrames,waypointFrames,dialogueHintFrames;
    private GameplayPreload preload;
    private boolean startupHint;
    private long controlsAt,startupHintFrames,startupReadyFrames;
    private HudVanillaUiAdapter ui;
    private GameplayPersistenceFixture fixture;
    private volatile GameplayMovement movement;
    public static boolean controlsPlayerTravel(){var s=active;return s!=null&&s.worldBlocksMode;}
    public static GameplayMovement commandMovement(){var s=active;return s==null?null:s.movement;}
    public static void confirmedPlayerTeleport(net.minecraft.server.network.ServerPlayerEntity player){
        var session=active;
        var owner=session==null?null:session.movement;
        if(owner!=null)owner.confirmedTeleport(player);
    }
    public static void acceptedPlayerMotion(net.minecraft.server.network.ServerPlayerEntity player){
        var session=active;
        var owner=session==null?null:session.movement;
        if(owner!=null)owner.acceptedMotion(player);
    }
    private GameplayMovementFixture movementFixture;
    private volatile GameplayBlocks blocks;
    private GameplayAimReader aimReader;
    private final GameplayNativeViewAdmission nativeView=new GameplayNativeViewAdmission(); private volatile int desiredPerspective;
    private boolean nativePerspectiveObserved; private int lastAcknowledgedPerspective;
    private GameplayBlocksFixture blocksFixture;
    private GameplayTerrainFixture terrainFixture;
    private GameplayChatFixture chatFixture;
    private GameplayFlightFixture flightFixture;
    private GameplayElytraFixture elytraFixture;
    private GameplayHandsFixture handsFixture; private GameplayWorldBlocksFixture worldBlocksFixture; private int renderedWorldBlocks,renderedEnchantingBooks; private long worldBlockFrames,worldOutlineFrames;
    private GameplayShapesFixture shapesFixture; private GameplayDepthFixture depthFixture;
    private GameplayPlayerFixture playerFixture; private boolean playerFrameRendered; private long playerRenderFrames; private net.minecraft.client.option.Perspective oldPerspective;
    private GameplayRedstoneFixture redstoneFixture;
    private GameplayConnectedBlocksFixture connectedFixture; private GameplayShapeWalkingFixture shapeWalkingFixture;
    private GameplayNativeWalkingFixture nativeWalkingFixture;
    private final GameplayBlockViews.Planner blockViews=new GameplayBlockViews.Planner();
    private final GameplayBlockPass<net.minecraft.block.BlockState> blockPass=new GameplayBlockPass<>();
    private GameplayCourtyardWalk courtyardWalk;
    private GameplayRateProbe rateProbe;
    private final int targetFps=Integer.parseInt(System.getProperty("minecome.gameplayFps",Integer.toString(GameplayCaptureCadence.RENDER_FPS)));
    private GameplayFoodFixture foodFixture;
    private final boolean combatMode=Boolean.getBoolean("minecome.gameplayCombat");
    private GameplayCombat combat;
    private GameplayCombatFixture combatFixture;
    private GameplayNativeCombatFixture nativeCombatFixture;
    private GameplayIncomingCombatFixture incomingCombatFixture;
    private final boolean incomingCombatCheck=Boolean.getBoolean("minecome.gameplayIncomingCombatCheck");
    private final boolean nativeCombatCheck=Boolean.getBoolean("minecome.gameplayCombatCheck");
    private GameplayRespawn respawn;
    private final HudRespawnPublication respawnPublication=new HudRespawnPublication();
    private boolean deathExitConfirmed,deathExitReleased;
    private long deathExitAt;
    private GameplayRespawnFixture respawnFixture;
    private final boolean nativeRespawnCheck=Boolean.getBoolean("minecome.gameplayRespawnCheck");
    private GameplayTntFixture tntFixture;
    private final boolean nativeTntCombatCheck=Boolean.getBoolean("minecome.gameplayTntCombatCheck");
    private final boolean nativeTntCheck=Boolean.getBoolean("minecome.gameplayTntCheck")||nativeTntCombatCheck;
    private GameplayFurnaceFixture furnaceFixture;
    private GameplayBrewingFixture brewingFixture;
    private GameplayChestFixture chestFixture;
    private GameplayHopperFixture hopperFixture;
    private GameplayGardenFixture gardenFixture;
    private GameplayScenarioFixture<?> scenarioFixture;
    private GameplayComparatorFixture comparatorFixture;
    private GameplayPistonFixture pistonFixture;
    private GameplayIrrigationFixture irrigationFixture;
    private GameplayWaterFixture waterFixture;
    private GameplayToolsFixture toolsFixture;
    private GameplayMobFixture mobFixture;
    private GameplayPursuitFixture pursuitFixture;
    private GameplayStonecuttingFixture stonecuttingFixture;
    private GameplayRaidFixture raidFixture;
    private GameplayStorageFixture storageFixture;
    private GameplayEnchantingFixture enchantingFixture;
    private GameplayAnvilFixture anvilFixture;
    private GameplayGrindstoneFixture grindstoneFixture;
    private GameplaySmithingFixture smithingFixture;
    private final boolean nativeGrindstoneCheck=Boolean.getBoolean("minecome.gameplayGrindstoneCheck");
    private final boolean nativeSmithingCheck=Boolean.getBoolean("minecome.gameplaySmithingCheck");
    private final boolean nativeFurnaceCheck=Boolean.getBoolean("minecome.gameplayFurnaceCheck");
    private final boolean nativeElytraCheck=Boolean.getBoolean("minecome.gameplayElytraCheck");
    private final int chainSize=Integer.parseInt(System.getProperty("minecome.gameplayTntChainSize","0"));
    private final boolean nativeTradingCheck=Boolean.getBoolean("minecome.gameplayTradingCheck");
    private final boolean nativeRideCheck=Boolean.getBoolean("minecome.gameplayRideCheck");
    private final boolean nativeStorageCheck=Boolean.getBoolean("minecome.gameplayStorageCheck");
    private final boolean nativeEnchantingCheck=Boolean.getBoolean("minecome.gameplayEnchantingCheck");
    private final boolean nativeAnvilCheck=Boolean.getBoolean("minecome.gameplayAnvilCheck");
    private GameplayCraftingFixture craftingFixture;
    private final boolean nativeCraftingCheck=Boolean.getBoolean("minecome.gameplayCraftingCheck");
    private GameplayDropsFixture dropsFixture;
    private final boolean nativeDropsCheck=Boolean.getBoolean("minecome.gameplayDropsCheck");
    private int renderedMobs,renderedDecorations;
    private java.util.List<GameplayMobRenderer.Mob> renderedMobDetails=java.util.List.of();
    private java.util.List<Integer> burningTokens=java.util.List.of();
    private long actorFireFrames;
    private long mobRenderFrames;
    private java.util.List<GameplayVehicleRenderer.Vehicle> renderedVehicleDetails=java.util.List.of();
    private long cartRenderFrames,boatRenderFrames;
    private int renderedDroppedItems; private long droppedItemRenderFrames;
    private int renderedExperienceOrbs,renderedFallingAnvils,renderedFallingGranular;
    private long experienceOrbFrames;
    private java.util.List<GameplayDroppedItemRenderer.Item> renderedDropDetails=java.util.List.of();
    private int renderedMiningStage=-1;
    private long miningFrames;
    private GameplayParticles.Counts renderedParticles=GameplayParticles.Counts.EMPTY;
    private int renderedTnt;private long tntRenderFrames,hitParticleFrames,blastParticleFrames,waterParticleFrames,fireworkParticleFrames;
    private java.util.List<GameplayTntRenderer.Tnt> renderedTntDetails=java.util.List.of();
    private int renderedProjectiles;private long projectileRenderFrames;
    private java.util.List<GameplayProjectileRenderer.Projectile> renderedProjectileDetails=java.util.List.of();
    private int renderedTerrainOccluders; private long terrainDepthFrames;
    private net.minecraft.util.math.BlockPos outlinedBlock;
    private boolean handFrameRendered;
    private long handRenderStarts,handRenderPasses,handCapturedFrames;
    private Object world,player,server;
    private boolean opening,ready,stopping,writerFinished,shutdownRequested,frameTransparent,sessionReportWritten;
    private long readyAt,stopAt,writerAt,inputEvents;
    private long focusPauses,focusResumes;
    private long hudToggles,hiddenHudFrames,restoredHudFrames;
    private final GameplayItemKeys itemKeys=new GameplayItemKeys();
    private final GameplayInputTiming inputTiming=new GameplayInputTiming();
    private long uiWarmupAt; private int uiWarmupFrames; private boolean uiWarmupComplete;
    private int captureId,lastReadbackId;
    private long sideDraws,sideCulled;
    private String stopReason="not_stopped",failure;
    private JsonObject fixtureResult;
    private int[] priorBlend;
    private net.minecraft.client.tutorial.TutorialStep oldTutorial;
    private Boolean oldPause,oldHidden,oldFullscreen,oldVsync;
    private Integer oldScale,oldFps;
    private GraphicsMode oldGraphics;
    private int oldWidth,oldHeight;
    private long hiddenWindow,focusLossCallbacksAfterHide,desktopSwapsSkipped;
    private Boolean oldWindowVisible,oldFocusOnShow;
    private boolean windowHideRequested,windowHideVerified,clientFocusedBeforeHide;
    private boolean inputConnectedSeen,inputArmedSeen;
    private JsonObject windowCleanup;

    private GameplaySession(Path root,Path directory,HudStreamProducer.Identity identity)throws IOException{
        if(!root.isAbsolute()||!directory.isAbsolute())throw new IllegalArgumentException("Absolute gameplay paths required");
        this.root=root.toRealPath();this.directory=directory.normalize();this.identity=identity;
        Path parent=directory.getParent().toRealPath();
        boolean reopen=Boolean.getBoolean("minecome.gameplaySavedTrip");
        boolean courtyard=Boolean.getBoolean("minecome.gameplayCourtyardCheck");
        if(chainSize!=0&&((chainSize!=10&&chainSize!=20&&chainSize!=30)||!nativeTntCheck||nativeTntCombatCheck||
                !combatMode||scriptedWorld||courtyard||!Boolean.getBoolean("minecome.gameplayExplore")||
                !System.getProperty("minecome.playLaunch","").isEmpty()))
            throw new IllegalArgumentException("TNT chain requires an isolated live Explore check");
        if(nativeRideCheck&&(nativeTradingCheck||!flightMode||!chatMode||!handsMode||travelMetres!=0||reopen))
            throw new IllegalArgumentException("Ride requires an isolated live Explore session with flight controls");
        if((nativeTradingCheck||nativeRideCheck)&&(standalone||!worldBlocksMode||!Boolean.getBoolean("minecome.gameplayExplore")||
                !fixtureMode.isEmpty()||scriptedWorld||combatMode||courtyard||nativeWalkingCheck||nativeElytraCheck||
                nativeDropsCheck||nativeCraftingCheck||nativeFurnaceCheck||nativeStorageCheck||nativeEnchantingCheck||
                nativeAnvilCheck||nativeGrindstoneCheck||nativeSmithingCheck||nativeRespawnCheck||nativeCombatCheck||
                nativeTntCheck||nativeTntCombatCheck||incomingCombatCheck||!System.getProperty("minecome.playLaunch","").isEmpty()))
            throw new IllegalArgumentException("Trading and riding each require their own disposable connected world");
        if(scriptedWorld){
            int checks=(nativeElytraCheck?1:0)+(nativeTntCheck?1:0)+(travelMetres>0?1:0)+(reopen?1:0)+(courtyard?1:0);
            if(standalone||!worldBlocksMode||!Boolean.getBoolean("minecome.gameplayExplore")||
                    !fixtureMode.isEmpty()||checks!=1||nativeWalkingCheck||combatMode||
                    nativeDropsCheck||nativeCraftingCheck||nativeFurnaceCheck||nativeStorageCheck||nativeEnchantingCheck||
                    nativeAnvilCheck||nativeGrindstoneCheck||nativeSmithingCheck||nativeRespawnCheck||nativeTntCombatCheck)
                throw new IllegalArgumentException("Scripted world requires one isolated connected check");
            if(travelMetres>0)travelCheck=new GameplayTravelCheck(parent,identity.run(),travelMetres);
            if(reopen)savedTrip=new GameplaySavedTripCheck(this.root,parent,identity.run());
        }else if(travelMetres!=0||reopen)throw new IllegalArgumentException("Travel check requires isolated scripted input");
        if(courtyard){
            if(standalone||!worldBlocksMode||!fixtureMode.isEmpty()||nativeWalkingCheck)throw new IllegalArgumentException("Connected courtyard test required");
            courtyardWalk=new GameplayCourtyardWalk(parent,identity.run());
            if(!scriptedWorld)rateProbe=new GameplayRateProbe(parent,identity.run());
        }
        if(!parent.startsWith(this.root.resolve("runtime/evidence")))throw new IOException("Gameplay session output must be inside runtime/evidence");
        Path requested=Path.of(System.getProperty("minecome.gameplayStopFile",parent.resolve("session.stop").toString())).toAbsolutePath().normalize();
        if(!requested.getParent().equals(parent))throw new IOException("Gameplay stop file must be in this session directory");
        stopFile=requested;
        if(Boolean.getBoolean("minecome.gameplayExchange")&&(standalone||!worldBlocksMode||
                !Boolean.getBoolean("minecome.gameplayHiddenStart")||!fixtureMode.isEmpty()))
            throw new IllegalArgumentException("The memory bridge requires a connected WorldBlocks client");
        String launch=System.getProperty("minecome.playLaunch","");
        if(!launch.isEmpty()){
            boolean testPreload=standalone&&(fixtureMode.equals("create")||fixtureMode.equals("resume"));
            if(!Boolean.getBoolean("minecome.gameplayHiddenStart")||!testPreload&&
                    (standalone||scriptedWorld||!combatMode||!worldBlocksMode||!Boolean.getBoolean("minecome.gameplayExplore")))
                throw new IllegalArgumentException("Unexpected Play launch mode");
            startupHint=!standalone;
            preload=new GameplayPreload(parent,launch,identity.run(),identity.targetPid(),identity.targetStart());
        }
        if(!fixtureMode.isEmpty()&&!standalone)throw new IllegalArgumentException("Persistence fixture requires standalone gameplay");
        if(combatMode&&!worldBlocksMode)throw new IllegalArgumentException("Combat requires WorldBlocks");
        if(incomingCombatCheck&&(standalone||!combatMode||!fixtureMode.isEmpty()||nativeCombatCheck||nativeWalkingCheck||nativeDropsCheck||nativeCraftingCheck||nativeFurnaceCheck||nativeStorageCheck||nativeRespawnCheck||nativeTntCheck))throw new IllegalArgumentException("Incoming combat check requires connected Combat without another fixture");
        if(nativeTntCombatCheck&&!combatMode)throw new IllegalArgumentException("TNT combat check requires native combat");
        if(nativeTntCheck&&(standalone||!worldBlocksMode||!fixtureMode.isEmpty()||nativeWalkingCheck||nativeDropsCheck||nativeCraftingCheck||nativeFurnaceCheck||nativeStorageCheck||nativeRespawnCheck||nativeCombatCheck))throw new IllegalArgumentException("Native TNT check requires connected WorldBlocks without another fixture");
        if(nativeCombatCheck&&(standalone||!combatMode||!fixtureMode.isEmpty()||nativeWalkingCheck||nativeDropsCheck||nativeCraftingCheck||nativeFurnaceCheck||nativeStorageCheck||nativeRespawnCheck))throw new IllegalArgumentException("Native combat check requires connected Combat without another fixture");
        if(nativeRespawnCheck&&(standalone||!worldBlocksMode||!fixtureMode.isEmpty()||nativeWalkingCheck||nativeDropsCheck||nativeCraftingCheck||nativeFurnaceCheck||nativeStorageCheck))throw new IllegalArgumentException("Native respawn check requires connected WorldBlocks without another fixture");
        if(nativeFurnaceCheck&&(standalone||!worldBlocksMode||!fixtureMode.isEmpty()||nativeWalkingCheck||nativeDropsCheck||nativeCraftingCheck))throw new IllegalArgumentException("Native furnace check requires connected WorldBlocks without another fixture");
        if(nativeStorageCheck&&(standalone||!worldBlocksMode||!fixtureMode.isEmpty()||nativeWalkingCheck||nativeDropsCheck||nativeCraftingCheck||nativeFurnaceCheck||nativeRespawnCheck||nativeCombatCheck||nativeTntCheck||incomingCombatCheck))throw new IllegalArgumentException("Native storage check requires connected WorldBlocks without another fixture");
        if(nativeEnchantingCheck&&(standalone||!worldBlocksMode||!fixtureMode.isEmpty()||courtyardWalk!=null||
                nativeWalkingCheck||nativeDropsCheck||nativeCraftingCheck||nativeFurnaceCheck||nativeStorageCheck||
                nativeElytraCheck||nativeRespawnCheck||nativeCombatCheck||nativeTntCheck||incomingCombatCheck))
            throw new IllegalArgumentException("Native enchanting check requires a dedicated connected WorldBlocks session");
        if(nativeGrindstoneCheck&&(nativeAnvilCheck||standalone||!worldBlocksMode||!fixtureMode.isEmpty()||courtyardWalk!=null||
                nativeWalkingCheck||nativeDropsCheck||nativeCraftingCheck||nativeFurnaceCheck||nativeStorageCheck||nativeEnchantingCheck||
                nativeElytraCheck||nativeRespawnCheck||nativeCombatCheck||nativeTntCheck||incomingCombatCheck))
            throw new IllegalArgumentException("Native grindstone check requires a dedicated connected WorldBlocks session");
        if(nativeSmithingCheck&&(nativeAnvilCheck||nativeGrindstoneCheck||standalone||!worldBlocksMode||!fixtureMode.isEmpty()||courtyardWalk!=null||
                nativeWalkingCheck||nativeDropsCheck||nativeCraftingCheck||nativeFurnaceCheck||nativeStorageCheck||nativeEnchantingCheck||
                nativeElytraCheck||nativeRespawnCheck||nativeCombatCheck||nativeTntCheck||incomingCombatCheck))
            throw new IllegalArgumentException("Native smithing check requires a dedicated connected WorldBlocks session");
        if(nativeAnvilCheck&&(standalone||!worldBlocksMode||!fixtureMode.isEmpty()||courtyardWalk!=null||
                nativeWalkingCheck||nativeDropsCheck||nativeCraftingCheck||nativeFurnaceCheck||nativeStorageCheck||nativeEnchantingCheck||
                nativeElytraCheck||nativeRespawnCheck||nativeCombatCheck||nativeTntCheck||incomingCombatCheck))
            throw new IllegalArgumentException("Native anvil check requires a dedicated connected WorldBlocks session");
        if(nativeCraftingCheck&&(standalone||!worldBlocksMode||!fixtureMode.isEmpty()||nativeWalkingCheck||nativeDropsCheck))throw new IllegalArgumentException("Native crafting check requires connected WorldBlocks without another fixture");
        if(nativeDropsCheck&&(standalone||!worldBlocksMode||!fixtureMode.isEmpty()||nativeWalkingCheck))throw new IllegalArgumentException("Native drops check requires connected WorldBlocks without another fixture");
        if(nativeWalkingCheck&&(standalone||!worldBlocksMode||!fixtureMode.isEmpty()))throw new IllegalArgumentException("Native walking check requires connected WorldBlocks without another fixture");
        if(nativeElytraCheck&&(standalone||!worldBlocksMode||!flightMode||!fixtureMode.isEmpty()||nativeWalkingCheck||nativeDropsCheck||nativeCraftingCheck||nativeFurnaceCheck||nativeStorageCheck||nativeRespawnCheck||nativeCombatCheck||nativeTntCheck||incomingCombatCheck))throw new IllegalArgumentException("Native Elytra check requires connected WorldBlocks without another fixture");
        if(chatMode&&!blocksMode)throw new IllegalArgumentException("Gameplay chat requires the explicit blocks/movement profile");
        if(flightMode&&!chatMode)throw new IllegalArgumentException("Gameplay flight requires the chat/world input profile");
        if(worldBlocksMode&&!handsMode)throw new IllegalArgumentException("World blocks requires the hands/gameplay profile"); if(handsMode&&!flightMode)throw new IllegalArgumentException("Gameplay hands requires the flight/gameplay profile");
    }

    public static void initialize(){
        if(!Boolean.getBoolean("minecome.gameplay"))return;
        if(active!=null)throw new IllegalStateException("Gameplay session already initialized");
        for(String key:System.getProperties().stringPropertyNames()){
            if(!key.startsWith("minecome.")||key.startsWith("minecome.gameplay"))continue;
            if(Boolean.getBoolean(key)&&(key.endsWith("Lab")||key.contains("Fixture")||key.startsWith("minecome.hudGround")
                    ||key.startsWith("minecome.hudPhysical")||key.equals("minecome.smokeWorld")||key.equals("minecome.dynamicBridgeSmoke")))
                throw new IllegalArgumentException("Gameplay cannot share development lab ownership: "+key);
        }
        try{
            var identity=new HudStreamProducer.Identity(required("minecome.hudStreamRun"),Integer.parseInt(required("minecome.hudStreamTargetPid")),
                    Long.parseUnsignedLong(required("minecome.hudStreamTargetStart")),Long.parseLong(required("minecome.hudStreamExpiresUtcMs")));
            var session=new GameplaySession(Path.of(required("minecome.root")),Path.of(required("minecome.hudStreamDirectory")),identity);
            active=session;
            if(session.worldBlocksMode){
                GameplayRenderEntities.register();
                dev.minecome.terrain.GameplayCommandTravel.register();
            }
            // Fabric networking v1 4.3.1+d30f6a7919: ClientPlayNetworkHandlerMixin:52-54
            // and ClientPlayNetworkAddon:58 dispatch JOIN at onGameJoin RETURN,
            // before the first local travel tick and the later UI-ready test.
            ClientPlayConnectionEvents.JOIN.register((handler,sender,client)->{
                if(!session.stopping&&session.movement!=null&&session.bindLocalServer(client))
                    session.movement.onPlayJoin(client);
            });
            // Fabric rendering v1 5.2.1+f44c2eea19, InGameHudMixin:30-32
            // dispatches after the vanilla HUD and before the guest capture.
            if(session.movementMode&&(session.worldBlocksMode||Boolean.getBoolean("minecome.gameplayExplore")))
                net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback.EVENT.register(
                        (context,ticks)->session.drawTravelHint(context));
            ClientTickEvents.START_CLIENT_TICK.register(session::beforeTick);
            ClientTickEvents.END_CLIENT_TICK.register(session::tick);
            if(session.rateProbe!=null)ServerTickEvents.END_SERVER_TICK.register(session.rateProbe::onServerTick);
            ServerTickEvents.END_SERVER_TICK.register(source->{var r=session.respawn;if(r!=null&&!r.serverTick(source))return;var c=session.combat;if(c!=null)c.observe(source);var b=session.blocks;if(b!=null)b.observe(source);var m=session.movement;if(m!=null)m.observe(source);});
            net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(source->{
                GameplayProjectiles.serverStopped(source);
                var m=session.movement;if(m!=null)m.serverStopped(source);
            });
            net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer,next,alive)->{var r=session.respawn;if(r!=null)r.serverRespawn(oldPlayer,next,alive);});
            net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents.ALLOW_SLEEP_TIME.register((player,pos,night)->{
                var b=session.blocks;
                return b!=null&&b.bedSpawnOnly(player,pos)?net.minecraft.util.ActionResult.FAIL:net.minecraft.util.ActionResult.PASS;
            });
            ClientLifecycleEvents.CLIENT_STOPPING.register(session::onClientStopping);
            LOG.info("GAMEPLAY_INITIALIZED run={} standalone={} persistentSave={}",identity.run(),session.standalone,GameplayWorld.SAVE_NAME);
        }catch(IOException e){throw new IllegalArgumentException("Gameplay session paths invalid",e);}
    }
    private static String required(String key){String value=System.getProperty(key);if(value==null||value.isBlank())throw new IllegalArgumentException(key+" is required");return value;}
    private HudInputProtocol.Identity wireIdentity(){
        var api=Kernel32.INSTANCE;var created=new WinBase.FILETIME();
        if(!api.GetProcessTimes(api.GetCurrentProcess(),created,new WinBase.FILETIME(),new WinBase.FILETIME(),new WinBase.FILETIME()))throw new IllegalStateException("Gameplay process identity unavailable");
        long start=(Integer.toUnsignedLong(created.dwHighDateTime)<<32)|Integer.toUnsignedLong(created.dwLowDateTime);
        return new HudInputProtocol.Identity(identity.run(),api.GetCurrentProcessId(),start,identity.targetPid(),identity.targetStart(),identity.expiresUtcMs());
    }
    // A stop file may arrive during terrain download. Resolve the same
    // owned server at JOIN, at UI readiness and during pre-ready cleanup.
    private boolean bindLocalServer(MinecraftClient client){
        var local=client.getServer();
        if(!client.isOnThread()||!opening||save==null||local==null||!client.isIntegratedServerRunning()
                ||(server!=null&&local!=server)||!save.saveName().equals(local.getSaveProperties().getLevelName())
                ||!save.directory().equals(local.getSavePath(net.minecraft.util.WorldSavePath.ROOT).toAbsolutePath().normalize()))
            return false;
        server=local;
        return true;
    }
    private void drawTravelHint(net.minecraft.client.gui.DrawContext context){
        var client=MinecraftClient.getInstance();
        if(!owns(client)||client.options.hudHidden||client.currentScreen!=null||client.getOverlay()!=null||client.isPaused())return;
        if(preload!=null&&inputArmedSeen&&combat!=null){
            String name=combat.dialogueHint();
            if(name!=null)drawTalkHint(context,client,name);
        }
        var controller=movement;
        String text=controller==null?null:controller.travelHint();
        boolean startup=false;
        if(startupHint&&text==null&&ready&&!stopping){
            long now=System.nanoTime();
            text=startupMessage(inputArmedSeen,now-(inputArmedSeen?controlsAt:readyAt));
            startup=text!=null;
            if(inputArmedSeen&&!startup)startupHint=false;
        }
        boolean waypoint=text==null;
        if(waypoint){
            text=controller==null?null:controller.waypointHint(client);
            if(text==null)return;
        }
        int x=context.getScaledWindowWidth()/2;
        int y=waypoint?Math.max(28,context.getScaledWindowHeight()/12):Math.max(5,context.getScaledWindowHeight()-94);
        int half=(client.textRenderer.getWidth(text)+1)/2+5;
        context.fill(x-half,y-3,x+half,y+client.textRenderer.fontHeight+2,0xB0101010);
        context.drawCenteredTextWithShadow(client.textRenderer,text,x,y,waypoint?0xFF8DEEE4:startup&&inputArmedSeen?0xFFC2FFC5:0xFFFFE6A8);
        if(startup){
            startupHintFrames++;
            if(inputArmedSeen)startupReadyFrames++;
        }else if(waypoint)waypointFrames++;
        else travelHintFrames++;
    }
    private void drawTalkHint(net.minecraft.client.gui.DrawContext context,MinecraftClient client,String name){
        var sample=nativeView.current();
        var p=client.player;
        if(p==null||!p.isAlive()||!p.isOnGround()||p.getAbilities().flying||p.isSneaking()||p.isUsingItem()||
                sample==null||sample.perspective()!=0||!sample.fresh()||!blockAuthorityFresh())return;
        var font=client.textRenderer;
        int w=context.getScaledWindowWidth(),height=context.getScaledWindowHeight();
        int y=height/2+21;
        if(y+font.fontHeight+3>=height-49||w<80)return;
        String label=name.isEmpty()?"Talk":"Talk to "+name;
        if(font.getWidth(label)>w-48)label=font.trimToWidth(label,w-48-font.getWidth("..."))+"...";
        int key=font.getWidth("R")+8;
        int x=(w-font.getWidth(label)-key-10)/2;
        context.fill(x,y-3,x+key,y+font.fontHeight+2,0xF2F2CD80);
        context.drawText(font,"R",x+4,y,0xFF231C11,false);
        context.fill(x+key,y-3,w-x,y+font.fontHeight+2,0xC0101010);
        context.drawTextWithShadow(font,label,x+key+5,y,0xFFFFFFFF);
        dialogueHintFrames++;
    }
    static String startupMessage(boolean active,long elapsed){
        if(active)return elapsed>=0&&elapsed<2_000_000_000L?"MineCome ready":null;
        return elapsed>=750_000_000L?"Focus KCD2 and release keys and mouse buttons":null;
    }
    // Only the GLFW event queue crosses threads. All input and game state
    // stays on the render thread. https://www.glfw.org/docs/3.4/group__window.html
    private final GameplayStepClock.FrameWake walkWake=new GameplayStepClock.FrameWake(GLFW::glfwPostEmptyEvent);
    private final GameplayWalkReadback walkReadback=new GameplayWalkReadback(GLFW::glfwPostEmptyEvent);
    private long shorterWaits,shorterReadbacks;
    private boolean canPaceWalk(MinecraftClient client){
        return targetFps==GameplayCaptureCadence.RENDER_FPS&&(!standalone||fixtureMode.equals("walking-starts"))&&
                worldBlocksMode&&movement!=null&&windowHideVerified&&owns(client)&&
                client.currentScreen==null&&client.getOverlay()==null&&!client.isPaused();
    }
    /** Never change GameOptions, the server clock or a visible window. */
    public static int walkFrameLimit(MinecraftClient client,int limit){
        var s=active;
        if(limit!=GameplayCaptureCadence.RENDER_FPS||s==null||!s.canPaceWalk(client))return limit;
        // Arm before looking for the edge so a concurrent press can't
        // fall between the last queue check and the first GLFW wait.
        if(s.input!=null||s.movementFixture!=null)s.walkWake.begin();
        int next=s.movement.walkFrameLimit(client,limit,s.queuedWalk(client));
        if(next!=limit)s.walkWake.end();
        if((next==120||next==limit)&&s.aimReader!=null){
            var step=s.movement.acceptedStep();
            if(step!=null){
                long now=System.nanoTime();
                if(now-step.at()<GameplayWalkReadback.LATE_LIMIT)s.walkReadback.begin(step,s.nativeView.current(),now,next);
            }
        }
        return next;
    }
    public static double walkDeadline(double deadline){
        var s=active;
        if(s==null)return deadline;
        if(s.walkReadback.waiting()&&s.canPaceWalk(MinecraftClient.getInstance())&&s.aimReader!=null&&
                s.walkReadback.claim(s.aimReader.worldSample(),System.nanoTime())){
            s.walkWake.end();
            s.shorterReadbacks++;
            return deadline-s.walkReadback.advance();
        }
        if(!s.walkWake.claim())return deadline;
        var client=MinecraftClient.getInstance();
        if(!s.canPaceWalk(client))return deadline;
        long edge=s.queuedWalk(client);
        if(edge==0)return deadline;
        int base=GameplayCaptureCadence.RENDER_FPS;
        int next=s.movement.walkFrameLimit(client,base,edge);
        if(next<=base)return deadline;
        if(s.walkReadback.waiting())s.walkReadback.end();
        s.shorterWaits++;
        return deadline-(1.0/base-1.0/next);
    }
    public static void endWalkWait(){
        var s=active;
        if(s!=null){
            s.walkWake.end();
            if(s.walkReadback.waiting())s.walkReadback.end();
        }
    }

    /** The render clock can see a queued press before START_CLIENT_TICK.
     * Never poll or acknowledge input from this callback. */
    public static double tickBudget(MinecraftClient client,int ticks,float fraction,float frame){
        var s=active;
        if(s==null||!s.worldBlocksMode||s.movement==null||!s.owns(client))return -1;
        long queued=ticks==0&&fraction>=GameplayStepClock.START_FRACTION?s.queuedWalk(client):0;
        return s.movement.tickBudget(client,ticks,fraction,frame,queued);
    }

    // A press can arrive while rendering, after this frame drained its
    // events. Peek only at a fresh first edge. Respect ordered UI input.
    private long queuedWalk(MinecraftClient client){
        if(movementFixture!=null)return movementFixture.pendingWalkUtc();
        if(!inputArmedSeen||!pendingInput(client)||input.isClosed())return 0;
        long now=System.nanoTime();
        return System.currentTimeMillis()-input.heartbeat()<=250&&
                now-input.observedAt()<=250_000_000L&&now-output.lastPublishedAt()<=250_000_000L
                ?input.pendingWalkUtc():0;
    }

    private void beforeTick(MinecraftClient client){
        if(stopping||movement==null)return;
        try{
            if(input!=null&&stopForClosedInput(client))return;
            if(!reconcileRespawn(client))return;
            itemKeys.observe(client.player);
            if(itemKeys.recoveryDue(gate.heldKeyCount(),gate.heldButtonCount()))
                itemKeys.recover(client,()->blocks!=null&&owns(client)&&blockAuthorityFresh()&&blocks.itemKeyReady(client)&&
                        client.currentScreen==null&&client.getOverlay()==null&&!client.isPaused()&&!pendingInput(client)&&
                        gate.heldKeyCount()==0&&gate.heldButtonCount()==0);
            // END_CLIENT_TICK is too late to affect this movement sample. Drain
            // the same ordered queue before vanilla polls keys, including any
            // UI transition that must cancel an earlier world press.
            if(pendingInput(client)){
                admitNativeView(client,false);
                updateCombat(client);
                inputTick(client);
                if(stopping)return;
            }else if(scriptedWorld&&windowHideVerified&&movement.ready()&&aimReader!=null){
                // The previous tick can predate a recovered view by 50 ms.
                // Inspect the current pair without synthesizing an input edge.
                scriptedMotion(client,aimReader.worldSample());
            }
            if(combatFixture!=null)combatFixture.beforeTick(client);if(respawnFixture!=null)respawnFixture.beforeTick(client);if(tntFixture!=null)tntFixture.beforeTick(client);if(furnaceFixture!=null)furnaceFixture.beforeTick(client);if(brewingFixture!=null)brewingFixture.beforeTick(client);if(pursuitFixture!=null)pursuitFixture.beforeTick(client);
            if(stonecuttingFixture!=null)stonecuttingFixture.beforeTick(client);
            if(raidFixture!=null)raidFixture.beforeTick(client);
            if(mobFixture!=null)mobFixture.beforeTick(client);if(chestFixture!=null)chestFixture.beforeTick(client);if(hopperFixture!=null)hopperFixture.beforeTick(client);if(gardenFixture!=null)gardenFixture.beforeTick(client);if(scenarioFixture!=null)scenarioFixture.beforeTick(client);if(comparatorFixture!=null)comparatorFixture.beforeTick(client);if(pistonFixture!=null)pistonFixture.beforeTick(client);if(irrigationFixture!=null)irrigationFixture.beforeTick(client);if(waterFixture!=null)waterFixture.beforeTick(client);if(toolsFixture!=null)toolsFixture.beforeTick(client);if(storageFixture!=null)storageFixture.beforeTick(client);if(enchantingFixture!=null)enchantingFixture.beforeTick(client);if(anvilFixture!=null)anvilFixture.beforeTick(client);if(grindstoneFixture!=null)grindstoneFixture.beforeTick(client);if(smithingFixture!=null)smithingFixture.beforeTick(client);if(craftingFixture!=null)craftingFixture.beforeTick(client);if(dropsFixture!=null)dropsFixture.beforeTick(client);if(foodFixture!=null)foodFixture.beforeTick(client);if(playerFixture!=null)playerFixture.beforeTick(client);if(connectedFixture!=null)connectedFixture.beforeTick(client);if(redstoneFixture!=null)redstoneFixture.beforeTick(client);if(shapeWalkingFixture!=null)shapeWalkingFixture.beforeTick(client);if(depthFixture!=null)depthFixture.beforeTick(client);if(shapesFixture!=null)shapesFixture.beforeTick(client);if(worldBlocksFixture!=null)worldBlocksFixture.beforeTick(client);if(handsFixture!=null)handsFixture.beforeTick(client);if(elytraFixture!=null)elytraFixture.beforeTick(client);if(flightFixture!=null)flightFixture.beforeTick(client);if(chatFixture!=null)chatFixture.beforeTick(client);if(terrainFixture!=null)terrainFixture.beforeTick(client);if(blocksFixture!=null)blocksFixture.beforeTick(client);if(movementFixture!=null)movementFixture.beforeTick(client);movement.beforeTick(client,System.nanoTime());if(blocks!=null)blocks.beforeTick(client,blockAuthorityFresh());}
        catch(Exception e){requestStop(client,"movement_failure",e.toString());}
    }
    private boolean reconcileRespawn(MinecraftClient client){
        if(respawn==null||client.world==null||client.player==null)return true;
        if(respawn.awaitingCallback(client))return false;
        if(respawn.beforeTick(client)){
            if(ui!=null)ui=ui.respawned(client);player=client.player;itemKeys.reset();
            if(!standalone&&!scriptedWorld&&inputArmedSeen)
                respawnPublication.replaced(movement.respawnEpoch(),System.nanoTime());
            if(scenarioFixture!=null)scenarioFixture.clientReplaced(client);
        }
        return true;
    }
    private boolean owns(MinecraftClient client){return ready&&!stopping&&client.world==world&&client.player==player&&client.getServer()==server&&client.isIntegratedServerRunning();}
    // Screen.shouldPause returns true, while DeathScreen.shouldPause returns
    // false. Keep the integrated server publishing the frozen death pose
    // during vanilla's confirmation delay (Yarn 1.21.1+build.3 Screen,
    // DeathScreen and DeathScreen.TitleScreenConfirmScreen).
    static final class DeathPrompt extends DeathScreen.TitleScreenConfirmScreen {
        DeathPrompt(BooleanConsumer choice,Text title,Text message,Text yes,Text no){
            super(choice,title,message,yes,no);
        }
        @Override public boolean shouldPause(){return false;}
    }
    public static DeathScreen.TitleScreenConfirmScreen deathPrompt(DeathScreen parent,BooleanConsumer original,
            Text title,Text message,Text yes,Text no){
        var s=active;
        if(s==null||!s.worldBlocksMode||s.respawn==null)return null;
        var client=MinecraftClient.getInstance();
        if(!client.isOnThread()||!s.owns(client)||client.currentScreen!=parent||client.player.isAlive())return null;
        var dead=client.player;
        return new DeathPrompt(exit->{
            if(s!=active||!s.owns(client)||client.player!=dead||dead.isAlive()||
                    !(client.currentScreen instanceof DeathPrompt)||s.deathExitConfirmed)return;
            if(exit){s.deathExitAt=System.nanoTime();s.deathExitConfirmed=true;}
            else original.accept(false);
        },title,message,yes,no);
    }
    static boolean confirmedDeathExit(){
        var s=active;return s!=null&&s.deathExitConfirmed;
    }
    public static boolean preserveBlockBreaking(){var s=active;var client=MinecraftClient.getInstance();return s!=null&&s.blocks!=null&&s.owns(client)&&s.blocks.needsVanillaBreakPreserved(client);}
    public static boolean doorFloor(net.minecraft.block.BlockState state,net.minecraft.world.WorldView world,net.minecraft.util.math.BlockPos pos){
        var s=active;var blocks=s==null?null:s.blocks;
        return blocks!=null&&blocks.doorFloor(state,world,pos);
    }
    public static boolean buttonFloor(net.minecraft.world.WorldView world,net.minecraft.util.math.BlockPos pos){
        var s=active;var blocks=s==null?null:s.blocks;
        return blocks!=null&&blocks.buttonFloor(world,pos);
    }
    public static GameplayBlocks worldController(){
        var s=active;
        return s==null||!s.worldBlocksMode?null:s.blocks;
    }
    /** The world can tick before the first client frame or during orderly
     * shutdown. Requeue fluids and resample pistons when their terrain is owned. */
    public static boolean deferWorldUpdates(net.minecraft.world.World level){
        var s=active;
        if(s==null||!s.worldBlocksMode||!(level instanceof net.minecraft.server.world.ServerWorld world)||
                world.getRegistryKey()!=net.minecraft.world.World.OVERWORLD)return false;
        var save=s.save;var controller=s.blocks;
        if(save==null||controller!=null&&controller.worldUpdatesReady(world))return false;
        var server=world.getServer();
        return server.isOnThread()&&save.saveName().equals(server.getSaveProperties().getLevelName())&&
                save.directory().equals(server.getSavePath(net.minecraft.util.WorldSavePath.ROOT).toAbsolutePath().normalize());
    }
    public static net.minecraft.util.math.Vec3d passengerLanding(net.minecraft.entity.Entity seat,
                                    net.minecraft.server.network.ServerPlayerEntity player){
        var s=active;var movement=s==null?null:s.movement;
        return movement==null?null:movement.passengerLanding(seat,player);
    }
    public static boolean coverFloor(net.minecraft.block.BlockState state,net.minecraft.world.WorldView world,net.minecraft.util.math.BlockPos pos){
        var s=active;var blocks=s==null?null:s.blocks;
        return blocks!=null&&blocks.coverFloor(state,world,pos);
    }
    public static boolean fixtureFloor(net.minecraft.block.BlockState state,net.minecraft.world.WorldView world,net.minecraft.util.math.BlockPos pos){
        var s=active;var blocks=s==null?null:s.blocks;
        return blocks!=null&&blocks.fixtureFloor(state,world,pos);
    }
    public static boolean directGroundHit(net.minecraft.item.ItemPlacementContext context){
        var s=active;var blocks=s==null?null:s.blocks;
        return blocks!=null&&blocks.directGroundHit(context);
    }
    public static dev.minecome.gameplay.GameplayBlockGravity gravity(){
        var s=active;
        return s==null||s.blocks==null?null:s.blocks.gravity();
    }
    public static String anvilHint(){
        var s=active;
        if(s==null||!s.owns(MinecraftClient.getInstance()))return null;
        if(s.anvilFixture!=null&&s.anvilFixture.editingAnvil())return s.anvilFixture.hint();
        return s.ui!=null&&s.ui.editingAnvil()?HudAnvilInput.HINT:null;
    }
    static HudVanillaUiAdapter nativeWorkstationUi(MinecraftClient client){
        var s=active;
        if(s==null||!(s.nativeAnvilCheck||s.nativeGrindstoneCheck||s.nativeSmithingCheck)||s.ui==null||!client.isOnThread()||!s.owns(client))
            throw new IllegalStateException("No active native workstation fixture UI");
        return s.ui;
    }
    public static boolean interceptVanillaItemStop(){
        var s=active;var client=MinecraftClient.getInstance();
        if(s==null||s.blocks==null)return false;
        return s.blocks.interceptVanillaItemStop(client,s.owns(client)&&s.blockAuthorityFresh());
    }
    /** Process the current edge under the same live authority as a block.
     * Later releases in this input packet belong to subsequent edges. */
    public static boolean freshBlockInput(MinecraftClient client,GameplayBlocks owner){
        var s=active;
        return s!=null&&s.blocks==owner&&s.owns(client)&&s.blockAuthorityFresh();
    }
    /** Called on the client game loop for an integrated-server approval.
     * Let queued releases or UI changes take precedence over early dispatch. */
    public static boolean immediateBlockInput(MinecraftClient client,GameplayBlocks owner){
        var s=active;
        return s!=null&&s.blocks==owner&&s.owns(client)&&!s.pendingInput(client)&&s.blockAuthorityFresh();
    }
    private boolean blockAuthorityFresh(){
        if(stopping||movement==null||respawnPublication.pending()||respawn!=null&&respawn.waiting())return false;
        if(standalone)return true;
        if(scriptedWorld)return scriptReady()&&nativeView.current()!=null&&nativeView.current().fresh();
        if(gate.suspended()||input==null||output==null||!input.connected()||input.hostState()!=1)return false;
        // These are published by independent workers. Sample each once
        // before taking the clocks so a new heartbeat cannot look future-dated.
        long beat=input.heartbeat(),observed=input.observedAt(),sent=output.lastPublishedAt();
        long now=System.nanoTime(),utc=System.currentTimeMillis();
        return utc>=beat&&utc-beat<=250&&now>=observed&&now-observed<=250_000_000L
                &&now>=sent&&now-sent<=250_000_000L;
    }
    public static boolean suppressWorld(){var s=active;return s!=null&&(!s.standalone||s.handsMode)&&s.owns(MinecraftClient.getInstance());}
    public static boolean handsEnabled(){var s=active;return s!=null&&s.handsMode&&s.owns(MinecraftClient.getInstance());}
    // Yarn 1.21.1+build.3 Keyboard.onKey handles F1 by flipping the
    // Minecraft option. Leave world rendering and the input stream alive.
    static void toggleHud(MinecraftClient client){
        var s=active;
        if(s==null||s.standalone||!s.chatMode||!s.worldBlocksMode||!client.isOnThread()||!s.owns(client)||
                s.stopping||s.gate.suspended()||client.currentScreen!=null||client.getOverlay()!=null)return;
        client.options.hudHidden=!client.options.hudHidden;
        s.hudToggles++;
        LOG.info("MINECOME_HUD_VISIBILITY run={} hidden={}",s.identity.run(),client.options.hudHidden);
    }
    /** Request only; actual perspective changes after the matching native camera sample arrives. */
    public static boolean requestPerspective(){
        var s=active;var client=MinecraftClient.getInstance();
        if(s==null||s.standalone||!s.worldBlocksMode||!client.isOnThread()||!s.owns(client)||client.currentScreen!=null)return false;
        s.desiredPerspective=(s.desiredPerspective+1)%3;return true;
    }
    static void worldButton(MinecraftClient client,HudInputProtocol.Event event){
        var s=active;
        if(s==null||s.blocks==null||!client.isOnThread()||!s.owns(client))return;
        if(event.kind()==7&&(!s.blockAuthorityFresh()||client.currentScreen!=null||client.getOverlay()!=null||
                client.isPaused()||client.player.currentScreenHandler!=client.player.playerScreenHandler))return;
        if(event.code()==2){
            if(event.kind()==7&&s.worldBlocksMode&&s.chatMode&&s.movement!=null){
                boolean ready=s.blockAuthorityFresh()&&s.blocks.itemKeyReady(client);
                s.itemKeys.pick(client,ready?s.blocks.pickTarget(client,s.combat):null,ready);
            }
        }else if(s.itemKeys.blocksWorldEdge(client.player,event)){
            // The use packet only names a hand. Never replay this down on a
            // different stack. Its matching up still retires a prior hold.
            return;
        }else if(s.combat==null||!s.combat.event(client,event))s.blocks.event(client,event,s.combat);
    }
    static void itemAction(MinecraftClient client,int key){
        var s=active;
        if(s==null||!s.worldBlocksMode||!client.isOnThread()||s.blocks==null||!s.owns(client)||s.movement==null)return;
        s.itemKeys.press(client,key,s.movement.controlHeld(),s.blockAuthorityFresh()&&s.blocks.itemKeyReady(client));
    }
    public static int requestedPerspective(){var s=active;return s==null?0:s.desiredPerspective;}
    public static boolean transparentFrame(){var s=active;return s!=null&&s.frameTransparent&&s.owns(MinecraftClient.getInstance());}
    public static Double virtualMouseX(){var s=active;var c=MinecraftClient.getInstance();return s!=null&&s.ui!=null&&s.owns(c)?s.ui.windowX(c):null;}
    public static Double virtualMouseY(){var s=active;var c=MinecraftClient.getInstance();return s!=null&&s.ui!=null&&s.owns(c)?s.ui.windowY(c):null;}
    public static void timingFocusChanged(boolean focused){
        var s=active;if(s!=null&&s.windowHideRequested&&!focused)s.focusLossCallbacksAfterHide++;
    }
    public static boolean skipDesktopSwap(long window){
        var s=active;if(s==null||!s.offscreenAllowed(MinecraftClient.getInstance(),window))return false;
        RenderSystem.assertOnRenderThread();GL11.glFlush();s.desktopSwapsSkipped++;
        // A completed fence can be delivered before the vanilla FPS limiter
        // sleeps. A busy GPU keeps the same slot for the next normal poll.
        if(!s.stopping&&s.captureCadence!=null&&s.captureCadence.renderPaced()&&s.lastReadbackId<s.captureId){
            try{
                s.pollReadbacks();
                if(s.lastReadbackId==s.captureId)s.postFlushCompletions++;
            }catch(Exception e){s.requestStop(MinecraftClient.getInstance(),"render_failure",e.toString());}
        }
        return true;
    }
    public static boolean pollDuringLimiter(double remaining){
        var s=active;
        if(s==null||s.stopping||s.captureCadence==null||!s.captureCadence.renderPaced()
                ||s.lastReadbackId>=s.captureId||!s.offscreenAllowed(MinecraftClient.getInstance(),s.hiddenWindow))return false;
        RenderSystem.assertOnRenderThread();
        double wait=s.captureCadence.firstWait(remaining,s.readback.onlyMappedPending());
        if(!(wait<remaining))return false;
        GLFW.glfwWaitEventsTimeout(wait);
        // GLFW can dispatch focus and close events. Recheck ownership and
        // lifetime before touching the original render thread's readback.
        if(active==s&&!s.stopping&&s.offscreenAllowed(MinecraftClient.getInstance(),s.hiddenWindow)){
            try{
                s.idlePolls++;
                boolean third=s.captureCadence.idlePolls()==3;
                if(third)s.thirdPolls++;
                s.pollReadbacks();
                if(s.lastReadbackId==s.captureId){
                    s.idleCompletions++;
                    if(third)s.thirdCompletions++;
                }
            }catch(Exception e){s.requestStop(MinecraftClient.getInstance(),"render_failure",e.toString());}
        }
        return true;
    }
    public static boolean skipDesktopBlit(Framebuffer framebuffer,int width,int height){
        var s=active;var client=MinecraftClient.getInstance();
        if(s==null||framebuffer!=client.getFramebuffer()||width!=client.getWindow().getFramebufferWidth()
                ||height!=client.getWindow().getFramebufferHeight()||!s.offscreenAllowed(client,client.getWindow().getHandle()))return false;
        RenderSystem.assertOnRenderThread();var shader=client.gameRenderer.blitScreenProgram;if(shader==null)return false;
        // Same desktop-only state changes as the proven stream lab; the actual
        // HUD framebuffer and its asynchronous readback have already rendered.
        RenderSystem.disableDepthTest();RenderSystem.disableBlend();RenderSystem.viewport(0,0,width,height);
        shader.addSampler("DiffuseSampler",framebuffer.getColorAttachment());shader.unbind();
        RenderSystem.depthMask(true);RenderSystem.colorMask(true,true,true,true);return true;
    }
    public static boolean skipDesktopClear(int mask){
        var s=active;if(s==null||mask!=(GL11.GL_COLOR_BUFFER_BIT|GL11.GL_DEPTH_BUFFER_BIT))return false;
        RenderSystem.assertOnRenderThread();var client=MinecraftClient.getInstance();
        return GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)==0&&s.offscreenAllowed(client,client.getWindow().getHandle());
    }
    private boolean offscreenAllowed(MinecraftClient client,long window){
        if(!ready||!windowHideVerified||window!=hiddenWindow||client.getWindow().getHandle()!=hiddenWindow)return false;
        // Continue only the desktop bypass during bounded terminal cleanup, so
        // a hidden drawable cannot block saving; this path applies no input.
        if(stopping)return System.nanoTime()-stopAt<6_000_000_000L;
        return System.currentTimeMillis()<identity.expiresUtcMs()&&client.getServer()==server&&client.isIntegratedServerRunning();
    }

    private void tick(MinecraftClient client){
        try{
            if(stopping){finishStop(client);return;}
            // Once opening, reach the normal save path before checking either
            // process. After input handoff the game supplies a heartbeat, but
            // the terminal still owns the bridge for the whole session.
            if(preload==null||!opening||ready){
                if(Files.exists(stopFile)){requestStop(client,"stop_requested",null);return;}
                if(preload!=null){
                    if(inputArmedSeen)preload.checkLauncher(System.nanoTime());
                    else preload.checkOwners(System.nanoTime(),false);
                }
            }
            if(System.currentTimeMillis()>=identity.expiresUtcMs()){requestStop(client,"session_expired",null);return;}
            if(!opening){
                if(!client.isFinishedLoading()||client.getOverlay()!=null)return;
                if(client.world!=null||client.isIntegratedServerRunning())throw new IllegalStateException("Refusing an existing active world");
                // A hidden guest can finish resource loading first. No save,
                // player, input reader or publisher exists on the waiting path.
                if(preload!=null){
                    if(!preload.ready(GameplayWindowStartup.unfocused(client.getWindow().getHandle())&&
                            !client.isWindowFocused(),System.nanoTime()))return;
                    // KCD2's startup wait must not consume the independent
                    // Minecraft world-open budget.
                    worldLoadStarted=System.nanoTime();
                }
                opening=true;configure(client);
                Path saves=client.getLevelStorage().getSavesDirectory().toAbsolutePath();
                if(chainSize!=0&&!saves.normalize().equals(root.resolve("runtime/gameplay/chain-"+identity.run()+"/saves")))
                    throw new IOException("Wrong TNT chain instance");
                if(nativeTradingCheck&&!saves.normalize().equals(root.resolve("runtime/gameplay/trading-"+identity.run()+"/saves")))
                    throw new IOException("Wrong trading instance");
                if(nativeRideCheck&&!saves.normalize().equals(root.resolve("runtime/gameplay/ride-"+identity.run()+"/saves")))
                    throw new IOException("Wrong ride instance");
                if(savedTrip!=null)savedTrip.checkDestination(saves);
                save=GameplayWorld.prepare(saves,root);
                if(movementMode){
                    var wire=wireIdentity();
                    movement=new GameplayMovement(root,save,Path.of(required("minecome.gameplayGroundFile")),standalone,wire,directory.getParent());
                    if(savedTrip!=null)savedTrip.checkWorld(save,movement);
                    if(blocksMode){
                        blocks=new GameplayBlocks(root,save,movement.surface(),wire,directory.getParent(),worldBlocksMode);
                        if(combatMode)combat=new GameplayCombat(wire,save,movement.surface(),directory.getParent(),standalone,standalone&&(fixtureMode.equals("chain")||fixtureMode.equals("chain-stack")||fixtureMode.equals("chain-life")));
                        movement.controllers(blocks,combat);
                        respawn=new GameplayRespawn(movement,blocks,combat,save,wire,directory.getParent());
                        if(fixtureMode.equals("combat")||fixtureMode.equals("combat-shield"))combatFixture=new GameplayCombatFixture(fixtureMode,combat,blocks,movement,save,wire,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"combat_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if(nativeCombatCheck)nativeCombatFixture=new GameplayNativeCombatFixture(combat,blocks,movement,save,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"native_combat_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if(incomingCombatCheck)incomingCombatFixture=new GameplayIncomingCombatFixture(combat,blocks,movement,save,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"incoming_combat_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if(nativeRespawnCheck||fixtureMode.startsWith("respawn"))respawnFixture=new GameplayRespawnFixture(nativeRespawnCheck?"respawn-native":fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),deathExitConfirmed?"death_menu_exit":"respawn_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if(!standalone)aimReader=new GameplayAimReader(directory.getParent(),wire,movement.surface(),save.id().toString(),worldBlocksMode,walkReadback::arrived);
                        if(nativeWalkingCheck)nativeWalkingFixture=new GameplayNativeWalkingFixture(movement,save,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"native_walking_check_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if(chainSize==0&&(nativeTntCheck||fixtureMode.startsWith("tnt")))tntFixture=new GameplayTntFixture(nativeTntCombatCheck?"tnt-combat-native":nativeTntCheck?"tnt-native":fixtureMode,combat,blocks,movement,save,wire,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"tnt_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if(nativeFurnaceCheck||fixtureMode.startsWith("furnace"))furnaceFixture=new GameplayFurnaceFixture(nativeFurnaceCheck?"furnace-native":fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"furnace_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if(fixtureMode.equals("brewing")||fixtureMode.equals("brewing-resume"))
                            brewingFixture=new GameplayBrewingFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{
                                fixtureResult=proof.deepCopy();
                                requestStop(MinecraftClient.getInstance(),"brewing_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());
                            });
                        if(fixtureMode.equals("chest")||fixtureMode.equals("chest-resume"))
                            chestFixture=new GameplayChestFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{
                                fixtureResult=proof.deepCopy();
                                requestStop(MinecraftClient.getInstance(),"chest_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());
                            });
                        if(fixtureMode.equals("hopper-build")||fixtureMode.equals("hopper-reopen"))
                            hopperFixture=new GameplayHopperFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{
                                fixtureResult=proof.deepCopy();
                                requestStop(MinecraftClient.getInstance(),"hopper_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());
                            });
                        if(fixtureMode.equals("garden-plant")||fixtureMode.equals("garden-harvest"))
                            gardenFixture=new GameplayGardenFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{
                                fixtureResult=proof.deepCopy();
                                requestStop(MinecraftClient.getInstance(),"garden_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());
                            });
                        if(chainSize!=0||nativeTradingCheck||nativeRideCheck||GameplayScenarioFixture.supports(fixtureMode))
                            scenarioFixture=GameplayScenarioFixture.create(chainSize>10?"chain-stack-native":chainSize==10?
                                    "chain-native":nativeTradingCheck?"trading-native":nativeRideCheck?"ride-native":fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{
                                fixtureResult=proof.deepCopy();
                                requestStop(MinecraftClient.getInstance(),"scenario_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());
                            });
                        if(fixtureMode.equals("comparator")||fixtureMode.equals("comparator-resume"))
                            comparatorFixture=new GameplayComparatorFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{
                                fixtureResult=proof.deepCopy();
                                requestStop(MinecraftClient.getInstance(),"comparator_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());
                            });
                        if(fixtureMode.equals("piston")||fixtureMode.equals("piston-resume"))
                            pistonFixture=new GameplayPistonFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{
                                fixtureResult=proof.deepCopy();
                                requestStop(MinecraftClient.getInstance(),"piston_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());
                            });
                        if(fixtureMode.equals("irrigation")||fixtureMode.equals("irrigation-open"))
                            irrigationFixture=new GameplayIrrigationFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{
                                fixtureResult=proof.deepCopy();
                                requestStop(MinecraftClient.getInstance(),"irrigation_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());
                            });
                        if(fixtureMode.equals("water-fill")||fixtureMode.equals("water-resume")||
                                fixtureMode.equals("waterlog-fill")||fixtureMode.equals("waterlog-resume"))
                            waterFixture=new GameplayWaterFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{
                                fixtureResult=proof.deepCopy();
                                requestStop(MinecraftClient.getInstance(),"water_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());
                            });
                        if(fixtureMode.equals("tools-use")||fixtureMode.equals("tools-resume"))
                            toolsFixture=new GameplayToolsFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{
                                fixtureResult=proof.deepCopy();
                                requestStop(MinecraftClient.getInstance(),"tools_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());
                            });
                        if(fixtureMode.equals("mobs")||fixtureMode.equals("mobs-resume"))
                            mobFixture=new GameplayMobFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{
                                fixtureResult=proof.deepCopy();
                                requestStop(MinecraftClient.getInstance(),"mobs_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());
                            });
                        if(fixtureMode.equals("mobs-pursuit"))
                            pursuitFixture=new GameplayPursuitFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{
                                fixtureResult=proof.deepCopy();
                                requestStop(MinecraftClient.getInstance(),"pursuit_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());
                            });
                        if(fixtureMode.equals("stonecutting"))
                            stonecuttingFixture=new GameplayStonecuttingFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{
                                fixtureResult=proof.deepCopy();
                                requestStop(MinecraftClient.getInstance(),"stonecutting_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());
                            });
                        if(fixtureMode.equals("mobs-raid")||fixtureMode.equals("mobs-skeleton"))
                            raidFixture=new GameplayRaidFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{
                                fixtureResult=proof.deepCopy();
                                requestStop(MinecraftClient.getInstance(),"raid_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());
                            });
                        if(nativeStorageCheck||fixtureMode.startsWith("storage"))storageFixture=new GameplayStorageFixture(nativeStorageCheck?"storage-native":fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"storage_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if(nativeEnchantingCheck||fixtureMode.startsWith("enchanting"))enchantingFixture=new GameplayEnchantingFixture(nativeEnchantingCheck?"enchanting-native":fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"enchanting_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if(nativeAnvilCheck||fixtureMode.startsWith("anvil"))anvilFixture=new GameplayAnvilFixture(nativeAnvilCheck?"anvil-native":fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"anvil_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if(nativeGrindstoneCheck||fixtureMode.startsWith("grindstone"))grindstoneFixture=new GameplayGrindstoneFixture(nativeGrindstoneCheck?"grindstone-native":fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"grindstone_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if(nativeSmithingCheck||fixtureMode.startsWith("smithing"))smithingFixture=new GameplaySmithingFixture(nativeSmithingCheck?"smithing-native":fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"smithing_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if(nativeCraftingCheck||fixtureMode.startsWith("crafting"))craftingFixture=new GameplayCraftingFixture(nativeCraftingCheck?"crafting-native":fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"crafting_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if(nativeDropsCheck||fixtureMode.startsWith("drops"))dropsFixture=new GameplayDropsFixture(nativeDropsCheck?"drops-native":fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"drops_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if(fixtureMode.startsWith("food"))foodFixture=new GameplayFoodFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"food_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if(fixtureMode.startsWith("blocks"))blocksFixture=new GameplayBlocksFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{
                            fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"blocks_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());
                        });
                        if(fixtureMode.startsWith("terrain"))terrainFixture=new GameplayTerrainFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{
                            fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"terrain_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());
                        });
                        if(fixtureMode.startsWith("chat"))chatFixture=new GameplayChatFixture(fixtureMode,movement,save,wire,directory.getParent(),proof->{
                            fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"chat_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());
                        });
                        if(nativeElytraCheck||fixtureMode.startsWith("elytra"))elytraFixture=new GameplayElytraFixture(nativeElytraCheck?"elytra-native":fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"elytra_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if(fixtureMode.startsWith("flight"))flightFixture=new GameplayFlightFixture(fixtureMode,movement,save,wire,directory.getParent(),proof->{
                            fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"flight_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());
                        });
                        if(fixtureMode.equals("player"))playerFixture=new GameplayPlayerFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"player_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if(fixtureMode.startsWith("connected"))connectedFixture=new GameplayConnectedBlocksFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"connected_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if(fixtureMode.startsWith("redstone"))redstoneFixture=new GameplayRedstoneFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"redstone_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if((fixtureMode.equals("shape-walking")||fixtureMode.equals("shape-walking-ladder")||fixtureMode.equals("shape-walking-plates")))shapeWalkingFixture=new GameplayShapeWalkingFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"shape_walking_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if(fixtureMode.equals("depth"))depthFixture=new GameplayDepthFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"depth_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if(fixtureMode.startsWith("shapes"))shapesFixture=new GameplayShapesFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"shapes_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());});
                        if(fixtureMode.startsWith("world-blocks"))worldBlocksFixture=new GameplayWorldBlocksFixture(fixtureMode,blocks,movement,save,wire,directory.getParent(),proof->{fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"world_blocks_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());}); if(fixtureMode.equals("hands"))handsFixture=new GameplayHandsFixture(fixtureMode,movement,save,wire,directory.getParent(),proof->{
                            fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"hands_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());
                        });
                    }
                    if(fixtureMode.startsWith("walking"))movementFixture=new GameplayMovementFixture(fixtureMode,movement,save,wire,directory.getParent(),walkWake,proof->{
                        fixtureResult=proof.deepCopy();requestStop(MinecraftClient.getInstance(),"movement_fixture_complete",proof.get("result").getAsString().equals("passed")?null:proof.toString());
                    });
                }
                save.open(client,()->requestStop(client,"world_load_cancelled",null),standalone&&(fixtureMode.equals("create")||
                        fixtureMode.equals("supplies")||fixtureMode.equals("supplies-survey")||
                        fixtureMode.equals("mobs-skeleton")));
                return;
            }
            if(!ready){
                if(System.nanoTime()-worldLoadStarted>120_000_000_000L)throw new IllegalStateException("Gameplay world startup deadline");
                if(client.world==null||client.player==null||!client.isIntegratedServerRunning()||(client.currentScreen!=null&&!HudVanillaUiAdapter.death(client.currentScreen))||client.getOverlay()!=null)return;
                if(!bindLocalServer(client))throw new IllegalStateException("Gameplay server or save path differs");
                save.verifyOwnership();world=client.world;player=client.player;
                if(scriptedWorld&&save.newlyCreated()!=(savedTrip==null&&courtyardWalk==null))throw new IOException("Scripted world creation state differs");
                if(!standalone)ui=new HudVanillaUiAdapter(client,true,chatMode);
                if(!standalone||GameplayWindowStartup.startedHidden())hideOwnedWindow(client);
                ready=true;readyAt=System.nanoTime();
                if(preload!=null){
                    if(Files.exists(stopFile)){requestStop(client,"stop_requested",null);return;}
                    preload.checkOwners(System.nanoTime(),true);
                }
                if(!fixtureMode.isEmpty()&&!fixtureMode.equals("combat")&&!fixtureMode.equals("combat-shield")&&!fixtureMode.startsWith("respawn")&&!fixtureMode.startsWith("tnt")&&!fixtureMode.startsWith("furnace")&&!fixtureMode.startsWith("brewing")&&!fixtureMode.startsWith("chest")&&!fixtureMode.startsWith("hopper")&&!fixtureMode.startsWith("garden")&&!GameplayScenarioFixture.supports(fixtureMode)&&!fixtureMode.equals("comparator")&&!fixtureMode.equals("comparator-resume")&&!fixtureMode.equals("piston")&&!fixtureMode.equals("piston-resume")&&!fixtureMode.equals("irrigation")&&!fixtureMode.equals("irrigation-open")&&!fixtureMode.startsWith("water-")&&!fixtureMode.startsWith("waterlog-")&&!fixtureMode.startsWith("tools-")&&!fixtureMode.startsWith("mobs")&&!fixtureMode.startsWith("storage")&&!fixtureMode.startsWith("enchanting")&&!fixtureMode.startsWith("anvil")&&!fixtureMode.equals("stonecutting")&&!fixtureMode.startsWith("grindstone")&&!fixtureMode.startsWith("smithing")&&!fixtureMode.startsWith("crafting")&&!fixtureMode.startsWith("drops")&&!fixtureMode.startsWith("food")&&!fixtureMode.startsWith("walking")&&!fixtureMode.startsWith("blocks")&&!fixtureMode.startsWith("terrain")&&!fixtureMode.startsWith("chat")&&!fixtureMode.startsWith("flight")&&!fixtureMode.startsWith("elytra")&&!fixtureMode.equals("hands")&&!fixtureMode.startsWith("world-blocks")&&!fixtureMode.startsWith("shapes")&&!fixtureMode.equals("depth")&&!fixtureMode.startsWith("connected")&&!fixtureMode.startsWith("redstone")&&!(fixtureMode.equals("shape-walking")||fixtureMode.equals("shape-walking-ladder")||fixtureMode.equals("shape-walking-plates"))&&!fixtureMode.equals("player"))fixture=new GameplayPersistenceFixture(fixtureMode,save,directory.getParent(),proof->{
                    fixtureResult=proof.deepCopy();boolean passed=proof.has("result")&&proof.get("result").getAsString().equals("passed");
                    requestStop(MinecraftClient.getInstance(),"fixture_complete",passed?null:proof.toString());
                });
                if(worldBlocksMode&&!standalone&&!HudVanillaUiAdapter.death(client.currentScreen)){
                    // Render the real inventory once before admitting native input.
                    // The first Creative screen can initialize item GPU resources
                    // beyond the 250ms live publication lease. Keep that lease
                    // unchanged; do cold initialization while no host is armed.
                    uiWarmupAt=System.nanoTime();
                    client.setScreen(new net.minecraft.client.gui.screen.ingame.InventoryScreen(client.player));
                }else startPublication(client);
            }
            if(client.getServer()!=server||!client.isIntegratedServerRunning()){requestStop(client,"world_closed",null);return;}
            if(output==null){
                observeHiddenWindow(client);
                if(System.nanoTime()-uiWarmupAt>10_000_000_000L)throw new IllegalStateException("Inventory preparation deadline");
                if(!HudVanillaUiAdapter.inventory(client.currentScreen))throw new IllegalStateException("Inventory preparation screen changed");
                if(uiWarmupFrames<12||System.nanoTime()-uiWarmupAt<750_000_000L)return;
                ui.releaseAndClose(client);uiWarmupComplete=true;startPublication(client);return;
            }
            // Transport shutdown must still save and exit during a vanilla world
            // transition, before the replacement player/world objects exist.
            if(output.failure()!=null)throw new IllegalStateException("HUD publication failed: "+output.failure());
            if(stopForClosedInput(client))return;
            if(windowHideVerified)observeHiddenWindow(client);
            // Respawn/dimension travel can replace the vanilla client objects while
            // retaining the exact integrated server and persistent save.
            if(client.world==null||client.player==null)return;
            if(!reconcileRespawn(client))return;
            if(client.world!=world||client.player!=player){
                if(movement!=null)throw new IllegalStateException("Movement world/player changed; saved position retained for restart");
                if(ui!=null)ui.releaseAndClose(client);gate.releaseAll();world=client.world;player=client.player;
                if(!standalone)ui=new HudVanillaUiAdapter(client,true);
            }
            if(movement!=null)movement.afterTick(client,System.nanoTime());
            // Refresh before clicks, independently of the render-frame cadence.
            admitNativeView(client,false);
            updateCombat(client);
            if(!standalone)inputTick(client);
            if(savedTrip!=null&&!stopping){
                var result=savedTrip.tick(client,movement,blocks,nativeView.current(),scriptReady());
                if(result!=null){fixtureResult=result;requestStop(client,"saved_trip_complete",null);}
            }
            if(travelCheck!=null&&!stopping){
                var result=travelCheck.tick(client,ui,movement,blocks,nativeView.current(),scriptReady());
                if(result!=null){fixtureResult=result;requestStop(client,"exploration_check_complete",null);}
            }
            if(combatFixture!=null&&!stopping)combatFixture.tick(client);
            if(nativeWalkingFixture!=null&&!stopping)nativeWalkingFixture.tick(client,input!=null&&input.connected()&&input.hostState()==1,nativeView.current());
            if(courtyardWalk!=null&&!stopping){
                boolean armed=scriptedWorld?scriptReady():input!=null&&input.connected()&&input.hostState()==1;
                if(rateProbe!=null)rateProbe.tick(client,armed,desktopSwapsSkipped);
                courtyardWalk.tick(client,movement,armed);
            }
            if(nativeCombatFixture!=null&&!stopping)nativeCombatFixture.tick(client,input!=null&&input.connected()&&input.hostState()==1,nativeView.current());
            if(incomingCombatFixture!=null&&!stopping)incomingCombatFixture.tick(client,input!=null&&input.connected()&&input.hostState()==1,nativeView.current());
            if(respawnFixture!=null&&!stopping){if(nativeRespawnCheck)respawnFixture.tick(client,input!=null&&input.connected()&&input.hostState()==1,nativeView.current());else respawnFixture.tick(client);}
            if(tntFixture!=null&&!stopping){if(nativeTntCheck)tntFixture.tick(client,scriptedWorld?scriptReady():input!=null&&input.connected()&&input.hostState()==1,nativeView.current());else tntFixture.tick(client);}
            if(furnaceFixture!=null&&!stopping){if(nativeFurnaceCheck)furnaceFixture.tick(client,input!=null&&input.connected()&&input.hostState()==1,nativeView.current());else furnaceFixture.tick(client);}
            if(brewingFixture!=null&&!stopping)brewingFixture.tick(client);
            if(chestFixture!=null&&!stopping)chestFixture.tick(client);
            if(hopperFixture!=null&&!stopping)hopperFixture.tick(client);
            if(gardenFixture!=null&&!stopping)gardenFixture.tick(client);
            if(scenarioFixture!=null&&!stopping){
                if(scenarioFixture.connected)scenarioFixture.tickConnected(client,inputArmedSeen&&input!=null&&input.connected()&&input.hostState()==1,nativeView.current());
                else scenarioFixture.tick(client);
            }
            if(comparatorFixture!=null&&!stopping)comparatorFixture.tick(client);
            if(pistonFixture!=null&&!stopping)pistonFixture.tick(client);
            if(irrigationFixture!=null&&!stopping)irrigationFixture.tick(client);
            if(waterFixture!=null&&!stopping)waterFixture.tick(client);
            if(toolsFixture!=null&&!stopping)toolsFixture.tick(client);
            if(mobFixture!=null&&!stopping)mobFixture.tick(client);
            if(pursuitFixture!=null&&!stopping)pursuitFixture.tick(client);
            if(stonecuttingFixture!=null&&!stopping)stonecuttingFixture.tick(client);
            if(raidFixture!=null&&!stopping)raidFixture.tick(client);
            if(storageFixture!=null&&!stopping){if(nativeStorageCheck)storageFixture.tick(client,input!=null&&input.connected()&&input.hostState()==1,nativeView.current());else storageFixture.tick(client);}
            if(enchantingFixture!=null&&!stopping){if(nativeEnchantingCheck)enchantingFixture.tick(client,input!=null&&input.connected()&&input.hostState()==1,nativeView.current());else enchantingFixture.tick(client);}
            if(anvilFixture!=null&&!stopping){if(nativeAnvilCheck)anvilFixture.tick(client,input!=null&&input.connected()&&input.hostState()==1,nativeView.current());else anvilFixture.tick(client);}
            if(grindstoneFixture!=null&&!stopping){if(nativeGrindstoneCheck)grindstoneFixture.tick(client,input!=null&&input.connected()&&input.hostState()==1,nativeView.current());else grindstoneFixture.tick(client);}
            if(smithingFixture!=null&&!stopping){if(nativeSmithingCheck)smithingFixture.tick(client,input!=null&&input.connected()&&input.hostState()==1,nativeView.current());else smithingFixture.tick(client);}
            if(craftingFixture!=null&&!stopping){if(nativeCraftingCheck)craftingFixture.tick(client,input!=null&&input.connected()&&input.hostState()==1,nativeView.current());else craftingFixture.tick(client);}
            if(dropsFixture!=null&&!stopping){if(nativeDropsCheck)dropsFixture.tick(client,input!=null&&input.connected()&&input.hostState()==1,nativeView.current());else dropsFixture.tick(client);}
            if(foodFixture!=null&&!stopping)foodFixture.tick(client);
            if(blocksFixture!=null&&!stopping)blocksFixture.tick(client);
            if(terrainFixture!=null&&!stopping)terrainFixture.tick(client);
            if(chatFixture!=null&&!stopping)chatFixture.tick(client);
            if(elytraFixture!=null&&!stopping){if(nativeElytraCheck)elytraFixture.tick(client,scriptedWorld?scriptReady():input!=null&&input.connected()&&input.hostState()==1,nativeView.current());else elytraFixture.tick(client);}
            if(flightFixture!=null&&!stopping)flightFixture.tick(client);
            if(playerFixture!=null&&!stopping)playerFixture.tick(client);if(handsFixture!=null&&!stopping)handsFixture.tick(client);if(worldBlocksFixture!=null&&!stopping)worldBlocksFixture.tick(client);if(shapesFixture!=null&&!stopping)shapesFixture.tick(client);if(depthFixture!=null&&!stopping)depthFixture.tick(client);if(connectedFixture!=null&&!stopping)connectedFixture.tick(client);if(redstoneFixture!=null&&!stopping)redstoneFixture.tick(client);if(shapeWalkingFixture!=null&&!stopping)shapeWalkingFixture.tick(client);
            if(blocks!=null&&!stopping)blocks.tick(client,blockAuthorityFresh());
            if(movementFixture!=null&&!stopping)movementFixture.tick(client);
            if(fixture!=null&&output.isReady()&&output.publishedFrames()>0&&!stopping)fixture.tick(client);
        }catch(GameplayPreload.Closed closed){
            if(inputArmedSeen)LOG.info("MINECOME_LAUNCHER_CLOSED run={} saving active world",identity.run());
            else LOG.info("MINECOME_STARTUP_CANCELLED run={} reason={}",identity.run(),closed.getMessage());
            requestStop(client,inputArmedSeen?"launcher_closed":"play_cancelled",null);
        }catch(Exception e){requestStop(client,"failure",e.toString());}
    }

    private void updateCombat(MinecraftClient client){
        if(combat==null||stopping)return;
        var sample=nativeView.current();
        var ray=combatFixture!=null&&standalone?combatFixture.renderAim():sample==null?null:sample.aim();
        var block=ray==null?null:blocks.hoveredBlock(client,ray);
        double distance=block==null?-1:block.getPos().distanceTo(ray.origin());
        combat.tick(client,blockAuthorityFresh(),ray,distance);
    }

    private void startPublication(MinecraftClient client)throws IOException{
        // Image fixtures may keep a Completed frame on an asynchronous evidence queue.
        // Recycle only when publication has exclusive ownership of the raw readback.
        if(combatFixture!=null)captureObservers.add(combatFixture::captured);
        if(nativeCombatFixture!=null)captureObservers.add(nativeCombatFixture::captured);
        if(nativeElytraCheck&&elytraFixture!=null&&elytraFixture.sampleRocket())captureObservers.add(elytraFixture::captured);
        if(incomingCombatFixture!=null)captureObservers.add(incomingCombatFixture::captured);
        if(respawnFixture!=null)captureObservers.add(respawnFixture::captured);
        if(tntFixture!=null)captureObservers.add(tntFixture::captured);
        if(furnaceFixture!=null)captureObservers.add(furnaceFixture::captured);
        if(brewingFixture!=null)captureObservers.add(brewingFixture::captured);
        if(chestFixture!=null)captureObservers.add(chestFixture::captured);
        if(hopperFixture!=null)captureObservers.add(hopperFixture::captured);
        if(gardenFixture!=null)captureObservers.add(gardenFixture::captured);
        if(scenarioFixture!=null)captureObservers.add(scenarioFixture::captured);
        if(comparatorFixture!=null)captureObservers.add(comparatorFixture::captured);
        if(pistonFixture!=null)captureObservers.add(pistonFixture::captured);
        if(irrigationFixture!=null)captureObservers.add(irrigationFixture::captured);
        if(waterFixture!=null)captureObservers.add(waterFixture::captured);
        if(toolsFixture!=null)captureObservers.add(toolsFixture::captured);
        if(mobFixture!=null)captureObservers.add(mobFixture::captured);
        if(pursuitFixture!=null)captureObservers.add(pursuitFixture::captured);
        if(stonecuttingFixture!=null)captureObservers.add(stonecuttingFixture::captured);
        if(raidFixture!=null)captureObservers.add(raidFixture::captured);
        if(storageFixture!=null)captureObservers.add(storageFixture::captured);
        if(enchantingFixture!=null)captureObservers.add(enchantingFixture::captured);
        if(anvilFixture!=null)captureObservers.add(anvilFixture::captured);
        if(grindstoneFixture!=null)captureObservers.add(grindstoneFixture::captured);
        if(smithingFixture!=null)captureObservers.add(smithingFixture::captured);
        if(craftingFixture!=null)captureObservers.add(craftingFixture::captured);
        if(dropsFixture!=null)captureObservers.add(dropsFixture::captured);
        if(nativeWalkingFixture!=null)captureObservers.add(nativeWalkingFixture::captured);
        if(playerFixture!=null)captureObservers.add(playerFixture::captured);
        if(handsFixture!=null)captureObservers.add(handsFixture::captured);
        // The full-build rotation is a throughput check. It needs the same
        // readback and delivery as Play. Pixel fixtures keep their observers,
        // which require heap-owned copies and diagnostic sampling.
        boolean capacityCheck=standalone&&worldBlocksFixture!=null&&worldBlocksFixture.capacityCheck();
        if(worldBlocksFixture!=null&&!capacityCheck)captureObservers.add(worldBlocksFixture::captured);
        if(shapesFixture!=null)captureObservers.add(shapesFixture::captured);
        if(depthFixture!=null)captureObservers.add(depthFixture::captured);
        if(connectedFixture!=null)captureObservers.add(connectedFixture::captured);
        if(redstoneFixture!=null)captureObservers.add(redstoneFixture::captured);
        if(worldBlocksMode&&captureObservers.isEmpty())readbackPool=new HudLayerPixels.ReadbackPool();
        captureCadence=new GameplayCaptureCadence(readbackPool!=null&&(!standalone||capacityCheck)&&!nativeElytraCheck);
        rawLayers=captureCadence.renderPaced()&&Boolean.getBoolean("minecome.gameplayRawLayers");
        if(rawLayers)readback.enablePersistent();
        output=new HudStreamProducer(root,directory,identity,save.saveName(),true,standalone?0:1,readbackPool);
        output.rateProbe=rateProbe;
        output.start();
        var notice=evidence(client);notice.addProperty("ready",true);
        Files.writeString(directory.getParent().resolve("gameplay-ready.json"),notice.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        LOG.info("GAMEPLAY_READY run={} world={} newWorld={} standalone={}",identity.run(),save.id(),save.newlyCreated(),standalone);
    }

    private boolean pendingInput(MinecraftClient client){
        return !respawnPublication.pending()&&input!=null&&input.hasEvents()&&input.connected()&&input.hostState()==1&&
            output!=null&&output.failure()==null&&owns(client)&&System.currentTimeMillis()<identity.expiresUtcMs()&&
            (respawn==null||!respawn.waiting());
    }

    private boolean scriptReady(){
        if(!scriptedWorld||stopping||!windowHideVerified||movement==null||!movement.ready()||
                output==null||output.failure()!=null||output.publishedFrames()==0)return false;
        long published=output.lastPublishedAt(),age=System.nanoTime()-published;
        return age>=0&&age<=250_000_000L&&System.currentTimeMillis()<identity.expiresUtcMs();
    }
    private boolean scriptedMotion(MinecraftClient client,GameplayAimReader.RenderSample sample){
        if(input!=null||!hiddenClientUnfocused(client))throw new IllegalStateException("Scripted client must stay hidden");
        boolean ready=scriptReady()&&(savedTrip==null||!savedTrip.waiting())&&(sample==null||sample.schema()==3);
        boolean live=ready&&sample!=null&&sample.fresh();
        // Check input ownership independently of the camera, as in Play.
        movement.authority(client,System.nanoTime(),ready,live);
        return live;
    }
    private void inputTick(MinecraftClient client){
        if(scriptedWorld){
            // No native reader, Windows hooks, events or acknowledgements. The
            // movement controller still checks its own live view and server lease.
            ui.synchronizeScreen(client);
            if(scriptedMotion(client,nativeView.current()))audio.tick(client,movement.surface());else audio.suspend(client);
            return;
        }
        if(input==null&&output.publishedFrames()>0){
            input=new HudInputReader(new HudInputProtocol.Identity(identity.run(),output.producerPid(),output.producerStart(),identity.targetPid(),identity.targetStart(),identity.expiresUtcMs()),movementMode,true,blocksMode,chatMode,walkWake);
            input.start();
        }
        if(input==null||stopForClosedInput(client))return;
        if(input.connected())inputConnectedSeen=true;
        ui.synchronizeScreen(client);
        // Minecraft can run several catch-up ticks between the first render
        // of a replacement player and the next ordinary readback poll.
        if(respawnPublication.pending()&&lastReadbackId<captureId)pollReadbacks();
        var replacement=respawnPublication.pending()?output.respawnPublication():null;
        long published=output.lastPublishedAt(),now=System.nanoTime(),utc=System.currentTimeMillis();
        var publication=respawnPublication.observe(replacement,published,now);
        if(movement!=null)movement.authority(client,now,publication==HudRespawnPublication.State.ACTIVE&&!gate.suspended()&&input.connected()&&input.hostState()==1);
        if(input.connected()&&input.hostState()==1){
            if(!hiddenClientUnfocused(client))throw new IllegalStateException("Gameplay guest window is not hidden and unfocused");
            if(utc-input.heartbeat()>250||now-input.observedAt()>250_000_000L)throw new IllegalStateException("Gameplay host input stale");
            if(publication==HudRespawnPublication.State.EXPIRED)throw new IllegalStateException("Gameplay HUD publication stale");
            if(!inputArmedSeen){
                inputArmedSeen=true;controlsAt=now;
                if(startupHint)LOG.info("MINECOME_CONTROLS_ACTIVE run={}",identity.run());
            }
            if(!gate.suspended())audio.tick(client,movement==null?null:movement.surface());
            for(int i=0;i<64;i++){
                var event=input.poll();if(event==null)break;gate.apply(event,System.currentTimeMillis());
                if(event.kind()==HudInputProtocol.FOCUS){
                    if(gate.suspended()){
                        if(combat!=null)combat.suspend(client);
                        if(blocks!=null)blocks.pauseInput(client);
                        if(movement!=null)movement.pauseInput(client);
                        ui.pauseInput(client);
                        audio.loseFocus(client);focusPauses++;
                        LOG.info("MINECOME_FOCUS_SUSPENDED run={} sequence={}",identity.run(),gate.sequence());
                    }else{
                        if(movement!=null)movement.authority(client,System.nanoTime(),!respawnPublication.pending());
                        if(blocks!=null)blocks.resumeInput(client);
                        audio.tick(client,movement==null?null:movement.surface());
                        focusResumes++;
                        LOG.info("MINECOME_FOCUS_RESUMED run={} sequence={}",identity.run(),gate.sequence());
                        // Acknowledge this edge now. Leave following presses in
                        // order for the next regular input pass, which refreshes
                        // the native aim and actor targets before draining them.
                        break;
                    }
                    continue;
                }
                if(deathExitConfirmed){
                    // The button fires on mouse-down. Acknowledge its matching
                    // release, without routing more clicks, movement or text.
                    if(event.kind()==5&&event.code()==0){
                        ui.apply(client,event);
                        deathExitReleased=true;
                    }
                }else if(respawnPublication.suppress(event.capturedUtcMs())){
                    // Validate and acknowledge edges in order. Only release old
                    // state. Never route a stale click or key to the new player.
                    if(event.kind()==2&&movement!=null&&GameplayMovementKeys.movement(event.code()))
                        movement.event(client,event,System.nanoTime());
                    if(event.kind()==5)ui.releaseRespawnButton(event.code());
                }else if(respawn!=null&&respawn.waiting()){
                    // The old player's releases still retire physical keys.
                    // Respawn must not carry a held direction into a new life.
                    if(event.kind()==2&&movement!=null&&GameplayMovementKeys.movement(event.code()))
                        movement.event(client,event,System.nanoTime());
                    else if(event.kind()>=3&&event.kind()<=6)ui.apply(client,event);
                }
                else if(chatMode&&event.kind()>=9){
                    if(combat!=null)combat.suspend(client);
                    if(blocks!=null)blocks.suspend(client);
                    if(movement!=null)movement.suspend(client);
                    ui.apply(client,event);
                    if(nativeAnvilCheck&&anvilFixture!=null)anvilFixture.nativeEdit(event);
                }
                else if(blocks!=null&&(event.kind()==7||event.kind()==8))worldButton(client,event);
                else if(movement!=null&&event.kind()<=2&&GameplayMovementKeys.movement(event.code())){
                    if(flightMode||HudMovementKeys.movement(event.code()))movement.event(client,event,System.nanoTime());
                }
                else{
                    // A key-up can arrive after the screen has already closed
                    // and a fresh walk has started. Only down opens/closes UI.
                    if(event.kind()==1&&(event.code()==0x45||event.code()==0x1b||chatMode&&GameplayChatInput.opens(event.code()))){
                        if(combat!=null)combat.suspend(client);
                        if(blocks!=null)blocks.suspend(client);
                        if(movement!=null)movement.suspend(client);
                    }
                    if(nativeTradingCheck&&scenarioFixture instanceof GameplayTradingFixture trade&&
                            client.currentScreen instanceof net.minecraft.client.gui.screen.ingame.MerchantScreen)
                        trade.nativeEvent(event);
                    ui.apply(client,event);
                }
                inputTiming.add(event.capturedUtcMs(),System.currentTimeMillis());
                inputEvents++;
                if(deathExitReleased)break;
            }
        }else audio.suspend(client);
        // The regular end-of-tick pass also checks this with an empty queue.
        // A held button, focus loss or a missing release must not block saving.
        if(deathExitConfirmed&&!gate.waitingForConfirmRelease(deathExitAt,System.nanoTime())){
            requestStop(client,"death_menu_exit",null);
            return;
        }
        input.acknowledge(new HudInputReader.Acknowledgement(gate.sequence(),System.currentTimeMillis(),1,
                ui.inputMode(client.currentScreen),client.player.getInventory().selectedSlot));
    }

    private boolean stopForClosedInput(MinecraftClient client){
        if(input==null||!input.isClosed())return false;
        String reason=input.reason();requestStop(client,reason==null?"input_closed":reason,
                Set.of("host_closed","guest_closed").contains(reason==null?"":reason)?null:reason);
        return true;
    }

    private void configure(MinecraftClient client){
        oldPerspective=client.options.getPerspective();if(worldBlocksMode&&!standalone)GameplayPerspective.select(client,net.minecraft.client.option.Perspective.FIRST_PERSON);
        oldPause=client.options.pauseOnLostFocus;oldHidden=client.options.hudHidden;oldGraphics=client.options.getGraphicsMode().getValue();
        oldFullscreen=client.options.getFullscreen().getValue();oldScale=client.options.getGuiScale().getValue();
        oldFps=client.options.getMaxFps().getValue();oldVsync=client.options.getEnableVsync().getValue();
        oldWidth=client.getWindow().getWidth();oldHeight=client.getWindow().getHeight();
        // Yarn 1.21.1+build.3 TutorialManager.createHandler reads this
        // option on world join. Its native-window movement tutorial cannot
        // observe the external controls and can obscure Play indefinitely.
        oldTutorial=client.options.tutorialStep;
        client.options.tutorialStep=net.minecraft.client.tutorial.TutorialStep.NONE;
        client.options.pauseOnLostFocus=false;client.options.hudHidden=false;client.options.getGraphicsMode().setValue(GraphicsMode.FAST);
        client.options.getFullscreen().setValue(false);client.getWindow().setWindowedSize(layout.width(),layout.height());
        client.options.getGuiScale().setValue(layout.guiScale());client.options.getEnableVsync().setValue(false);
        client.options.getMaxFps().setValue(GameplayCaptureCadence.option(targetFps));client.onResolutionChanged();
    }
    private void restore(MinecraftClient client){
        if(oldPause==null)return;
        restoreOwnedWindow(client);
        if(oldTutorial!=null){client.options.tutorialStep=oldTutorial;oldTutorial=null;}
        GameplayPerspective.select(client,oldPerspective);client.options.pauseOnLostFocus=oldPause;client.options.hudHidden=oldHidden;client.options.getGraphicsMode().setValue(oldGraphics);
        client.options.getGuiScale().setValue(oldScale);client.options.getEnableVsync().setValue(oldVsync);client.options.getMaxFps().setValue(oldFps);
        if(windowHideVerified){
            // Restore saved options without a native resize/fullscreen transition
            // that would show the owned guest again immediately before exit.
            client.options.getFullscreen().setValue(oldFullscreen);
            if(client.getWindow().isFullscreen())client.getWindow().toggleFullscreen();
        }else{client.getWindow().setWindowedSize(oldWidth,oldHeight);client.options.getFullscreen().setValue(oldFullscreen);client.onResolutionChanged();}
        oldPause=null;
    }

    private static boolean windowAttribute(long handle,int attribute){
        int value=GLFW.glfwGetWindowAttrib(handle,attribute);
        if(value!=GLFW.GLFW_TRUE&&value!=GLFW.GLFW_FALSE)throw new IllegalStateException("Invalid GLFW window attribute");
        return value==GLFW.GLFW_TRUE;
    }
    private void hideOwnedWindow(MinecraftClient client){
        RenderSystem.assertOnRenderThread();long handle=client.getWindow().getHandle();
        if((standalone&&!GameplayWindowStartup.startedHidden())||save==null||client.getServer()!=server||!client.isIntegratedServerRunning()
                ||client.getWindow().isFullscreen()||GLFW.glfwGetWindowMonitor(handle)!=0)
            throw new IllegalStateException("Hiding requires the owned windowed gameplay guest");
        hiddenWindow=handle;oldWindowVisible=windowAttribute(handle,GLFW.GLFW_VISIBLE);oldFocusOnShow=windowAttribute(handle,GLFW.GLFW_FOCUS_ON_SHOW);
        clientFocusedBeforeHide=client.isWindowFocused();
        if(GameplayWindowStartup.startedHidden()&&(!GameplayWindowStartup.unfocused(handle)||clientFocusedBeforeHide))
            throw new IllegalStateException("Background guest acquired focus or became visible during startup");
        windowHideRequested=true;
        if(oldWindowVisible)GLFW.glfwHideWindow(handle);
        windowHideVerified=!windowAttribute(handle,GLFW.GLFW_VISIBLE);
        if(!windowHideVerified)throw new IllegalStateException("GLFW did not hide the gameplay guest");
        observeHiddenWindow(client);
        LOG.info("GAMEPLAY_WINDOW_HIDDEN run={} window={}",identity.run(),Long.toUnsignedString(hiddenWindow));
    }
    private void observeHiddenWindow(MinecraftClient client){
        RenderSystem.assertOnRenderThread();long handle=client.getWindow().getHandle();
        if(!windowHideVerified||hiddenWindow!=handle||client.getWindow().isFullscreen()||GLFW.glfwGetWindowMonitor(handle)!=0
                ||windowAttribute(handle,GLFW.GLFW_VISIBLE))throw new IllegalStateException("Hidden gameplay window identity/visibility changed");
        if(client.getFramebuffer().textureWidth!=layout.width()||client.getFramebuffer().textureHeight!=layout.height()
                ||client.getWindow().getScaleFactor()!=layout.guiScale())throw new IllegalStateException("Hidden gameplay framebuffer/GUI size changed");
    }
    private boolean hiddenClientUnfocused(MinecraftClient client){
        // As in HudStreamLab, the actual Minecraft WM_KILLFOCUS callback is the
        // authority; bundled GLFW's raw focus attribute uses the caller's queue.
        return windowHideVerified&&!windowAttribute(hiddenWindow,GLFW.GLFW_VISIBLE)&&!client.isWindowFocused()
                &&(!clientFocusedBeforeHide||focusLossCallbacksAfterHide>0);
    }
    private void restoreOwnedWindow(MinecraftClient client){
        if(oldWindowVisible==null||windowCleanup!=null)return;
        RenderSystem.assertOnRenderThread();
        windowCleanup=HudWindowCleanup.finish(new HudWindowCleanup.Window(){
            public long handle(){return client.getWindow().getHandle();}
            public boolean windowed(){return !client.getWindow().isFullscreen()&&GLFW.glfwGetWindowMonitor(hiddenWindow)==0;}
            public boolean visible(){return windowAttribute(hiddenWindow,GLFW.GLFW_VISIBLE);}
            public boolean focusOnShow(){return windowAttribute(hiddenWindow,GLFW.GLFW_FOCUS_ON_SHOW);}
            public void focusOnShow(boolean value){GLFW.glfwSetWindowAttrib(hiddenWindow,GLFW.GLFW_FOCUS_ON_SHOW,value?GLFW.GLFW_TRUE:GLFW.GLFW_FALSE);}
            public void show(){GLFW.glfwShowWindow(hiddenWindow);}
            public void hide(){GLFW.glfwHideWindow(hiddenWindow);}
        },hiddenWindow,oldWindowVisible,oldFocusOnShow,windowHideVerified);
        if(!windowCleanup.get("cleanup_succeeded").getAsBoolean()&&failure==null)failure="Owned gameplay window cleanup failed";
    }

    private void admitNativeView(MinecraftClient client,boolean beginFrame){
        if(aimReader==null||stopping)return;
        if(!client.isOnThread())throw new IllegalStateException("Native view admission requires the client thread");
        if(aimReader.failure()!=null)throw new IllegalStateException("Native aim: "+aimReader.failure());
        if(!worldBlocksMode){blocks.aim(aimReader.current());return;}
        var sample=aimReader.worldSample();long utc=System.currentTimeMillis(),nanos=System.nanoTime();
        java.util.function.Consumer<GameplayAimReader.RenderSample> apply=next->{
            if(next!=null){
                GameplayPerspective.select(client,GameplayPerspective.acknowledged(next.perspective()));
                if(next.schema()==3){nativePerspectiveObserved=true;lastAcknowledgedPerspective=next.perspective();}
            }
            blocks.aim(next==null?null:next.aim());
        };
        if(beginFrame)nativeView.beginFrame(sample,utc,nanos,apply);else nativeView.admit(sample,utc,nanos,apply);
    }

    public static void beforeGuiClear(){
        var s=active;var client=MinecraftClient.getInstance();if(s==null||(s.standalone&&!s.handsMode)||!s.owns(client))return;
        // The hand pass already cleared the world colour; keep its actual pixels
        // beneath the normal HUD. UI-only profiles still begin here.
        if(s.handsMode&&s.frameTransparent)return;
        s.beginTransparentFrame(client);
    }
    public static void beforeHandClear(){
        var s=active;var client=MinecraftClient.getInstance();
        if(s==null||!s.handsMode||!s.owns(client)||client.currentScreen!=null||client.getOverlay()!=null||!client.options.getPerspective().isFirstPerson())return;
        if(!s.frameTransparent)s.beginTransparentFrame(client);
    }
    public static void handRenderStarted(){var s=active;if(s!=null&&s.handsMode&&s.frameTransparent&&s.owns(MinecraftClient.getInstance()))s.handRenderStarts++;}
    public static boolean worldBlocksEnabled(){var s=active;return s!=null&&s.worldBlocksMode&&s.owns(MinecraftClient.getInstance());}
    // The walking regression retains captured frames, so its buffer pool
    // and cadence differ from Play. Exercise the same presentation feedback.
    private boolean orientationFeedback(){
        return chatMode&&!standalone&&captureCadence!=null&&(captureCadence.renderPaced()||nativeWalkingCheck);
    }
    public record WorldFrame(GameplayWorldRenderer.View view,java.util.Map<net.minecraft.util.math.BlockPos,net.minecraft.block.BlockState> blocks,net.minecraft.util.hit.BlockHitResult hover,int miningStage,dev.minecome.terrain.GroundSurface surface,long cameraUtcMs,java.util.List<GameplayBlockViews.Tile> tiles,boolean isolateTnt){}
    public static WorldFrame worldBlocksFrame(){
        var s=active;if(!worldBlocksEnabled()||s.blocks==null)return null;
        GameplayWorldRenderer.View view;GameplayBlocks.Aim ray;
        GameplayAimReader.RenderSample admitted=null;
        if(s.combatFixture!=null&&s.standalone){view=s.combatFixture.view();ray=s.combatFixture.renderAim();}
        else if(s.respawnFixture!=null&&s.standalone){view=s.respawnFixture.view();ray=s.respawnFixture.renderAim();}
        else if(s.tntFixture!=null&&s.standalone){view=s.tntFixture.view();ray=s.tntFixture.renderAim();}
        else if(s.furnaceFixture!=null&&s.standalone){view=s.furnaceFixture.view();ray=s.furnaceFixture.renderAim();}
        else if(s.brewingFixture!=null&&s.standalone){view=s.brewingFixture.view();ray=s.brewingFixture.renderAim();}
        else if(s.chestFixture!=null&&s.standalone){view=s.chestFixture.view();ray=s.chestFixture.renderAim();}
        else if(s.hopperFixture!=null&&s.standalone){view=s.hopperFixture.view();ray=s.hopperFixture.renderAim();}
        else if(s.gardenFixture!=null&&s.standalone){view=s.gardenFixture.view();ray=s.gardenFixture.renderAim();}
        else if(s.scenarioFixture!=null&&s.standalone){view=s.scenarioFixture.view();ray=view==null?null:s.scenarioFixture.renderAim();}
        else if(s.comparatorFixture!=null&&s.standalone){view=s.comparatorFixture.view();ray=s.comparatorFixture.renderAim();}
        else if(s.pistonFixture!=null&&s.standalone){view=s.pistonFixture.view();ray=s.pistonFixture.renderAim();}
        else if(s.irrigationFixture!=null&&s.standalone){view=s.irrigationFixture.view();ray=s.irrigationFixture.renderAim();}
        else if(s.waterFixture!=null&&s.standalone){view=s.waterFixture.view();ray=s.waterFixture.renderAim();}
        else if(s.toolsFixture!=null&&s.standalone){view=s.toolsFixture.view();ray=s.toolsFixture.renderAim();}
        else if(s.mobFixture!=null&&s.standalone){view=s.mobFixture.view();ray=s.mobFixture.renderAim();}
        else if(s.pursuitFixture!=null&&s.standalone){view=s.pursuitFixture.view();ray=s.pursuitFixture.renderAim();}
        else if(s.stonecuttingFixture!=null&&s.standalone){view=s.stonecuttingFixture.view();ray=null;}
        else if(s.raidFixture!=null&&s.standalone){view=s.raidFixture.view();ray=s.raidFixture.renderAim();}
        else if(s.storageFixture!=null&&s.standalone){view=s.storageFixture.view();ray=s.storageFixture.renderAim();}
        else if(s.enchantingFixture!=null&&s.standalone){view=s.enchantingFixture.view();ray=s.enchantingFixture.renderAim();}
        else if(s.anvilFixture!=null&&s.standalone){view=s.anvilFixture.view();ray=s.anvilFixture.renderAim();}
        else if(s.grindstoneFixture!=null&&s.standalone){view=s.grindstoneFixture.view();ray=null;}
        else if(s.smithingFixture!=null&&s.standalone){view=s.smithingFixture.view();ray=null;}
        else if(s.craftingFixture!=null&&s.standalone){view=s.craftingFixture.view();ray=s.craftingFixture.renderAim();}
        else if(s.dropsFixture!=null&&s.standalone){view=s.dropsFixture.view();ray=s.dropsFixture.renderAim();}
        else if(s.playerFixture!=null){view=s.playerFixture.view();ray=s.playerFixture.renderAim();}
        else if(s.depthFixture!=null){view=s.depthFixture.view();ray=s.depthFixture.renderAim();}
        else if(s.connectedFixture!=null){view=s.connectedFixture.view();ray=s.connectedFixture.renderAim();}
        else if(s.redstoneFixture!=null){view=s.redstoneFixture.view();ray=s.redstoneFixture.renderAim();}
        else if(s.movementFixture!=null&&s.standalone){view=s.movementFixture.view();ray=null;}
        else if(s.shapeWalkingFixture!=null){view=s.shapeWalkingFixture.view();ray=s.shapeWalkingFixture.renderAim();}
        else if(s.shapesFixture!=null){view=s.shapesFixture.view();ray=s.shapesFixture.renderAim();}
        else if(s.worldBlocksFixture!=null){view=s.worldBlocksFixture.view();ray=s.worldBlocksFixture.renderAim();}
        else{
            long utc=System.currentTimeMillis();
            var sample=s.nativeView.frame(utc,System.nanoTime());
            if(sample==null||s.aimReader==null||s.aimReader.failure()!=null)return null;
            admitted=sample;
            view=sample.view();
            ray=sample.aim();
        }
        // A valid rendering view does not require a hover ray. Fixtures and
        // ordinary denied/missed targets deliberately omit the outline ray.
        if(view==null)return null;
        var client=MinecraftClient.getInstance();
        if(s.frameTransparent&&client.world!=null&&client.player!=null&&client.getOverlay()==null){
            client.world.runQueuedChunkUpdates();
            client.world.getChunkManager().getLightingProvider().doLightUpdates();
        }
        boolean isolateTnt=s.tntFixture!=null&&s.tntFixture.isolateTntRender();
        var states=isolateTnt?java.util.Map.<net.minecraft.util.math.BlockPos,net.minecraft.block.BlockState>of():s.blocks.ownedBlockStates(client);
        var hover=states.isEmpty()?null:s.blocks.hoveredBlock(client,ray,s.combat);
        // Read the latest presentation axes after client updates. Keep the
        // admitted eye and ray fixed, and pack and draw with this one lens.
        if(admitted!=null){
            var axes=s.input!=null?s.input.orientation():null;
            long utc=System.currentTimeMillis();
            if(s.nativeView.frame(utc,System.nanoTime())!=admitted||s.aimReader.failure()!=null)return null;
            if(s.orientationFeedback())view=s.nativeView.drawingView(admitted,axes,utc);
            if(s.rateProbe!=null&&s.nativeView.directionUtc()>0)s.rateProbe.draw(utc,s.nativeView.directionUtc());
        }
        var fb=client.getFramebuffer();
        // Single-view image tests keep their original pixel coordinates.
        // Only the explicit capacity turn uses a timed standalone viewpoint.
        boolean turn=s.standalone&&s.worldBlocksFixture!=null&&s.worldBlocksFixture.rotatingBuild();
        long cameraUtc=s.standalone?(turn?System.currentTimeMillis():0):ray.capturedUtcMs();
        // An empty owned set is also a complete survey of the side views.
        // MCP1 with zero tiles preserves all 720 primary rows (McUsesStrip)
        // and allows Play to keep sending the raw planes before the first build.
        boolean surround=(turn||!s.standalone&&s.readbackPool!=null) &&
                (!states.isEmpty()||s.rawLayers&&s.orientationFeedback()) &&
                fb.textureWidth==1280 && fb.textureHeight==720 && cameraUtc>0;
        var tiles=surround?s.blockViews.plan(view,states):null;
        return new WorldFrame(view,states,hover,s.blocks.miningStage(client,hover),s.depthFixture!=null?s.depthFixture.surface():s.movement.surface(),cameraUtc,tiles,isolateTnt);
    }
    public static void beforeWorldClear(){var s=active;if(worldBlocksEnabled()&&!s.frameTransparent)s.beginTransparentFrame(MinecraftClient.getInstance());}
    static boolean drawingPortrait(){
        var s=active;
        return s!=null&&s.frameTransparent&&s.frameWorldCamera!=null&&s.frameWorldCamera.has("portrait");
    }
    static boolean renderPortrait(net.minecraft.client.render.Camera camera,float tickDelta){
        var s=active;
        if(s==null||s.standalone||!s.chatMode||!s.frameTransparent||s.stopping||s.output==null)return false;
        long now=System.currentTimeMillis();
        // The native movement worker may attach after the guest is ready.
        if(s.portrait==null&&now>=s.nextPortraitCheck){
            s.nextPortraitCheck=now+2000;
            s.portrait=GameplayPortrait.connect(s.identity.run());
        }
        var shot=s.portrait==null?null:s.portrait.read(now);
        if(shot==null)return false;
        var client=MinecraftClient.getInstance();
        var target=client.getFramebuffer();
        if(client.currentScreen!=null||client.getOverlay()!=null||!s.owns(client)||
           target.textureWidth!=1280||target.textureHeight!=720||
           !GameplayPortraitRenderer.render(client,camera,tickDelta,shot))return false;
        // MCD1 addresses only this isolated actor plane. Its camera is local
        // to the cutaway and must never enter the world aim/feedback path.
        var info=new JsonObject();info.addProperty("portrait",shot.shot());
        info.addProperty("utc_ms",shot.utc());info.add("origin",vector(0,0,0));
        var f=shot.forward().normalize();var up=shot.up().normalize();
        info.add("forward",vector(f.x,-f.z,f.y));info.add("up",vector(up.x,-up.z,up.y));
        info.addProperty("vertical_fov",shot.fov());info.addProperty("near",.05);info.addProperty("far",512);
        s.frameWorldCamera=info;
        s.worldLayers.capture(target,true,false);
        s.playerFrameRendered=true;s.portraitFrames++;
        if(s.lastPortrait!=shot.shot()){s.dialogueShots++;s.lastPortrait=shot.shot();}
        return true;
    }
    static void renderWorld(net.minecraft.client.render.Camera camera,float tickDelta,WorldFrame frame){
        var s=active;
        if(frame==null||!worldBlocksEnabled()||!s.frameTransparent)return;
        var result=GameplayWorldRenderer.render(camera,tickDelta,frame.view(),frame.blocks(),frame.hover(),frame.miningStage(),
                frame.surface(),frame.tiles(),s.blockPass,frame.isolateTnt());
        if(s.worldBlocksFixture!=null)s.worldBlocksFixture.renderedBuild(result.blocks(),s.blockPass.enclosed());
        s.sideDraws+=result.sideDraws();s.sideCulled+=result.sideCulled();
        s.playerFrameRendered=result.playerRendered();
        s.renderedExperienceOrbs=result.experienceOrbs();
        s.renderedDecorations=result.decorations();s.renderedMobs=result.mobs();s.renderedMobDetails=result.mobDetails();
        if(s.renderedMobs>0)s.mobRenderFrames++;
        s.burningTokens=result.burningTokens();if(!s.burningTokens.isEmpty())s.actorFireFrames++;
        s.renderedVehicleDetails=result.vehicleDetails();
        if(!s.renderedVehicleDetails.isEmpty()){
            boolean boat=false,rail=false;
            for(var v:s.renderedVehicleDetails){if(v.boat())boat=true;else rail=true;}
            if(rail)s.cartRenderFrames++;
            if(boat)s.boatRenderFrames++;
        }
        s.renderedFallingAnvils=result.fallingAnvils();
        s.renderedFallingGranular=result.fallingGranular();
        s.renderedDroppedItems=result.droppedItems();s.renderedDropDetails=result.droppedItemDetails();
        s.renderedTnt=result.tnt();s.renderedTntDetails=result.tntDetails();
        s.renderedProjectiles=result.projectiles();s.renderedProjectileDetails=result.projectileDetails();
        if(s.nativeCombatFixture!=null)s.nativeCombatFixture.observeArrow(MinecraftClient.getInstance(),frame.view(),s.renderedProjectileDetails,tickDelta);
        s.renderedMiningStage=result.miningStage();
        if(s.renderedMiningStage>=0)s.miningFrames++;
        s.renderedWorldBlocks=result.blocks();s.renderedEnchantingBooks=result.enchantingBooks();
        s.outlinedBlock=result.outlined();s.renderedTerrainOccluders=result.terrainOccluders();
        if(s.playerFrameRendered)s.playerRenderFrames++;
        if(s.renderedExperienceOrbs>0)s.experienceOrbFrames++;
        if(s.renderedDroppedItems>0)s.droppedItemRenderFrames++;
        if(s.renderedTnt>0)s.tntRenderFrames++;
        s.renderedParticles=result.particles();
        if(s.renderedParticles.blasts()>0)s.blastParticleFrames++;
        if(s.renderedParticles.hits()>0)s.hitParticleFrames++;
        if(s.renderedParticles.water()>0)s.waterParticleFrames++;
        if(s.renderedParticles.fireworks()>0)s.fireworkParticleFrames++;
        if(s.renderedProjectiles>0)s.projectileRenderFrames++;
        if(s.renderedWorldBlocks>0)s.worldBlockFrames++;
        if(s.outlinedBlock!=null)s.worldOutlineFrames++;
        if(s.renderedTerrainOccluders>0)s.terrainDepthFrames++;
    }
    public static void preserveWorldLayers(WorldFrame frame){
        var s=active;if(!worldBlocksEnabled()||!s.frameTransparent)return;
        // Snapshot the exact view submitted above, never a newer camera-reader tick.
        if(frame!=null)s.blocks.worldFrame(frame.blocks());
        s.frameWorldCamera=frame==null?null:worldCamera(frame);
        // A rotating test frame has an actual sampled guest camera. Request
        // the same MCV2 encoding from the local stream producer. The isolated
        // receiver has no input channel and never returns a host orientation.
        if(frame!=null&&frame.cameraUtcMs()>0&&(s.orientationFeedback()||
                s.standalone&&s.rawLayers&&s.worldBlocksFixture!=null&&s.worldBlocksFixture.rotatingBuild()))
            s.frameWorldCamera.addProperty("orientation_echo",true);
        var client=MinecraftClient.getInstance();
        var target=client.getFramebuffer();
        // Recording fixtures and an absent camera retain the original
        // snapshot/clear path. A full PBO ring can still free up at HUD end.
        boolean queued=frame!=null&&s.captureCadence!=null&&s.captureCadence.renderPaced()&&
                s.output!=null&&s.output.isReady()&&client.getOverlay()==null&&s.readback.stageWorld(target,
                    s.frameWorldCamera.has("surround")&&s.frameWorldCamera.has("orientation_echo"));
        s.worldLayers.capture(target,frame!=null,queued);
    }
    private static JsonObject worldCamera(WorldFrame frame){
        var view=frame.view();var surface=frame.surface();var origin=view.origin();
        var result=new JsonObject();result.addProperty("utc_ms",frame.cameraUtcMs());
        if(frame.tiles()!=null){
            result.addProperty("surround",true);
            result.add("tiles",GameplayBlockViews.encode(frame.tiles()));
        }
        result.add("origin",vector(origin.x+surface.centerX(),surface.centerY()-origin.z,origin.y-64+surface.centerZ()));
        result.add("forward",vector(view.forward().x,-view.forward().z,view.forward().y));
        result.add("up",vector(view.up().x,-view.up().z,view.up().y));
        result.addProperty("vertical_fov",view.verticalFovRadians());result.addProperty("near",.05);result.addProperty("far",512);
        return result;
    }
    private static JsonObject vector(double x,double y,double z){var value=new JsonObject();value.addProperty("x",x);value.addProperty("y",y);value.addProperty("z",z);return value;}
    private boolean suppressWorldPixels(){return renderedWorldBlocks==0&&renderedFallingAnvils==0&&renderedFallingGranular==0&&renderedExperienceOrbs==0&&renderedDecorations==0&&renderedMobs==0&&burningTokens.isEmpty()&&renderedVehicleDetails.isEmpty()&&renderedDroppedItems==0&&renderedTnt==0&&renderedParticles.total()==0&&renderedProjectiles==0&&!playerFrameRendered;}
    public static void handRenderCompleted(){
        var s=active;
        if(s!=null&&s.handsMode&&s.frameTransparent&&s.owns(MinecraftClient.getInstance())){
            s.handFrameRendered=true;s.handRenderPasses++;
            if(s.elytraFixture!=null)s.elytraFixture.handRendered(MinecraftClient.getInstance());
        }
    }
    private void beginTransparentFrame(MinecraftClient client){
        RenderSystem.assertOnRenderThread();
        if(frameTransparent){requestStop(client,"render_failure","Nested gameplay HUD frame");return;}
        // Read on the input worker while this thread prepares the draw.
        // The late draw-time read still enforces freshness and ownership.
        if(input!=null&&orientationFeedback())input.requestOrientationPoll();
        // The reader may publish between 20 Hz client ticks. Admit immediately
        // before the custom world layer, then pin this exact view through capture.
        // Preserve its source UTC; rendering must never renew camera freshness.
        try{
            // No limiter callback on uncapped frames. Hand off a completed
            // prior image before generating this one. A busy fence returns
            // immediately and keeps the normal after-render poll.
            if(!stopping&&lastReadbackId<captureId&&readback.onlyMappedPending()){
                preDrawPolls++;
                pollReadbacks();
                if(lastReadbackId==captureId)preDrawCompletions++;
            }
            if(owns(client)){
                if(movement!=null)movement.frameTerrain(client);
                if(worldBlocksMode&&blocks!=null)blocks.frameConfirmation(client);
            }
            admitNativeView(client,true);
            if(travelCheck!=null)travelCheck.frame(client,movement,nativeView.current(),scriptReady());
            if(movementFixture!=null)movementFixture.sampleStart(client);
            // The client thread renders more frequently than Minecraft ticks.
            // UI and hotbar feedback need not wait for the next simulation
            // tick. Movement stays latched for the next vanilla input sample.
            if(pendingInput(client)){
                updateCombat(client);
                inputTick(client);
                if(stopping)return;
            }
        }
        catch(Exception e){requestStop(client,"render_failure",e.toString());return;}
        priorBlend=new int[]{GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB),GL11.glGetInteger(GL14.GL_BLEND_DST_RGB),GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA),GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA)};
        frameTransparent=true;handFrameRendered=false;playerFrameRendered=false;renderedFallingAnvils=0;renderedFallingGranular=0;renderedExperienceOrbs=0;renderedDecorations=0;renderedMobs=0;renderedMobDetails=java.util.List.of();renderedDroppedItems=0;renderedDropDetails=java.util.List.of();renderedTnt=0;renderedParticles=GameplayParticles.Counts.EMPTY;renderedTntDetails=java.util.List.of();renderedProjectiles=0;renderedProjectileDetails=java.util.List.of();renderedWorldBlocks=0;renderedMiningStage=-1;renderedEnchantingBooks=0;renderedTerrainOccluders=0;outlinedBlock=null;
        renderedVehicleDetails=java.util.List.of();
        burningTokens=java.util.List.of();
        frameWorldCamera=null;worldLayers.beginFrame();
        worldLayers.clearCurrentColour();
    }
    public static void afterRender(){
        var s=active;if(s==null)return;var client=MinecraftClient.getInstance();
        try{if(s.owns(client)&&(s.standalone&&!s.handsMode||s.frameTransparent)){
            if(s.uiWarmupAt!=0&&!s.uiWarmupComplete)s.uiWarmupFrames++;
            s.capture(client);
        }}
        catch(Exception e){s.requestStop(client,"render_failure",e.toString());}
        finally{try{s.readback.discardStagedWorld();}finally{s.restoreBlend();}}
    }
    private void restoreBlend(){nativeView.endFrame();frameTransparent=false;handFrameRendered=false;playerFrameRendered=false;renderedFallingAnvils=0;renderedFallingGranular=0;renderedExperienceOrbs=0;renderedDecorations=0;renderedMobs=0;burningTokens=java.util.List.of();renderedMobDetails=java.util.List.of();renderedVehicleDetails=java.util.List.of();renderedDroppedItems=0;renderedDropDetails=java.util.List.of();renderedTnt=0;renderedParticles=GameplayParticles.Counts.EMPTY;renderedTntDetails=java.util.List.of();renderedProjectiles=0;renderedProjectileDetails=java.util.List.of();renderedWorldBlocks=0;renderedMiningStage=-1;renderedEnchantingBooks=0;renderedTerrainOccluders=0;outlinedBlock=null;if(priorBlend!=null){RenderSystem.blendFuncSeparate(priorBlend[0],priorBlend[1],priorBlend[2],priorBlend[3]);priorBlend=null;}}
    private void pollReadbacks(){
        readback.poll(readbackPool,frame->{
            if(frame.id()<=lastReadbackId||stopping||output==null){
                if(frame.mapped()!=null)frame.mapped().close();
                else if(readbackPool!=null)readbackPool.release(frame.layersBottomUp());
                return;
            }
            lastReadbackId=frame.id();
            var meta=frame.description().readOnly();
            for(var observer:captureObservers)observer.accept(frame);
            output.offer(new HudStreamProducer.Frame(frame.width(),frame.height(),
                    frame.layersBottomUp()==null&&frame.mapped()==null?frame.bottomUp():null,
                    meta.get("captured_utc_ms").getAsLong(),meta.get("selected_slot").getAsInt(),meta.get("screen").getAsInt(),
                    frame.description(),frame.layersBottomUp(),frame.mapped()));
        });
    }
    private void capture(MinecraftClient client){
        pollReadbacks();
        long now=System.nanoTime();
        // Captures preserve the original camera time even when multiple
        // distinct Minecraft frames use the same verified native view.
        long cameraUtc=worldBlocksMode&&!standalone&&frameWorldCamera!=null?frameWorldCamera.get("utc_ms").getAsLong():0;
        if(output==null||!output.isReady()||client.getOverlay()!=null||!captureCadence.ready(now,cameraUtc))return;
        boolean inventory=HudVanillaUiAdapter.screenKind(client.currentScreen)==1;
        var meta=new JsonObject();meta.addProperty("state",inventory?"inventory":HudVanillaUiAdapter.textEntry(client.currentScreen)?"chat":client.currentScreen==null?"hotbar":"screen");
        if(hudToggles>0&&client.currentScreen==null){
            if(client.options.hudHidden&&!handFrameRendered&&outlinedBlock==null)hiddenHudFrames++;
            if(!client.options.hudHidden&&handFrameRendered)restoredHudFrames++;
        }
        meta.addProperty("selected_slot",client.player.getInventory().selectedSlot);meta.addProperty("screen",client.currentScreen==null?0:1);
        meta.addProperty("screen_kind",client.currentScreen==null?"none":client.currentScreen.getClass().getSimpleName());
        meta.addProperty("captured_utc_ms",readback.captureUtc());meta.addProperty("world_id",save.id().toString());
        if(respawnPublication.pending())meta.addProperty("respawn_frame_epoch",respawnPublication.epoch());
        if(rateProbe!=null&&nativeView.directionUtc()>0)meta.addProperty("rate_direction_utc",nativeView.directionUtc());
        meta.addProperty("gameplay",true);meta.addProperty("no_world_pixels",(!standalone||handsMode)&&suppressWorldPixels());
        if(!standalone||handsMode)meta.addProperty("hand_pixels",handsMode&&handFrameRendered);
        if(handsMode)meta.addProperty("hand_pass_rendered",handFrameRendered);if(worldBlocksMode){
            if(!readback.hasStagedWorld()&&worldLayers.framebuffer()==null)return;
            meta.addProperty("experience_orb_render_count",renderedExperienceOrbs);
            meta.addProperty("falling_anvil_render_count",renderedFallingAnvils);
            meta.addProperty("falling_granular_render_count",renderedFallingGranular);
            meta.addProperty("dropped_item_render_count",renderedDroppedItems);
            if(renderedDecorations!=0)meta.addProperty("world_decorations",renderedDecorations);
            meta.addProperty("world_mobs",renderedMobs);
            if(nativeCombatFixture!=null){
                var flames=new com.google.gson.JsonArray();burningTokens.forEach(flames::add);
                meta.add("burning_actor_tokens",flames);
            }
            if(mobFixture!=null||pursuitFixture!=null||raidFixture!=null||
                    scenarioFixture instanceof GameplayTrailFixture||scenarioFixture instanceof GameplayCreeperFixture||
                    scenarioFixture instanceof GameplayHorseFixture||scenarioFixture instanceof GameplayPastureFixture||
                    scenarioFixture instanceof GameplayWolfFixture||scenarioFixture instanceof GameplayScuteFixture||
                    scenarioFixture instanceof GameplayEncountersFixture||scenarioFixture instanceof GameplayTradingFixture){
                var details=new com.google.gson.JsonArray();
                for(var actor:renderedMobDetails){
                    var entry=new JsonObject();
                    entry.addProperty("id",actor.id().toString());entry.addProperty("type",actor.type());
                    entry.addProperty("x",actor.x());entry.addProperty("y",actor.y());entry.addProperty("z",actor.z());
                    entry.addProperty("health",actor.health());
                    if(mobFixture!=null)entry.addProperty("burning",actor.burning());
                    details.add(entry);
                }
                meta.add("world_mob_details",details);
            }
            meta.addProperty("tnt_render_count",renderedTnt);meta.addProperty("blast_particles",renderedParticles.blasts());
        meta.addProperty("block_particles",renderedParticles.chips());meta.addProperty("smoke_particles",renderedParticles.smoke());
        meta.addProperty("fire_particles",renderedParticles.fire());meta.addProperty("hit_particles",renderedParticles.hits());
        meta.addProperty("sweep_particles",renderedParticles.sweeps());meta.addProperty("heart_particles",renderedParticles.hearts());
        if(renderedParticles.water()>0)meta.addProperty("water_particles",renderedParticles.water());
        if(renderedParticles.fireworks()>0)meta.addProperty("firework_particles",renderedParticles.fireworks());
        meta.addProperty("effect_particles",renderedParticles.total());
            meta.addProperty("projectile_render_count",renderedProjectiles);
            GameplayFrameDetails.add(meta,renderedDropDetails,renderedTntDetails,renderedProjectileDetails);
            meta.addProperty("player_pixels",playerFrameRendered);meta.addProperty("perspective",client.options.getPerspective().name());
            // worldCamera builds a new lens for each draw. Never mutate it after capture.
            meta.addProperty("frame_format",2);if(frameWorldCamera!=null)meta.add("world_camera",frameWorldCamera);
            meta.addProperty("mining_stage",renderedMiningStage);
            meta.addProperty("world_block_pixels",renderedWorldBlocks>0);meta.addProperty("rendered_world_blocks",renderedWorldBlocks);meta.addProperty("rendered_enchanting_books",renderedEnchantingBooks);meta.addProperty("world_block_outline",outlinedBlock!=null);
            meta.addProperty("terrain_depth_occlusion",renderedTerrainOccluders>0);meta.addProperty("terrain_depth_boxes",renderedTerrainOccluders);
            if(outlinedBlock!=null){var position=new JsonObject();position.addProperty("x",outlinedBlock.getX());position.addProperty("y",outlinedBlock.getY());position.addProperty("z",outlinedBlock.getZ());meta.add("outline_position",position);}
        }if(worldBlocksFixture!=null){var stage=worldBlocksFixture.captureStage();if(stage!=null)meta.addProperty("world_blocks_fixture_stage",stage);}
        if(shapesFixture!=null){var stage=shapesFixture.captureStage();if(stage!=null)meta.addProperty("world_blocks_fixture_stage",stage);}
        if(connectedFixture!=null){var stage=connectedFixture.captureStage();if(stage!=null)meta.addProperty("world_blocks_fixture_stage",stage);}
        if(redstoneFixture!=null){var stage=redstoneFixture.captureStage();if(stage!=null)meta.addProperty("world_blocks_fixture_stage",stage);}
        if(depthFixture!=null){var stage=depthFixture.captureStage();if(stage!=null)meta.addProperty("world_blocks_fixture_stage",stage);}
        if(playerFixture!=null){var stage=playerFixture.captureStage();if(stage!=null){meta.addProperty("player_fixture_stage",stage);meta.add("player_fixture_motion",playerFixture.captureState());}}
        if(nativeWalkingFixture!=null){var stage=nativeWalkingFixture.captureStage();if(stage!=null){meta.addProperty("native_walking_stage",stage);meta.add("native_walking_motion",nativeWalkingFixture.captureState(client));}}
        if(combatFixture!=null){var stage=combatFixture.captureStage();if(stage!=null)meta.addProperty("combat_fixture_stage",stage);}
        if(nativeCombatFixture!=null){
            var stage=nativeCombatFixture.captureStage();
            if(stage!=null){
                meta.addProperty("native_combat_stage",stage);
                if(stage.equals("scenery"))nativeCombatFixture.attachArrow(meta);
            }
        }
        if(nativeElytraCheck&&elytraFixture!=null&&handFrameRendered)elytraFixture.markRocketFrame(client,meta);
        if(nativeElytraCheck&&elytraFixture!=null&&playerFrameRendered)elytraFixture.markGlider(client,meta);
        if(incomingCombatFixture!=null){var stage=incomingCombatFixture.captureStage();if(stage!=null)meta.addProperty("incoming_combat_stage",stage);}
        if(respawnFixture!=null){var stage=respawnFixture.captureStage();if(stage!=null)meta.addProperty("respawn_fixture_stage",stage);}
        if(tntFixture!=null){var stage=tntFixture.captureStage();if(stage!=null)meta.addProperty("tnt_fixture_stage",stage);}
        if(furnaceFixture!=null){var stage=furnaceFixture.captureStage();if(stage!=null)meta.addProperty("furnace_fixture_stage",stage);}
        if(brewingFixture!=null){var stage=brewingFixture.captureStage();if(stage!=null)meta.addProperty("brewing_fixture_stage",stage);}
        if(chestFixture!=null){var stage=chestFixture.captureStage();if(stage!=null)meta.addProperty("chest_fixture_stage",stage);}
        if(hopperFixture!=null){var stage=hopperFixture.captureStage();if(stage!=null)meta.addProperty("hopper_fixture_stage",stage);}
        if(gardenFixture!=null){var stage=gardenFixture.captureStage();if(stage!=null)meta.addProperty("garden_fixture_stage",stage);}
        if(scenarioFixture!=null){
            var stage=scenarioFixture.captureStage();
            if(stage!=null){
                meta.addProperty("scenario_fixture_stage",stage);
                meta.addProperty("gui_scale",client.getWindow().getScaleFactor());
                meta.addProperty("air_client",client.player.getAir());
                meta.addProperty("submerged_client",client.player.isSubmergedInWater());
            }
        }
        if(comparatorFixture!=null){var stage=comparatorFixture.captureStage();if(stage!=null)meta.addProperty("comparator_fixture_stage",stage);}
        if(pistonFixture!=null){var stage=pistonFixture.captureStage();if(stage!=null)meta.addProperty("piston_fixture_stage",stage);}
        if(irrigationFixture!=null){var stage=irrigationFixture.captureStage();if(stage!=null)meta.addProperty("irrigation_fixture_stage",stage);}
        if(waterFixture!=null){var stage=waterFixture.captureStage();if(stage!=null)meta.addProperty("water_fixture_stage",stage);}
        if(toolsFixture!=null){var stage=toolsFixture.captureStage();if(stage!=null)meta.addProperty("tools_fixture_stage",stage);}
        if(mobFixture!=null){var stage=mobFixture.captureStage();if(stage!=null)meta.addProperty("mob_fixture_stage",stage);}
        if(pursuitFixture!=null){var stage=pursuitFixture.captureStage();if(stage!=null)meta.addProperty("pursuit_fixture_stage",stage);}
        if(stonecuttingFixture!=null){var stage=stonecuttingFixture.captureStage();if(stage!=null)meta.addProperty("stonecutting_fixture_stage",stage);}
        if(raidFixture!=null){var stage=raidFixture.captureStage();if(stage!=null)meta.addProperty("raid_fixture_stage",stage);}
        if(storageFixture!=null){var stage=storageFixture.captureStage();if(stage!=null)meta.addProperty("storage_fixture_stage",stage);}
        if(enchantingFixture!=null){var stage=enchantingFixture.captureStage();if(stage!=null)meta.addProperty("enchanting_fixture_stage",stage);}
        if(anvilFixture!=null){var stage=anvilFixture.captureStage();if(stage!=null)meta.addProperty("anvil_fixture_stage",stage);}
        if(grindstoneFixture!=null){var stage=grindstoneFixture.captureStage(renderedExperienceOrbs);if(stage!=null)meta.addProperty("grindstone_fixture_stage",stage);}
        if(smithingFixture!=null){var stage=smithingFixture.captureStage();if(stage!=null)meta.addProperty("smithing_fixture_stage",stage);}
        if(craftingFixture!=null){var stage=craftingFixture.captureStage();if(stage!=null)meta.addProperty("crafting_fixture_stage",stage);}
        if(dropsFixture!=null){var stage=dropsFixture.captureStage();if(stage!=null)meta.addProperty("drops_fixture_stage",stage);}
        if(handsFixture!=null){var stage=handsFixture.captureStage();if(stage!=null)meta.addProperty("hands_fixture_stage",stage);}
        meta.addProperty("health_client",client.player.getHealth());meta.addProperty("food_client",client.player.getHungerManager().getFoodLevel());
        var packet=worldBlocksMode?worldFrameDetails(meta,renderedVehicleDetails):GameplayFrameDetails.finish(meta);
        if(readback.capture(client.getFramebuffer(),worldBlocksMode?worldLayers.framebuffer():null,++captureId,packet)){captureCadence.captured(now,cameraUtc);if(handFrameRendered)handCapturedFrames++;}
    }

    static HudFrameMetadata worldFrameDetails(JsonObject meta,java.util.List<GameplayVehicleRenderer.Vehicle> vehicles){
        var details=new com.google.gson.JsonArray();
        com.google.gson.JsonArray boats=null;
        for(var cart:vehicles){
            var entry=new JsonObject();
            entry.addProperty("id",cart.id().toString());entry.addProperty("entity_id",cart.entityId());
            entry.addProperty("type",cart.type());
            entry.addProperty("x",cart.x());entry.addProperty("y",cart.y());entry.addProperty("z",cart.z());
            if(cart.boat()){
                if(boats==null)boats=new com.google.gson.JsonArray();
                boats.add(entry);
            }else details.add(entry);
        }
        meta.addProperty("world_boats",boats==null?0:boats.size());
        if(boats!=null)meta.add("world_boat_details",boats);
        meta.addProperty("world_carts",details.size());
        meta.add("world_cart_details",details);
        var packet=GameplayFrameDetails.finish(meta);
        // Mixed crowds can exceed the existing 16 KiB metadata limit even
        // after optional item and projectile examples have been shortened.
        // Keep full submission counts and shed the largest sample first.
        while(!packet.withinLimit()&&(details.size()>0||boats!=null&&boats.size()>0)){
            var largest=boats!=null&&boats.size()>details.size()?boats:details;
            int keep=largest.size()/2;
            while(largest.size()>keep)largest.remove(largest.size()-1);
            meta.addProperty(largest==boats?"world_boat_details_truncated":"world_cart_details_truncated",true);
            packet=HudFrameMetadata.take(meta);
        }
        return packet;
    }

    // The full session report, including every block state, is saved beside
    // capture/. Keep the bounded stream receipt independent of build size.
    // Older non-WorldBlocks persistence readers still use the full fixture.
    static JsonObject streamEvidence(JsonObject proof){
        if(!proof.has("world_blocks_enabled")||!proof.get("world_blocks_enabled").getAsBoolean())return proof;
        var summary=new JsonObject();
        for(String key:new String[]{"schema","kind","run","world_id","save","new_world","standalone",
                "scripted_world","world_blocks_enabled","active_ms","stop_reason","normal_shutdown_requested",
                "input_connected","input_armed_seen","controls_released","kcd_movement_connected"})
            if(proof.has(key))summary.add(key,proof.get(key));
        if(proof.has("blocks")&&proof.get("blocks").isJsonObject()){
            var blocks=proof.getAsJsonObject("blocks");
            var counts=new JsonObject();
            for(String key:new String[]{"revision","owned_count","block_limit"})
                if(blocks.has(key))counts.add(key,blocks.get(key));
            summary.add("blocks",counts);
        }
        summary.addProperty("summary_only",true);
        summary.addProperty("session_file","gameplay-session.json");
        return summary;
    }

    private JsonObject evidence(MinecraftClient client){
        var e=new JsonObject();e.addProperty("schema",1);e.addProperty("kind","minecome_gameplay_session_v1");e.addProperty("run",identity.run());
        e.addProperty("standalone",standalone);e.addProperty("persistent_world",true);e.addProperty("save",GameplayWorld.SAVE_NAME);
        if(save!=null){e.addProperty("world_id",save.id().toString());e.addProperty("new_world",save.newlyCreated());
            e.addProperty("survival_start",save.survivalStart());e.addProperty("starter_supplies",save.suppliesDelivered());}
        e.add("capture_to_client_dispatch",inputTiming.json());
        e.add("audio",audio.evidence(client));
        e.addProperty("input_events_applied",inputEvents);e.addProperty("stop_reason",stopReason);e.addProperty("failure",failure);
        e.addProperty("death_exit_confirmed",deathExitConfirmed);
        if(deathExitConfirmed&&!standalone)e.addProperty("death_exit_release_seen",deathExitReleased);
        e.addProperty("focus_pauses",focusPauses);e.addProperty("focus_resumes",focusResumes);
        e.addProperty("focus_suspended",gate.suspended());
        e.addProperty("hud_toggles",hudToggles);e.addProperty("hud_hidden_frames",hiddenHudFrames);
        e.addProperty("hud_restored_hand_frames",restoredHudFrames);
        e.addProperty("memory_bridge",Boolean.getBoolean("minecome.gameplayExchange"));
        e.addProperty("startup_hint_frames",startupHintFrames);
        e.addProperty("startup_ready_frames",startupReadyFrames);
        if(inputArmedSeen)e.addProperty("activation_delay_ms",(controlsAt-readyAt)/1_000_000L);
        e.addProperty("input_connected",inputConnectedSeen);e.addProperty("input_armed_seen",inputArmedSeen);
        e.addProperty("scripted_world",scriptedWorld);
        e.addProperty("active_ms",readyAt==0?0:(System.nanoTime()-readyAt)/1_000_000);e.addProperty("bootstrap_ground","vanilla_superflat");
        JsonObject motion=movement==null?null:movement.evidence(client);
        boolean attached=motion!=null&&motion.get("ready").getAsBoolean();
        e.addProperty("terrain_collision_attached",attached);
        e.addProperty("kcd_terrain_imported",attached&&!standalone);e.addProperty("kcd_movement_connected",attached&&!standalone&&inputArmedSeen);e.addProperty("host_command_typing_verified",false);
        if(motion!=null)e.add("movement",motion);
        if(respawn!=null)e.add("respawn",respawn.evidence());
        if(respawnPublication.epoch()>0){
            var publication=new JsonObject();
            publication.addProperty("epoch",respawnPublication.epoch());
            publication.addProperty("pending",respawnPublication.pending());
            publication.addProperty("ticks_waiting",respawnPublication.waits());
            publication.addProperty("ticks_without_fresh_frame",respawnPublication.lateWaits());
            publication.addProperty("suppressed_events",respawnPublication.suppressed());
            publication.addProperty("max_wait_ms",respawnPublication.maxWaitMs());
            e.add("respawn_publication",publication);
        }
        e.addProperty("travel_hint_frames",travelHintFrames);
        e.addProperty("waypoint_frames",waypointFrames);
        e.addProperty("dialogue_hint_frames",dialogueHintFrames);
        e.addProperty("dialogue_portrait_frames",portraitFrames);
        e.addProperty("dialogue_portrait_shots",dialogueShots);
        if(blocks!=null)e.add("blocks",blocks.evidence(client));
        e.addProperty("blocks_enabled",blocksMode);
        e.addProperty("chat_enabled",chatMode);
        e.addProperty("flight_enabled",flightMode);
        e.addProperty("side_block_draws",sideDraws);e.addProperty("side_block_culled",sideCulled);
        e.addProperty("world_blocks_enabled",worldBlocksMode);e.addProperty("world_block_render_frames",worldBlockFrames);e.addProperty("mining_render_frames",miningFrames);e.addProperty("world_outline_render_frames",worldOutlineFrames);e.addProperty("hands_enabled",handsMode);e.addProperty("hand_render_starts",handRenderStarts);e.addProperty("hand_render_passes",handRenderPasses);e.addProperty("hand_captured_frames",handCapturedFrames);
        e.addProperty("experience_orb_render_frames",experienceOrbFrames);
        e.addProperty("dropped_item_render_frames",droppedItemRenderFrames);
        e.addProperty("mob_render_frames",mobRenderFrames);
        e.addProperty("cart_render_frames",cartRenderFrames);e.addProperty("boat_render_frames",boatRenderFrames);
        e.addProperty("tnt_render_frames",tntRenderFrames);e.addProperty("blast_particle_frames",blastParticleFrames);
        e.addProperty("hit_particle_frames",hitParticleFrames);
        e.addProperty("water_particle_frames",waterParticleFrames);
        e.addProperty("firework_particle_frames",fireworkParticleFrames);
        e.addProperty("projectile_render_frames",projectileRenderFrames);
        e.addProperty("player_render_frames",playerRenderFrames);e.addProperty("native_perspective_connected",nativePerspectiveObserved);
        e.addProperty("native_perspective_requested",desiredPerspective);if(nativePerspectiveObserved)e.addProperty("native_perspective_last_acknowledged",lastAcknowledgedPerspective);
        e.addProperty("inventory_prepared_before_input",uiWarmupComplete);e.addProperty("inventory_preparation_frames",uiWarmupFrames);
        if(worldBlocksMode){
            e.addProperty("terrain_depth_render_frames",terrainDepthFrames);
            e.add("world_render_work",GameplayRenderEntities.evidence());
            e.addProperty("actor_fire_frames",actorFireFrames);
        }
        if(worldBlocksMode)e.add("item_keys",itemKeys.evidence());
        if(ui!=null&&chatMode){e.add("chat_input",ui.chatDiagnostics());e.add("hotbar_scroll",ui.hotbarDiagnostics());}
        e.addProperty("normal_shutdown_requested",stopping);e.addProperty("controls_released",gate.heldKeyCount()==0&&gate.heldButtonCount()==0);
        e.addProperty("producer_finished",output!=null&&output.isFinished());e.addProperty("producer_failure",output==null?null:output.failure());
        if(!standalone||GameplayWindowStartup.startedHidden()){
            e.addProperty("started_hidden",GameplayWindowStartup.startedHidden());
            e.addProperty("startup_focus_gains",GameplayWindowStartup.focusGains());
            e.addProperty("focused_before_hide",clientFocusedBeforeHide);
            e.addProperty("owned_window_hidden",windowHideVerified);e.addProperty("focus_loss_callbacks_after_hide",focusLossCallbacksAfterHide);
            e.addProperty("shorter_start_waits",shorterWaits);
            e.addProperty("shorter_readback_waits",shorterReadbacks);
            e.addProperty("desktop_swaps_skipped",desktopSwapsSkipped);
            if(windowCleanup!=null)e.add("window_cleanup",windowCleanup.deepCopy());
        }
        e.addProperty("combat_enabled",combatMode);if(combat!=null)e.add("combat",combat.evidence(client));
        if(input!=null){e.add("input",input.diagnostics());e.addProperty("input_cleanup_complete",input.cleanupComplete());}
        if(fixtureResult!=null)e.add("fixture",fixtureResult.deepCopy());
        else if(stopping&&travelCheck!=null)e.add("interrupted_travel",travelCheck.interrupted());
        var capture=readback.diagnostics();
        if(captureCadence!=null&&captureCadence.renderPaced()){
            capture.addProperty("render_paced_fps_limit",targetFps);
            if(rateProbe!=null)rateProbe.logRates(capture);
            capture.addProperty("post_flush_completions",postFlushCompletions);
            capture.addProperty("pre_draw_polls",preDrawPolls);
            capture.addProperty("pre_draw_completions",preDrawCompletions);
            capture.addProperty("idle_polls",idlePolls);
            capture.addProperty("idle_completions",idleCompletions);
            capture.addProperty("idle_poll_limit",GameplayCaptureCadence.IDLE_POLL_LIMIT);
            capture.addProperty("third_polls",thirdPolls);
            capture.addProperty("third_completions",thirdCompletions);
        }
        if(orientationFeedback())capture.add("orientation_timing",nativeView.drawTiming());
        if(readbackPool!=null){
            capture.addProperty("layer_buffers_allocated",readbackPool.allocated());
            capture.addProperty("layer_buffers_reused",readbackPool.reused());
        }
        e.add("capture",capture);return e;
    }
    private void requestStop(MinecraftClient client,String reason,String problem){
        if(stopping)return;stopReason=reason;failure=problem;
        audio.suspend(client);
        walkWake.end();
        walkReadback.end();
        if(nativeWalkingFixture!=null)nativeWalkingFixture.close();
        if(incomingCombatFixture!=null)incomingCombatFixture.close();
        // End the host pose lease before draining asynchronous collision/input
        // cleanup. The final receipt can legitimately take longer than the lease.
        try{
            var notice=new JsonObject();notice.addProperty("schema",1);notice.addProperty("kind","minecome_gameplay_stopping_v1");
            notice.addProperty("run",identity.run());notice.addProperty("reason",reason);
            Path temporary=directory.getParent().resolve("gameplay-stopping.tmp");
            Files.writeString(temporary,notice.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
            Files.move(temporary,directory.getParent().resolve("gameplay-stopping.json"),java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        }catch(Exception e){if(failure==null)failure="Stop notice: "+e;}
        try{if(nativeCombatFixture!=null)nativeCombatFixture.close();if(combatFixture!=null)combatFixture.close();if(combat!=null)combat.close(client);if(respawn!=null)respawn.close();if(respawnFixture!=null)respawnFixture.close();if(tntFixture!=null)tntFixture.close();if(furnaceFixture!=null)furnaceFixture.close();if(brewingFixture!=null)brewingFixture.close();if(pursuitFixture!=null)pursuitFixture.close();
        if(stonecuttingFixture!=null)stonecuttingFixture.close();
        if(raidFixture!=null)raidFixture.close();
        if(mobFixture!=null)mobFixture.close();if(chestFixture!=null)chestFixture.close();if(hopperFixture!=null)hopperFixture.close();if(gardenFixture!=null)gardenFixture.close();if(scenarioFixture!=null)scenarioFixture.close();if(comparatorFixture!=null)comparatorFixture.close();if(pistonFixture!=null)pistonFixture.close();if(irrigationFixture!=null)irrigationFixture.close();if(waterFixture!=null)waterFixture.close();if(toolsFixture!=null)toolsFixture.close();if(storageFixture!=null)storageFixture.close();if(enchantingFixture!=null)enchantingFixture.close();if(anvilFixture!=null)anvilFixture.close();if(grindstoneFixture!=null)grindstoneFixture.close();if(smithingFixture!=null)smithingFixture.close();if(craftingFixture!=null)craftingFixture.close();if(dropsFixture!=null)dropsFixture.close();if(foodFixture!=null)foodFixture.close();if(playerFixture!=null)playerFixture.close();if(connectedFixture!=null)connectedFixture.close();if(redstoneFixture!=null)redstoneFixture.close();if(shapeWalkingFixture!=null)shapeWalkingFixture.close();if(depthFixture!=null)depthFixture.close();if(shapesFixture!=null)shapesFixture.close();if(worldBlocksFixture!=null)worldBlocksFixture.close();if(handsFixture!=null)handsFixture.close();if(elytraFixture!=null)elytraFixture.close();if(flightFixture!=null)flightFixture.close();if(chatFixture!=null)chatFixture.close();if(terrainFixture!=null)terrainFixture.close();if(blocksFixture!=null)blocksFixture.close();if(aimReader!=null)aimReader.close();if(blocks!=null)blocks.close(client);}catch(Exception e){if(failure==null)failure=e.toString();}
        try{if(movementFixture!=null)movementFixture.close();if(movement!=null){if(failure==null)movement.close(client);else movement.abort(client,failure);}}catch(Exception e){if(failure==null)failure=e.toString();}
        try{if(ui!=null)ui.releaseAndClose(client);}catch(Exception e){if(failure==null)failure=e.toString();}
        gate.releaseAll();
        if(input!=null){
            int selected=client.player==null?0:client.player.getInventory().selectedSlot;
            input.acknowledge(new HudInputReader.Acknowledgement(gate.sequence(),System.currentTimeMillis(),2,0,selected));input.close();
        }
        stopping=true;stopAt=System.nanoTime();
        LOG.info("GAMEPLAY_STOP run={} reason={} failure={}",identity.run(),reason,failure);
    }
    private void finishStop(MinecraftClient client){
        if(shutdownRequested)return;
        if(!writerFinished){
            if(combat!=null&&!combat.cleanupComplete()&&System.nanoTime()-stopAt<2_000_000_000L)return;
            if(combat!=null&&!combat.cleanupComplete()&&failure==null)failure="Combat cleanup incomplete";
            if(blocks!=null&&!blocks.cleanupComplete()&&System.nanoTime()-stopAt<2_000_000_000L)return;
            if(blocks!=null&&!blocks.cleanupComplete()&&failure==null)failure="Block ledger cleanup incomplete";
            if(movement!=null&&!movement.shutdownPrepared()&&System.nanoTime()-stopAt<2_000_000_000L)return;
            if(movement!=null&&!movement.shutdownPrepared()&&failure==null)failure="Movement shutdown preparation incomplete";
            if(input!=null&&!input.isFinished()&&System.nanoTime()-stopAt<2_000_000_000L)return;
            if(input!=null&&!input.cleanupComplete()&&failure==null)failure="Input cleanup incomplete";
            // Save and stop the owned integrated server while its captured terrain
            // still supports dropped items. SERVER_STOPPED then releases collision.
            disconnectForSave(client);
            try{restoreOwnedWindow(client);}catch(RuntimeException e){if(failure==null)failure="Window cleanup: "+e;}
            var proof=evidence(client);
            try{Files.writeString(directory.getParent().resolve("gameplay-session.json"),proof.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);sessionReportWritten=true;}
            catch(IOException e){if(failure==null)failure="Session receipt: "+e;proof.addProperty("failure",failure);LOG.error("GAMEPLAY_RECEIPT_FAILED",e);}
            writerFinished=true;writerAt=System.nanoTime();
            try{if(output!=null)output.finish(failure==null?"stopped":"failed",streamEvidence(proof));}
            catch(RuntimeException e){if(failure==null)failure="Producer finalization: "+e;LOG.error("GAMEPLAY_FINALIZATION_FAILED",e);}
        }
        if(output!=null&&!output.isFinished()&&System.nanoTime()-writerAt<3_000_000_000L)return;
        if(output!=null&&output.failure()!=null&&failure==null)failure="Producer finalization: "+output.failure();
        if(output!=null&&!output.isFinished()&&failure==null)failure="Producer shutdown deadline";
        if(sessionReportWritten){
            try{Files.writeString(directory.getParent().resolve("gameplay-session.json"),evidence(client).toString(),StandardCharsets.UTF_8,StandardOpenOption.TRUNCATE_EXISTING);}
            catch(IOException e){if(failure==null)failure="Final session receipt: "+e;LOG.error("GAMEPLAY_FINAL_RECEIPT_FAILED",e);}
        }
        shutdownRequested=true;
        try{restoreBlend();restore(client);}finally{client.scheduleStop();}
    }
    private void onClientStopping(MinecraftClient client){
        if(!stopping)requestStop(client,"client_closed",null);
        boolean released=false;
        try{
            try{restoreBlend();worldLayers.close();restore(client);}
            catch(RuntimeException e){if(failure==null)failure="Client cleanup: "+e;LOG.error("GAMEPLAY_CLIENT_CLEANUP_FAILED",e);}
            // An external window close has no further client ticks. Drain the
            // already-requested shutdown here before recording its final state.
            // No UI/input dispatch occurs after these bounded waits begin.
            if(!writerFinished){
                if(blocks!=null){
                    if(combat!=null){awaitShutdown(combat::cleanupComplete,2_000_000_000L);if(!combat.cleanupComplete()&&failure==null)failure="Combat cleanup incomplete";}
                    awaitShutdown(blocks::cleanupComplete,2_000_000_000L);
                    if(!blocks.cleanupComplete()&&failure==null)failure="Block ledger cleanup incomplete";
                }
                if(movement!=null){
                    awaitShutdown(movement::shutdownPrepared,2_000_000_000L);
                    if(!movement.shutdownPrepared()&&failure==null)failure="Movement shutdown preparation incomplete";
                }
                if(input!=null){
                    awaitShutdown(input::isFinished,2_000_000_000L);
                    if(!input.cleanupComplete()&&failure==null)failure="Input cleanup incomplete";
                }
                disconnectForSave(client);
                writerFinished=true;writerAt=System.nanoTime();
                try{if(output!=null)output.finish(failure==null?"stopped":"failed",streamEvidence(evidence(client)));}
                catch(RuntimeException e){if(failure==null)failure="Producer finalization: "+e;LOG.error("GAMEPLAY_FINALIZATION_FAILED",e);}
            }
            if(output!=null){
                awaitShutdown(output::isFinished,3_000_000_000L);
                if(output.failure()!=null&&failure==null)failure="Producer finalization: "+output.failure();
                if(!output.isFinished()&&failure==null)failure="Producer shutdown deadline";
            }
            // Keep mapped claims live until the writer has drained. The
            // final report must reflect the released slots, including an
            // unfinished read issued just before an uncapped stop.
            readback.close();released=true;
            try{
                Files.writeString(directory.getParent().resolve("gameplay-session.json"),evidence(client).toString(),StandardCharsets.UTF_8,
                        sessionReportWritten?StandardOpenOption.TRUNCATE_EXISTING:StandardOpenOption.CREATE_NEW);
                sessionReportWritten=true;
            }catch(IOException e){if(failure==null)failure="Final session receipt: "+e;LOG.error("GAMEPLAY_FINAL_RECEIPT_FAILED",e);}
        }finally{
            try{if(!released)readback.close();}finally{try{if(portrait!=null)portrait.close();}finally{active=null;}}
        }
    }
    private void disconnectForSave(MinecraftClient client){
        if(movement==null)return;
        if(client.getServer()!=null){
            if(server==null&&!ready)bindLocalServer(client);
            if(client.getServer()!=server)throw new IllegalStateException("Save disconnect server ownership changed");
            // Match GameMenuScreen.disconnect: close the player connection before
            // waiting for the integrated server's final save and termination.
            if(client.world!=null)client.world.disconnect();
            client.disconnect();
        }
        movement.clientDisconnected(client);
        if(!movement.cleanupComplete()&&failure==null)failure="Movement cleanup incomplete after world save";
    }
    private static void awaitShutdown(BooleanSupplier finished,long timeoutNanos){
        long began=System.nanoTime();
        while(!finished.getAsBoolean()&&System.nanoTime()-began<timeoutNanos){
            try{Thread.sleep(10);}
            catch(InterruptedException e){Thread.currentThread().interrupt();return;}
        }
    }
}
