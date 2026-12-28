package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayWorld;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.ItemEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameRules;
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

/** Isolated Survival tool interactions. Supply items and pause random ticks through
 * chat so oxidation and bare farmland cannot race a checkpoint. Every placement,
 * tool use and mining action goes through the normal gameplay controller. */
public final class GameplayToolsFixture {
    private static final BlockPos LOG=new BlockPos(2,64,0),SOIL=LOG.south(),COPPER=LOG.north();
    private static final Vec3d WOOD=Vec3d.ofCenter(LOG),METAL=Vec3d.ofCenter(COPPER),TOP=Vec3d.ofCenter(SOIL).add(0,.5,0);
    private static final List<String> SETUP=List.of("gamemode survival","gamerule randomTickSpeed 0",
            "item replace entity @s hotbar.0 with minecraft:dirt",
            "item replace entity @s hotbar.1 with minecraft:oak_log",
            "item replace entity @s hotbar.2 with minecraft:iron_axe",
            "item replace entity @s hotbar.3 with minecraft:oxidized_copper",
            "item replace entity @s hotbar.4 with minecraft:honeycomb 2",
            "item replace entity @s hotbar.5 with minecraft:iron_shovel",
            "item replace entity @s hotbar.6 with minecraft:iron_hoe");
    private static final List<Item> SLOTS=List.of(Items.DIRT,Items.OAK_LOG,Items.IRON_AXE,Items.OXIDIZED_COPPER,
            Items.HONEYCOMB,Items.IRON_SHOVEL,Items.IRON_HOE);
    private static final String AIR="minecraft:air",DIRT="minecraft:dirt",PATH="minecraft:dirt_path",
            FIELD="minecraft:farmland[moisture=0]",OAK="minecraft:oak_log[axis=z]",BARE="minecraft:stripped_oak_log[axis=z]",
            GREEN="minecraft:oxidized_copper",WAXED="minecraft:waxed_oxidized_copper",WEATHERED="minecraft:weathered_copper",
            SEALED="minecraft:waxed_weathered_copper";
    private record Plot(String soil,String wood,String copper){
        static final Plot EMPTY=new Plot(AIR,AIR,AIR);
        static Plot read(World w){
            if(!w.getBlockState(SOIL.up()).isAir())throw new IllegalStateException("Blocked path headroom");
            return new Plot(GameplayBlocks.stateName(w.getBlockState(SOIL)),GameplayBlocks.stateName(w.getBlockState(LOG)),
                    GameplayBlocks.stateName(w.getBlockState(COPPER)));
        }
        Set<BlockPos> cells(){
            var cells=new HashSet<BlockPos>();
            if(!soil.equals(AIR))cells.add(SOIL);
            if(!wood.equals(AIR))cells.add(LOG);
            if(!copper.equals(AIR))cells.add(COPPER);
            return cells;
        }
    }
    private record Stock(int dirt,int logs,int copper,int honey,int axe,int shovel,int hoe){
        static final Stock EMPTY=new Stock(0,0,0,0,-1,-1,-1),INITIAL=new Stock(1,1,1,2,0,0,0);
        private static int wear(Inventory inv,int slot){
            var tool=SLOTS.get(slot);int count=inv.count(tool);
            if(count==0)return -1;
            if(count!=1||!inv.getStack(slot).isOf(tool))throw new IllegalStateException("Unexpected tool in slot "+slot);
            return inv.getStack(slot).getDamage();
        }
        static Stock read(Inventory inv){
            return new Stock(inv.count(Items.DIRT),inv.count(Items.OAK_LOG),inv.count(Items.OXIDIZED_COPPER),
                    inv.count(Items.HONEYCOMB),wear(inv,2),wear(inv,5),wear(inv,6));
        }
    }
    private enum Action {GROUND,USE,MINE}
    private record Step(String name,int slot,Vec3d target,Action action,Plot plot,Stock stock,boolean capture){}
    private static final List<Step> USE=List.of(
            new Step("dirt",0,TOP.add(0,-1,0),Action.GROUND,new Plot(DIRT,AIR,AIR),new Stock(0,1,1,2,0,0,0),false),
            // Click the north face of the dirt. Vanilla must place the log
            // horizontally, which catches stripping that resets its axis to Y.
            new Step("log",1,WOOD.add(0,0,.5),Action.USE,new Plot(DIRT,OAK,AIR),new Stock(0,0,1,2,0,0,0),true),
            new Step("stripped",2,WOOD,Action.USE,new Plot(DIRT,BARE,AIR),new Stock(0,0,1,2,1,0,0),true),
            new Step("copper",3,METAL.add(0,-.5,0),Action.GROUND,new Plot(DIRT,BARE,GREEN),new Stock(0,0,0,2,1,0,0),false),
            new Step("waxed",4,METAL,Action.USE,new Plot(DIRT,BARE,WAXED),new Stock(0,0,0,1,1,0,0),true),
            new Step("unwaxed",2,METAL,Action.USE,new Plot(DIRT,BARE,GREEN),new Stock(0,0,0,1,2,0,0),false),
            new Step("scraped",2,METAL,Action.USE,new Plot(DIRT,BARE,WEATHERED),new Stock(0,0,0,1,3,0,0),true),
            new Step("sealed",4,METAL,Action.USE,new Plot(DIRT,BARE,SEALED),new Stock(0,0,0,0,3,0,0),false),
            new Step("path",5,TOP,Action.USE,new Plot(PATH,BARE,SEALED),new Stock(0,0,0,0,3,1,0),true));
    private static final List<Step> RESUME=List.of(
            new Step("tilled",6,TOP.add(0,-1.0/16,0),Action.USE,new Plot(FIELD,BARE,SEALED),new Stock(0,0,0,0,3,1,1),true),
            new Step("mined",2,WOOD,Action.MINE,new Plot(FIELD,AIR,SEALED),new Stock(0,0,0,0,4,1,1),true));
    private record State(long at,int tick,String mode,int speed,int slot,Stock held,Plot plot,int collected,int loose){
        boolean matches(Plot expected,Stock stock,int drops){
            return mode.equals("survival")&&speed==0&&plot.equals(expected)&&held.equals(stock)&&collected+loose==drops;
        }
        JsonObject json(){
            var j=new JsonObject();j.addProperty("tick",tick);j.addProperty("mode",mode);j.addProperty("slot",slot);
            j.addProperty("random_tick_speed",speed);j.addProperty("soil",plot.soil());j.addProperty("wood",plot.wood());
            j.addProperty("copper",plot.copper());j.addProperty("dirt",held.dirt());j.addProperty("oak_logs",held.logs());
            j.addProperty("oxidized_copper",held.copper());j.addProperty("honeycomb",held.honey());
            j.addProperty("axe_damage",held.axe());j.addProperty("shovel_damage",held.shovel());j.addProperty("hoe_damage",held.hoe());
            j.addProperty("collected_stripped_logs",collected);j.addProperty("dropped_stripped_logs",loose);return j;
        }
    }
    private enum Stage {START,SETUP,SELECT,ACT,MINING,CHECK,SAVE,DONE}
    private record Sample(String name,HudReadback.Completed frame){}
    private final String mode;
    private final boolean resume;
    private final List<Step> steps;
    private final GameplayBlocks blocks;
    private final GameplayMovement movement;
    private final GameplayWorld save;
    private final HudInputProtocol.Identity identity;
    private final Path directory,witness;
    private final Consumer<JsonObject> completed;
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
    private volatile boolean closing,finished;
    private long begun,stageAt,events;
    private int lastTick=-1,index,captureBlocks;
    private Stage stage=Stage.START;
    private String capture;

    public GameplayToolsFixture(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,
            HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completed)throws IOException{
        if(!Set.of("tools-use","tools-resume").contains(mode)||!Boolean.getBoolean("minecome.gameplayWorldBlocks")||
                !Boolean.getBoolean("minecome.gameplayStandalone"))throw new IllegalArgumentException("Standalone tools fixture required");
        this.mode=mode;this.blocks=blocks;this.movement=movement;this.save=save;this.identity=identity;
        this.directory=directory.toRealPath();this.completed=completed;resume=mode.equals("tools-resume");steps=resume?RESUME:USE;
        save.verifyOwnership();witness=save.directory().resolve("minecome-tools-fixture.json");
        if(save.newlyCreated()==resume||Files.exists(this.directory.resolve("host-view.json"))||
                Files.exists(this.directory.resolve("gameplay-tools-fixture.json"))||
                (resume?!Files.isRegularFile(witness,LinkOption.NOFOLLOW_LINKS)||Files.size(witness)>4096:
                        Files.exists(witness,LinkOption.NOFOLLOW_LINKS)))throw new IOException("Wrong tools save or output directory");
        var worker=new Thread(this::writeLoop,"MineComeToolsFixture");worker.setDaemon(true);worker.start();
    }
    private JsonObject witnessData(State s){
        var j=s.json();j.remove("tick");j.remove("slot");j.addProperty("kind","minecome_tools_witness_v1");
        j.addProperty("world_id",save.id().toString());j.addProperty("player_id",playerId.toString());return j;
    }
    private void begin(MinecraftClient c)throws IOException{
        if(!c.isOnThread()||c.world==null||c.player==null||c.getServer()==null||!c.isIntegratedServerRunning())
            throw new IllegalStateException("Owned integrated tools terrain required");
        for(var pos:List.of(SOIL,LOG,COPPER)){
            double x=pos.getX()+.5,z=pos.getZ()+.5;
            if(!movement.surface().containsFeet(x,z,.3)||movement.surface().heightAt(x,z)!=64)
                throw new IllegalStateException("Flat tools test surface required");
        }
        save.verifyOwnership();world=c.world;player=c.player;server=c.getServer();playerId=c.player.getUuid();
        ui=new HudVanillaUiAdapter(c,true,true);begun=stageAt=System.nanoTime();
    }
    private void owner(MinecraftClient c){
        if(!c.isOnThread()||c.world!=world||c.player!=player||c.getServer()!=server||!c.isIntegratedServerRunning())
            throw new IllegalStateException("Tools fixture owner changed");
    }
    public void beforeTick(MinecraftClient c){
        if(closing||finished||begun==0)return;
        try{owner(c);movement.authority(c,System.nanoTime(),true);if(stage==Stage.MINING)aim(c,steps.get(index));}
        catch(Exception e){finish(c,e.toString(),observed.get());}
    }
    public GameplayWorldRenderer.View view(){
        var c=MinecraftClient.getInstance();if(begun==0||closing||finished||c.player!=player)return null;
        var eye=c.player.getEyePos();var f=WOOD.subtract(eye).normalize();
        return new GameplayWorldRenderer.View(eye,f,f.crossProduct(new Vec3d(0,1,0)).crossProduct(f).normalize(),Math.toRadians(70));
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
                throw new IllegalStateException("Tools timeout at "+stage+" "+steps.get(index).name()+" "+blocks.evidence(c).get("last_result")+" "+s);
            if(blocks.hasPendingAction())return;
            if(stage==Stage.MINING){blocks.event(c,event(8,0));next(Stage.CHECK);return;}
            if(s==null||s.tick()==lastTick||s.at()<stageAt||now<s.at()||now-s.at()>500_000_000L||c.currentScreen!=null||
                    s.slot()!=c.player.getInventory().selectedSlot||!s.held().equals(Stock.read(c.player.getInventory()))||
                    s.collected()!=c.player.getInventory().count(Items.STRIPPED_OAK_LOG)||
                    !s.plot().equals(Plot.read(c.world))||!s.plot().cells().equals(blocks.ownedBlocks()))return;
            lastTick=s.tick();advance(c,s);
        }catch(Exception e){finish(c,e.toString(),observed.get());}
    }
    private void next(Stage value){stage=value;stageAt=System.nanoTime();capture=null;}
    private void advance(MinecraftClient c,State s)throws IOException{
        var step=steps.get(index);
        if(stage!=Stage.START&&stage!=Stage.SETUP&&(!s.mode().equals("survival")||s.speed()!=0))
            throw new IllegalStateException("Tools fixture mode changed");
        switch(stage){
            case START->{
                if(resume){
                    if(!movement.evidence(c).get("resume_position_restored").getAsBoolean())return;
                    var saved=USE.getLast();
                    if(!s.matches(saved.plot(),saved.stock(),0)||!JsonParser.parseString(Files.readString(witness)).equals(witnessData(s)))
                        throw new IllegalStateException("Reloaded blocks, player or stock differ "+s);
                    if(!image("reloaded",s))return;
                    checks.add("reloaded",s.json());next(Stage.SELECT);
                }else{
                    if(!s.mode().equals("creative")||!s.held().equals(Stock.EMPTY)||!s.plot().equals(Plot.EMPTY)||s.collected()+s.loose()!=0)
                        throw new IllegalStateException("Tools area or stock occupied "+s);
                    next(Stage.SETUP);
                }
            }
            case SETUP->{
                if(commands.size()<SETUP.size()){command(c,SETUP.get(commands.size()));return;}
                if(!s.matches(Plot.EMPTY,Stock.INITIAL,0))return;
                checks.add("supplied",s.json());next(Stage.SELECT);
            }
            case SELECT->{key(c,'1'+step.slot());next(Stage.ACT);}
            case ACT->{
                if(s.slot()!=step.slot()||!c.player.getMainHandStack().isOf(SLOTS.get(step.slot()))||!blocks.itemKeyReady(c))return;
                aim(c,step);
                if(step.action()==Action.MINE){next(Stage.MINING);blocks.event(c,event(7,0));}
                else{next(Stage.CHECK);blocks.event(c,event(7,1));blocks.event(c,event(8,1));}
            }
            case MINING->throw new IllegalStateException("Unexpected mining hold");
            case CHECK->{
                if(s.slot()!=step.slot()||!s.matches(step.plot(),step.stock(),step.action()==Action.MINE?1:0)||
                        step.capture()&&!image(step.name(),s))return;
                checks.add(step.name(),s.json());
                if(index+1<steps.size()){index++;next(Stage.SELECT);}
                else next(resume?Stage.DONE:Stage.SAVE);
            }
            case SAVE,DONE->{
                if(!s.matches(step.plot(),step.stock(),resume?1:0))throw new IllegalStateException("Unstable tools checkpoint "+s);
                if(!resume){save.verifyOwnership();Files.writeString(witness,witnessData(s).toString(),StandardOpenOption.CREATE_NEW);}
                finish(c,null,s);
            }
        }
    }
    private void observe(){
        if(!observing.compareAndSet(false,true))return;
        server.execute(()->{
            try{
                if(closing||finished)return;
                var p=server.getPlayerManager().getPlayer(playerId);var w=server.getOverworld();
                if(!server.isOnThread()||p==null||p.getWorld()!=w||p.currentScreenHandler!=p.playerScreenHandler||
                        !save.saveName().equals(server.getSaveProperties().getLevelName()))throw new IllegalStateException("Tools server owner changed");
                int tick=server.getTicks();var previous=observed.get();if(previous!=null&&previous.tick()==tick)return;
                int loose=0;
                for(var entity:w.getEntitiesByClass(ItemEntity.class,new Box(LOG).expand(8),e->!e.isRemoved()&&!e.getStack().isEmpty())){
                    var stack=entity.getStack();
                    if(!stack.isOf(Items.STRIPPED_OAK_LOG))throw new IllegalStateException("Unexpected tools drop "+stack);
                    loose+=stack.getCount();
                }
                var inv=p.getInventory();
                observed.set(new State(System.nanoTime(),tick,p.interactionManager.getGameMode().getName(),
                        server.getGameRules().getInt(GameRules.RANDOM_TICK_SPEED),inv.selectedSlot,Stock.read(inv),Plot.read(w),
                        inv.count(Items.STRIPPED_OAK_LOG),loose));
            }catch(Exception e){failure.compareAndSet(null,e.toString());}finally{observing.set(false);}
        });
    }
    private void aim(MinecraftClient c,Step step){
        var eye=c.player.getEyePos();var delta=step.target().subtract(eye);boolean ground=step.action()==Action.GROUND;
        if(delta.length()<=0||delta.length()>4.5)throw new IllegalStateException("Tools target outside vanilla reach");
        blocks.aim(new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,delta.normalize(),4.5,true,ground?delta.length():-1,ground));
    }
    private HudInputProtocol.Event event(int kind,int code){return new HudInputProtocol.Event(++events,System.currentTimeMillis(),kind,code,0,0,0);}
    private void key(MinecraftClient c,int code){ui.apply(c,event(1,code));ui.apply(c,event(2,code));}
    private void command(MinecraftClient c,String text){
        movement.suspend(c);key(c,0xbf);
        if(!HudVanillaUiAdapter.chat(c.currentScreen))throw new IllegalStateException("No chat screen");
        text.codePoints().forEach(cp->ui.apply(c,event(9,cp)));
        if(!ui.chatText(c).equals("/"+text))throw new IllegalStateException("Tools setup command differs");
        ui.apply(c,event(10,13));ui.apply(c,event(11,13));
        if(c.currentScreen!=null)throw new IllegalStateException("Tools command did not submit");
        commands.add("/"+text);
    }
    private boolean image(String name,State s){capture=name;captureBlocks=s.plot().cells().size();return images.containsKey(name);}
    public String captureStage(){return closing||finished||capture==null||queued.contains(capture)?null:capture;}
    public void captured(HudReadback.Completed frame){
        var name=captureStage();if(name==null)return;
        var meta=JsonParser.parseString(frame.metadata()).getAsJsonObject();
        if(!meta.has("tools_fixture_stage")||!meta.get("tools_fixture_stage").getAsString().equals(name)||
                !meta.get("screen_kind").getAsString().equals("none")||meta.get("screen").getAsInt()!=0||
                meta.get("frame_format").getAsInt()!=2||meta.get("rendered_world_blocks").getAsInt()!=captureBlocks)return;
        queued.add(name);sample.set(new Sample(name,frame));
    }
    private void writeLoop(){
        long sequence=0;
        try{
            while(!closing){
                var shot=sample.getAndSet(null);
                if(shot!=null){
                    var f=shot.frame();var image=GameplayWorkstationFiles.writeImage(directory,"tools",shot.name(),f,true);
                    int plane=HudPixels.byteSize(f.width(),f.height()),withDepth=0;var layers=f.layersBottomUp();
                    var raw=ByteBuffer.wrap(layers).order(ByteOrder.LITTLE_ENDIAN);
                    for(int i=0;i<plane;i+=4){
                        float d=raw.getFloat(2*plane+i);
                        if(!Float.isFinite(d)||d<0||d>1)throw new IOException("Invalid tools depth");
                        if((layers[plane+i+3]&255)>8&&d>0&&d<1)withDepth++;
                    }
                    if(withDepth<100||image.get("hud_pixels").getAsInt()<1000)throw new IOException("Missing tools pixels");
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
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_tools_fixture_v1");
        j.addProperty("mode",mode);j.addProperty("world_id",save.id().toString());j.addProperty("player_id",String.valueOf(playerId));
        j.addProperty("result",error==null?"passed":"failed");j.addProperty("failure",error);j.addProperty("stage",stage.name());
        j.addProperty("actual_minecraft",true);j.addProperty("standalone_scripted",true);
        j.addProperty("native_input_verified",false);j.addProperty("live_kcd_verified",false);
        j.addProperty("direct_command_api_used",false);j.addProperty("position_writes_used",false);
        j.addProperty("direct_world_inventory_entity_writes",false);j.addProperty("resume_verified",error==null&&resume);
        j.addProperty("render_pixels_verified",error==null);j.add("submitted_commands",commands);j.add("checks",checks);
        if(s!=null)j.add("final_state",s.json());
        var frames=new JsonArray();for(String name:queued)if(images.containsKey(name))frames.add(images.get(name));
        j.add("images",frames);
        try{
            save.verifyOwnership();Files.writeString(directory.resolve("gameplay-tools-fixture.json"),j.toString(),StandardOpenOption.CREATE_NEW);
        }catch(IOException e){j.addProperty("result","failed");j.addProperty("failure",e.toString());}
        completed.accept(j);
    }
    public void close(){
        if(closing)return;closing=true;
        var c=MinecraftClient.getInstance();if(c.isOnThread()&&c.player==player&&!finished)release(c);
    }
}
