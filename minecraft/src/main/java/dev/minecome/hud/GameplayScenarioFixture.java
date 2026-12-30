package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.minecome.gameplay.GameplayAimReader;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayWorld;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.client.MinecraftClient;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.Vec3d;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

/**
 * Disposable Play checks. Observations cross threads as immutable values.
 * Only the explicit trading, ride and TNT checks can run against the connected host.
 * The view writer supplies camera leases only to standalone fixtures.
 */
abstract class GameplayScenarioFixture<S> implements AutoCloseable {
    record Setup(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,
                 HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completion){}
    record Sample<S>(long at,int tick,S state){}
    private record Shot(String name,HudReadback.Completed frame){}

    static boolean supports(String mode){
        return switch(mode){
            case "swimming","glazing","bed","bed-reopen","bed-life","lava","lava-reopen","generator","chain","chain-stack","chain-reopen","ore","mining","powered-tnt","creeper","sand","sand-reopen","cane","cane-reopen","cooling","heat","travel","travel-reopen","portable","portable-reopen","observer","observer-reopen","pearl","pearl-reopen","throwing","supplies","supplies-reopen","supplies-return","supplies-survey","trail","trail-reopen","trail-graze","bank","bank-reopen","encounters","encounters-reopen","campfire","campfire-reopen","signal-fire","meadow","meadow-reopen","curing","curing-reopen","trading","trading-reopen","rocket-life","boat","boat-reopen","chain-life","display","display-reopen","hitch","hitch-reopen","scute","scute-reopen","wolf","wolf-reopen","pasture","pasture-reopen","horse","horse-reopen","air-wall","ride-edge","ride-edge-reopen","ride","ride-reopen","cart","cart-reopen","rail","rail-reopen","wall","wall-reopen","pick","riptide","riptide-hit","scenery","rocket","volley","volley-reopen","piercing","waypoint","waypoint-reopen","sign-blast","sign","sign-reopen","range","target","scaffold","scaffold-reopen","fishing","powder","powder-reopen","orchard","orchard-oak","orchard-reopen","orchard-oak-reopen" -> true;
            default -> false;
        };
    }
    static GameplayScenarioFixture<?> create(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,
            HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completion)throws IOException{
        boolean connected=connectedMode(mode);
        int chainSize=Integer.getInteger("minecome.gameplayTntChainSize",0);
        boolean enabled=mode.equals("trading-native")?Boolean.getBoolean("minecome.gameplayTradingCheck"):
                mode.equals("ride-native")?Boolean.getBoolean("minecome.gameplayRideCheck"):
                Boolean.getBoolean("minecome.gameplayTntCheck")&&
                (mode.equals("chain-native")?chainSize==10:chainSize==20||chainSize==30);
        if(!Boolean.getBoolean("minecome.gameplayWorldBlocks")||
                (connected?Boolean.getBoolean("minecome.gameplayStandalone")||!enabled
                          :!supports(mode)||!Boolean.getBoolean("minecome.gameplayStandalone")))
            throw new IllegalArgumentException("Scenario does not match session");
        var path=directory.toRealPath();
        save.verifyOwnership();
        if(save.newlyCreated()==(mode.endsWith("-reopen")||mode.equals("supplies-return")||mode.equals("trail-graze"))||
                (!connected&&Files.exists(path.resolve("host-view.json"),LinkOption.NOFOLLOW_LINKS))||
                Files.exists(path.resolve("gameplay-scenario-fixture.json"),LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Disposable scenario save and evidence folder differ");
        var setup=new Setup(mode,blocks,movement,save,identity,path,completion);
        GameplayScenarioFixture<?> scenario=switch(mode){
            case "swimming" -> new GameplaySwimmingFixture(setup);
            case "glazing" -> new GameplayGlazingFixture(setup);
            case "travel","travel-reopen" -> new GameplayTravelFixture(setup);
            case "portable","portable-reopen" -> new GameplayPortableFixture(setup);
            case "observer","observer-reopen" -> new GameplayObserverFixture(setup);
            case "pearl","pearl-reopen" -> new GameplayPearlFixture(setup);
            case "throwing" -> new GameplayThrowingFixture(setup);
            case "supplies-survey" -> new GameplaySurveyFixture(setup);
            case "bank","bank-reopen" -> new GameplayBankFixture(setup);
            case "encounters","encounters-reopen" -> new GameplayEncountersFixture(setup);
            case "campfire","campfire-reopen" -> new GameplayCampfireFixture(setup);
            case "signal-fire" -> new GameplaySignalFireFixture(setup);
            case "meadow","meadow-reopen" -> new GameplayMeadowFixture(setup);
            case "curing","curing-reopen" -> new GameplayCuringFixture(setup);
            case "trading","trading-reopen","trading-native" -> new GameplayTradingFixture(setup);
            case "rocket-life" -> new GameplayRocketLifeFixture(setup);
            case "boat","boat-reopen" -> new GameplayBoatFixture(setup);
            case "chain-life" -> new GameplayBlastLifeFixture(setup);
            case "display","display-reopen" -> new GameplayDisplayFixture(setup);
            case "hitch","hitch-reopen" -> new GameplayHitchFixture(setup);
            case "scute","scute-reopen" -> new GameplayScuteFixture(setup);
            case "wolf","wolf-reopen" -> new GameplayWolfFixture(setup);
            case "pasture","pasture-reopen" -> new GameplayPastureFixture(setup);
            case "horse","horse-reopen" -> new GameplayHorseFixture(setup);
            case "air-wall" -> new GameplayAirWallFixture(setup);
            case "ride-edge","ride-edge-reopen" -> new GameplayRideFixture(setup);
            case "ride","ride-reopen","ride-native" -> new GameplayRideFixture(setup);
            case "cart","cart-reopen" -> new GameplayCartFixture(setup);
            case "rail","rail-reopen" -> new GameplayRailFixture(setup);
            case "wall","wall-reopen" -> new GameplayWallFixture(setup);
            case "pick" -> new GameplayPickFixture(setup);
            case "riptide","riptide-hit" -> new GameplayRiptideFixture(setup);
            case "scenery" -> new GameplaySceneryFixture(setup);
            case "rocket" -> new GameplayRocketFixture(setup);
            case "volley","volley-reopen" -> new GameplayVolleyFixture(setup);
            case "piercing" -> new GameplayPiercingFixture(setup);
            case "waypoint","waypoint-reopen" -> new GameplayWaypointFixture(setup);
            case "sign-blast" -> new GameplaySignBlastFixture(setup);
            case "sign","sign-reopen" -> new GameplaySignFixture(setup);
            case "range" -> new GameplayRangeFixture(setup);
            case "target" -> new GameplayTargetFixture(setup);
            case "scaffold","scaffold-reopen" -> new GameplayScaffoldFixture(setup);
            case "fishing" -> new GameplayFishingFixture(setup);
            case "powder","powder-reopen" -> new GameplayPowderFixture(setup);
            case "trail","trail-reopen","trail-graze" -> new GameplayTrailFixture(setup);
            case "supplies","supplies-reopen","supplies-return" -> new GameplaySuppliesFixture(setup);
            case "heat" -> new GameplayHeatFixture(setup);
            case "cooling" -> new GameplayCoolingFixture(setup);
            case "generator" -> new GameplayGeneratorFixture(setup);
            case "cane","cane-reopen" -> new GameplayCaneFixture(setup);
            case "powered-tnt" -> new GameplayPoweredTntFixture(setup);
            case "creeper" -> new GameplayCreeperFixture(setup);
            case "sand", "sand-reopen" -> new GameplaySandFixture(setup);
            case "mining" -> new GameplayMiningFixture(setup);
            case "ore" -> new GameplayOreFixture(setup);
            case "chain","chain-stack","chain-reopen","chain-native","chain-stack-native" -> new GameplayChainFixture(setup,connected?chainSize:0);
            case "lava","lava-reopen" -> new GameplayLavaFixture(setup);
            case "bed","bed-reopen","bed-life" -> new GameplayBedFixture(setup);
            case "orchard","orchard-oak","orchard-reopen","orchard-oak-reopen" -> new GameplayOrchardFixture(setup);
            default -> throw new IllegalArgumentException("Unknown scenario");
        };
        var worker=new Thread(scenario::writeLoop,"MineComeScenario-"+mode);
        worker.setDaemon(true);worker.start();
        return scenario;
    }

    final Setup setup;
    final boolean connected;
    GameplayWorldRenderer.View connectedView;
    private final long createdAt=System.nanoTime();
    final GameplayMovement movement;
    final GameplayBlocks blocks;
    final JsonObject checks=new JsonObject();
    volatile Vec3d heading=new Vec3d(1,0,0);
    String stage="start";
    int tick,stageTick;
    private MinecraftServer server;
    private Object world,player;
    private UUID playerId;
    HudVanillaUiAdapter ui;
    private long events,begun,stageAt;
    private boolean begunTicks;
    private final Set<Integer> held=new LinkedHashSet<>();
    private final JsonArray commands=new JsonArray();
    private final AtomicBoolean observing=new AtomicBoolean();
    private final AtomicReference<Sample<S>> previous=new AtomicReference<>();
    private final AtomicReference<String> failure=new AtomicReference<>();
    private volatile boolean finished,closing;
    private String capture;
    private final Set<String> queued=new LinkedHashSet<>();
    private final AtomicReference<Shot> shot=new AtomicReference<>();
    private final Map<String,JsonObject> images=new ConcurrentHashMap<>();
    GameplayScenarioFixture(Setup setup){
        this.setup=setup;blocks=setup.blocks();movement=setup.movement();
        connected=connectedMode(setup.mode());
    }
    private static boolean connectedMode(String mode){
        return mode.equals("ride-native")||mode.equals("trading-native")||mode.equals("chain-native")||mode.equals("chain-stack-native");
    }
    /** Integrated server thread only. */
    abstract S read(ServerPlayerEntity p);
    int injectedEntities(){return 0;}
    /** One paired client/server sample per server tick after a clean action boundary. */
    abstract void advance(MinecraftClient c,S s)throws Exception;
    void begin(MinecraftClient c)throws Exception{}
    void inputTick(MinecraftClient c)throws IOException{}
    String detail(MinecraftClient c){return "";}
    Vec3d look(MinecraftClient c){return heading;}
    final void next(String name){stage=name;stageTick=tick;stageAt=System.nanoTime();capture=null;}
    final int elapsed(){return tick-stageTick;}
    boolean expectsRespawn(){return false;}
    final void clientReplaced(MinecraftClient c){
        // GameplaySession has already reconciled Minecraft's replacement
        // against the same world, connection, player UUID and death epoch.
        if(!expectsRespawn()||!held.isEmpty()||ui==null)throw new IllegalStateException("Unexpected scenario replacement");
        ui=ui.respawned(c);player=c.player;previous.set(null);
    }
    final boolean clickRespawn(MinecraftClient c){
        var button=GameplayRespawnFixture.respawnButton(c);
        if(button==null||!button.active)return false;
        clickAt(c,0,(float)((button.getX()+button.getWidth()*.5)/c.currentScreen.width),
                (float)((button.getY()+button.getHeight()*.5)/c.currentScreen.height));
        return true;
    }
    private void requireOwner(MinecraftClient c){
        if(!c.isOnThread()||c.world!=world||c.player!=player||c.getServer()!=server||!c.isIntegratedServerRunning())
            throw new IllegalStateException("Scenario client changed");
    }
    final void beforeTick(MinecraftClient c){
        if(connected||closing||finished||begun==0)return;
        try{requireOwner(c);movement.authority(c,System.nanoTime(),true);inputTick(c);}
        catch(Exception e){end(c,e.toString());}
    }
    // Only the host can grant input authority and publish view samples here.
    final void tickConnected(MinecraftClient c,boolean armed,GameplayAimReader.RenderSample view){
        if(!connected)throw new IllegalStateException("Connected scenario required");
        if(closing||finished)return;
        if(begun!=0&&!armed){end(c,setup.mode()+" input authority lost");return;}
        if(System.nanoTime()-createdAt>90_000_000_000L){end(c,setup.mode()+" session timed out at "+stage);return;}
        if(armed&&view!=null&&view.fresh()&&view.schema()==3&&view.perspective()==0&&view.view()!=null){
            connectedView=view.view();
            tick(c);
        }
    }
    final void tick(MinecraftClient c){
        if(closing||finished)return;
        try{
            if(failure.get()!=null)throw new IllegalStateException(failure.get());
            if(!movement.ready()||!blocks.ready())return;
            if(begun==0){
                if(!c.isOnThread()||c.player==null||c.world==null||c.getServer()==null||!c.isIntegratedServerRunning())
                    throw new IllegalStateException("Missing owned integrated world");
                world=c.world;player=c.player;server=c.getServer();playerId=c.player.getUuid();
                ui=new HudVanillaUiAdapter(c,true,true);begun=stageAt=System.nanoTime();begin(c);
            }
            requireOwner(c);
            var sample=previous.get();observe();long now=System.nanoTime();
            // Vanilla's random wait for a bite can exceed the normal UI timeout.
            long limit=stage.equals("bite")&&setup.mode().equals("fishing")?50_000_000_000L:18_000_000_000L;
            // Only this isolated resume waits for the unmodified 3600..6000
            // tick conversion. No change to live or other scenario deadlines.
            boolean cure=setup.mode().equals("curing-reopen");
            if(cure&&stage.equals("conversion"))limit=340_000_000_000L;
            if(connected&&(stage.equals("offers")||stage.equals("exit")))limit=30_000_000_000L;
            if(now-begun>(cure?360_000_000_000L:72_000_000_000L)||now-stageAt>limit)
                throw new IllegalStateException("Timeout at "+stage+" action="+blocks.evidence(c).get("last_result")+
                        " server="+sample+" "+detail(c));
            if(sample==null||sample.tick()==tick||sample.at()<stageAt||now<sample.at()||
                    now-sample.at()>500_000_000L||blocks.hasPendingAction())return;
            tick=sample.tick();
            if(!begunTicks){stageTick=tick;begunTicks=true;}
            advance(c,sample.state());
        }catch(Exception e){end(c,e.toString());}
    }
    private void observe(){
        if(!observing.compareAndSet(false,true))return;
        server.execute(()->{
            try{
                if(finished||closing)return;
                var p=server.getPlayerManager().getPlayer(playerId);
                if(!server.isOnThread()||p==null||p.getWorld()!=server.getOverworld()||
                        !setup.save().saveName().equals(server.getSaveProperties().getLevelName()))
                    throw new IllegalStateException("Scenario server changed");
                int t=server.getTicks();var old=previous.get();
                if(old==null||t!=old.tick())previous.set(new Sample<>(System.nanoTime(),t,read(p)));
            }catch(Exception e){failure.compareAndSet(null,e.toString());}finally{observing.set(false);}
        });
    }

    final HudInputProtocol.Event event(int kind,int code){
        return new HudInputProtocol.Event(++events,System.currentTimeMillis(),kind,code,0,0,0);
    }
    final void hold(MinecraftClient c,int... codes){
        long now=System.nanoTime();
        for(var it=held.iterator();it.hasNext();){
            int old=it.next();boolean keep=false;
            for(int key:codes)if(key==old){keep=true;break;}
            if(!keep){movement.event(c,event(2,old),now);it.remove();}
        }
        for(int key:codes)if(held.add(key))movement.event(c,event(1,key),now);
    }
    final void key(MinecraftClient c,int code){ui.apply(c,event(1,code));ui.apply(c,event(2,code));}
    // Existing inspected HandledScreen coordinates, the same input path
    // as GameplayCraftingFixture.click. No direct slot or recipe writes.
    final void click(MinecraftClient c,int id,int button){
        if(!(c.currentScreen instanceof net.minecraft.client.gui.screen.ingame.HandledScreen<?> screen)||
                screen.getScreenHandler()!=c.player.currentScreenHandler)throw new IllegalStateException("Unowned scenario screen");
        var slot=screen.getScreenHandler().getSlot(id);
        var origin=(dev.minecome.hud.mixin.HudHandledScreenAccessor)screen;
        float x=(origin.minecome$originX()+slot.x+8f)/screen.width,y=(origin.minecome$originY()+slot.y+8f)/screen.height;
        clickAt(c,button,x,y);
    }
    final void clickAt(MinecraftClient c,int button,float x,float y){
        if(!(x>0&&x<1&&y>0&&y<1))throw new IllegalStateException("Control center outside screen");
        for(int kind=4;kind<=5;kind++)
            ui.apply(c,new HudInputProtocol.Event(++events,System.currentTimeMillis(),kind,button,x,y,0));
    }
    final void command(MinecraftClient c,String text){
        hold(c);movement.suspend(c);key(c,0xbf);
        if(!HudVanillaUiAdapter.chat(c.currentScreen))throw new IllegalStateException("No chat screen");
        text.codePoints().forEach(cp->ui.apply(c,event(9,cp)));
        if(!ui.chatText(c).equals("/"+text))throw new IllegalStateException("Command field differs");
        ui.apply(c,event(10,13));ui.apply(c,event(11,13));
        if(c.currentScreen!=null)throw new IllegalStateException("Command did not submit");
        commands.add("/"+text);
    }
    final void aim(MinecraftClient c,Vec3d target,boolean ground){
        var eye=c.player.getEyePos();var delta=target.subtract(eye);
        if(delta.length()<=0||delta.length()>4.5)throw new IllegalStateException("Target outside vanilla reach");
        blocks.aim(new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,delta.normalize(),4.5,true,
                ground?delta.length():-1,ground));
    }
    final void use(MinecraftClient c,Vec3d target,boolean ground){
        aim(c,target,ground);blocks.event(c,event(7,1));blocks.event(c,event(8,1));
    }

    GameplayBlocks.Aim renderAim(){return null;}
    final GameplayWorldRenderer.View view(){
        var c=MinecraftClient.getInstance();if(closing||finished||begun==0||c.player!=player)return null;
        var f=look(c).normalize();
        // A rider can be directly above the fixture target while dismounting.
        if(f.lengthSquared()<.99)return null;
        var axis=Math.abs(f.y)>.999999?new Vec3d(0,0,1):new Vec3d(0,1,0);
        return new GameplayWorldRenderer.View(c.player.getEyePos(),f,f.crossProduct(axis).crossProduct(f).normalize(),Math.toRadians(70));
    }
    final boolean image(String name){capture=name;return images.containsKey(name);}
    final String captureStage(){return closing||finished||capture==null||queued.contains(capture)?null:capture;}
    boolean acceptsImage(String name,JsonObject metadata){return true;}
    boolean acceptsPixels(String name,HudReadback.Completed frame){return true;}
    final void captured(HudReadback.Completed frame){
        String name=captureStage();if(name==null)return;
        var meta=JsonParser.parseString(frame.metadata()).getAsJsonObject();
        // The throwing scenario deliberately has no placed blocks so
        // the world depth capture isolates the flying item.
        boolean expectBlocks=!setup.mode().equals("throwing")&&!setup.mode().equals("rocket-life")&&!setup.mode().equals("scenery")&&!setup.mode().equals("air-wall")&&
                !setup.mode().equals("horse")&&!setup.mode().equals("horse-reopen")&&
                !setup.mode().equals("wolf")&&!setup.mode().equals("wolf-reopen")&&
                !(setup.mode().equals("chain-life")&&name.equals("returned"))&&
                !(setup.mode().equals("display")&&name.equals("outfit"))&&
                !(setup.mode().equals("volley-reopen")&&name.equals("landed"))&&
                !(this instanceof GameplayChainFixture&&(name.equals("cloud")||name.equals("clear")))&&
                !(setup.mode().equals("powered-tnt")&&(name.equals("clear")||name.equals("burning")))&&
                !(setup.mode().equals("creeper")&&(name.equals("chain")||name.equals("clear")));
        if(!meta.has("scenario_fixture_stage")||!meta.get("scenario_fixture_stage").getAsString().equals(name)||
                meta.get("frame_format").getAsInt()!=2||meta.get("world_block_pixels").getAsBoolean()!=expectBlocks||
                !meta.get("world_id").getAsString().equals(setup.save().id().toString())||!acceptsImage(name,meta)||!acceptsPixels(name,frame))return;
        if(shot.compareAndSet(null,new Shot(name,frame)))queued.add(name);
    }
    // Worker thread, immutable capture only. No client or server calls.
    void measure(String name,HudReadback.Completed frame,JsonObject image){}
    void publishServices(long sequence)throws Exception{}
    private void writeLoop(){
        long sequence=0;
        try{
            while(!closing){
                var next=shot.getAndSet(null);
                if(next!=null){
                    var image=GameplayWorkstationFiles.writeImage(setup.directory(),setup.mode(),next.name(),next.frame(),true);
                    if(image.get("hud_pixels").getAsInt()<1000)throw new IOException("Missing HUD pixels");
                    measure(next.name(),next.frame(),image);images.put(next.name(),image);
                }
                if(!connected){
                    GameplayWorkstationFiles.publishView(setup.directory(),setup.identity(),movement,++sequence,heading);
                    publishServices(sequence);
                }
                Thread.sleep(25);
            }
        }catch(Exception e){failure.compareAndSet(null,e.toString());}
    }
    private void release(MinecraftClient c){hold(c);movement.suspend(c);blocks.suspend(c);if(ui!=null)ui.releaseAndClose(c);}
    final void pass(MinecraftClient c){end(c,null);}
    private void end(MinecraftClient c,String error){
        if(finished)return;finished=true;
        if(error==null)error=failure.get();
        try{if(player!=null&&c.player==player)release(c);}catch(Exception e){error=e.toString();}
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_scenario_v1");
        j.addProperty("mode",setup.mode());j.addProperty("world_id",setup.save().id().toString());j.addProperty("player_id",String.valueOf(playerId));
        j.addProperty("result",error==null?"passed":"failed");j.addProperty("failure",error);j.addProperty("stage",stage);
        j.addProperty("actual_minecraft",true);j.addProperty("standalone_scripted",!connected);
        if(connected){
            j.addProperty("scripted_guest_input",true);j.addProperty("fixture_camera_writes_used",false);
        }
        j.addProperty("native_input_verified",false);j.addProperty("live_kcd_verified",false);
        j.addProperty("direct_command_api_used",false);j.addProperty("position_writes_used",false);
        j.addProperty("direct_world_inventory_entity_writes",injectedEntities()>0);
            j.addProperty("fixture_entities_spawned",injectedEntities());
        j.add("submitted_commands",commands);j.add("checks",checks);
        var frames=new JsonArray();for(String name:queued)if(images.containsKey(name))frames.add(images.get(name));
        j.add("images",frames);
        try{
            setup.save().verifyOwnership();
            Files.writeString(setup.directory().resolve("gameplay-scenario-fixture.json"),j.toString(),StandardOpenOption.CREATE_NEW);
        }catch(IOException e){j.addProperty("result","failed");j.addProperty("failure",e.toString());}
        setup.completion().accept(j);
    }
    @Override public final void close(){
        if(closing)return;closing=true;
        var c=MinecraftClient.getInstance();if(c.isOnThread()&&player!=null&&c.player==player&&!finished)release(c);
    }
}
