package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayWorld;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.client.MinecraftClient;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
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

/** Standalone Survival irrigation. Pour against captured ground, then wait for
 * scheduled fluid ticks and for a real random tick of the adjacent farmland.
 * Only the supplies, clear weather and random tick speed come from chat. */
public final class GameplayIrrigationFixture {
    private static final BlockPos SOURCE=new BlockPos(-3,64,-1),FIRST=SOURCE.south(),SECOND=FIRST.south(),SOIL=SOURCE.north();
    private static final List<BlockPos> WALLS=List.of(SOURCE.west(),FIRST.west(),SECOND.west(),SECOND.south());
    private static final List<BlockPos> GUARDS=List.of(SECOND.east(),SOURCE.east(),FIRST.east());
    private static final List<BlockPos> CHANNEL=List.of(SOURCE,FIRST,SECOND);
    // Eye (0,65.62,0). The bottom slab ends at x=-2 and y=64.5.
    // The pour crosses it at 64.529 and the pickup crosses it at 64.948.
    private static final Vec3d POUR_POINT=new Vec3d(-2.97,64,-.5),PICKUP_POINT=new Vec3d(-2.5,64.78,-.5);
    private static final int RANDOM_SPEED=1024;
    private static final String PAUSE="gamerule randomTickSpeed 0";
    private static final List<String> SETUP=List.of("gamemode survival","weather clear",PAUSE,
            "item replace entity @s hotbar.0 with minecraft:stone 4",
            "item replace entity @s hotbar.1 with minecraft:dirt",
            "item replace entity @s hotbar.2 with minecraft:iron_hoe",
            "item replace entity @s hotbar.3 with minecraft:stone_slab 3",
            "item replace entity @s hotbar.4 with minecraft:water_bucket");
    private static final List<Item> ITEMS=List.of(Items.STONE,Items.DIRT,Items.IRON_HOE,Items.STONE_SLAB,Items.WATER_BUCKET);
    private static final String AIR="minecraft:air",STONE="minecraft:stone",DIRT="minecraft:dirt",
            SLAB="minecraft:stone_slab[type=bottom,waterlogged=false]",DRY="minecraft:farmland[moisture=0]",
            WET="minecraft:farmland[moisture=7]",STILL="minecraft:water[level=0]",
            LEVEL1="minecraft:water[level=1]",LEVEL2="minecraft:water[level=2]";
    private record Plot(int walls,int slabs,String soil,String source,String first,String second){
        static final Plot EMPTY=new Plot(0,0,AIR,AIR,AIR,AIR),BUILT=new Plot(4,3,DRY,AIR,AIR,AIR),
                FLOWING=new Plot(4,3,DRY,STILL,LEVEL1,LEVEL2),HYDRATED=new Plot(4,3,WET,STILL,LEVEL1,LEVEL2),
                DRAINED=new Plot(4,3,WET,AIR,AIR,AIR);
        private static String state(World w,BlockPos pos){return GameplayBlocks.stateName(w.getBlockState(pos));}
        private static int placed(World w,List<BlockPos> positions,String material){
            int count=0;
            for(int i=0;i<positions.size();i++){
                var pos=positions.get(i);var block=state(w,pos);
                if(block.equals(AIR))continue;
                if(!block.equals(material)||count!=i)throw new IllegalStateException("Unexpected irrigation wall "+pos+" "+block);
                count++;
            }
            return count;
        }
        static Plot read(World w){
            for(var pos:CHANNEL)if(!w.getBlockState(pos.down()).isAir()||!w.getBlockState(pos.up()).isAir())
                throw new IllegalStateException("Unexpected block below or above channel "+pos);
            return new Plot(placed(w,WALLS,STONE),placed(w,GUARDS,SLAB),state(w,SOIL),state(w,SOURCE),state(w,FIRST),state(w,SECOND));
        }
        Set<BlockPos> cells(){
            var cells=new HashSet<>(WALLS.subList(0,walls));cells.addAll(GUARDS.subList(0,slabs));
            if(!soil.equals(AIR))cells.add(SOIL);
            if(!source.equals(AIR))cells.add(SOURCE);
            if(!first.equals(AIR))cells.add(FIRST);
            if(!second.equals(AIR))cells.add(SECOND);
            return cells;
        }
    }
    private record Stock(int stones,int dirt,int hoes,int wear,int slabs,int full,int empty){
        static final Stock EMPTY=new Stock(0,0,0,0,0,0,0),INITIAL=new Stock(4,1,1,0,3,1,0),
                FULL_BUCKET=new Stock(0,0,1,1,0,1,0),EMPTY_BUCKET=new Stock(0,0,1,1,0,0,1);
        static Stock read(Inventory inv){
            return new Stock(inv.count(Items.STONE),inv.count(Items.DIRT),inv.count(Items.IRON_HOE),inv.getStack(2).getDamage(),
                    inv.count(Items.STONE_SLAB),inv.count(Items.WATER_BUCKET),inv.count(Items.BUCKET));
        }
    }
    private record Step(String name,int slot,BlockPos target,int walls,int slabs,String soil){
        Plot plot(){return new Plot(walls,slabs,soil,AIR,AIR,AIR);}
        Stock stock(){return new Stock(4-walls,soil.equals(AIR)?1:0,1,soil.equals(DRY)?1:0,3-slabs,1,0);}
    }
    // Keep each ground target clear of earlier walls. Till while random ticks
    // are paused so the uncovered dry soil cannot revert before irrigation.
    private static final List<Step> BUILD=List.of(
            new Step("west_north",0,WALLS.get(0),1,0,AIR),
            new Step("west_middle",0,WALLS.get(1),2,0,AIR),
            new Step("west_south",0,WALLS.get(2),3,0,AIR),
            new Step("end_wall",0,WALLS.get(3),4,0,AIR),
            new Step("dirt",1,SOIL,4,0,DIRT),
            new Step("tilled",2,SOIL,4,0,DRY),
            new Step("guard_south",3,GUARDS.get(0),4,1,DRY),
            new Step("guard_north",3,GUARDS.get(1),4,2,DRY),
            new Step("dry",3,GUARDS.get(2),4,3,DRY));
    private record State(long at,int tick,String mode,int slot,Stock stock,Plot plot,int speed,boolean raining,boolean touchingWater){
        boolean matches(Plot expected,Stock items,int tickSpeed){
            return mode.equals("survival")&&!raining&&!touchingWater&&plot.equals(expected)&&stock.equals(items)&&speed==tickSpeed;
        }
        JsonObject json(){
            var j=new JsonObject();j.addProperty("tick",tick);j.addProperty("mode",mode);j.addProperty("slot",slot);
            j.addProperty("random_tick_speed",speed);j.addProperty("raining",raining);j.addProperty("touching_water",touchingWater);
            j.addProperty("walls",plot.walls());j.addProperty("slabs",plot.slabs());j.addProperty("soil",plot.soil());
            j.addProperty("source",plot.source());j.addProperty("first",plot.first());j.addProperty("second",plot.second());
            j.addProperty("owned_count",plot.cells().size());j.addProperty("stones",stock.stones());j.addProperty("dirt",stock.dirt());
            j.addProperty("hoes",stock.hoes());j.addProperty("hoe_damage",stock.wear());j.addProperty("stone_slabs",stock.slabs());
            j.addProperty("water_buckets",stock.full());j.addProperty("empty_buckets",stock.empty());return j;
        }
    }
    private enum Stage {START,SETUP,SELECT,ACT,CHECK,POUR,FLOW,STABLE,HYDRATE,PICKUP,DRAIN,DONE}
    private record Sample(String name,HudReadback.Completed frame){}
    private final String mode;
    private final GameplayBlocks blocks;
    private final GameplayMovement movement;
    private final GameplayWorld save;
    private final HudInputProtocol.Identity identity;
    private final Path directory;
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
    private int lastTick=-1,index,captureBlocks,checkpoint;
    private Stage stage=Stage.START;
    private String capture;

    public GameplayIrrigationFixture(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,
            HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completed)throws IOException{
        if(!"irrigation".equals(mode)||!Boolean.getBoolean("minecome.gameplayWorldBlocks")||
                !Boolean.getBoolean("minecome.gameplayStandalone"))throw new IllegalArgumentException("Standalone irrigation fixture required");
        this.mode=mode;this.blocks=blocks;this.movement=movement;this.save=save;this.identity=identity;
        this.directory=directory.toRealPath();this.completed=completed;
        save.verifyOwnership();
        if(!save.newlyCreated()||Files.exists(this.directory.resolve("host-view.json"))||
                Files.exists(this.directory.resolve("gameplay-irrigation-fixture.json")))
            throw new IOException("Fresh irrigation save and output directory required");
        var worker=new Thread(this::writeLoop,"MineComeIrrigationFixture");worker.setDaemon(true);worker.start();
    }
    private void begin(MinecraftClient c)throws IOException{
        if(!c.isOnThread()||c.world==null||c.player==null||c.getServer()==null||!c.isIntegratedServerRunning())
            throw new IllegalStateException("Owned integrated irrigation terrain required");
        for(var pos:Plot.HYDRATED.cells()){
            double x=pos.getX()+.5,z=pos.getZ()+.5;
            if(!movement.surface().containsFeet(x,z,.3)||movement.surface().heightAt(x,z)!=64)
                throw new IllegalStateException("Flat irrigation test surface required");
        }
        save.verifyOwnership();world=c.world;player=c.player;server=c.getServer();playerId=c.player.getUuid();
        ui=new HudVanillaUiAdapter(c,true,true);begun=stageAt=System.nanoTime();
    }
    private void owner(MinecraftClient c){
        if(!c.isOnThread()||c.world!=world||c.player!=player||c.getServer()!=server||!c.isIntegratedServerRunning())
            throw new IllegalStateException("Irrigation fixture owner changed");
    }
    public void beforeTick(MinecraftClient c){
        if(closing||finished||begun==0)return;
        try{owner(c);movement.authority(c,System.nanoTime(),true);}
        catch(Exception e){finish(c,e.toString(),observed.get());}
    }
    public GameplayWorldRenderer.View view(){
        var c=MinecraftClient.getInstance();if(begun==0||closing||finished||c.player!=player)return null;
        var eye=c.player.getEyePos();var f=Vec3d.ofCenter(FIRST).add(0,.2,0).subtract(eye).normalize();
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
                throw new IllegalStateException("Irrigation timeout at "+stage+" "+BUILD.get(index).name()+" "+blocks.evidence(c).get("last_result")+" "+s);
            var inv=c.player.getInventory();
            if(blocks.hasPendingAction()||s==null||s.tick()==lastTick||s.at()<stageAt||now<s.at()||now-s.at()>500_000_000L||
                    c.currentScreen!=null||s.slot()!=inv.selectedSlot||!s.stock().equals(Stock.read(inv))||
                    !s.plot().equals(Plot.read(c.world))||!s.plot().cells().equals(blocks.ownedBlocks()))return;
            lastTick=s.tick();advance(c,s);
        }catch(Exception e){finish(c,e.toString(),observed.get());}
    }
    private void next(Stage value){stage=value;stageAt=System.nanoTime();capture=null;}
    private void advance(MinecraftClient c,State s){
        var step=BUILD.get(index);
        if(stage!=Stage.START&&stage!=Stage.SETUP&&(!s.mode().equals("survival")||s.raining()||s.touchingWater()))
            throw new IllegalStateException("Irrigation requires dry player and clear Survival weather "+s);
        switch(stage){
            case START->{
                if(!s.mode().equals("creative")||!s.stock().equals(Stock.EMPTY)||!s.plot().equals(Plot.EMPTY))
                    throw new IllegalStateException("Irrigation area or stock occupied "+s);
                next(Stage.SETUP);
            }
            case SETUP->{
                if(commands.size()<SETUP.size()){command(c,SETUP.get(commands.size()));return;}
                if(!s.matches(Plot.EMPTY,Stock.INITIAL,0))return;
                checks.add("supplied",s.json());next(Stage.SELECT);
            }
            case SELECT->{key(c,'1'+step.slot());next(Stage.ACT);}
            case ACT->{
                if(s.slot()!=step.slot()||!c.player.getMainHandStack().isOf(ITEMS.get(step.slot()))||!blocks.itemKeyReady(c))return;
                boolean ground=step.slot()!=2;
                use(c,Stage.CHECK,Vec3d.ofCenter(step.target()).add(0,ground?-.5:.5,0),ground);
            }
            case CHECK->{
                if(s.slot()!=step.slot()||!s.matches(step.plot(),step.stock(),0))return;
                boolean built=index+1==BUILD.size();
                if(built&&!image("dry",s))return;
                checks.add(step.name(),s.json());
                if(!built){index++;next(Stage.SELECT);}
                else{key(c,'5');next(Stage.POUR);}
            }
            case POUR->{
                if(!s.matches(Plot.BUILT,Stock.FULL_BUCKET,0)||s.slot()!=4||
                        !c.player.getMainHandStack().isOf(Items.WATER_BUCKET)||!blocks.itemKeyReady(c))return;
                use(c,Stage.FLOW,POUR_POINT,true);
            }
            case FLOW->{
                if(s.slot()!=4||!s.matches(Plot.FLOWING,Stock.EMPTY_BUCKET,0))return;
                checks.add("flowing",s.json());checkpoint=s.tick();next(Stage.STABLE);
            }
            case STABLE->{
                if(!s.matches(Plot.FLOWING,Stock.EMPTY_BUCKET,0))throw new IllegalStateException("Unstable water channel "+s);
                if(s.tick()-checkpoint<15)return;
                checks.add("stable",s.json());command(c,"gamerule randomTickSpeed "+RANDOM_SPEED);next(Stage.HYDRATE);
            }
            case HYDRATE->{
                if(!s.matches(Plot.HYDRATED,Stock.EMPTY_BUCKET,RANDOM_SPEED)||!image("hydrated",s))return;
                checks.add("hydrated",s.json());command(c,PAUSE);next(Stage.PICKUP);
            }
            case PICKUP->{
                if(!s.matches(Plot.HYDRATED,Stock.EMPTY_BUCKET,0)||s.slot()!=4||
                        !c.player.getMainHandStack().isOf(Items.BUCKET)||!blocks.itemKeyReady(c))return;
                checks.add("pickup_ready",s.json());use(c,Stage.DRAIN,PICKUP_POINT,false);
            }
            case DRAIN->{
                // A former source can briefly refill with a weaker flowing state.
                // Wait for every scheduled update to drain before taking the image.
                if(s.slot()!=4||!s.matches(Plot.DRAINED,Stock.FULL_BUCKET,0)||!image("drained",s))return;
                checks.add("drained",s.json());checkpoint=s.tick();next(Stage.DONE);
            }
            case DONE->{
                if(s.slot()!=4||!s.matches(Plot.DRAINED,Stock.FULL_BUCKET,0))throw new IllegalStateException("Channel refilled "+s);
                if(s.tick()-checkpoint<10)return;
                int wet=images.get("hydrated").get("flow_blue_pixels").getAsInt();
                for(String name:List.of("dry","drained"))if(wet-images.get(name).get("flow_blue_pixels").getAsInt()<32)
                    throw new IllegalStateException("Flow surface did not change from "+name);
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
                        !save.saveName().equals(server.getSaveProperties().getLevelName()))throw new IllegalStateException("Irrigation server owner changed");
                int tick=server.getTicks();var previous=observed.get();if(previous!=null&&previous.tick()==tick)return;
                var inv=p.getInventory();
                observed.set(new State(System.nanoTime(),tick,p.interactionManager.getGameMode().getName(),inv.selectedSlot,
                        Stock.read(inv),Plot.read(w),server.getGameRules().getInt(GameRules.RANDOM_TICK_SPEED),w.isRaining(),p.isTouchingWater()));
            }catch(Exception e){failure.compareAndSet(null,e.toString());}finally{observing.set(false);}
        });
    }
    private void use(MinecraftClient c,Stage after,Vec3d target,boolean ground){
        var eye=c.player.getEyePos();var delta=target.subtract(eye);
        if(delta.length()<=0||delta.length()>4.5)throw new IllegalStateException("Irrigation target outside vanilla reach");
        blocks.aim(new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,delta.normalize(),4.5,true,ground?delta.length():-1,ground));
        next(after);blocks.event(c,event(7,1));blocks.event(c,event(8,1));
    }
    private HudInputProtocol.Event event(int kind,int code){return new HudInputProtocol.Event(++events,System.currentTimeMillis(),kind,code,0,0,0);}
    private void key(MinecraftClient c,int code){ui.apply(c,event(1,code));ui.apply(c,event(2,code));}
    private void command(MinecraftClient c,String text){
        movement.suspend(c);key(c,0xbf);
        if(!HudVanillaUiAdapter.chat(c.currentScreen))throw new IllegalStateException("No chat screen");
        text.codePoints().forEach(cp->ui.apply(c,event(9,cp)));
        if(!ui.chatText(c).equals("/"+text))throw new IllegalStateException("Irrigation command differs");
        ui.apply(c,event(10,13));ui.apply(c,event(11,13));
        if(c.currentScreen!=null)throw new IllegalStateException("Irrigation command did not submit");
        commands.add("/"+text);
    }
    private boolean image(String name,State s){capture=name;captureBlocks=s.plot().cells().size();return images.containsKey(name);}
    public String captureStage(){return closing||finished||capture==null||queued.contains(capture)?null:capture;}
    public void captured(HudReadback.Completed frame){
        var name=captureStage();if(name==null)return;
        var meta=JsonParser.parseString(frame.metadata()).getAsJsonObject();
        if(!meta.has("irrigation_fixture_stage")||!meta.get("irrigation_fixture_stage").getAsString().equals(name)||
                !meta.get("screen_kind").getAsString().equals("none")||meta.get("screen").getAsInt()!=0||
                meta.get("frame_format").getAsInt()!=2||!meta.get("world_block_pixels").getAsBoolean()||
                meta.get("rendered_world_blocks").getAsInt()!=captureBlocks)return;
        queued.add(name);sample.set(new Sample(name,frame));
    }
    private void writeLoop(){
        long sequence=0;
        try{
            while(!closing){
                var shot=sample.getAndSet(null);
                if(shot!=null){
                    var f=shot.frame();var image=GameplayWorkstationFiles.writeImage(directory,"irrigation",shot.name(),f,true);
                    int plane=HudPixels.byteSize(f.width(),f.height()),withDepth=0,blue=0;var layers=f.layersBottomUp();
                    var raw=ByteBuffer.wrap(layers).order(ByteOrder.LITTLE_ENDIAN);
                    for(int i=0;i<plane;i+=4){
                        float d=raw.getFloat(2*plane+i);
                        if(!Float.isFinite(d)||d<0||d>1)throw new IOException("Invalid irrigation depth");
                        int pixel=plane+i;
                        if((layers[pixel+3]&255)<=8||d<=0||d>=1)continue;
                        withDepth++;
                        // Center the sample on the first flowing cell, away from the source.
                        // Compare channel differences so dim translucent water still registers.
                        int x=i/4%f.width(),y=i/4/f.width();
                        if(Math.abs(x-f.width()/2)>f.width()/24||Math.abs(y-f.height()/2)>f.height()/12)continue;
                        int r=layers[pixel]&255,g=layers[pixel+1]&255,b=layers[pixel+2]&255;
                        // In this biome the stone itself is cool grey (+10% blue).
                        // Require chroma, even when the back wall fills every pixel.
                        if(b>=12&&b*4>=r*5&&b*5>=g*6&&g>r)blue++;
                    }
                    if(withDepth<100||image.get("hud_pixels").getAsInt()<1000)throw new IOException("Missing irrigation fixture pixels");
                    image.addProperty("world_with_depth_pixels",withDepth);image.addProperty("depth_finite_unit_range",true);
                    image.addProperty("flow_blue_pixels",blue);images.put(shot.name(),image);
                }
                GameplayWorkstationFiles.publishView(directory,identity,movement,++sequence,new Vec3d(-1,0,0));
                Thread.sleep(25);
            }
        }catch(Exception e){failure.compareAndSet(null,e.toString());}
    }
    private void release(MinecraftClient c){movement.suspend(c);blocks.suspend(c);if(ui!=null)ui.releaseAndClose(c);}
    private void finish(MinecraftClient c,String error,State s){
        if(finished)return;finished=true;
        try{release(c);}catch(Exception e){error=e.toString();}
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_irrigation_fixture_v1");
        j.addProperty("mode",mode);j.addProperty("world_id",save.id().toString());j.addProperty("player_id",String.valueOf(playerId));
        j.addProperty("result",error==null?"passed":"failed");j.addProperty("failure",error);j.addProperty("stage",stage.name());
        j.addProperty("actual_minecraft",true);j.addProperty("standalone_scripted",true);
        j.addProperty("native_input_verified",false);j.addProperty("live_kcd_verified",false);
        j.addProperty("direct_command_api_used",false);j.addProperty("position_writes_used",false);
        j.addProperty("direct_world_inventory_entity_writes",false);j.addProperty("resume_verified",false);
        j.addProperty("render_pixels_verified",error==null);j.add("submitted_commands",commands);j.add("checks",checks);
        if(s!=null)j.add("final_state",s.json());
        var frames=new JsonArray();for(String name:queued)if(images.containsKey(name))frames.add(images.get(name));
        j.add("images",frames);
        try{
            save.verifyOwnership();Files.writeString(directory.resolve("gameplay-irrigation-fixture.json"),j.toString(),StandardOpenOption.CREATE_NEW);
        }catch(IOException e){j.addProperty("result","failed");j.addProperty("failure",e.toString());}
        completed.accept(j);
    }
    public void close(){
        if(closing)return;closing=true;
        var c=MinecraftClient.getInstance();if(c.isOnThread()&&c.player==player&&!finished)release(c);
    }
}
