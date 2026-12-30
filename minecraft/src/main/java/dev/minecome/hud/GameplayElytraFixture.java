package dev.minecome.hud;

import com.google.gson.*;
import dev.minecome.gameplay.GameplayWorld;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayAimReader;
import dev.minecome.gameplay.GameplayProjectiles;
import net.minecraft.stat.Stats;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.Vec3d;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

/** Real jump-edge gliding, steering, UI handoff and landing; never writes a flight flag or position. */
public final class GameplayElytraFixture {
    private record State(long at,Vec3d position,Vec3d velocity,String mode,boolean flying,boolean gliding,
                         boolean grounded,boolean elytra,int damage,float health,double eyeHeight,float yaw,float pitch,
                         boolean sword,boolean bow,int draw,int ammo,int fired,int rockets,int rocketUses,int tick,Contact lastContact){}
    private record Contact(int tick,String cause,float healthLost,Vec3d position,Vec3d priorVelocity){}
    private static final String WITNESS="minecome-elytra-fixture.json";
    private final String mode;
    private final boolean nativeMode;
    private final boolean landAfterBoost;
    // Only the opt-in, connected offhand/landing check owns this loadout.
    private final boolean glideBow;
    private int bowSetup,bowPhase,bowUseTick;
    private final JsonArray glideFrames=new JsonArray();
    private int lastGlideFrameTick=-1,nativeWalkTick;
    private final Hand rocketHand;
    private int rocketSwingFrames;
    private float rocketSwingProgress;
    private boolean offhandIssued;
    private final JsonArray rocketPixels=new JsonArray();
    private final long created=System.nanoTime();
    private final JsonObject expected;
    private final Path witness;
    private final GameplayMovement movement;
    private final GameplayBlocks blocks;
    private final GameplayWorld save;
    private final HudInputProtocol.Identity identity;
    private final Path directory;
    private final Consumer<JsonObject> completed;
    private final AtomicReference<State> observed=new AtomicReference<>();
    private final AtomicBoolean observing=new AtomicBoolean();
    private final AtomicReference<String> failure=new AtomicReference<>();
    private final AtomicReference<JsonObject> pendingResult=new AtomicReference<>(),pendingWitness=new AtomicReference<>();
    private final Set<Integer> held=new HashSet<>();
    private final List<String> commands=new ArrayList<>();
    private final JsonObject points=new JsonObject();
    private volatile boolean closing,written;
    private volatile long viewWrites;
    private volatile float viewYaw=-90,viewPitch=0;
    private MinecraftServer server;
    private Object world,player;
    private UUID playerId;
    private HudVanillaUiAdapter ui;
    private long begun,stageAt,sequence,textEvents,glideTicks,inventoryTicks,nativeStartedUtc,nativeCompletedUtc;
    private GameplayAimReader.RenderSample nativeSample;
    private int stage,stageTicks;
    private boolean finished,takeoffVerified,glideVerified,steeringVerified,poseVerified,inventoryVerified,
        resumedVerified,landingVerified,walkingVerified,noEquipmentVerified,rocketVerified,groundRocketRejected,glidingSaveVerified,resumeVerified;
    private int rocketBaseline,rocketUseBaseline,nativeAscentCycleTick,nativeAscentReachedTick;
    private int nativeCrouchedTick=-1,nativeStandingTick=-1,nativeBoostTick;
    private Vec3d initial,baseline;
    private double groundY,maxAltitude;
    private JsonObject result;

    public GameplayElytraFixture(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,HudInputProtocol.Identity identity,
                                 Path directory,Consumer<JsonObject> completed)throws IOException {
        nativeMode=mode.equals("elytra-native");
        boolean offhand=mode.equals("elytra-offhand")||nativeMode&&Boolean.getBoolean("minecome.gameplayOffhandElytra");
        rocketHand=offhand?Hand.OFF_HAND:Hand.MAIN_HAND;
        landAfterBoost=Boolean.getBoolean("minecome.gameplayLandAfterBoost");
        glideBow=landAfterBoost&&Boolean.getBoolean("minecome.gameplayCombat");
        if(landAfterBoost&&(!nativeMode||!offhand||Boolean.getBoolean("minecome.gameplayScriptedWorld")))
            throw new IllegalArgumentException("Landing check requires the native offhand fixture");
        if(!Set.of("elytra","elytra-offhand","elytra-save","elytra-resume","elytra-native").contains(mode)||(nativeMode?Boolean.getBoolean("minecome.gameplayStandalone")||!Boolean.getBoolean("minecome.gameplayElytraCheck"):!Boolean.getBoolean("minecome.gameplayStandalone"))
                ||!Boolean.getBoolean("minecome.gameplayFlight")||!Boolean.getBoolean("minecome.gameplayChat"))
            throw new IllegalArgumentException("Explicit standalone Elytra/flight/chat fixture required");
        this.mode=mode;this.blocks=Objects.requireNonNull(blocks);this.movement=movement;this.save=save;this.identity=identity;this.completed=completed;
        save.verifyOwnership();this.directory=directory.toRealPath();witness=save.directory().resolve(WITNESS);
        if((!nativeMode&&Files.exists(this.directory.resolve("host-view.json")))||Files.exists(this.directory.resolve("gameplay-elytra-fixture.json")))
            throw new IOException("Elytra fixture requires fresh evidence");
        if(mode.equals("elytra-resume")){
            if(save.newlyCreated()||Files.isSymbolicLink(witness)||!Files.isRegularFile(witness,LinkOption.NOFOLLOW_LINKS)||Files.size(witness)>16384)
                throw new IOException("Saved Elytra fixture witness required");
            expected=JsonParser.parseString(Files.readString(witness,StandardCharsets.UTF_8)).getAsJsonObject();
            if(expected.get("schema").getAsInt()!=1||!expected.get("kind").getAsString().equals("minecome_gameplay_elytra_witness_v1")
                    ||!expected.get("world_id").getAsString().equals(save.id().toString())||!expected.get("gliding").getAsBoolean())throw new IOException("Saved Elytra witness identity differs");
            viewYaw=expected.get("yaw").getAsFloat();viewPitch=expected.get("pitch").getAsFloat();
        }else{
            if(!save.newlyCreated()||Files.exists(witness,LinkOption.NOFOLLOW_LINKS))throw new IOException("Elytra fixture requires a new isolated save");expected=null;
        }
        var worker=new Thread(this::writeLoop,"MineComeGameplayElytraFixture");worker.setDaemon(true);worker.start();
    }
    public void beforeTick(MinecraftClient c){
        if(closing||finished||begun==0)return;
        if(result!=null){movement.suspend(c);return;}
        try{requireOwner(c);if(!nativeMode)movement.authority(c,System.nanoTime(),expected==null||resumeVerified);else if(nativeSample==null||!nativeSample.fresh())movement.suspend(c);}catch(Exception e){complete(c,false,e.toString());}
    }
    public void tick(MinecraftClient c,boolean armed,GameplayAimReader.RenderSample sample){
        if(!nativeMode)throw new IllegalStateException("Native Elytra overload used by standalone fixture");
        if(closing||finished)return;
        // Complete the asynchronous failure receipt even if arming timed out
        // or the input lease was lost. Such a lease will never become fresh.
        if(result!=null||failure.get()!=null){tick(c);return;}
        if(begun==0){
            if(System.nanoTime()-created>90_000_000_000L){complete(c,false,"Native Elytra never armed");return;}
            if(!armed||sample==null||!sample.fresh()||sample.schema()!=3||sample.perspective()!=0)return;
        }else if(!armed){complete(c,false,"Native Elytra input authority lost");return;}
        nativeSample=sample;
        if(sample==null||!sample.fresh()||sample.schema()!=3||sample.perspective()!=0&&(!landAfterBoost||stage<11)){keys(c);movement.suspend(c);return;}
        tick(c);
    }
    public void tick(MinecraftClient c){
        if(closing||finished)return;
        try{
            if(result!=null){movement.suspend(c);if(written||failure.get()!=null){
                if(failure.get()!=null){result.addProperty("result","failed");result.addProperty("failure",failure.get());}
                finished=true;completed.accept(result.deepCopy());}return;}
            if(failure.get()!=null)throw new IllegalStateException(failure.get());
            if(!movement.ready()||!blocks.ready())return;
            if(begun==0)begin(c);requireOwner(c);long now=System.nanoTime();
            if(now-begun>55_000_000_000L||now-stageAt>(nativeMode?30_000_000_000L:10_000_000_000L))throw new IllegalStateException("Elytra fixture deadline stage="+stage+", ticks="+stageTicks);
            observe();var s=observed.get();if(s==null||now-s.at()>500_000_000L)return;
            if(initial==null){initial=s.position();groundY=movement.surface().groundForFeet(initial.x,initial.z,.3);}
            if(c.player.isFallFlying()&&s.gliding())glideTicks++;
            if(s.health()<=0)throw new IllegalStateException("Elytra fixture player died");
            maxAltitude=Math.max(maxAltitude,s.position().y-groundY);stageTicks++;
            if(offhandIssued&&(!glideBow||bowPhase==0||bowPhase==4)&&(!s.sword()||!c.player.getMainHandStack().isOf(Items.IRON_SWORD)))
                throw new IllegalStateException("Offhand boost changed the main hand");
            if(nativeMode)runNative(c,s,now);else if(expected==null)run(c,s,now);else resume(c,s,now);
        }catch(Exception e){complete(c,false,e.toString());}
    }
    private void begin(MinecraftClient c)throws IOException {
        if(!c.isOnThread()||c.world==null||c.player==null||!c.isIntegratedServerRunning()||c.getServer()==null)
            throw new IllegalStateException("Elytra fixture requires integrated client");
        save.verifyOwnership();world=c.world;player=c.player;server=c.getServer();playerId=c.player.getUuid();
        ui=new HudVanillaUiAdapter(c,true,true);begun=stageAt=System.nanoTime();
    }
    private void boost(MinecraftClient c){
        if(c.player.handSwinging)throw new IllegalStateException("Previous swing has not finished before boost");
        blocks.event(c,event(7,1));
        if(offhandIssued)blocks.event(c,event(7,1)); // duplicate down without release
        blocks.event(c,event(8,1));
        if(!c.player.handSwinging||c.player.preferredHand!=rocketHand)
            throw new IllegalStateException("Vanilla rocket swing missing on "+rocketHand+": "+blocks.evidence(c).get("rocket_use"));
    }
    // Called just after the existing HeldItemRenderer.renderItem pass. Read the
    // real client swing in flight, before the inventory hides the hands.
    void handRendered(MinecraftClient c){
        if(stage!=9||finished||closing||c.player==null||c.player!=player||!c.player.isFallFlying()||
                !c.player.handSwinging||c.player.preferredHand!=rocketHand||
                !c.player.getStackInHand(rocketHand).isOf(Items.FIREWORK_ROCKET))return;
        float progress=c.player.handSwingProgress;
        if(progress>0&&progress<1){
            rocketSwingFrames++;
            rocketSwingProgress=Math.max(rocketSwingProgress,progress);
        }
    }
    boolean sampleRocket(){return nativeMode&&rocketHand==Hand.OFF_HAND;}

    // Sample the existing HUD readback only in the isolated offhand test.
    // A hand pass alone does not establish that the visible item actually moved.
    void markRocketFrame(MinecraftClient c,JsonObject meta){
        if(!sampleRocket()||finished||closing||c.currentScreen!=null||c.player==null||c.player!=player||
                !c.player.isFallFlying()||!c.player.getStackInHand(rocketHand).isOf(Items.FIREWORK_ROCKET))return;
        boolean swing=stage==9&&c.player.handSwinging&&c.player.preferredHand==rocketHand
                &&c.player.handSwingProgress>0&&c.player.handSwingProgress<1;
        String phase=swing?"swing":stage==8&&stageTicks>=4?"before":stage==9&&stageTicks>=15?"after":null;
        if(phase==null||rocketPixels.size()>=90)return;
        meta.addProperty("rocket_phase",phase);
        meta.addProperty("rocket_progress",swing?c.player.handSwingProgress:0);
        meta.addProperty("rocket_left",c.player.getMainArm()==net.minecraft.util.Arm.RIGHT);
    }
    void captured(HudReadback.Completed frame){
        if(closing||finished)return;
        var meta=frame.description().readOnly();
        if(meta.has("gliding_player")){sampleGlider(frame,meta);return;}
        if(!meta.has("rocket_phase")||rocketPixels.size()>=90)return;
        int w=frame.width(),h=frame.height();
        var layers=frame.layersBottomUp();
        HudLayerPixels.require(layers,w,h);
        // The isolated world has an iron sword on the other side and no
        // effects. Exclude the centre reticle, hotbar, hearts and chat.
        boolean left=meta.get("rocket_left").getAsBoolean();
        int start=left?0:w*52/100,end=left?w*48/100:w;
        long sx=0,sy=0,count=0;
        for(int y=h/5;y<h*4/5;y++){
            for(int x=start,i=(y*w+x)*4;x<end;x++,i+=4){
                int r=layers[i]&255;
                if((layers[i+3]&255)<128||r<45||r*2<(layers[i+1]&255)*3||r*2<(layers[i+2]&255)*3)continue;
                count++;sx+=x;sy+=h-1-y;
            }
        }
        var p=new JsonObject();
        p.addProperty("frame",frame.id());p.add("phase",meta.get("rocket_phase"));p.add("progress",meta.get("rocket_progress"));
        p.addProperty("red_pixels",count);p.addProperty("left",left);p.addProperty("width",w);p.addProperty("height",h);
        if(count>0){p.addProperty("x",(double)sx/count);p.addProperty("y",(double)sy/count);}
        rocketPixels.add(p);
    }

    private void equipHands(MinecraftClient c,long now){
        command(c,rocketHand==Hand.OFF_HAND?"item replace entity @s weapon.mainhand with minecraft:iron_sword":
                "item replace entity @s weapon.mainhand with minecraft:firework_rocket 3");next(now);
    }
    private boolean readyForTakeoff(MinecraftClient c,State s){
        if(rocketHand==Hand.OFF_HAND&&!offhandIssued){
            stageTicks=0;
            if(!s.sword()||!c.player.getMainHandStack().isOf(Items.IRON_SWORD))return false;
            command(c,"item replace entity @s weapon.offhand with minecraft:firework_rocket 3");
            offhandIssued=true;return false;
        }
        var stack=c.player.getStackInHand(rocketHand);
        if(s.rockets()!=3||!stack.isOf(Items.FIREWORK_ROCKET)||stack.getCount()!=3){stageTicks=0;return false;}
        if(glideBow&&bowSetup<2){
            int index=++bowSetup;
            command(c,"item replace entity @s hotbar."+index+" with minecraft:"+(index==1?"bow":"arrow 3"));
            stageTicks=0;return false;
        }
        if(glideBow&&(!c.player.getInventory().getStack(1).isOf(Items.BOW)||s.ammo()!=3)){
            stageTicks=0;return false;
        }
        return true;
    }
    private void run(MinecraftClient c,State s,long now){
        switch(stage){
        case 0 -> {command(c,"item replace entity @s armor.chest with minecraft:elytra");next(now);}
        case 1 -> {
            if(s.at()<=stageAt||!s.elytra()||!c.player.getEquippedStack(EquipmentSlot.CHEST).isOf(Items.ELYTRA)||!s.grounded())return;
            if(!"creative".equals(s.mode()))throw new IllegalStateException("Fixture did not begin in Creative");point("equipped",s);
            equipHands(c,now);
        }
        case 2 -> {
            if(!readyForTakeoff(c,s))return;
            keys(c,stageTicks<=2||stageTicks>=5&&stageTicks<=6?new int[]{0x20}:new int[0]);
            if(stageTicks>=10&&s.flying()&&c.player.getAbilities().flying){takeoffVerified=true;next(now);}
        }
        case 3 -> {
            keys(c,stageTicks<=26?new int[]{0x20}:new int[0]);
            if(stageTicks>=40){
                if(!s.flying()||s.position().y-groundY<9)throw new IllegalStateException("Vanilla ascent did not reach glide altitude");
                point("before_glide",s);viewPitch=40;command(c,"gamemode survival");next(now);
            }
        }
        case 4 -> {
            if(s.at()<=stageAt||!"survival".equals(s.mode())||s.flying()||c.player.getAbilities().flying)return;
            if(s.grounded())throw new IllegalStateException("Landed before ordinary Elytra jump edge");
            keys(c,0x20);next(now);
        }
        case 5 -> {
            keys(c);if(s.at()<=stageAt||!s.gliding()||!c.player.isFallFlying())return;
            if(!s.elytra()||s.flying()||c.player.getAbilities().flying)throw new IllegalStateException("Glide is not vanilla Survival Elytra");
            if(Math.abs(s.eyeHeight()-.4)>.001||Math.abs(c.player.getEyeHeight(c.player.getPose())-.4)>.001)return;
            glideVerified=true;poseVerified=true;point("glide_started",s);baseline=s.position();next(now);
        }
        case 6 -> {
            requireGlide(c,s);
            if(stageTicks>=5){if(horizontal(baseline,s.position())<.015)throw new IllegalStateException("Glide did not move without walking keys");point("forward_glide",s);viewYaw=0;viewPitch=25;baseline=s.position();next(now);}
        }
        case 7 -> {
            requireGlide(c,s);
            if(stageTicks>=8){
                if(Math.abs(c.player.getYaw())>.1||Math.abs(c.player.getPitch()-25)>.1||s.position().z-baseline.z<.01)
                    throw new IllegalStateException("Host-view yaw/pitch did not steer actual glide");
                steeringVerified=true;point("steered",s);
                if(mode.equals("elytra-save")){glidingSaveVerified=true;point("saved_glide",s);complete(c,true,null);return;}
                keys(c);viewYaw=90;viewPitch=78;next(now);
            }
        }
        case 8 -> {
            requireGlide(c,s);
            if(stageTicks>=3&&Math.abs(c.player.getPitch()-78)<.1){
                rocketBaseline=s.rockets();rocketUseBaseline=s.rocketUses();baseline=s.position();
                boost(c);next(now);
            }
        }
        case 9 -> {
            requireGlide(c,s);
            if(!rocketVerified&&s.rockets()==rocketBaseline-1&&s.rocketUses()==rocketUseBaseline+1&&c.player.getStackInHand(rocketHand).getCount()==s.rockets()
                    &&c.player.getVelocity().y<-.3&&baseline.y-s.position().y>.1){
                rocketVerified=true;point("rocket_boost",s);
            }
            if(rocketVerified&&(!Boolean.getBoolean("minecome.gameplayHands")||rocketSwingFrames>0)){
                movement.suspend(c);inventory(c);next(now);
            }
            if(stageTicks>8)throw new IllegalStateException("Vanilla rocket boost or rendered swing missing: "+blocks.evidence(c).get("rocket_use"));
        }
        case 10 -> {
            if(!HudVanillaUiAdapter.inventory(c.currentScreen))throw new IllegalStateException("Glide inventory closed unexpectedly");
            requireGlide(c,s);inventoryTicks++;
            if(stageTicks==4)baseline=s.position();
            keys(c,stageTicks>=5&&stageTicks<=12?new int[]{'W',0x20}:new int[0]);
            if(stageTicks>=18){
                if(baseline.distanceTo(s.position())>.035)throw new IllegalStateException("Glide drifted during the bridge inventory hold");
                inventoryVerified=true;keys(c);viewYaw=90;viewPitch=78;inventory(c);baseline=s.position();point("held_inventory",s);next(now);
            }
        }
        case 11 -> {
            if(stageTicks>=2&&s.position().distanceTo(baseline)>.06)resumedVerified=true;
            if(s.grounded()&&!s.gliding()&&!c.player.isFallFlying()){
                if(!resumedVerified||s.flying()||Math.abs(s.position().y-groundY)>.15)throw new IllegalStateException("Glide did not resume and land naturally on captured terrain");
                landingVerified=true;point("landed",s);viewPitch=0;baseline=s.position();next(now);
            }
        }
        case 12 -> {
            keys(c,stageTicks<=2?new int[]{'W'}:new int[0]);
            if(stageTicks>=16){
                if(!s.grounded()||s.gliding()||horizontal(baseline,s.position())<.05)throw new IllegalStateException("Walking failed after glide landing");
                walkingVerified=true;point("walked_after_landing",s);rocketBaseline=s.rockets();rocketUseBaseline=s.rocketUses();
                blocks.event(c,event(7,1));blocks.event(c,event(8,1));next(now);
            }
        }
        case 13 -> {
            if(stageTicks<6)return;
            if(s.rockets()!=rocketBaseline||s.rocketUses()!=rocketUseBaseline)throw new IllegalStateException("Grounded right click incorrectly consumed a glide rocket");
            groundRocketRejected=true;command(c,"item replace entity @s armor.chest with minecraft:air");next(now);
        }
        case 14 -> {if(s.at()<=stageAt||s.elytra()||c.player.getEquippedStack(EquipmentSlot.CHEST).isOf(Items.ELYTRA))return;next(now);}
        case 15 -> {
            keys(c,stageTicks<=2||stageTicks>=5&&stageTicks<=6?new int[]{0x20}:new int[0]);
            if(s.gliding()||c.player.isFallFlying())throw new IllegalStateException("Missing Elytra still permitted gliding");
            if(stageTicks>=25&&s.grounded()){noEquipmentVerified=true;point("unequipped_jump",s);complete(c,true,null);}
        }
        default -> throw new IllegalStateException("Unknown Elytra fixture stage");
    }}
    // Observe the real F5 acknowledgement and matching world-layer draw.
    // The player must still be gliding on both sides of the integrated game.
    void markGlider(MinecraftClient c,JsonObject meta){
        if(!landAfterBoost||stage!=11||closing||finished||c.currentScreen!=null||c.player!=player||
                c.player==null||!c.player.isFallFlying()||nativeSample==null||!nativeSample.fresh()||
                nativeSample.perspective()!=1||!meta.has("world_camera")||glideFrames.size()>=8)return;
        var s=observed.get();
        if(s==null||!s.gliding()||s.grounded()||s.flying()||System.nanoTime()-s.at()>150_000_000L)return;
        var eye=nativeSample.aim().origin();
        var camera=nativeSample.view().origin();
        if(camera.distanceTo(eye)<.1)return;
        var sample=new JsonObject();
        sample.addProperty("server_tick",s.tick());sample.addProperty("eye_height",s.eyeHeight());
        sample.add("server_position",json(s.position()));sample.add("eye",json(eye));sample.add("camera",json(camera));
        sample.addProperty("native_utc_ms",nativeSample.aim().capturedUtcMs());
        meta.add("gliding_player",sample);
    }
    private void sampleGlider(HudReadback.Completed frame,JsonObject meta){
        if(!landAfterBoost||glideFrames.size()>=8||!meta.get("player_pixels").getAsBoolean()||
                !meta.get("perspective").getAsString().equals("THIRD_PERSON_BACK")||
                meta.get("rendered_world_blocks").getAsInt()!=0)return;
        var p=meta.getAsJsonObject("gliding_player");
        int tick=p.get("server_tick").getAsInt();
        if(tick<=lastGlideFrameTick)return;
        int plane=HudPixels.byteSize(frame.width(),frame.height()),visible=0;
        var layers=frame.layersBottomUp();
        HudLayerPixels.require(layers,frame.width(),frame.height());
        var raw=java.nio.ByteBuffer.wrap(layers).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for(int i=0;i<plane;i+=4)if((layers[plane+i+3]&255)>8){
            float depth=raw.getFloat(plane*2+i);
            if(depth>0&&depth<1)visible++;
        }
        if(visible<64)return;
        lastGlideFrameTick=tick;
        var row=p.deepCopy();row.addProperty("frame",frame.id());row.addProperty("world_pixels",visible);
        row.addProperty("captured_utc_ms",meta.get("captured_utc_ms").getAsLong());
        glideFrames.add(row);
    }
    private void changeView(MinecraftClient c,int expected){
        ui.apply(c,event(1,0x74));ui.apply(c,event(2,0x74));
        if(GameplaySession.requestedPerspective()!=expected)throw new IllegalStateException("F5 did not request view "+expected);
    }
    private void groundStep(MinecraftClient c,State s){
        if(s.gliding()||s.flying()||!s.elytra()||s.rocketUses()!=rocketUseBaseline+1||s.rockets()!=rocketBaseline-1||
                c.player.isFallFlying()||c.player.getAbilities().flying)
            throw new IllegalStateException("Unexpected flight state or rocket use after landing");
    }
    private void nativeHold(MinecraftClient c,long now){
        movement.suspend(c);inventory(c);
        stage=10;stageTicks=0;stageAt=now;
    }
    private void hotbar(MinecraftClient c,int key){
        ui.apply(c,event(1,key));ui.apply(c,event(2,key));
    }
    // Real slot events, draw and release during the boost. No direct entity
    // spawn, velocity write, command damage or authoritative item mutation.
    private boolean shootGliding(MinecraftClient c,State s,int elapsed){
        if(bowPhase==4)return true;
        if(elapsed<8)return false;
        if(elapsed>60)throw new IllegalStateException("Gliding shot did not finish, phase="+bowPhase+
                ", draw="+s.draw()+", ammo="+s.ammo()+", fired="+s.fired()+", "+blocks.evidence(c).get("ranged_use"));
        switch(bowPhase){
            case 0 -> {
                if(!s.sword()||!c.player.getMainHandStack().isOf(Items.IRON_SWORD)||s.fired()!=0||s.ammo()!=3)
                    throw new IllegalStateException("Unexpected glide loadout before bow");
                hotbar(c,'2');bowPhase=1;
            }
            case 1 -> {
                if(!s.bow()||!c.player.getMainHandStack().isOf(Items.BOW))return false;
                blocks.event(c,event(7,1));
                if(!c.player.isUsingItem())throw new IllegalStateException("Glide bow use rejected: "+blocks.evidence(c).get("ranged_use"));
                point("glide_draw",s);bowPhase=2;
            }
            case 2 -> {
                if(s.draw()<20||c.player.getItemUseTime()<20)return false;
                point("glide_release",s);GameplayProjectiles.measureRelease(c,1);
                blocks.event(c,event(8,1));bowPhase=3;
            }
            case 3 -> {
                if(s.fired()!=1||s.ammo()!=2||s.draw()!=0||c.player.isUsingItem())return false;
                if(bowUseTick==0){bowUseTick=s.tick();point("glide_fired",s);hotbar(c,'1');}
                if(!s.sword()||!c.player.getMainHandStack().isOf(Items.IRON_SWORD))return false;
                bowPhase=4;
            }
        }
        return bowPhase==4;
    }
    private void runNative(MinecraftClient c,State s,long now){switch(stage){
        case 0 -> {command(c,"item replace entity @s armor.chest with minecraft:elytra");next(now);}
        case 1 -> {
            if(s.at()<=stageAt||!s.elytra()||!c.player.getEquippedStack(EquipmentSlot.CHEST).isOf(Items.ELYTRA)||!s.grounded())return;
            if(!"creative".equals(s.mode()))throw new IllegalStateException("Native fixture did not begin in Creative");
            // A prior crouch must not leave a stale camera deadline behind
            // when the next override (Elytra) starts several seconds later.
            if(nativeCrouchedTick<0){
                keys(c,0x10);
                if(Math.abs(s.eyeHeight()-1.27)<.001){point("native_crouched",s);nativeCrouchedTick=s.tick();}
                return;
            }
            if(s.tick()-nativeCrouchedTick<6)return;
            keys(c);
            if(Math.abs(s.eyeHeight()-1.62)>.001)return;
            if(nativeStandingTick<0){point("native_standing",s);nativeStandingTick=s.tick();}
            if(s.tick()-nativeStandingTick<10)return;
            point("native_equipped",s);equipHands(c,now);
        }
        case 2 -> {
            if(!readyForTakeoff(c,s))return;
            keys(c,stageTicks<=2||stageTicks>=5&&stageTicks<=6?new int[]{0x20}:new int[0]);
            if(stageTicks>=10&&s.flying()&&c.player.getAbilities().flying){takeoffVerified=true;next(now);}
        }
        case 3 -> {
            if(!s.flying()||!c.player.getAbilities().flying)throw new IllegalStateException("Native Creative ascent lost vanilla flight");
            // Keep the ascent fixture's double tap separate from initial
            // terrain acquisition. Server age bounds each input cycle.
            if(movement.terrainTransition()){
                keys(c);nativeAscentCycleTick=s.tick()+12;nativeAscentReachedTick=0;return;
            }
            // The bow adds a full second of boosted travel before changing
            // perspective. Leave room to observe the turn and a real landing.
            if(s.position().y-groundY>=(glideBow?13:7)){
                keys(c);if(nativeAscentReachedTick==0)nativeAscentReachedTick=s.tick();
                if(s.tick()-nativeAscentReachedTick>=12){point("native_before_glide",s);command(c,"gamemode survival");next(now);}
                return;
            }
            if(nativeAscentCycleTick==0)nativeAscentCycleTick=s.tick()+12;
            int elapsed=s.tick()-nativeAscentCycleTick;
            keys(c,elapsed>=0&&elapsed%24<12?new int[]{0x20}:new int[0]);
        }
        case 4 -> {
            if(s.at()<=stageAt||!"survival".equals(s.mode())||s.flying()||c.player.getAbilities().flying)return;
            if(s.grounded())throw new IllegalStateException("Native player landed before Elytra jump edge");keys(c,0x20);next(now);
        }
        case 5 -> {
            keys(c);if(s.at()<=stageAt||!s.gliding()||!c.player.isFallFlying())return;
            if(!s.elytra()||s.flying()||c.player.getAbilities().flying)throw new IllegalStateException("Native glide is not vanilla Survival Elytra");
            if(Math.abs(s.eyeHeight()-.4)>.001||Math.abs(c.player.getEyeHeight(c.player.getPose())-.4)>.001)return;
            glideVerified=true;poseVerified=true;point("glide_started",s);baseline=s.position();nativeStartedUtc=System.currentTimeMillis();next(now);
        }
        case 6 -> {
            requireGlide(c,s);
            if(stageTicks>=10){
                if(horizontal(baseline,s.position())<.08)throw new IllegalStateException("Native-view glide did not travel without walking keys");
                point("native_glided",s);keys(c);movement.suspend(c);inventory(c);next(now);
            }
        }
        case 7 -> {
            if(!HudVanillaUiAdapter.inventory(c.currentScreen))throw new IllegalStateException("Native glide inventory closed unexpectedly");
            requireGlide(c,s);inventoryTicks++;if(stageTicks==4)baseline=s.position();
            keys(c,stageTicks>=5&&stageTicks<=12?new int[]{'W',0x20}:new int[0]);
            if(stageTicks>=20&&now-stageAt>=12_000_000_000L){
                if(baseline.distanceTo(s.position())>.035)throw new IllegalStateException("Native glide moved during inventory hold");
                inventoryVerified=true;keys(c);inventory(c);baseline=s.position();point("held_inventory",s);next(now);
            }
        }
        case 8 -> {
            requireGlide(c,s);
            if(stageTicks>=10){
                if(s.position().distanceTo(baseline)<.08)throw new IllegalStateException("Native glide did not resume after inventory");
                resumedVerified=true;point("native_resumed",s);
                if(Boolean.getBoolean("minecome.gameplayScriptedWorld")||offhandIssued){
                    if(s.rockets()!=3||!c.player.getStackInHand(rocketHand).isOf(Items.FIREWORK_ROCKET))
                        throw new IllegalStateException("Native glide rocket stack changed before use");
                    // The default comparison remains an unboosted glide.
                    baseline=s.position();nativeBoostTick=s.tick();
                    rocketBaseline=s.rockets();rocketUseBaseline=s.rocketUses();
                    boost(c);next(now);
                }else nativeHold(c,now);
            }
        }
        case 9 -> {
            requireGlide(c,s);
            if(!rocketVerified&&s.rockets()==rocketBaseline-1&&s.rocketUses()==rocketUseBaseline+1
                    &&c.player.getStackInHand(rocketHand).getCount()==s.rockets()
                    &&c.player.getVelocity().horizontalLength()>.7&&horizontal(baseline,s.position())>2){
                rocketVerified=true;point("rocket_boost",s);
            }
            int elapsed=s.tick()-nativeBoostTick;
            if(!rocketVerified&&elapsed>13)throw new IllegalStateException("No live glide boost: "+blocks.evidence(c).get("rocket_use"));
            if(rocketVerified&&glideBow&&!shootGliding(c,s,elapsed))return;
            if(rocketVerified&&elapsed>=26&&!movement.terrainTransition()){
                if(rocketSwingFrames==0)throw new IllegalStateException("Missing animated rocket in the gameplay hand pass");
                if(horizontal(baseline,s.position())<9)throw new IllegalStateException("Boost did not cross the starting patch");
                point("native_after_boost",s);
                if(landAfterBoost){changeView(c,1);stage=11;stageTicks=0;stageAt=now;}
                else nativeHold(c,now);
            }
        }
        case 10 -> {
            requireGlide(c,s);
            if(!HudVanillaUiAdapter.inventory(c.currentScreen))throw new IllegalStateException("Native final glide hold lost inventory");
            if(now-stageAt>=600_000_000L){
                glidingSaveVerified=true;nativeCompletedUtc=System.currentTimeMillis();point("native_final_hold",s);complete(c,true,null);
            }
        }
        case 11 -> {
            // Leave the velocity and the camera axes untouched. Wait for
            // Minecraft to land on the live surface and settle the slide.
            if(!landAfterBoost)throw new IllegalStateException("Unexpected landing path");
            if(movement.terrainTransition()||s.gliding()||c.player.isFallFlying()||
                    !s.grounded()||!c.player.isOnGround()||Math.abs(s.eyeHeight()-1.62)>.001||
                    s.velocity().horizontalLength()>.005)return;
            groundStep(c,s);
            if(nativeSample.perspective()!=1||glideFrames.size()<2)
                throw new IllegalStateException("No confirmed third-person glider before landing: "+glideFrames);
            landingVerified=true;point("landed",s);changeView(c,2);next(now);
        }
        case 12 -> {
            groundStep(c,s);
            if(nativeSample.perspective()!=2||!s.grounded())return;
            point("native_front",s);changeView(c,0);next(now);
        }
        case 13 -> {
            groundStep(c,s);
            if(nativeSample.perspective()!=0||!c.options.getPerspective().isFirstPerson()||
                    !s.grounded()||movement.terrainTransition()||s.velocity().horizontalLength()>.005)return;
            if(nativeSample.aim().origin().distanceTo(nativeSample.view().origin())>.08)return;
            baseline=s.position();nativeWalkTick=s.tick();point("native_step_start",s);keys(c,'W');next(now);
        }
        case 14 -> {
            groundStep(c,s);
            if(s.tick()-nativeWalkTick<3)return;
            keys(c);
            if(s.tick()-nativeWalkTick<16||movement.terrainTransition()||!s.grounded()||
                    s.velocity().horizontalLength()>.005||nativeSample.perspective()!=0)return;
            if(horizontal(baseline,s.position())<.08)throw new IllegalStateException("No voluntary stride after landing");
            walkingVerified=true;point("walked_after_landing",s);
            nativeCompletedUtc=System.currentTimeMillis();complete(c,true,null);
        }
        default -> throw new IllegalStateException("Unknown native Elytra fixture stage");
    }}
    private void resume(MinecraftClient c,State s,long now){switch(stage){
        case 0 -> {
            requireGlide(c,s);var proof=movement.evidence(c);var checkpoint=proof.getAsJsonObject("resume_checkpoint");
            if(!playerId.toString().equals(expected.get("player_id").getAsString())||!proof.get("resume_position_restored").getAsBoolean()
                    ||proof.get("first_attachment").getAsBoolean()||checkpoint==null||!checkpoint.get("gliding").getAsBoolean()
                    ||checkpoint.get("flying").getAsBoolean()||checkpoint.get("falling").getAsBoolean()
                    ||s.position().distanceTo(vector(checkpoint))>.04||initial.distanceTo(vector(checkpoint))>.04)
                throw new IllegalStateException("Reopened Elytra did not restore exact owned glide checkpoint");
            if(!s.mode().equals("survival")||s.health()!=expected.get("health").getAsFloat()||s.rockets()!=expected.get("rockets").getAsInt()
                    ||s.rocketUses()!=expected.get("rocket_uses").getAsInt()||s.damage()<expected.get("elytra_damage").getAsInt()
                    ||Math.abs(s.eyeHeight()-.4)>.001||!c.player.getEquippedStack(EquipmentSlot.CHEST).isOf(Items.ELYTRA))
                throw new IllegalStateException("Saved vanilla player/equipment/glide pose differs");
            glideVerified=true;poseVerified=true;resumeVerified=true;point("resumed_glide",s);baseline=s.position();viewYaw=90;viewPitch=78;next(now);
        }
        case 1 -> {
            if(s.position().distanceTo(baseline)>.1)resumedVerified=true;
            if(Math.abs(c.player.getYaw()-90)<.1&&Math.abs(c.player.getPitch()-78)<.1&&s.position().x<baseline.x-.01)steeringVerified=true;
            if(s.grounded()&&!s.gliding()&&!c.player.isFallFlying()){
                if(!resumedVerified||!steeringVerified||s.flying()||Math.abs(s.position().y-groundY)>.15)throw new IllegalStateException("Saved glide did not steer and land on captured terrain");
                landingVerified=true;point("resume_landed",s);viewPitch=0;baseline=s.position();next(now);
            }
        }
        case 2 -> {
            keys(c,stageTicks<=2?new int[]{'W'}:new int[0]);
            if(stageTicks>=16){
                if(!s.grounded()||s.gliding()||horizontal(baseline,s.position())<.05)throw new IllegalStateException("Walking failed after reopened glide landing");
                walkingVerified=true;point("resume_walked",s);complete(c,true,null);
            }
        }
        default -> throw new IllegalStateException("Unknown Elytra resume stage");
    }}
    private void requireGlide(MinecraftClient c,State s){if(!s.gliding()||!c.player.isFallFlying()||s.flying()||!s.elytra())throw new IllegalStateException("Expected actual Elytra glide at stage "+stage);}
    private void next(long now){stage++;stageTicks=0;stageAt=now;}
    private void keys(MinecraftClient c,int... desired){
        Set<Integer> next=new HashSet<>();for(int key:desired)next.add(key);long now=System.nanoTime();
        for(int key:List.copyOf(held))if(!next.contains(key)){movement.event(c,event(2,key),now);held.remove(key);}
        for(int key:next)if(held.add(key))movement.event(c,event(1,key),now);
    }
    private HudInputProtocol.Event event(int kind,int code){return new HudInputProtocol.Event(++sequence,System.currentTimeMillis(),kind,code,0,0,0);}
    private void inventory(MinecraftClient c){ui.apply(c,event(1,'E'));ui.apply(c,event(2,'E'));}
    private void edit(MinecraftClient c,int code){ui.apply(c,event(10,code));ui.apply(c,event(11,code));}
    private void type(MinecraftClient c,String text){text.codePoints().forEach(cp->{ui.apply(c,event(9,cp));textEvents++;});}
    private void command(MinecraftClient c,String text){
        keys(c);movement.suspend(c);ui.apply(c,event(1,0xbf));ui.apply(c,event(2,0xbf));
        if(!HudVanillaUiAdapter.chat(c.currentScreen))throw new IllegalStateException("Real command editor did not open");
        type(c,text);if(!ui.chatText(c).equals("/"+text))throw new IllegalStateException("Actual command text differs");
        edit(c,13);if(c.currentScreen!=null||!c.inGameHud.getChatHud().getMessageHistory().contains("/"+text))throw new IllegalStateException("Vanilla command did not submit");commands.add("/"+text);
    }
    private void observe(){if(!observing.compareAndSet(false,true))return;server.execute(()->{try{
        if(closing||finished)return;var p=server.getPlayerManager().getPlayer(playerId);
        if(!server.isOnThread()||p==null||p.getWorld()!=server.getOverworld()||!save.saveName().equals(server.getSaveProperties().getLevelName()))throw new IllegalStateException("Elytra fixture server identity changed");
        var chest=p.getEquippedStack(EquipmentSlot.CHEST);
        var previous=observed.get();
        var contact=previous==null?null:previous.lastContact();
        if(landAfterBoost&&previous!=null&&p.getHealth()<previous.health()){
            // Keep the source from the health change, even if the body
            // slides or regenerates before the first standing sample.
            var damage=p.getRecentDamageSource();
            String cause=damage==null?"unknown":damage.isOf(DamageTypes.FLY_INTO_WALL)?"fly_into_wall":
                    damage.isOf(DamageTypes.FALL)?"fall":"other";
            contact=new Contact(p.age,cause,previous.health()-p.getHealth(),p.getPos(),previous.velocity());
        }
        observed.set(new State(System.nanoTime(),p.getPos(),p.getVelocity(),p.interactionManager.getGameMode().getName(),
                p.getAbilities().flying,p.isFallFlying(),p.isOnGround(),chest.isOf(Items.ELYTRA),chest.getDamage(),
                p.getHealth(),p.getEyeHeight(p.getPose()),p.getYaw(),p.getPitch(),p.getMainHandStack().isOf(Items.IRON_SWORD),
                p.getMainHandStack().isOf(Items.BOW),p.isUsingItem()&&p.getActiveItem().isOf(Items.BOW)?p.getItemUseTime():0,
                p.getInventory().count(Items.ARROW),p.getStatHandler().getStat(Stats.USED,Items.BOW),
                p.getStackInHand(rocketHand).isOf(Items.FIREWORK_ROCKET)?p.getStackInHand(rocketHand).getCount():0,
                p.getStatHandler().getStat(Stats.USED,Items.FIREWORK_ROCKET),p.age,contact));
    }catch(Exception e){failure.compareAndSet(null,e.toString());}finally{observing.set(false);}});}
    private void requireOwner(MinecraftClient c){if(!c.isOnThread()||c.world!=world||c.player!=player||c.getServer()!=server||!c.isIntegratedServerRunning())throw new IllegalStateException("Elytra fixture owner changed");}
    private void point(String name,State s){
        var j=json(s.position());j.addProperty("gliding",s.gliding());j.addProperty("flying",s.flying());j.addProperty("grounded",s.grounded());
        j.addProperty("health",s.health());j.addProperty("elytra_damage",s.damage());j.addProperty("eye_height",s.eyeHeight());
        j.addProperty("yaw",s.yaw());j.addProperty("pitch",s.pitch());j.addProperty("sword",s.sword());
        if(glideBow){
            j.addProperty("bow",s.bow());j.addProperty("draw_ticks",s.draw());
            j.addProperty("ammo",s.ammo());j.addProperty("bow_uses",s.fired());
        }
        j.addProperty("rockets",s.rockets());j.addProperty("rocket_uses",s.rocketUses());j.add("velocity",json(s.velocity()));
        j.addProperty("server_tick",s.tick());
        if(s.lastContact()!=null){
            var hit=s.lastContact();var damage=new JsonObject();
            damage.addProperty("tick",hit.tick());damage.addProperty("cause",hit.cause());damage.addProperty("loss",hit.healthLost());
            damage.add("position",json(hit.position()));damage.add("prior_velocity",json(hit.priorVelocity()));
            j.add("last_damage",damage);
        }
        points.add(name,j);
    }
    private static Vec3d vector(JsonObject j){return new Vec3d(j.get("x").getAsDouble(),j.get("y").getAsDouble(),j.get("z").getAsDouble());}
    private static double horizontal(Vec3d a,Vec3d b){return Math.hypot(a.x-b.x,a.z-b.z);}
    private static JsonObject json(Vec3d v){var j=new JsonObject();j.addProperty("x",v.x);j.addProperty("y",v.y);j.addProperty("z",v.z);return j;}
    private void complete(MinecraftClient c,boolean passed,String error){
        if(result!=null||finished)return;
        try{keys(c);movement.suspend(c);if(ui!=null)ui.releaseAndClose(c);}catch(Exception e){passed=false;error=e.toString();}
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_elytra_fixture_v1");j.addProperty("mode",mode);j.addProperty("result",passed?"passed":"failed");j.addProperty("failure",error);
        j.addProperty("rocket_swing_hand",rocketHand.name());j.addProperty("rocket_swing_frames",rocketSwingFrames);
        j.addProperty("rocket_swing_progress",rocketSwingProgress);
        if(sampleRocket())j.add("rocket_pixels",rocketPixels.deepCopy());
        j.addProperty("glide_bow_requested",glideBow);j.addProperty("glide_bow_verified",glideBow&&bowPhase==4);
        if(landAfterBoost){
            j.addProperty("third_person_glide_verified",glideFrames.size()>=2);
            j.add("glide_frames",glideFrames.deepCopy());
        }
        j.addProperty("world_id",save.id().toString());j.addProperty("player_id",playerId==null?null:playerId.toString());j.addProperty("actual_minecraft",true);j.addProperty("standalone_scripted",!nativeMode);j.addProperty("live_kcd_connected",nativeMode);j.addProperty("native_camera_preserved",nativeMode);j.addProperty("native_input_verified",false);j.addProperty("live_kcd_verified",false);j.addProperty("direct_command_api_used",false);j.addProperty("ability_writes_used",false);j.addProperty("position_writes_used",false);j.addProperty("glide_flag_writes_used",false);
        j.addProperty("elapsed_ms",begun==0?0:(System.nanoTime()-begun)/1_000_000);j.addProperty("stage",stage);j.addProperty("stage_ticks",stageTicks);j.addProperty("text_events",textEvents);j.addProperty("glide_ticks",glideTicks);j.addProperty("inventory_ticks",inventoryTicks);j.addProperty("scripted_view_writes",viewWrites);j.addProperty("native_elytra_started_utc_ms",nativeStartedUtc);j.addProperty("native_elytra_completed_utc_ms",nativeCompletedUtc);j.addProperty("max_altitude",maxAltitude);
        j.addProperty("creative_takeoff_verified",takeoffVerified);j.addProperty("glide_verified",glideVerified);j.addProperty("steering_verified",steeringVerified);j.addProperty("glide_pose_verified",poseVerified);j.addProperty("inventory_hold_verified",inventoryVerified);j.addProperty("glide_resumed_verified",resumedVerified);j.addProperty("landing_verified",landingVerified);j.addProperty("walking_after_landing_verified",walkingVerified);j.addProperty("missing_elytra_rejected",noEquipmentVerified);j.addProperty("rocket_boost_verified",rocketVerified);j.addProperty("ground_rocket_rejected",groundRocketRejected);j.addProperty("gliding_save_verified",glidingSaveVerified);j.addProperty("resume_verified",resumeVerified);j.add("blocks",blocks.evidence(c));
        var list=new JsonArray();commands.forEach(list::add);j.add("submitted_commands",list);j.add("movement",movement.evidence(c));j.add("points",points.deepCopy());if(initial!=null)j.add("initial_position",json(initial));var s=observed.get();
        if(s!=null){j.addProperty("game_mode",s.mode());j.addProperty("server_gliding",s.gliding());j.addProperty("health",s.health());j.add("server_position",json(s.position()));}
        if(passed&&mode.equals("elytra-save")){
            var w=new JsonObject();w.addProperty("schema",1);w.addProperty("kind","minecome_gameplay_elytra_witness_v1");w.addProperty("world_id",save.id().toString());w.addProperty("player_id",playerId.toString());
            w.addProperty("gliding",s.gliding());w.addProperty("health",s.health());w.addProperty("rockets",s.rockets());w.addProperty("rocket_uses",s.rocketUses());w.addProperty("elytra_damage",s.damage());
            w.addProperty("yaw",s.yaw());w.addProperty("pitch",s.pitch());w.add("position",json(s.position()));pendingWitness.set(w);
        }
        result=j;pendingResult.set(j.deepCopy());
    }
    private void writeLoop(){long seq=0;try{while(!closing){
        var proof=pendingResult.getAndSet(null);if(proof!=null){var w=pendingWitness.getAndSet(null);if(w!=null){save.verifyOwnership();Files.writeString(witness,w.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);}Files.writeString(directory.resolve("gameplay-elytra-fixture.json"),proof.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);written=true;}
        if(nativeMode){Thread.sleep(25);continue;}
        double yaw=Math.toRadians(viewYaw),pitch=Math.toRadians(viewPitch);
        var forward=new Vec3d(-Math.sin(yaw)*Math.cos(pitch),-Math.cos(yaw)*Math.cos(pitch),-Math.sin(pitch));
        var up=new Vec3d(-Math.sin(yaw)*Math.sin(pitch),-Math.cos(yaw)*Math.sin(pitch),Math.cos(pitch));
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("source_kind","standalone_hud_physical_view_fixture");j.addProperty("run",identity.run());j.addProperty("patch_run",movement.surface().run());j.addProperty("patch_sha256",movement.surface().sha256());j.addProperty("target_pid",identity.targetPid());j.addProperty("target_start_filetime",Long.toUnsignedString(identity.targetStart()));j.addProperty("seq",++seq);j.addProperty("utc_ms",System.currentTimeMillis());j.add("forward",json(forward));j.add("up",json(up));
        Path temp=directory.resolve("host-view-fixture.tmp");Files.writeString(temp,j.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING);if(HudFixtureCameraFiles.replace(temp,directory.resolve("host-view.json")))viewWrites++;Thread.sleep(25);
    }}catch(Exception e){failure.compareAndSet(null,e.toString());}}
    public void close(){if(closing)return;closing=true;var c=MinecraftClient.getInstance();if(c.isOnThread()&&c.player==player){keys(c);movement.suspend(c);if(ui!=null)ui.releaseAndClose(c);}}
}
