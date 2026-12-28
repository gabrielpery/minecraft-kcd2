package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayWorld;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.client.MinecraftClient;
import net.minecraft.fluid.Fluids;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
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

/** Isolated Survival bucket round trip. Only the initial supplies and game mode
 * come from chat. Build, pour and collect through the gameplay controller. */
public final class GameplayWaterFixture {
    private static final BlockPos SOURCE=new BlockPos(2,64,0),FAR=SOURCE.east(),SOUTH=SOURCE.south(),
            NORTH=SOURCE.north(),NEAR=SOURCE.west();
    // From (0,65.62,0) this ray clears the near rim at y=65.073, crosses
    // the source surface inside the basin, then hits the far wall's west face.
    private static final Vec3d BUCKET_TARGET=new Vec3d(3,64.8,.5);
    // A full near wall hides a half-height block on the original eastward ray.
    // Looking diagonally, this ray clears both rims (y >= 65.03) and strikes
    // the slab's upper face. The same ray crosses the water first when scooping.
    private static final BlockPos SLAB_POS=new BlockPos(1,64,1);
    private static final Vec3d SLAB_TARGET=new Vec3d(1.94,64.5,1.90);
    private static final List<String> SETUP=List.of("gamemode survival",
            "item replace entity @s hotbar.0 with minecraft:stone 4",
            "item replace entity @s hotbar.1 with minecraft:water_bucket");
    private static final String SLAB_SUPPLY="item replace entity @s hotbar.2 with minecraft:stone_slab";
    private static final String AIR="minecraft:air",STONE="minecraft:stone",WATER="minecraft:water[level=0]",
            SLAB="minecraft:stone_slab[type=bottom,waterlogged=false]",WET_SLAB="minecraft:stone_slab[type=bottom,waterlogged=true]";
    private record Basin(String far,String south,String north,String near,String center){
        static final Basin EMPTY=new Basin(AIR,AIR,AIR,AIR,AIR),DRY=new Basin(STONE,STONE,STONE,STONE,AIR),
                FILLED=new Basin(STONE,STONE,STONE,STONE,WATER),SLABBED=new Basin(STONE,STONE,STONE,STONE,SLAB),
                LOGGED=new Basin(STONE,STONE,STONE,STONE,WET_SLAB);
        static Basin read(World w,BlockPos source){
            if(!w.getBlockState(source.down()).isAir()||!w.getBlockState(source.up()).isAir())
                throw new IllegalStateException("Unexpected block above or below water source");
            var center=GameplayBlocks.stateName(w.getBlockState(source));var fluid=w.getFluidState(source);
            if((center.equals(WATER)||center.equals(WET_SLAB))?!(fluid.getFluid()==Fluids.WATER&&fluid.isStill()):!fluid.isEmpty())
                throw new IllegalStateException("Unexpected fluid in basin "+center);
            return new Basin(GameplayBlocks.stateName(w.getBlockState(source.east())),GameplayBlocks.stateName(w.getBlockState(source.south())),
                    GameplayBlocks.stateName(w.getBlockState(source.north())),GameplayBlocks.stateName(w.getBlockState(source.west())),center);
        }
        Set<BlockPos> cells(BlockPos source){
            var cells=new HashSet<BlockPos>();
            if(!far.equals(AIR))cells.add(source.east());
            if(!south.equals(AIR))cells.add(source.south());
            if(!north.equals(AIR))cells.add(source.north());
            if(!near.equals(AIR))cells.add(source.west());
            if(!center.equals(AIR))cells.add(source);
            return cells;
        }
    }
    private record Stock(int stones,int full,int empty,int slabs){
        static final Stock EMPTY=new Stock(0,0,0,0),FULL_BUCKET=new Stock(0,1,0,0),EMPTY_BUCKET=new Stock(0,0,1,0);
        static Stock read(Inventory inv){
            return new Stock(inv.count(Items.STONE),inv.count(Items.WATER_BUCKET),inv.count(Items.BUCKET),inv.count(Items.STONE_SLAB));
        }
        boolean inSlots(Inventory inv){
            var wall=inv.getStack(0);var bucket=inv.getStack(1);var slab=inv.getStack(2);
            return (stones==0?wall.isEmpty():wall.isOf(Items.STONE)&&wall.getCount()==stones)&&
                    (slabs==0?slab.isEmpty():slab.isOf(Items.STONE_SLAB)&&slab.getCount()==slabs)&&
                    (full+empty==0?bucket.isEmpty():bucket.isOf(full==1?Items.WATER_BUCKET:Items.BUCKET)&&bucket.getCount()==full+empty);
        }
    }
    private record Step(String name,Item item,Vec3d target,Basin basin,Stock stock,boolean capture,boolean mine){
        int slot(){return item==Items.STONE?0:item==Items.STONE_SLAB?2:1;}
        static Step bucket(String name,Vec3d target,Basin basin,boolean pour){
            return new Step(name,pour?Items.WATER_BUCKET:Items.BUCKET,target,basin,pour?Stock.EMPTY_BUCKET:Stock.FULL_BUCKET,true,false);
        }
    }
    private static Step wall(String name,BlockPos pos,Basin basin,int left,int slabs){
        return new Step(name,Items.STONE,Vec3d.ofCenter(pos).add(0,-.5,0),basin,new Stock(left,1,0,slabs),left==0,false);
    }
    // Build the far and side walls first, while their ground targets are clear.
    private static final List<Step> FILL=List.of(
            wall("far",FAR,new Basin(STONE,AIR,AIR,AIR,AIR),3,0),
            wall("south",SOUTH,new Basin(STONE,STONE,AIR,AIR,AIR),2,0),
            wall("north",NORTH,new Basin(STONE,STONE,STONE,AIR,AIR),1,0),
            wall("dry",NEAR,Basin.DRY,0,0),
            Step.bucket("filled",BUCKET_TARGET,Basin.FILLED,true));
    private static final List<Step> RESUME=List.of(Step.bucket("collected",BUCKET_TARGET,Basin.DRY,false));
    private static final List<Step> LOG_FILL=List.of(
            wall("far",SLAB_POS.east(),new Basin(STONE,AIR,AIR,AIR,AIR),3,1),
            wall("south",SLAB_POS.south(),new Basin(STONE,STONE,AIR,AIR,AIR),2,1),
            new Step("slab",Items.STONE_SLAB,Vec3d.ofCenter(SLAB_POS).add(0,-.5,0),
                    new Basin(STONE,STONE,AIR,AIR,SLAB),new Stock(2,1,0,0),false,false),
            wall("north",SLAB_POS.north(),new Basin(STONE,STONE,STONE,AIR,SLAB),1,0),
            wall("dry",SLAB_POS.west(),Basin.SLABBED,0,0),
            Step.bucket("filled",SLAB_TARGET,Basin.LOGGED,true));
    private static final List<Step> LOG_RESUME=List.of(
            Step.bucket("collected",SLAB_TARGET,Basin.SLABBED,false),
            Step.bucket("refilled",SLAB_TARGET,Basin.LOGGED,true),
            // Mine without a pickaxe so no slab drop can obscure the surviving source.
            new Step("source",Items.BUCKET,SLAB_TARGET,Basin.FILLED,Stock.EMPTY_BUCKET,true,true),
            Step.bucket("drained",SLAB_TARGET,Basin.DRY,false));
    private record State(long at,int tick,String mode,int slot,Stock stock,boolean inSlots,Basin basin,String cameraBoxes){
        boolean matches(Basin expected,Stock items){
            return mode.equals("survival")&&basin.equals(expected)&&stock.equals(items)&&inSlots;
        }
        JsonObject json(){
            var j=new JsonObject();j.addProperty("tick",tick);j.addProperty("mode",mode);j.addProperty("slot",slot);
            j.addProperty("far",basin.far());j.addProperty("south",basin.south());j.addProperty("north",basin.north());
            j.addProperty("near",basin.near());j.addProperty("center",basin.center());
            j.addProperty("stones",stock.stones());j.addProperty("water_buckets",stock.full());j.addProperty("empty_buckets",stock.empty());
            j.addProperty("items_in_slots",inSlots);j.addProperty("stone_slabs",stock.slabs());
            if(cameraBoxes!=null)j.addProperty("camera_boxes",cameraBoxes);
            return j;
        }
    }
    private enum Stage {START,SETUP,SELECT,ACT,CHECK,SAVE,DONE}
    private record Sample(String name,HudReadback.Completed frame){}
    private final String mode;
    private final boolean resume,waterlogged;
    private final BlockPos source;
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
    private int lastTick=-1,index,captureBlocks,checkpoint;
    private Stage stage=Stage.START;
    private String capture;
    private boolean mining;

    public GameplayWaterFixture(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,
            HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completed)throws IOException{
        if(!Set.of("water-fill","water-resume","waterlog-fill","waterlog-resume").contains(mode)||!Boolean.getBoolean("minecome.gameplayWorldBlocks")||
                !Boolean.getBoolean("minecome.gameplayStandalone"))throw new IllegalArgumentException("Standalone water fixture required");
        this.mode=mode;this.blocks=blocks;this.movement=movement;this.save=save;this.identity=identity;
        this.directory=directory.toRealPath();this.completed=completed;resume=mode.endsWith("-resume");waterlogged=mode.startsWith("waterlog-");
        source=waterlogged?SLAB_POS:SOURCE;
        steps=waterlogged?(resume?LOG_RESUME:LOG_FILL):(resume?RESUME:FILL);
        save.verifyOwnership();witness=save.directory().resolve("minecome-water-fixture.json");
        if(save.newlyCreated()==resume||Files.exists(this.directory.resolve("host-view.json"))||
                Files.exists(this.directory.resolve("gameplay-water-fixture.json"))||
                (resume?!Files.isRegularFile(witness,LinkOption.NOFOLLOW_LINKS)||Files.size(witness)>4096:
                        Files.exists(witness,LinkOption.NOFOLLOW_LINKS)))throw new IOException("Wrong water save or output directory");
        var worker=new Thread(this::writeLoop,"MineComeWaterFixture");worker.setDaemon(true);worker.start();
    }
    private JsonObject witnessData(State s){
        var j=s.json();j.remove("tick");j.remove("slot");j.addProperty("kind","minecome_water_witness_v1");
        j.addProperty("world_id",save.id().toString());j.addProperty("player_id",playerId.toString());return j;
    }
    private void begin(MinecraftClient c)throws IOException{
        if(!c.isOnThread()||c.world==null||c.player==null||c.getServer()==null||!c.isIntegratedServerRunning())
            throw new IllegalStateException("Owned integrated water terrain required");
        for(var pos:Basin.FILLED.cells(source)){
            double x=pos.getX()+.5,z=pos.getZ()+.5;
            if(!movement.surface().containsFeet(x,z,.3)||movement.surface().heightAt(x,z)!=64)
                throw new IllegalStateException("Flat water test surface required");
        }
        save.verifyOwnership();world=c.world;player=c.player;server=c.getServer();playerId=c.player.getUuid();
        ui=new HudVanillaUiAdapter(c,true,true);begun=stageAt=System.nanoTime();
    }
    private void owner(MinecraftClient c){
        if(!c.isOnThread()||c.world!=world||c.player!=player||c.getServer()!=server||!c.isIntegratedServerRunning())
            throw new IllegalStateException("Water fixture owner changed");
    }
    public void beforeTick(MinecraftClient c){
        if(closing||finished||begun==0)return;
        try{owner(c);movement.authority(c,System.nanoTime(),true);if(mining)aim(c,steps.get(index));}
        catch(Exception e){finish(c,e.toString(),observed.get());}
    }
    public GameplayWorldRenderer.View view(){
        var c=MinecraftClient.getInstance();if(begun==0||closing||finished||c.player!=player)return null;
        var eye=c.player.getEyePos();var f=(waterlogged?SLAB_TARGET:BUCKET_TARGET).subtract(eye).normalize();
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
            if(now-begun>60_000_000_000L||now-stageAt>(mining?30_000_000_000L:12_000_000_000L))
                throw new IllegalStateException("Water timeout at "+stage+" "+steps.get(index).name()+" "+blocks.evidence(c).get("last_result")+" "+s);
            if(blocks.hasPendingAction())return;
            if(mining){blocks.event(c,event(8,0));mining=false;stageAt=now;}
            var inv=c.player.getInventory();
            if(s==null||s.tick()==lastTick||s.at()<stageAt||now<s.at()||now-s.at()>500_000_000L||
                    c.currentScreen!=null||s.slot()!=inv.selectedSlot||!s.stock().equals(Stock.read(inv))||s.inSlots()!=s.stock().inSlots(inv)||
                    !s.basin().equals(Basin.read(c.world,source))||!s.basin().cells(source).equals(blocks.ownedBlocks()))return;
            // A dry slab, a wet slab and bare water occupy the identical key.
            // Require the confirmed ledger's full state to match the client too.
            if(waterlogged&&!blocks.ownedBlockStates(c).keySet().equals(s.basin().cells(source)))return;
            lastTick=s.tick();advance(c,s);
        }catch(Exception e){finish(c,e.toString(),observed.get());}
    }
    private void next(Stage value){stage=value;stageAt=System.nanoTime();capture=null;}
    private void advance(MinecraftClient c,State s)throws IOException{
        var step=steps.get(index);
        if(stage!=Stage.START&&stage!=Stage.SETUP&&!s.mode().equals("survival"))
            throw new IllegalStateException("Water fixture mode changed");
        switch(stage){
            case START->{
                if(resume){
                    if(!movement.evidence(c).get("resume_position_restored").getAsBoolean())return;
                    if(!s.matches(waterlogged?Basin.LOGGED:Basin.FILLED,Stock.EMPTY_BUCKET)||
                            !JsonParser.parseString(Files.readString(witness)).equals(witnessData(s)))
                        throw new IllegalStateException("Reloaded water, walls, player or bucket differ "+s);
                    if(!image("reloaded",s))return;
                    checks.add("reloaded",s.json());next(Stage.SELECT);
                }else{
                    if(!s.mode().equals("creative")||!s.stock().equals(Stock.EMPTY)||!s.basin().equals(Basin.EMPTY))
                        throw new IllegalStateException("Water area or stock occupied "+s);
                    next(Stage.SETUP);
                }
            }
            case SETUP->{
                if(commands.size()<SETUP.size()){command(c,SETUP.get(commands.size()));return;}
                if(waterlogged&&commands.size()==SETUP.size()){command(c,SLAB_SUPPLY);return;}
                if(!s.matches(Basin.EMPTY,new Stock(4,1,0,waterlogged?1:0)))return;
                checks.add("supplied",s.json());next(Stage.SELECT);
            }
            case SELECT->{key(c,'1'+step.slot());next(Stage.ACT);}
            case ACT->{
                if(s.slot()!=step.slot()||!c.player.getMainHandStack().isOf(step.item())||!blocks.itemKeyReady(c))return;
                aim(c,step);next(Stage.CHECK);
                if(step.mine()){mining=true;blocks.event(c,event(7,0));}
                else{blocks.event(c,event(7,1));blocks.event(c,event(8,1));}
            }
            case CHECK->{
                if(s.slot()!=step.slot()||!s.matches(step.basin(),step.stock())||step.capture()&&!image(step.name(),s))return;
                checks.add(step.name(),s.json());
                if(index+1<steps.size()){index++;next(Stage.SELECT);}
                else{checkpoint=s.tick();next(resume?Stage.DONE:Stage.SAVE);}
            }
            case SAVE,DONE->{
                if(s.slot()!=step.slot()||!s.matches(step.basin(),step.stock()))throw new IllegalStateException("Unstable water checkpoint "+s);
                // Allow scheduled fluid updates to run before saving or confirming removal.
                if(s.tick()-checkpoint<10)return;
                verifyWater(resume?"reloaded":"filled",resume?"collected":"dry");
                if(waterlogged&&resume){verifyWater("refilled","collected");verifyWater("source","drained");}
                if(!resume){save.verifyOwnership();Files.writeString(witness,witnessData(s).toString(),StandardOpenOption.CREATE_NEW);}
                finish(c,null,s);
            }
        }
    }
    private void verifyWater(String wet,String dry){
        if(images.get(wet).get("basin_blue_pixels").getAsInt()-images.get(dry).get("basin_blue_pixels").getAsInt()<32)
            throw new IllegalStateException("Water surface did not appear in the basin at "+wet);
    }
    private void observe(){
        if(!observing.compareAndSet(false,true))return;
        server.execute(()->{
            try{
                if(closing||finished)return;
                var p=server.getPlayerManager().getPlayer(playerId);var w=server.getOverworld();
                if(!server.isOnThread()||p==null||p.getWorld()!=w||p.currentScreenHandler!=p.playerScreenHandler||
                        !save.saveName().equals(server.getSaveProperties().getLevelName()))throw new IllegalStateException("Water server owner changed");
                int tick=server.getTicks();var previous=observed.get();if(previous!=null&&previous.tick()==tick)return;
                var inv=p.getInventory();var stock=Stock.read(inv);String cameraBoxes=null;
                var basin=Basin.read(w,source);
                if(waterlogged){
                    // execute() can observe a place packet before the tick-end
                    // ledger reconciliation. A later client-side ownership check
                    // cannot make that older camera sample describe the new wall.
                    if(blocks.cameraActionPending()||!basin.cells(source).equals(blocks.ownedBlocks()))return;
                    var camera=blocks.cameraCollision(server,p);
                    if(!camera.complete()||camera.offsetX()!=0||camera.offsetZ()!=0)return;
                    cameraBoxes=camera.boxes();
                }
                observed.set(new State(System.nanoTime(),tick,p.interactionManager.getGameMode().getName(),
                        inv.selectedSlot,stock,stock.inSlots(inv),basin,cameraBoxes));
            }catch(Exception e){failure.compareAndSet(null,e.toString());}finally{observing.set(false);}
        });
    }
    private void aim(MinecraftClient c,Step step){
        var eye=c.player.getEyePos();var delta=step.target().subtract(eye);boolean ground=step.item()==Items.STONE||step.item()==Items.STONE_SLAB;
        if(delta.length()<=0||delta.length()>4.5)throw new IllegalStateException("Water target outside vanilla reach");
        blocks.aim(new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,delta.normalize(),4.5,true,ground?delta.length():-1,ground));
    }
    private HudInputProtocol.Event event(int kind,int code){return new HudInputProtocol.Event(++events,System.currentTimeMillis(),kind,code,0,0,0);}
    private void key(MinecraftClient c,int code){ui.apply(c,event(1,code));ui.apply(c,event(2,code));}
    private void command(MinecraftClient c,String text){
        movement.suspend(c);key(c,0xbf);
        if(!HudVanillaUiAdapter.chat(c.currentScreen))throw new IllegalStateException("No chat screen");
        text.codePoints().forEach(cp->ui.apply(c,event(9,cp)));
        if(!ui.chatText(c).equals("/"+text))throw new IllegalStateException("Water setup command differs");
        ui.apply(c,event(10,13));ui.apply(c,event(11,13));
        if(c.currentScreen!=null)throw new IllegalStateException("Water command did not submit");
        commands.add("/"+text);
    }
    private boolean image(String name,State s){capture=name;captureBlocks=s.basin().cells(source).size();return images.containsKey(name);}
    public String captureStage(){return closing||finished||capture==null||queued.contains(capture)?null:capture;}
    public void captured(HudReadback.Completed frame){
        var name=captureStage();if(name==null)return;
        var meta=JsonParser.parseString(frame.metadata()).getAsJsonObject();
        if(!meta.has("water_fixture_stage")||!meta.get("water_fixture_stage").getAsString().equals(name)||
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
                    var f=shot.frame();var image=GameplayWorkstationFiles.writeImage(directory,"water",shot.name(),f,true);
                    int plane=HudPixels.byteSize(f.width(),f.height()),withDepth=0,blue=0;var layers=f.layersBottomUp();
                    var raw=ByteBuffer.wrap(layers).order(ByteOrder.LITTLE_ENDIAN);
                    for(int i=0;i<plane;i+=4){
                        float d=raw.getFloat(2*plane+i);
                        if(!Float.isFinite(d)||d<0||d>1)throw new IOException("Invalid water depth");
                        int pixel=plane+i;
                        if((layers[pixel+3]&255)<=8||d<=0||d>=1)continue;
                        withDepth++;
                        // Only sample the basin around the fixed center ray in the world layer.
                        // Compare channel differences so dim translucent water still registers.
                        int x=i/4%f.width(),y=i/4/f.width();
                        if(Math.abs(x-f.width()/2)>f.width()/12||Math.abs(y-f.height()/2)>f.height()/12)continue;
                        int r=layers[pixel]&255,g=layers[pixel+1]&255,b=layers[pixel+2]&255;
                        // In this biome the stone itself is cool grey (+10% blue).
                        // Require chroma, even when the back wall fills every pixel.
                        if(b>=12&&b*4>=r*5&&b*5>=g*6&&g>r)blue++;
                    }
                    if(withDepth<100||image.get("hud_pixels").getAsInt()<1000)throw new IOException("Missing water fixture pixels");
                    image.addProperty("world_with_depth_pixels",withDepth);image.addProperty("depth_finite_unit_range",true);
                    image.addProperty("basin_blue_pixels",blue);images.put(shot.name(),image);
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
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_water_fixture_v1");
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
            save.verifyOwnership();Files.writeString(directory.resolve("gameplay-water-fixture.json"),j.toString(),StandardOpenOption.CREATE_NEW);
        }catch(IOException e){j.addProperty("result","failed");j.addProperty("failure",e.toString());}
        completed.accept(j);
    }
    public void close(){
        if(closing)return;closing=true;
        var c=MinecraftClient.getInstance();if(c.isOnThread()&&c.player==player&&!finished)release(c);
    }
}
