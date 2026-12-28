package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayWorld;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.block.Blocks;
import net.minecraft.block.CropBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.ItemEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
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

/** Standalone Survival garden. Inspected Yarn 1.21.1+build.3 CropBlock.randomTick,
 * getGrowthAmount and FarmlandBlock.randomTick. Observe real light and age on the
 * integrated server. The only changes come through chat and controller input. */
public final class GameplayGardenFixture {
    private static final BlockPos BASE=new BlockPos(2,64,0),CROP=BASE.up();
    private static final int MEAL=8;
    private static final List<String> SETUP=List.of("gamemode survival",
            "item replace entity @s hotbar.0 with minecraft:dirt",
            "item replace entity @s hotbar.1 with minecraft:iron_hoe",
            "item replace entity @s hotbar.2 with minecraft:wheat_seeds",
            "item replace entity @s hotbar.3 with minecraft:bone_meal "+MEAL,
            "item replace entity @s hotbar.4 with minecraft:carrot");
    private enum Stage {START, SETUP, DIRT, HOE, TILL, SOW, PLANTED, GROW, FED, SAVE, HAND, BREAK, LOOT}
    private record Stock(int dirt,int hoes,int wear,int seeds,int meal,int carrots,int wheat){
        static final Stock EMPTY=new Stock(0,0,0,0,0,0,0),INITIAL=new Stock(1,1,0,1,MEAL,1,0);
        static Stock read(Inventory inv){
            return new Stock(inv.count(Items.DIRT),inv.count(Items.IRON_HOE),inv.getStack(1).getDamage(),
                    inv.count(Items.WHEAT_SEEDS),inv.count(Items.BONE_MEAL),inv.count(Items.CARROT),inv.count(Items.WHEAT));
        }
    }
    private record Plot(String soil,int wheat,int carrot){
        static Plot read(World w){
            var base=w.getBlockState(BASE);var crop=w.getBlockState(CROP);
            if(!base.isAir()&&!base.isOf(Blocks.DIRT)&&!base.isOf(Blocks.FARMLAND)||
                    !crop.isAir()&&!crop.isOf(Blocks.WHEAT)&&!crop.isOf(Blocks.CARROTS))
                throw new IllegalStateException("Unexpected garden blocks "+base+" "+crop);
            return new Plot(base.isAir()?"air":base.isOf(Blocks.DIRT)?"dirt":"farmland",
                    crop.isOf(Blocks.WHEAT)?crop.get(CropBlock.AGE):-1,crop.isOf(Blocks.CARROTS)?crop.get(CropBlock.AGE):-1);
        }
        boolean bare(){return wheat<0&&carrot<0;}
        Set<BlockPos> cells(){return soil.equals("air")?Set.of():bare()?Set.of(BASE):Set.of(BASE,CROP);}
    }
    private record State(long at,int tick,String mode,int selected,Stock held,Plot plot,int light,int looseWheat,int looseSeeds){
        int wheat(){return held.wheat()+looseWheat;}
        int seeds(){return held.seeds()+looseSeeds;}
        boolean mature(){
            return mode.equals("survival")&&plot.soil().equals("farmland")&&plot.wheat()==CropBlock.MAX_AGE&&
                    held.hoes()==1&&held.wear()>0&&held.carrots()==1&&held.dirt()==0&&held.meal()<MEAL&&wheat()==0&&seeds()==0;
        }
        JsonObject json(){
            var j=new JsonObject();j.addProperty("tick",tick);j.addProperty("mode",mode);j.addProperty("slot",selected);
            j.addProperty("soil",plot.soil());j.addProperty("wheat_age",plot.wheat());j.addProperty("carrot_age",plot.carrot());
            j.addProperty("light",light);j.addProperty("dirt",held.dirt());j.addProperty("hoes",held.hoes());
            j.addProperty("hoe_damage",held.wear());j.addProperty("bone_meal",held.meal());j.addProperty("carrots",held.carrots());
            j.addProperty("player_wheat",held.wheat());j.addProperty("player_seeds",held.seeds());
            j.addProperty("dropped_wheat",looseWheat);j.addProperty("dropped_seeds",looseSeeds);return j;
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
    private final boolean harvest;
    private final AtomicReference<State> observed=new AtomicReference<>();
    private final AtomicReference<String> failure=new AtomicReference<>();
    private final AtomicBoolean observing=new AtomicBoolean();
    private final AtomicReference<Sample> sample=new AtomicReference<>();
    private final Map<String,JsonObject> images=new ConcurrentHashMap<>();
    private final Set<String> queued=new LinkedHashSet<>();
    private final JsonArray commands=new JsonArray(),growth=new JsonArray();
    private final JsonObject checks=new JsonObject();
    private MinecraftServer server;
    private Object world,player;
    private UUID playerId;
    private HudVanillaUiAdapter ui;
    private Vec3d aim;
    private volatile boolean closing,finished;
    private long begun,stageAt,events;
    private int lastTick=-1,wear,dried,age;
    private Stage stage=Stage.START;
    private String capture;
    private State loot;

    public GameplayGardenFixture(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,
            HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completed)throws IOException{
        if(!Set.of("garden-plant","garden-harvest").contains(mode)||!Boolean.getBoolean("minecome.gameplayWorldBlocks")||
                !Boolean.getBoolean("minecome.gameplayStandalone"))throw new IllegalArgumentException("Standalone garden fixture required");
        this.mode=mode;this.blocks=blocks;this.movement=movement;this.save=save;this.identity=identity;
        this.directory=directory.toRealPath();this.completed=completed;harvest=mode.equals("garden-harvest");
        save.verifyOwnership();witness=save.directory().resolve("minecome-garden-fixture.json");
        if(save.newlyCreated()==harvest||Files.exists(this.directory.resolve("host-view.json"))||
                Files.exists(this.directory.resolve("gameplay-garden-fixture.json"))||
                (harvest?!Files.isRegularFile(witness,LinkOption.NOFOLLOW_LINKS)||Files.size(witness)>4096:
                        Files.exists(witness,LinkOption.NOFOLLOW_LINKS)))throw new IOException("Wrong garden save or output directory");
        var worker=new Thread(this::writeLoop,"MineComeGardenFixture");worker.setDaemon(true);worker.start();
    }
    private JsonObject witnessData(State s){
        var j=new JsonObject();j.addProperty("kind","minecome_garden_witness_v1");
        j.addProperty("world_id",save.id().toString());j.addProperty("player_id",playerId.toString());
        j.addProperty("wheat_age",s.plot().wheat());j.addProperty("hoe_damage",s.held().wear());
        j.addProperty("bone_meal",s.held().meal());return j;
    }
    private void begin(MinecraftClient c)throws IOException{
        if(!c.isOnThread()||c.world==null||c.player==null||c.getServer()==null||!c.isIntegratedServerRunning()||
                !movement.surface().containsFeet(2.5,.5,.3)||movement.surface().heightAt(2.5,.5)!=64)
            throw new IllegalStateException("Owned integrated garden terrain required");
        save.verifyOwnership();world=c.world;player=c.player;server=c.getServer();playerId=c.player.getUuid();
        ui=new HudVanillaUiAdapter(c,true,true);begun=stageAt=System.nanoTime();
    }
    private void owner(MinecraftClient c){
        if(!c.isOnThread()||c.world!=world||c.player!=player||c.getServer()!=server||!c.isIntegratedServerRunning())
            throw new IllegalStateException("Garden fixture owner changed");
    }
    public void beforeTick(MinecraftClient c){
        if(closing||finished||begun==0)return;
        try{owner(c);movement.authority(c,System.nanoTime(),true);refreshAim(c);}
        catch(Exception e){finish(c,e.toString(),observed.get());}
    }
    public GameplayWorldRenderer.View view(){
        var c=MinecraftClient.getInstance();if(begun==0||closing||finished||c.player!=player)return null;
        var eye=c.player.getEyePos();var f=Vec3d.ofCenter(BASE).add(0,.5,0).subtract(eye).normalize();
        var right=f.crossProduct(new Vec3d(0,1,0)).normalize();
        return new GameplayWorldRenderer.View(eye,f,right.crossProduct(f).normalize(),Math.toRadians(70));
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
                throw new IllegalStateException("Garden timeout at "+stage+" "+blocks.evidence(c).get("last_result")+" "+s);
            if(blocks.hasPendingAction())return;
            if(stage==Stage.BREAK){blocks.event(c,event(8,0));next(Stage.LOOT);return;}
            if(s==null||s.tick()==lastTick||s.at()<stageAt||now<s.at()||now-s.at()>500_000_000L||
                    c.currentScreen!=null||!s.held().equals(Stock.read(c.player.getInventory()))||
                    !s.plot().equals(Plot.read(c.world))||!s.plot().cells().equals(blocks.ownedBlocks())||s.light()<9)return;
            lastTick=s.tick();
            if(stage!=Stage.START&&stage!=Stage.SETUP&&!s.mode().equals("survival"))throw new IllegalStateException("Left Survival");
            advance(c,s);
        }catch(Exception e){finish(c,e.toString(),observed.get());}
    }
    private void next(Stage value){stage=value;stageAt=System.nanoTime();aim=null;capture=null;}
    private void select(MinecraftClient c,Stage value,int slot){key(c,'1'+slot);next(value);}
    private void advance(MinecraftClient c,State s)throws IOException{
        var p=s.plot();var inv=s.held();
        // An unplanted, unwatered plot can randomly revert while selecting
        // seeds or dispatching the click. Only retry an intact seed stack.
        if((stage==Stage.SOW||stage==Stage.PLANTED||stage==Stage.TILL&&inv.wear()==wear)&&
                p.soil().equals("dirt")&&p.bare()&&(harvest?inv.carrots():inv.seeds())==1){
            if(++dried>3)throw new IllegalStateException("Plot repeatedly dried out");
            select(c,Stage.HOE,1);return;
        }
        switch(stage){
            case START->{
                if(harvest){
                    if(!movement.evidence(c).get("resume_position_restored").getAsBoolean())return;
                    if(!s.mature()||!JsonParser.parseString(Files.readString(witness)).equals(witnessData(s)))
                        throw new IllegalStateException("Saved wheat, tools or player changed "+s);
                    wear=inv.wear();checks.add("reloaded",s.json());select(c,Stage.HAND,8);
                }else{
                    if(!s.mode().equals("creative")||!inv.equals(Stock.EMPTY)||!p.cells().isEmpty()||s.wheat()+s.seeds()!=0)
                        throw new IllegalStateException("Garden area or stock occupied "+s);
                    next(Stage.SETUP);
                }
            }
            case SETUP->{
                if(commands.size()<SETUP.size()){command(c,SETUP.get(commands.size()));return;}
                if(s.mode().equals("survival")&&inv.equals(Stock.INITIAL)&&selected(c,s,0,Items.DIRT))
                    use(c,Stage.DIRT,Vec3d.ofCenter(BASE).add(0,-.5,0));
            }
            case DIRT->{
                if(!p.soil().equals("dirt")||inv.dirt()!=0)return;
                checks.add("dirt",s.json());select(c,Stage.HOE,1);
            }
            case HOE->{
                if(!selected(c,s,1,Items.IRON_HOE)||!p.soil().equals("dirt")||!p.bare())return;
                wear=inv.wear()+1;use(c,Stage.TILL,Vec3d.ofCenter(BASE).add(0,.5,0));
            }
            case TILL->{
                if(!p.soil().equals("farmland")||!p.bare()||inv.wear()!=wear)return;
                checks.add("tilled",s.json());select(c,Stage.SOW,harvest?4:2);
            }
            case SOW->{
                if(!p.soil().equals("farmland")||!p.bare()||!selected(c,s,harvest?4:2,harvest?Items.CARROT:Items.WHEAT_SEEDS))return;
                use(c,Stage.PLANTED,Vec3d.ofCenter(BASE).add(0,7.0/16,0));
            }
            case PLANTED->{
                if(!p.soil().equals("farmland")||inv.wear()!=wear)return;
                if(harvest){
                    if(p.carrot()<0||inv.carrots()!=0||s.wheat()!=loot.wheat()||s.seeds()!=loot.seeds()||!image("carrot"))return;
                    finish(c,null,s);
                }else{
                    if(p.wheat()<0||s.seeds()!=0||inv.meal()!=MEAL||!image("sprout"))return;
                    checks.add("sprout",s.json());select(c,Stage.GROW,3);
                }
            }
            case GROW->{
                if(!selected(c,s,3,Items.BONE_MEAL)||p.wheat()<0||inv.meal()!=MEAL-growth.size())return;
                if(p.wheat()==CropBlock.MAX_AGE){next(Stage.SAVE);return;}
                // Hit inside even the shortest seedling outline.
                age=p.wheat();use(c,Stage.FED,Vec3d.ofCenter(CROP).add(0,-.4375,0));
            }
            case FED->{
                if(inv.meal()!=MEAL-growth.size()-1||p.wheat()<=age)return;
                var fed=s.json();fed.addProperty("previous_age",age);growth.add(fed);next(Stage.GROW);
            }
            case SAVE->{
                if(!s.mature()||growth.isEmpty()||!image("mature"))return;
                save.verifyOwnership();Files.writeString(witness,witnessData(s).toString(),StandardOpenOption.CREATE_NEW);
                finish(c,null,s);
            }
            case HAND->{
                if(!s.mature()||!selected(c,s,8,Items.AIR)||!image("reloaded"))return;
                checks.add("hand",s.json());next(Stage.BREAK);aim=Vec3d.ofCenter(CROP);refreshAim(c);blocks.event(c,event(7,0));
            }
            case BREAK->throw new IllegalStateException("Unexpected held harvest");
            case LOOT->{
                if(!p.bare()||s.wheat()<1||s.seeds()<1||inv.wear()!=wear||inv.carrots()!=1||!image("harvested"))return;
                loot=s;checks.add("harvested",s.json());select(c,Stage.SOW,4);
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
                        !save.saveName().equals(server.getSaveProperties().getLevelName()))throw new IllegalStateException("Garden server owner changed");
                int tick=server.getTicks();var previous=observed.get();if(previous!=null&&previous.tick()==tick)return;
                int wheat=0,seeds=0;
                for(var entity:w.getEntitiesByClass(ItemEntity.class,new Box(CROP).expand(8),e->!e.isRemoved()&&!e.getStack().isEmpty())){
                    var stack=entity.getStack();
                    if(stack.isOf(Items.WHEAT))wheat+=stack.getCount();
                    else if(stack.isOf(Items.WHEAT_SEEDS))seeds+=stack.getCount();
                    else throw new IllegalStateException("Unexpected garden drop "+stack);
                }
                observed.set(new State(System.nanoTime(),tick,p.interactionManager.getGameMode().getName(),p.getInventory().selectedSlot,
                        Stock.read(p.getInventory()),Plot.read(w),w.getBaseLightLevel(CROP,0),wheat,seeds));
            }catch(Exception e){failure.compareAndSet(null,e.toString());}finally{observing.set(false);}
        });
    }
    private static boolean selected(MinecraftClient c,State s,int slot,Item item){
        var stack=c.player.getMainHandStack();
        return s.selected()==slot&&c.player.getInventory().selectedSlot==slot&&(item==Items.AIR?stack.isEmpty():stack.isOf(item));
    }
    private void refreshAim(MinecraftClient c){
        if(aim==null||c.currentScreen!=null)return;
        var eye=c.player.getEyePos();var delta=aim.subtract(eye);boolean ground=stage==Stage.DIRT;
        if(delta.length()<=0||delta.length()>4.5)throw new IllegalStateException("Garden target outside vanilla reach");
        blocks.aim(new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,delta.normalize(),4.5,true,ground?delta.length():-1,ground));
    }
    private void use(MinecraftClient c,Stage value,Vec3d target){
        next(value);aim=target;refreshAim(c);blocks.event(c,event(7,1));blocks.event(c,event(8,1));
    }
    private HudInputProtocol.Event event(int kind,int code){return new HudInputProtocol.Event(++events,System.currentTimeMillis(),kind,code,0,0,0);}
    private void key(MinecraftClient c,int code){ui.apply(c,event(1,code));ui.apply(c,event(2,code));}
    private void command(MinecraftClient c,String text){
        movement.suspend(c);key(c,0xbf);
        if(!HudVanillaUiAdapter.chat(c.currentScreen))throw new IllegalStateException("No chat screen");
        text.codePoints().forEach(cp->ui.apply(c,event(9,cp)));
        if(!ui.chatText(c).equals("/"+text))throw new IllegalStateException("Garden setup command differs");
        ui.apply(c,event(10,13));ui.apply(c,event(11,13));
        if(c.currentScreen!=null)throw new IllegalStateException("Garden command did not submit");
        commands.add("/"+text);
    }
    private boolean image(String name){capture=name;return images.containsKey(name);}
    public String captureStage(){return closing||finished||capture==null||queued.contains(capture)?null:capture;}
    public void captured(HudReadback.Completed frame){
        var name=captureStage();if(name==null)return;
        var meta=JsonParser.parseString(frame.metadata()).getAsJsonObject();
        if(!meta.has("garden_fixture_stage")||!meta.get("garden_fixture_stage").getAsString().equals(name)||
                !meta.get("screen_kind").getAsString().equals("none")||meta.get("screen").getAsInt()!=0||
                meta.get("frame_format").getAsInt()!=2||meta.get("rendered_world_blocks").getAsInt()!=(name.equals("harvested")?1:2))return;
        queued.add(name);sample.set(new Sample(name,frame));
    }
    private void writeLoop(){
        long sequence=0;
        try{
            while(!closing){
                var shot=sample.getAndSet(null);
                if(shot!=null){
                    var f=shot.frame();var image=GameplayWorkstationFiles.writeImage(directory,"garden",shot.name(),f,true);
                    int plane=HudPixels.byteSize(f.width(),f.height()),withDepth=0;var layers=f.layersBottomUp();
                    var raw=ByteBuffer.wrap(layers).order(ByteOrder.LITTLE_ENDIAN);
                    for(int i=0;i<plane;i+=4){
                        float d=raw.getFloat(2*plane+i);
                        if(!Float.isFinite(d)||d<0||d>1)throw new IOException("Invalid garden depth");
                        if((layers[plane+i+3]&255)>8&&d>0&&d<1)withDepth++;
                    }
                    if(withDepth<100||image.get("hud_pixels").getAsInt()<1000)throw new IOException("Missing garden pixels");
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
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_garden_fixture_v1");
        j.addProperty("mode",mode);j.addProperty("world_id",save.id().toString());j.addProperty("player_id",String.valueOf(playerId));
        j.addProperty("result",error==null?"passed":"failed");j.addProperty("failure",error);j.addProperty("stage",stage.name());
        j.addProperty("actual_minecraft",true);j.addProperty("standalone_scripted",true);
        j.addProperty("native_input_verified",false);j.addProperty("live_kcd_verified",false);
        j.addProperty("direct_command_api_used",false);j.addProperty("position_writes_used",false);
        j.addProperty("direct_world_inventory_entity_writes",false);j.addProperty("resume_verified",error==null&&harvest);
        j.addProperty("render_pixels_verified",error==null);j.addProperty("dry_retries",dried);
        j.add("submitted_commands",commands);j.add("checks",checks);j.add("growth",growth);
        if(s!=null)j.add("final_state",s.json());
        var frames=new JsonArray();for(String name:queued)if(images.containsKey(name))frames.add(images.get(name));
        j.add("images",frames);
        try{
            save.verifyOwnership();Files.writeString(directory.resolve("gameplay-garden-fixture.json"),j.toString(),StandardOpenOption.CREATE_NEW);
        }catch(IOException e){j.addProperty("result","failed");j.addProperty("failure",e.toString());}
        completed.accept(j);
    }
    public void close(){
        if(closing)return;closing=true;
        var c=MinecraftClient.getInstance();if(c.isOnThread()&&c.player==player&&!finished)release(c);
    }
}
