package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayWorld;
import dev.minecome.terrain.GameplayMovement;
import dev.minecome.hud.mixin.HudHandledScreenAccessor;
import net.minecraft.block.entity.ComparatorBlockEntity;
import net.minecraft.block.entity.HopperBlockEntity;
import net.minecraft.client.gui.screen.ingame.HopperScreen;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.HopperScreenHandler;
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

/** Inspected Yarn 1.21.1+build.3 AbstractRedstoneGateBlock.getPlacementState
 * (0..20) faces the input. ComparatorBlock.getPower (9..55) reads the
 * adjacent inventory, and getOutputLevel (0..25) reads its block entity.
 * The comparator faces west and the lamp is to its east. A downward
 * hopper over stone keeps exactly one of five slots full through reload. */
public final class GameplayComparatorFixture {
    private static final BlockPos GATE=new BlockPos(2,65,-3),LAMP=GATE.east(),HOPPER=GATE.west();
    private static final List<BlockPos> ROW=List.of(LAMP.down(),GATE.down(),HOPPER.down(),LAMP,GATE,HOPPER);
    private static final List<String> STOCK=List.of("stone","redstone_lamp","comparator","hopper","diamond 64");
    private enum Stage { START, SUPPLY, BUILD, EMPTY, OPEN, PICKUP, TRANSFER, COMPARE, SUBTRACT, RELOADED, OFF, DONE }
    private static Map<BlockPos,String> expected(int count,boolean powered,String mode){
        var cells=new HashMap<BlockPos,String>();
        for(var pos:ROW.subList(0,count)){
            String state=pos.equals(LAMP)?"minecraft:redstone_lamp[lit="+powered+"]":
                pos.equals(GATE)?"minecraft:comparator[facing=west,mode="+mode+",powered="+powered+"]":
                pos.equals(HOPPER)?"minecraft:hopper[enabled=true,facing=down]":"minecraft:stone";
            cells.put(pos,state);
        }
        return cells;
    }
    private static Map<BlockPos,String> read(World w){
        var cells=new HashMap<BlockPos,String>();
        for(var pos:ROW){
            var state=w.getBlockState(pos);
            if(!state.isAir())cells.put(pos,GameplayBlocks.stateName(state));
        }
        return Map.copyOf(cells);
    }
    private record State(long at,int tick,int slot,String item,Direction facing,Map<BlockPos,String> cells,
                         int menu,int cursor,int held,int input,int output,boolean lampPower){
        JsonObject json(){
            var j=new JsonObject();j.addProperty("tick",tick);j.addProperty("slot",slot);j.addProperty("item",item);
            j.addProperty("handler",menu);j.addProperty("cursor",cursor);j.addProperty("diamonds",held);
            j.addProperty("hopper_diamonds",input);j.addProperty("signal",output);j.addProperty("lamp_power",lampPower);
            var layout=new JsonArray();
            cells.forEach((p,name)->layout.add(p.getX()+","+p.getY()+","+p.getZ()+"="+name));
            j.add("layout",layout);return j;
        }
        boolean ready(boolean full,String mode){
            return menu==0&&slot==8&&item.equals("air")&&cursor==0&&held==(full?0:64)&&input==(full?64:0)&&
                    output==(full?3:0)&&lampPower==full&&cells.equals(expected(6,full,mode));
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
    private int lastTick=-1,placed,clicks,models;
    private boolean ground;
    private Stage stage=Stage.START;
    private String capture;

    public GameplayComparatorFixture(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,
            HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completed)throws IOException{
        if(!Set.of("comparator","comparator-resume").contains(mode)||!Boolean.getBoolean("minecome.gameplayWorldBlocks")||
                !Boolean.getBoolean("minecome.gameplayStandalone"))throw new IllegalArgumentException("Standalone comparator fixture required");
        this.mode=mode;this.blocks=blocks;this.movement=movement;this.save=save;this.identity=identity;
        this.directory=directory.toRealPath();this.completed=completed;resume=mode.equals("comparator-resume");
        save.verifyOwnership();witness=save.directory().resolve("minecome-comparator-fixture.json");
        if(save.newlyCreated()==resume||Files.exists(this.directory.resolve("host-view.json"))||
                Files.exists(this.directory.resolve("gameplay-comparator-fixture.json"))||
                (resume?!Files.isRegularFile(witness,LinkOption.NOFOLLOW_LINKS)||Files.size(witness)>4096:
                        Files.exists(witness,LinkOption.NOFOLLOW_LINKS)))throw new IOException("Wrong comparator save or output directory");
        var worker=new Thread(this::writeLoop,"MineComeComparatorFixture");worker.setDaemon(true);worker.start();
    }
    private JsonObject witnessData(){
        var j=new JsonObject();j.addProperty("kind","minecome_comparator_witness_v1");
        j.addProperty("world_id",save.id().toString());j.addProperty("player_id",playerId.toString());
        return j;
    }
    private void begin(MinecraftClient c)throws IOException{
        if(!c.isOnThread()||c.world==null||c.player==null||c.getServer()==null||!c.isIntegratedServerRunning()||
                !movement.surface().containsFeet(3.5,-2.5,.3)||!movement.surface().containsFeet(1.5,-2.5,.3))
            throw new IllegalStateException("Owned integrated comparator terrain required");
        save.verifyOwnership();world=c.world;player=c.player;server=c.getServer();playerId=c.player.getUuid();
        ui=new HudVanillaUiAdapter(c,true,true);begun=stageAt=System.nanoTime();
    }
    private void owner(MinecraftClient c){
        if(!c.isOnThread()||c.world!=world||c.player!=player||c.getServer()!=server||!c.isIntegratedServerRunning())
            throw new IllegalStateException("Comparator fixture owner changed");
    }
    public void beforeTick(MinecraftClient c){
        if(closing||finished||begun==0)return;
        try{owner(c);movement.authority(c,System.nanoTime(),true);refreshAim(c);}
        catch(Exception e){finish(c,e.toString(),observed.get());}
    }
    public GameplayWorldRenderer.View view(){
        var c=MinecraftClient.getInstance();if(begun==0||closing||finished||c.player!=player)return null;
        var eye=c.player.getEyePos();var f=new Vec3d(2.5,65.18,-2.45).subtract(eye).normalize();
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
                throw new IllegalStateException("Comparator timeout at "+stage+" "+blocks.evidence(c).get("last_result")+" "+s);

            if(s==null||blocks.hasPendingAction()||s.tick()==lastTick||s.at()<stageAt||now<s.at()||now-s.at()>500_000_000L||
                    (s.menu()==0&&c.currentScreen!=null)||!s.cells().equals(read(c.world))||!s.cells().keySet().equals(blocks.ownedBlocks())||
                    s.slot()!=c.player.getInventory().selectedSlot||s.facing()!=Direction.EAST||c.player.getHorizontalFacing()!=Direction.EAST||
                    !s.item().equals(Registries.ITEM.getId(c.player.getMainHandStack().getItem()).getPath())||
                    s.held()!=c.player.getInventory().count(Items.DIAMOND))return;
            lastTick=s.tick();advance(c,s);
        }catch(Exception e){finish(c,e.toString(),observed.get());}
    }
    private boolean selected(MinecraftClient c,State s,int slot){
        if(s.slot()!=slot){key(c,'1'+slot);return false;}
        return s.item().equals(slot==8?"air":STOCK.get(slot));
    }
    private void next(Stage value){stage=value;stageAt=System.nanoTime();aim=null;capture=null;}
    private void advance(MinecraftClient c,State s)throws IOException{
        switch(stage){
            case START->{
                if(!resume){
                    if(!s.cells().isEmpty()||s.held()!=0||s.menu()!=0)throw new IllegalStateException("Occupied build or inventory "+s);
                    next(Stage.SUPPLY);
                }else{
                    if(!movement.evidence(c).get("resume_position_restored").getAsBoolean())return;
                    if(!JsonParser.parseString(Files.readString(witness)).equals(witnessData()))
                        throw new IllegalStateException("Comparator player or save changed");
                    if(selected(c,s,8))next(Stage.RELOADED);
                }
            }
            case SUPPLY->{
                int slot=commands.size();
                if(slot<STOCK.size())command(c,"item replace entity @s hotbar."+slot+" with minecraft:"+STOCK.get(slot));
                else next(Stage.BUILD);
            }
            case BUILD->{
                if(s.held()!=64||!s.cells().equals(expected(placed,false,"compare")))return;
                if(placed==ROW.size()){
                    if(selected(c,s,8))next(Stage.EMPTY);
                    return;
                }
                if(!selected(c,s,Math.max(0,placed-2)))return;
                var target=ROW.get(placed++);
                // Aim inside the near corner, keeping even the far support within 4.5 m.
                use(c,Stage.BUILD,new Vec3d(target.getX()+.24,target.getY(),target.getZ()+.8),target.getY()==64);
            }
            case EMPTY,RELOADED->{
                if(s.ready(resume,resume?"subtract":"compare")&&image(resume?"reloaded":"empty",s))
                    use(c,Stage.OPEN,Vec3d.ofCenter(HOPPER).add(0,.25,0),false);
            }
            case OPEN->{
                if(!menuReady(c,s)||s.cursor()!=0||s.input()!=(resume?64:0)||s.held()!=(resume?0:64))return;
                slot(c,resume?0:stockSlot(c));next(Stage.PICKUP);
            }
            case PICKUP->{
                if(!menuReady(c,s)||s.cursor()!=64||s.held()!=0||s.input()!=0)return;
                slot(c,resume?stockSlot(c):0);next(Stage.TRANSFER);
            }
            case TRANSFER->{
                if(!menuReady(c,s)||s.cursor()!=0||s.input()!=(resume?0:64)||s.held()!=(resume?64:0))return;
                key(c,'E');next(resume?Stage.OFF:Stage.COMPARE);
            }
            case COMPARE->{
                if(!s.ready(true,"compare")||!image("powered",s))return;
                // Exposed corner visible beside the hopper. Empty hand prevents placement.
                use(c,Stage.SUBTRACT,new Vec3d(2.82,65.06,-2.12),false);
            }
            case SUBTRACT,OFF->{
                if(!s.ready(!resume,"subtract")||!image(resume?"off":"subtract",s))return;
                if(!resume){save.verifyOwnership();Files.writeString(witness,witnessData().toString(),StandardOpenOption.CREATE_NEW);}
                next(Stage.DONE);finish(c,null,s);
            }
            case DONE->throw new IllegalStateException("Late comparator tick");
        }
    }
    private void observe(){
        if(!observing.compareAndSet(false,true))return;
        server.execute(()->{
            try{
                if(closing||finished)return;
                var p=server.getPlayerManager().getPlayer(playerId);var w=server.getOverworld();
                if(!server.isOnThread()||p==null||p.getWorld()!=w||!p.getUuid().equals(playerId)||
                        !p.interactionManager.getGameMode().getName().equals("creative")||!save.saveName().equals(server.getSaveProperties().getLevelName()))
                    throw new IllegalStateException("Comparator server owner or game mode changed");
                int tick=server.getTicks();var prior=observed.get();if(prior!=null&&prior.tick()==tick)return;
                var inventory=(HopperBlockEntity)w.getBlockEntity(HOPPER);
                var h=p.currentScreenHandler;
                if(h!=p.playerScreenHandler){
                    if(!(h instanceof HopperScreenHandler)||inventory==null||h.syncId<=0||h.slots.size()!=41)
                        throw new IllegalStateException("Unexpected comparator screen");
                    for(int i=0;i<5;i++)if(h.getSlot(i).inventory!=inventory||h.getSlot(i).getIndex()!=i)
                        throw new IllegalStateException("Screen does not match placed hopper");
                }
                int signal=w.getBlockEntity(GATE) instanceof ComparatorBlockEntity gate&&!gate.isRemoved()?gate.getOutputSignal():-1;
                observed.set(new State(System.nanoTime(),tick,p.getInventory().selectedSlot,Registries.ITEM.getId(p.getMainHandStack().getItem()).getPath(),
                        p.getHorizontalFacing(),read(w),h==p.playerScreenHandler?0:h.syncId,gems(h.getCursorStack()),
                        p.getInventory().count(Items.DIAMOND),inventory==null?-1:contents(inventory),signal,w.isReceivingRedstonePower(LAMP)));
            }catch(Exception e){failure.compareAndSet(null,e.toString());}finally{observing.set(false);}
        });
    }
    private static boolean menuReady(MinecraftClient c,State s){
        var h=c.player.currentScreenHandler;
        return s.menu()>0&&c.currentScreen instanceof HopperScreen screen&&screen.getScreenHandler()==h&&
                h.syncId==s.menu()&&h.slots.size()==41&&gems(h.getCursorStack())==s.cursor()&&contents(h.getSlot(0).inventory)==s.input();
    }
    private static int stockSlot(MinecraftClient c){
        return c.player.currentScreenHandler.slots.stream().filter(slot->slot.inventory==c.player.getInventory()&&
                slot.getIndex()==4).findFirst().orElseThrow().id;
    }
    private static int gems(ItemStack stack){
        if(!stack.isEmpty()&&!stack.isOf(Items.DIAMOND))throw new IllegalStateException("Unexpected hopper stack "+stack);
        return stack.getCount();
    }
    private static int contents(Inventory inv){
        for(int i=1;i<inv.size();i++)if(!inv.getStack(i).isEmpty())throw new IllegalStateException("Unexpected occupied slot "+i);
        return gems(inv.getStack(0));
    }
    private void slot(MinecraftClient c,int id){
        var screen=c.currentScreen;var origin=(HudHandledScreenAccessor)screen;
        var slot=c.player.currentScreenHandler.getSlot(id);
        float x=(origin.minecome$originX()+slot.x+8f)/screen.width,y=(origin.minecome$originY()+slot.y+8f)/screen.height;
        if(x<=0||x>=1||y<=0||y>=1)throw new IllegalStateException("Hopper slot outside current screen");
        for(int kind:new int[]{4,5})ui.apply(c,new HudInputProtocol.Event(++events,System.currentTimeMillis(),kind,0,x,y,0));
        clicks++;
    }
    private void refreshAim(MinecraftClient c){
        if(aim==null||c.currentScreen!=null)return;
        var eye=c.player.getEyePos();var delta=aim.subtract(eye);
        if(delta.length()<=0||delta.length()>4.5)throw new IllegalStateException("Comparator target outside reach");
        blocks.aim(new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,delta.normalize(),4.5,true,ground?delta.length():-1,ground));
    }
    private void use(MinecraftClient c,Stage value,Vec3d target,boolean terrain){
        next(value);aim=target;ground=terrain;refreshAim(c);blocks.event(c,event(7,1));blocks.event(c,event(8,1));
    }
    private HudInputProtocol.Event event(int kind,int code){return new HudInputProtocol.Event(++events,System.currentTimeMillis(),kind,code,0,0,0);}
    private void key(MinecraftClient c,int code){ui.apply(c,event(1,code));ui.apply(c,event(2,code));}
    private void command(MinecraftClient c,String text){
        movement.suspend(c);key(c,0xbf);
        if(!HudVanillaUiAdapter.chat(c.currentScreen))throw new IllegalStateException("No chat screen");
        text.codePoints().forEach(cp->ui.apply(c,event(9,cp)));
        if(!ui.chatText(c).equals("/"+text))throw new IllegalStateException("Comparator setup command differs");
        ui.apply(c,event(10,13));ui.apply(c,event(11,13));
        if(c.currentScreen!=null)throw new IllegalStateException("Comparator command did not submit");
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
        if(!meta.has("comparator_fixture_stage")||!meta.get("comparator_fixture_stage").getAsString().equals(name)||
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
                    var f=shot.frame();var image=GameplayWorkstationFiles.writeImage(directory,"comparator",shot.name(),f,true);
                    int plane=HudPixels.byteSize(f.width(),f.height()),withDepth=0;var layers=f.layersBottomUp();
                    var raw=ByteBuffer.wrap(layers).order(ByteOrder.LITTLE_ENDIAN);
                    for(int i=0;i<plane;i+=4){
                        float d=raw.getFloat(2*plane+i);
                        if(!Float.isFinite(d)||d<0||d>1)throw new IOException("Invalid comparator depth");
                        if((layers[plane+i+3]&255)>8&&d>0&&d<1)withDepth++;
                    }
                    if(withDepth<100||image.get("hud_pixels").getAsInt()<1000)throw new IOException("Missing comparator pixels");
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
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_comparator_fixture_v1");
        j.addProperty("mode",mode);j.addProperty("world_id",save.id().toString());j.addProperty("player_id",String.valueOf(playerId));
        j.addProperty("result",error==null?"passed":"failed");j.addProperty("failure",error);j.addProperty("stage",stage.name());
        j.addProperty("actual_minecraft",true);j.addProperty("standalone_scripted",true);
        j.addProperty("native_input_verified",false);j.addProperty("live_kcd_verified",false);
        j.addProperty("direct_command_api_used",false);j.addProperty("position_writes_used",false);
        j.addProperty("direct_world_inventory_entity_writes",false);j.addProperty("resume_verified",error==null&&resume);
        j.addProperty("render_pixels_verified",error==null);j.addProperty("slot_clicks",clicks);
        j.add("submitted_commands",commands);j.add("checks",checks);
        if(s!=null)j.add("final_state",s.json());
        var frames=new JsonArray();for(String name:queued)if(images.containsKey(name))frames.add(images.get(name));
        j.add("images",frames);
        try{
            save.verifyOwnership();Files.writeString(directory.resolve("gameplay-comparator-fixture.json"),j.toString(),StandardOpenOption.CREATE_NEW);
        }catch(IOException e){j.addProperty("result","failed");j.addProperty("failure",e.toString());}
        completed.accept(j);
    }
    public void close(){
        if(closing)return;closing=true;
        var c=MinecraftClient.getInstance();if(c.isOnThread()&&c.player==player&&!finished)release(c);
    }
}
