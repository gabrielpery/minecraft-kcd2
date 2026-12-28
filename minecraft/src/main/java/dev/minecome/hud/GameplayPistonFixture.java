package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayWorld;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** Vanilla placement faces west when looking east (Yarn 1.21.1+build.3
 * PistonBlock.getPlacementState). Power from above leaves the source
 * visible during extension. Only chat and hotbar/click edges make changes. */
public final class GameplayPistonFixture {
    private static final BlockPos NORMAL=new BlockPos(3,64,-1),STICKY=new BlockPos(3,64,1),EDGE=new BlockPos(-4,64,0);
    private static final List<String> STOCK=List.of("piston","sticky_piston","stone","redstone_block","cobblestone");
    private enum Stage { START, SUPPLY, BASE, STONE, SECOND, POWER, PUSHED, RETRACTED, EDGE, REFUSED, DONE }
    private enum Row { EMPTY, BASE, LOADED, PUSHED, RETRACTED }
    private static Map<BlockPos,String> expected(Row normal,Row sticky){
        var cells=new HashMap<BlockPos,String>();
        for(var base:List.of(NORMAL,STICKY)){
            boolean pull=base.equals(STICKY);
            Row row=pull?sticky:normal;
            if(row==Row.EMPTY)continue;
            boolean extended=row==Row.PUSHED;
            cells.put(base,"minecraft:"+(pull?"sticky_":"")+"piston[extended="+extended+",facing=west]");
            if(extended){
                cells.put(base.up(),"minecraft:redstone_block");
                cells.put(base.west(),"minecraft:piston_head[facing=west,short=false,type="+(pull?"sticky":"normal")+"]");
            }
            if(row!=Row.BASE)cells.put(base.west(extended||row==Row.RETRACTED&&!pull?2:1),"minecraft:stone");
            // Mark the outer stone with a different material to detect a
            // reversed overlapping copy, including after the sticky pull.
            if(pull&&row!=Row.BASE)cells.put(base.west(row==Row.LOADED?2:3),"minecraft:cobblestone");
        }
        return cells;
    }
    private static Map<BlockPos,String> read(World w){
        var cells=new HashMap<BlockPos,String>();
        for(var base:List.of(NORMAL,STICKY,EDGE))for(var pos:List.of(base,base.up(),base.west(),base.west(2),base.west(3))){
            var state=w.getBlockState(pos);
            if(!state.isAir())cells.put(pos,GameplayBlocks.stateName(state));
        }
        return Map.copyOf(cells);
    }
    private record State(long at,int tick,int slot,String item,Direction facing,Map<BlockPos,String> cells,
                         boolean normalPower,boolean stickyPower,boolean edgePower){
        JsonObject json(){
            var j=new JsonObject();j.addProperty("tick",tick);j.addProperty("slot",slot);j.addProperty("item",item);
            j.addProperty("normal_power",normalPower);j.addProperty("sticky_power",stickyPower);j.addProperty("edge_power",edgePower);
            var layout=new JsonArray();
            cells.forEach((p,name)->layout.add(p.getX()+","+p.getY()+","+p.getZ()+"="+name));
            j.add("layout",layout);return j;
        }
    }
    private record Sample(String name,HudReadback.Completed frame){}
    private final String mode;
    private final GameplayBlocks blocks;
    private final GameplayMovement movement;
    private final GameplayWorld save;
    private final HudInputProtocol.Identity identity;
    private final Path directory,witness;
    private final Consumer<JsonObject> completed;
    private final boolean resume;
    private final AtomicReference<State> observed=new AtomicReference<>();
    private final AtomicReference<String> failure=new AtomicReference<>();
    private final AtomicBoolean observing=new AtomicBoolean();
    private final AtomicReference<Sample> sample=new AtomicReference<>();
    private final Map<String,JsonObject> images=new ConcurrentHashMap<>();
    private final Set<String> queued=new LinkedHashSet<>();
    private final JsonArray commands=new JsonArray();
    private final JsonObject checks=new JsonObject();
    private MinecraftServer server;
    private Object world,player;
    private UUID playerId;
    private HudVanillaUiAdapter ui;
    private Vec3d aim;
    private volatile boolean closing,finished;
    private long begun,stageAt,events;
    private int lastTick=-1,movingTicks,models;
    private boolean sticky,ground;
    private Stage stage=Stage.START;
    private String capture;

    public GameplayPistonFixture(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,
            HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completed)throws IOException{
        if(!Set.of("piston","piston-resume").contains(mode)||!Boolean.getBoolean("minecome.gameplayWorldBlocks")||
                !Boolean.getBoolean("minecome.gameplayStandalone"))throw new IllegalArgumentException("Standalone piston fixture required");
        this.mode=mode;this.blocks=blocks;this.movement=movement;this.save=save;this.identity=identity;
        this.directory=directory.toRealPath();this.completed=completed;resume=mode.equals("piston-resume");
        save.verifyOwnership();witness=save.directory().resolve("minecome-piston-fixture.json");
        if(save.newlyCreated()==resume||Files.exists(this.directory.resolve("host-view.json"))||
                Files.exists(this.directory.resolve("gameplay-piston-fixture.json"))||
                (resume?!Files.isRegularFile(witness,LinkOption.NOFOLLOW_LINKS)||Files.size(witness)>4096:
                        Files.exists(witness,LinkOption.NOFOLLOW_LINKS)))throw new IOException("Wrong piston save or output directory");
        var worker=new Thread(this::writeLoop,"MineComePistonFixture");worker.setDaemon(true);worker.start();
    }
    private JsonObject witnessData(){
        var j=new JsonObject();j.addProperty("kind","minecome_piston_witness_v1");
        j.addProperty("world_id",save.id().toString());j.addProperty("player_id",playerId.toString());
        return j;
    }
    private void begin(MinecraftClient c)throws IOException{
        if(!c.isOnThread()||c.world==null||c.player==null||c.getServer()==null||!c.isIntegratedServerRunning()||
                !movement.surface().containsFeet(3.5,1.5,.3)||!movement.surface().containsFeet(3.5,-.5,.3))
            throw new IllegalStateException("Owned integrated piston terrain required");
        save.verifyOwnership();world=c.world;player=c.player;server=c.getServer();playerId=c.player.getUuid();
        ui=new HudVanillaUiAdapter(c,true,true);begun=stageAt=System.nanoTime();
    }
    private void owner(MinecraftClient c){
        if(!c.isOnThread()||c.world!=world||c.player!=player||c.getServer()!=server||!c.isIntegratedServerRunning())
            throw new IllegalStateException("Piston fixture owner changed");
    }
    public void beforeTick(MinecraftClient c){
        if(closing||finished||begun==0)return;
        try{owner(c);movement.authority(c,System.nanoTime(),true);refreshAim(c);}
        catch(Exception e){finish(c,e.toString(),observed.get());}
    }
    public GameplayWorldRenderer.View view(){
        var c=MinecraftClient.getInstance();if(begun==0||closing||finished||c.player!=player)return null;
        var eye=c.player.getEyePos();var f=new Vec3d(1.8,64.9,.65).subtract(eye).normalize();
        var right=f.crossProduct(new Vec3d(0,1,0)).normalize();
        return new GameplayWorldRenderer.View(eye,f,right.crossProduct(f).normalize(),Math.toRadians(78));
    }
    public GameplayBlocks.Aim renderAim(){return null;}
    public void tick(MinecraftClient c){
        if(closing||finished)return;
        try{
            if(failure.get()!=null)throw new IllegalStateException(failure.get());
            if(!movement.ready()||!blocks.ready())return;
            if(begun==0)begin(c);
            owner(c);long now=System.nanoTime();var s=observed.get();observe();
            if(now-begun>60_000_000_000L||now-stageAt>12_000_000_000L)
                throw new IllegalStateException("Piston timeout at "+stage+" "+blocks.evidence(c).get("last_result")+" "+s);
            if(blocks.ownedBlockStates(c).values().stream().anyMatch(v->v.isOf(Blocks.MOVING_PISTON)))movingTicks++;
            if(s==null||blocks.hasPendingAction()||s.tick()==lastTick||s.at()<stageAt||now<s.at()||now-s.at()>500_000_000L||
                    c.currentScreen!=null||!s.cells().equals(read(c.world))||!s.cells().keySet().equals(blocks.ownedBlocks())||
                    s.slot()!=c.player.getInventory().selectedSlot||s.facing()!=Direction.EAST||c.player.getHorizontalFacing()!=Direction.EAST||
                    !s.item().equals(Registries.ITEM.getId(c.player.getMainHandStack().getItem()).getPath()))return;
            lastTick=s.tick();advance(c,s);
        }catch(Exception e){finish(c,e.toString(),observed.get());}
    }
    private boolean ready(State s,Row row){
        return s.cells().equals(sticky?expected(Row.RETRACTED,row):expected(row,Row.EMPTY))&&
                s.normalPower()==(!sticky&&row==Row.PUSHED)&&s.stickyPower()==(sticky&&row==Row.PUSHED);
    }
    private boolean selected(MinecraftClient c,State s,int slot){
        if(s.slot()!=slot){key(c,'1'+slot);return false;}
        return s.item().equals(STOCK.get(slot));
    }
    private void next(Stage value){stage=value;stageAt=System.nanoTime();aim=null;capture=null;}
    private void advance(MinecraftClient c,State s)throws IOException{
        var base=sticky?STICKY:NORMAL;
        switch(stage){
            case START->{
                if(!resume){
                    if(!ready(s,Row.EMPTY))throw new IllegalStateException("Occupied build area "+s);
                    next(Stage.SUPPLY);
                }else{
                    if(!movement.evidence(c).get("resume_position_restored").getAsBoolean())return;
                    if(!JsonParser.parseString(Files.readString(witness)).equals(witnessData()))
                        throw new IllegalStateException("Piston player or save changed");
                    sticky=true;next(Stage.PUSHED);
                }
            }
            case SUPPLY->{
                int slot=commands.size();
                if(slot<STOCK.size())command(c,"item replace entity @s hotbar."+slot+" with minecraft:"+STOCK.get(slot));
                else next(Stage.BASE);
            }
            case BASE->{
                if(ready(s,Row.EMPTY)&&selected(c,s,sticky?1:0))
                    click(c,Stage.STONE,Vec3d.ofCenter(base).add(0,-.5,0),true,1);
            }
            case STONE->{
                if(ready(s,Row.BASE)&&selected(c,s,2))click(c,sticky?Stage.SECOND:Stage.POWER,Vec3d.ofCenter(base).add(-.5,0,0),false,1);
            }
            case SECOND->{
                var loaded=expected(Row.RETRACTED,Row.LOADED);
                loaded.remove(base.west(2));
                if(s.cells().equals(loaded)&&selected(c,s,4))click(c,Stage.POWER,Vec3d.ofCenter(base.west()).add(-.5,0,0),false,1);
            }
            case POWER->{
                if(ready(s,Row.LOADED)&&selected(c,s,3))click(c,Stage.PUSHED,Vec3d.ofCenter(base).add(0,.5,0),false,1);
            }
            case PUSHED->{
                if(!ready(s,Row.PUSHED)||!selected(c,s,3)||!image(resume?"reloaded":sticky?"sticky_push":"normal_push",s))return;
                if(sticky&&!resume){
                    save.verifyOwnership();Files.writeString(witness,witnessData().toString(),StandardOpenOption.CREATE_NEW);
                    next(Stage.DONE);finish(c,null,s);
                }else click(c,Stage.RETRACTED,Vec3d.ofCenter(base.up()),false,0);
            }
            case RETRACTED->{
                if(!ready(s,Row.RETRACTED))return;
                if(!sticky||!checks.has("sticky_pull")){
                    if(!image(sticky?"sticky_pull":"normal_release",s))return;
                }
                if(sticky){
                    if(!checks.has("sticky_pull")||!selected(c,s,0))return;
                    click(c,Stage.EDGE,Vec3d.ofCenter(EDGE).add(0,-.5,0),true,1);
                }
                else{sticky=true;next(Stage.BASE);}
            }
            case EDGE,REFUSED->{
                var guarded=expected(Row.RETRACTED,Row.RETRACTED);
                guarded.put(EDGE,"minecraft:piston[extended=false,facing=west]");
                if(stage==Stage.REFUSED)guarded.put(EDGE.up(),"minecraft:redstone_block");
                if(!s.cells().equals(guarded)||!selected(c,s,3))return;
                if(stage==Stage.EDGE)click(c,Stage.REFUSED,Vec3d.ofCenter(EDGE).add(0,.5,0),false,1);
                else if(s.edgePower()&&blocks.evidence(c).get("piston_refusals").getAsInt()>0&&
                    System.nanoTime()-stageAt>350_000_000L){
                    next(Stage.DONE);finish(c,null,s);
                }
            }
            case DONE->throw new IllegalStateException("Late piston tick");
        }
    }
    private void observe(){
        if(!observing.compareAndSet(false,true))return;
        server.execute(()->{
            try{
                if(closing||finished)return;
                var p=server.getPlayerManager().getPlayer(playerId);var w=server.getOverworld();
                if(!server.isOnThread()||p==null||p.getWorld()!=w||p.currentScreenHandler!=p.playerScreenHandler||
                        !p.interactionManager.getGameMode().getName().equals("creative")||!save.saveName().equals(server.getSaveProperties().getLevelName()))
                    throw new IllegalStateException("Piston server owner or game mode changed");
                int tick=server.getTicks();var prior=observed.get();if(prior!=null&&prior.tick()==tick)return;
                observed.set(new State(System.nanoTime(),tick,p.getInventory().selectedSlot,Registries.ITEM.getId(p.getMainHandStack().getItem()).getPath(),
                        p.getHorizontalFacing(),read(w),w.isReceivingRedstonePower(NORMAL),w.isReceivingRedstonePower(STICKY),w.isReceivingRedstonePower(EDGE)));
            }catch(Exception e){failure.compareAndSet(null,e.toString());}finally{observing.set(false);}
        });
    }
    private void refreshAim(MinecraftClient c){
        if(aim==null||c.currentScreen!=null)return;
        var eye=c.player.getEyePos();var delta=aim.subtract(eye);
        if(delta.length()<=0||delta.length()>4.5)throw new IllegalStateException("Piston target outside reach");
        blocks.aim(new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,delta.normalize(),4.5,true,ground?delta.length():-1,ground));
    }
    private void click(MinecraftClient c,Stage value,Vec3d target,boolean terrain,int button){
        next(value);aim=target;ground=terrain;refreshAim(c);blocks.event(c,event(7,button));blocks.event(c,event(8,button));
    }
    private HudInputProtocol.Event event(int kind,int code){return new HudInputProtocol.Event(++events,System.currentTimeMillis(),kind,code,0,0,0);}
    private void key(MinecraftClient c,int code){ui.apply(c,event(1,code));ui.apply(c,event(2,code));}
    private void command(MinecraftClient c,String text){
        movement.suspend(c);key(c,0xbf);
        if(!HudVanillaUiAdapter.chat(c.currentScreen))throw new IllegalStateException("No chat screen");
        text.codePoints().forEach(cp->ui.apply(c,event(9,cp)));
        if(!ui.chatText(c).equals("/"+text))throw new IllegalStateException("Piston setup command differs");
        ui.apply(c,event(10,13));ui.apply(c,event(11,13));
        if(c.currentScreen!=null)throw new IllegalStateException("Piston command did not submit");
        commands.add("/"+text);
    }
    private boolean image(String name,State s){
        capture=name;models=s.cells().size();
        if(!images.containsKey(name))return false;
        checks.add(name,s.json());return true;
    }
    public String captureStage(){return closing||finished||capture==null||queued.contains(capture)?null:capture;}
    public void captured(HudReadback.Completed frame){
        var name=captureStage();if(name==null)return;
        var meta=JsonParser.parseString(frame.metadata()).getAsJsonObject();
        if(!meta.has("piston_fixture_stage")||!meta.get("piston_fixture_stage").getAsString().equals(name)||
                !meta.get("screen_kind").getAsString().equals("none")||meta.get("screen").getAsInt()!=0||
                meta.get("frame_format").getAsInt()!=2||meta.get("rendered_world_blocks").getAsInt()!=models)return;
        queued.add(name);sample.set(new Sample(name,frame));
    }
    private void writeLoop(){
        long sequence=0;
        try{
            while(!closing){
                var shot=sample.getAndSet(null);
                if(shot!=null){
                    var f=shot.frame();var image=GameplayWorkstationFiles.writeImage(directory,"piston",shot.name(),f,true);
                    int plane=HudPixels.byteSize(f.width(),f.height()),withDepth=0;var layers=f.layersBottomUp();
                    var raw=ByteBuffer.wrap(layers).order(ByteOrder.LITTLE_ENDIAN);
                    for(int i=0;i<plane;i+=4){
                        float d=raw.getFloat(2*plane+i);
                        if(!Float.isFinite(d)||d<0||d>1)throw new IOException("Invalid piston depth");
                        if((layers[plane+i+3]&255)>8&&d>0&&d<1)withDepth++;
                    }
                    if(withDepth<100||image.get("hud_pixels").getAsInt()<1000)throw new IOException("Missing piston pixels");
                    image.addProperty("world_with_depth_pixels",withDepth);image.addProperty("depth_finite_unit_range",true);
                    images.put(shot.name(),image);
                }
                GameplayWorkstationFiles.publishView(directory,identity,movement,++sequence,new Vec3d(1,0,0));
                Thread.sleep(25);
            }
        }catch(Exception e){failure.compareAndSet(null,e.toString());}
    }
    private void release(MinecraftClient c){movement.suspend(c);blocks.suspend(c);if(ui!=null)ui.releaseAndClose(c);}
    private void finish(MinecraftClient c,String error,State s){
        if(finished)return;finished=true;
        try{release(c);}catch(Exception e){error=e.toString();}
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_piston_fixture_v1");
        j.addProperty("mode",mode);j.addProperty("world_id",save.id().toString());j.addProperty("player_id",String.valueOf(playerId));
        j.addProperty("result",error==null?"passed":"failed");j.addProperty("failure",error);j.addProperty("stage",stage.name());
        j.addProperty("actual_minecraft",true);j.addProperty("standalone_scripted",true);
        j.addProperty("native_input_verified",false);j.addProperty("live_kcd_verified",false);
        j.addProperty("direct_command_api_used",false);j.addProperty("position_writes_used",false);
        j.addProperty("direct_world_inventory_entity_writes",false);j.addProperty("resume_verified",error==null&&resume);
        j.addProperty("render_pixels_verified",error==null);j.addProperty("moving_client_ticks",movingTicks);
        j.add("submitted_commands",commands);j.add("checks",checks);
        if(s!=null)j.add("final_state",s.json());
        var frames=new JsonArray();for(String name:queued)if(images.containsKey(name))frames.add(images.get(name));
        j.add("images",frames);
        try{
            save.verifyOwnership();Files.writeString(directory.resolve("gameplay-piston-fixture.json"),j.toString(),StandardOpenOption.CREATE_NEW);
        }catch(IOException e){j.addProperty("result","failed");j.addProperty("failure",e.toString());}
        completed.accept(j);
    }
    public void close(){
        if(closing)return;closing=true;
        var c=MinecraftClient.getInstance();if(c.isOnThread()&&c.player==player&&!finished)release(c);
    }
}
