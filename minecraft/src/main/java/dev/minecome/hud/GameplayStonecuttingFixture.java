package dev.minecome.hud;

import com.google.gson.*;
import dev.minecome.gameplay.*;
import dev.minecome.hud.mixin.HudHandledScreenAccessor;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.StonecutterScreen;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.screen.StonecutterScreenHandler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;
import static net.minecraft.screen.StonecutterScreenHandler.INPUT_ID;
import static net.minecraft.screen.StonecutterScreenHandler.OUTPUT_ID;

/** Disposable offline Survival session. After supplying the stone and cutter,
 * use gameplay input exclusively. The integrated server observer only reads. */
final class GameplayStonecuttingFixture {
    private record Stack(String item,int count){}
    private static final Stack EMPTY=new Stack("minecraft:air",0),CUTTER=new Stack("minecraft:stonecutter",1),
            STONE=new Stack("minecraft:stone",3),SLABS=new Stack("minecraft:stone_slab",2),
            FOUR=new Stack("minecraft:stone_slab",4),STAIRS=new Stack("minecraft:stone_stairs",1);
    private static final String SLAB_RECIPE="minecraft:stone_slab_from_stone_stonecutting",
            STAIR_RECIPE="minecraft:stone_stairs_from_stone_stonecutting";
    private static final Vec3d EAST=new Vec3d(1,0,0);
    private record Contents(int sync,int hotbar,int xp,Stack cursor,Stack input,Stack output,
                            List<String> recipes,int selected,List<Stack> inventory){
        boolean open(){return sync>0;}
        boolean has(Stack... expected){return inventory.size()==expected.length&&inventory.containsAll(List.of(expected));}
        // Property.create() starts at 0. updateInput resets it to -1 on an item change.
        boolean clear(){return input.equals(EMPTY)&&output.equals(EMPTY)&&recipes.isEmpty();}
        boolean preview(int stone,String recipe,Stack result){
            return open()&&input.equals(new Stack(STONE.item(),stone))&&output.equals(result)&&
                    selected>=0&&selected<12&&selected<recipes.size()&&recipes.get(selected).equals(recipe);
        }
    }
    private record State(long at,int tick,String mode,String block,Contents contents){}
    private record Sample(String name,HudReadback.Completed frame){}
    private final GameplayBlocks blocks;
    private final GameplayMovement movement;
    private final GameplayWorld save;
    private final HudInputProtocol.Identity identity;
    private final Path directory;
    private final Consumer<JsonObject> completed;
    private final AtomicReference<State> observed=new AtomicReference<>();
    private final AtomicBoolean reading=new AtomicBoolean();
    private final AtomicReference<String> failure=new AtomicReference<>();
    private final ArrayBlockingQueue<Sample> samples=new ArrayBlockingQueue<>(1);
    private final Map<String,JsonObject> images=new ConcurrentHashMap<>();
    private final Set<String> requested=new HashSet<>();
    private final Map<String,Contents> checks=new LinkedHashMap<>();
    private final ArrayDeque<Integer> clicks=new ArrayDeque<>();
    private final List<String> commands=new ArrayList<>();
    private final long created=System.nanoTime();
    private volatile boolean stopped,done;
    private volatile long viewWrites;
    private Object world,player;
    private MinecraftServer server;
    private UUID playerId;
    private BlockPos base;
    private Vec3d target;
    private boolean terrain;
    private HudVanillaUiAdapter ui;
    private long event,entered;
    private int stage,lastClick=-10;
    private String capture,placed;

    GameplayStonecuttingFixture(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,
                                HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completed)throws IOException{
        this.blocks=blocks;this.movement=movement;this.save=save;
        this.identity=identity;this.directory=directory.toRealPath();this.completed=completed;
        if(!mode.equals("stonecutting")||!Boolean.getBoolean("minecome.gameplayWorldBlocks")||
                !Boolean.getBoolean("minecome.gameplayStandalone"))
            throw new IllegalArgumentException("Explicit standalone stonecutting fixture required");
        save.verifyOwnership();
        if(!save.newlyCreated()||Files.exists(directory.resolve("gameplay-stonecutting-fixture.json"))||
                Files.exists(directory.resolve("host-view.json")))throw new IOException("Stonecutting requires a fresh test world and evidence directory");
        var worker=new Thread(this::writeLoop,"MineComeStonecuttingEvidence");
        worker.setDaemon(true);worker.start();
    }
    void beforeTick(MinecraftClient c){
        if(entered==0||stopped||done)return;
        movement.authority(c,System.nanoTime(),true);aim(c);
    }
    GameplayWorldRenderer.View view(){
        var c=MinecraftClient.getInstance();
        if(entered==0||done||stopped||c.player!=player)return null;
        var eye=c.player.getEyePos();var f=Vec3d.ofCenter(base).subtract(eye).normalize();
        var up=f.crossProduct(new Vec3d(0,1,0)).crossProduct(f).normalize();
        return new GameplayWorldRenderer.View(eye,f,up,Math.toRadians(70));
    }
    private void begin(MinecraftClient c)throws IOException{
        if(!c.isOnThread()||c.world==null||c.player==null||c.getServer()==null||!c.isIntegratedServerRunning()||
                !c.options.getPerspective().isFirstPerson())throw new IllegalStateException("Integrated first person required");
        save.verifyOwnership();world=c.world;player=c.player;server=c.getServer();playerId=c.player.getUuid();
        ui=new HudVanillaUiAdapter(c,true,true);
        if(!movement.surface().containsFeet(2.5,.5,.5))throw new IllegalStateException("Uncaptured stonecutter target");
        base=BlockPos.ofFloored(2.5,movement.surface().heightAt(2.5,.5)+.5,.5);
        entered=System.nanoTime();
    }
    void tick(MinecraftClient c){
        if(done||stopped)return;
        try{
            long now=System.nanoTime();
            if(failure.get()!=null)throw new IllegalStateException(failure.get());
            if(now-created>145_000_000_000L||(entered!=0&&now-entered>24_000_000_000L))
                throw new IllegalStateException("Stonecutting timed out at "+stage+" server="+observed.get());
            if(!movement.ready()||!blocks.ready())return;
            if(entered==0)begin(c);
            if(!c.isOnThread()||c.world!=world||c.player!=player||server!=c.getServer()||!c.isIntegratedServerRunning())
                throw new IllegalStateException("Stonecutting owner changed");
            observe();var s=observed.get();
            if(s==null||s.at()<=entered||s.at()>now||now-s.at()>500_000_000L||s.tick()-lastClick<2)return;
            var items=s.contents();
            if(!items.equals(contents(c.player))||!s.block().equals(GameplayBlocks.stateName(c.world.getBlockState(base))))return;
            if(items.open()!=(c.currentScreen instanceof StonecutterScreen))return;
            if(items.open())handler(c);
            if(!items.open()&&c.currentScreen!=null||blocks.evidence(c).get("pending").getAsBoolean())return;
            if(items.xp()!=0||stage>=2&&!s.mode().equals("survival"))throw new IllegalStateException("Stonecutting mode or XP changed");
            if(placed!=null&&(!placed.equals(s.block())||blocks.ownedBlocks().size()!=1||!blocks.ownedBlocks().contains(base)))
                throw new IllegalStateException("Placed stonecutter changed");
            target=null;
            if(!clicks.isEmpty()){
                var slot=handler(c).getSlot(clicks.removeFirst());
                click(c,slot.x+8,slot.y+8);lastClick=s.tick();return;
            }
            if(items.cursor().equals(EMPTY))transact(c,s,items);
        }catch(Exception e){finish(c,e.toString());}
    }
    private void transact(MinecraftClient c,State s,Contents items){
        switch(stage){
            case 0->{
                if(!s.mode().equals("creative")||!blocks.ownedBlocks().isEmpty()||items.open()||!items.has())
                    throw new IllegalStateException("Unexpected stonecutting starting state "+s);
                send(c,"gamemode survival");
                send(c,"item replace entity @s hotbar.0 with minecraft:stonecutter");
                send(c,"item replace entity @s hotbar.1 with minecraft:stone 3");
                next();
            }
            case 1->{
                if(!s.mode().equals("survival")||!items.has(CUTTER,STONE)||!c.player.getMainHandStack().isOf(Items.STONECUTTER))return;
                use(c,true);next();
            }
            case 2->{
                if(!s.block().startsWith("minecraft:stonecutter[facing=")||blocks.ownedBlocks().size()!=1||
                        !blocks.ownedBlocks().contains(base)||!items.has(STONE))return;
                placed=s.block();key(c,'9');next();
            }
            case 3,8->{
                if(items.hotbar()!=8||!c.player.getMainHandStack().isEmpty())return;
                use(c,false);next();
            }
            case 4,9->{
                if(!items.open()||!items.clear()||!items.has(STONE))return;
                move(find(c,STONE),INPUT_ID);next();
            }
            case 5,10->{
                if(!items.open()||!items.input().equals(STONE)||!items.output().equals(EMPTY)||items.selected()!=-1||!items.has())return;
                choose(c,s,stage==5?STAIR_RECIPE:SLAB_RECIPE);next();
            }
            case 6->{
                if(!items.preview(3,STAIR_RECIPE,STAIRS)||!items.has())return;
                checks.put("preview",items);key(c,'E');next();
            }
            case 7->{
                if(items.open()||!items.has(STONE))return;
                checks.put("canceled",items);key(c,'9');next();
            }
            case 11->{
                if(!items.preview(3,SLAB_RECIPE,SLABS)||!items.has()||!image("slabs"))return;
                checks.put("slabs",items);move(OUTPUT_ID,find(c,EMPTY));next();
            }
            case 12->{
                if(!items.preview(2,SLAB_RECIPE,SLABS)||!items.has(SLABS))return;
                checks.put("first",items);move(OUTPUT_ID,find(c,SLABS));next();
            }
            case 13->{
                if(!items.preview(1,SLAB_RECIPE,SLABS)||!items.has(FOUR))return;
                checks.put("repeat",items);choose(c,s,STAIR_RECIPE);next();
            }
            case 14->{
                if(!items.preview(1,STAIR_RECIPE,STAIRS)||!items.has(FOUR)||!image("stairs"))return;
                checks.put("stairs",items);move(OUTPUT_ID,find(c,EMPTY));next();
            }
            case 15->{
                if(!items.open()||!items.clear()||items.selected()!=-1||!items.has(FOUR,STAIRS))return;
                checks.put("exhausted",items);key(c,27);next();
            }
            case 16->{
                if(items.open()||!items.has(FOUR,STAIRS)||!image("closed"))return;
                checks.put("closed",items);finish(c,null);
            }
            default->throw new IllegalStateException("Unknown stonecutting stage");
        }
    }
    private static Stack stack(ItemStack stack){
        return stack.isEmpty()?EMPTY:new Stack(Registries.ITEM.getId(stack.getItem()).toString(),stack.getCount());
    }
    private static Contents contents(PlayerEntity p){
        var h=p.currentScreenHandler;
        Stack in=EMPTY,out=EMPTY;List<String> recipes=List.of();int selected=-1;
        if(h!=p.playerScreenHandler){
            // Yarn 1.21.1+build.3 StonecutterScreenHandler adds input and output before 36 player slots.
            if(!(h instanceof StonecutterScreenHandler cutter)||h.syncId<=0||h.slots.size()!=38)
                throw new IllegalStateException("Unexpected stonecutter handler");
            in=stack(h.getSlot(INPUT_ID).getStack());out=stack(h.getSlot(OUTPUT_ID).getStack());
            recipes=cutter.getAvailableRecipes().stream().map(e->e.id().toString()).toList();
            selected=cutter.getSelectedRecipe();
        }
        var inventory=new ArrayList<Stack>();
        for(int i=0;i<p.getInventory().size();i++){
            var item=p.getInventory().getStack(i);
            if(!item.isEmpty())inventory.add(stack(item));
        }
        return new Contents(h.syncId,p.getInventory().selectedSlot,p.totalExperience,stack(h.getCursorStack()),
                in,out,recipes,selected,List.copyOf(inventory));
    }
    private void observe(){
        if(!reading.compareAndSet(false,true))return;
        server.execute(()->{
            try{
                if(stopped||done)return;
                var w=server.getOverworld();var p=server.getPlayerManager().getPlayer(playerId);
                if(!server.isOnThread()||p==null||p.getWorld()!=w||!save.saveName().equals(server.getSaveProperties().getLevelName()))
                    throw new IllegalStateException("Stonecutter server ownership changed");
                observed.set(new State(System.nanoTime(),server.getTicks(),p.interactionManager.getGameMode().getName(),
                        GameplayBlocks.stateName(w.getBlockState(base)),contents(p)));
            }catch(Exception e){failure.compareAndSet(null,e.toString());}finally{reading.set(false);}
        });
    }
    private void aim(MinecraftClient c){
        if(target==null||c.currentScreen!=null||c.player!=player||c.world!=world)return;
        var eye=c.player.getEyePos();var d=target.subtract(eye);double length=d.length();
        if(!(length>0&&length<=4.5))throw new IllegalStateException("Stonecutter outside vanilla reach");
        blocks.aim(new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,d.normalize(),4.5,true,terrain?length:-1,terrain));
    }
    private void use(MinecraftClient c,boolean place){
        terrain=place;double x=base.getX()+.5,z=base.getZ()+.5;
        target=new Vec3d(x,place?movement.surface().heightAt(x,z):base.getY()+.25,z);
        aim(c);blocks.event(c,input(7,1));blocks.event(c,input(8,1));
    }
    private StonecutterScreenHandler handler(MinecraftClient c){
        if(!(c.currentScreen instanceof StonecutterScreen screen)||screen.getScreenHandler()!=c.player.currentScreenHandler)
            throw new IllegalStateException("Detached stonecutter handler");
        return screen.getScreenHandler();
    }
    private int find(MinecraftClient c,Stack item){
        return handler(c).slots.stream().filter(s->s.inventory==c.player.getInventory()&&stack(s.getStack()).equals(item))
                .findFirst().orElseThrow().id;
    }
    private void move(int from,int to){clicks.add(from);clicks.add(to);}
    private void choose(MinecraftClient c,State s,String recipe){
        // Yarn 1.21.1+build.3 StonecutterScreen.mouseClicked uses a 4x3 grid
        // at (52,14) with 16x18 cells. Both recipe lists agree and no scroll
        // events were sent. Let the real screen dispatch the recipe button.
        int index=s.contents().recipes().indexOf(recipe);
        if(index<0||index>=12)throw new IllegalStateException("Missing visible stonecutting recipe "+recipe);
        click(c,52+16*(index%4)+8,14+18*(index/4)+9);lastClick=s.tick();
    }
    private void click(MinecraftClient c,int dx,int dy){
        var screen=c.currentScreen;var origin=(HudHandledScreenAccessor)screen;
        float x=(origin.minecome$originX()+dx)/(float)screen.width,y=(origin.minecome$originY()+dy)/(float)screen.height;
        if(x<=0||x>=1||y<=0||y>=1)throw new IllegalStateException("Stonecutting click outside screen");
        ui.apply(c,new HudInputProtocol.Event(++event,System.currentTimeMillis(),4,0,x,y,0));
        ui.apply(c,new HudInputProtocol.Event(++event,System.currentTimeMillis(),5,0,x,y,0));
    }
    private HudInputProtocol.Event input(int kind,int code){
        return new HudInputProtocol.Event(++event,System.currentTimeMillis(),kind,code,0,0,0);
    }
    private void key(MinecraftClient c,int code){ui.apply(c,input(1,code));ui.apply(c,input(2,code));}
    private void send(MinecraftClient c,String command){c.getNetworkHandler().sendChatCommand(command);commands.add(command);}
    private void next(){stage++;entered=System.nanoTime();capture=null;}
    private boolean image(String name){capture=name;return images.containsKey(name);}
    String captureStage(){return done||stopped||capture==null||requested.contains(capture)?null:capture;}
    void captured(HudReadback.Completed frame){
        if(captureStage()==null)return;
        var meta=JsonParser.parseString(frame.metadata()).getAsJsonObject();
        if(!meta.has("stonecutting_fixture_stage")||!meta.get("stonecutting_fixture_stage").getAsString().equals(capture)||
                !meta.get("screen_kind").getAsString().equals(capture.equals("closed")?"none":"StonecutterScreen")||
                meta.get("rendered_world_blocks").getAsInt()!=1)return;
        requested.add(capture);
        if(!samples.offer(new Sample(capture,frame)))failure.compareAndSet(null,"Stonecutting frame queue full");
    }
    private void writeLoop(){
        long sequence=0;
        try{
            while(!stopped){
                var sample=samples.poll();
                if(sample!=null)images.put(sample.name(),GameplayWorkstationFiles.writeImage(directory,"stonecutting",
                        sample.name(),sample.frame(),true));
                if(GameplayWorkstationFiles.publishView(directory,identity,movement,++sequence,EAST))viewWrites++;
                Thread.sleep(25);
            }
        }catch(Exception e){failure.compareAndSet(null,e.toString());}
    }
    private void cleanup(MinecraftClient c){
        if(ui!=null&&c.isOnThread()&&c.player==player){
            movement.suspend(c);blocks.suspend(c);ui.releaseAndClose(c);
        }
    }
    private void finish(MinecraftClient c,String error){
        if(done)return;done=true;
        try{cleanup(c);}catch(Exception e){error=e.toString();}
        var p=new JsonObject();p.addProperty("kind","minecome_gameplay_stonecutting_fixture_v1");
        p.addProperty("result",error==null?"passed":"failed");p.addProperty("failure",error);p.addProperty("stage",stage);
        p.addProperty("mode","stonecutting");p.addProperty("world_id",save.id().toString());p.addProperty("live_kcd_connected",false);
        p.addProperty("actual_minecraft",true);p.addProperty("scripted_aiming",true);p.addProperty("scripted_mouse_input",true);
        p.addProperty("scripted_view_writes",viewWrites);p.addProperty("native_input_verified",false);p.addProperty("block",placed);
        var gson=new Gson();p.add("commands",gson.toJsonTree(commands));p.add("checks",gson.toJsonTree(checks));
        if(ui!=null)p.add("pointer",ui.pointerDiagnostics());
        if(observed.get()!=null)p.add("final_state",gson.toJsonTree(observed.get()));
        var pictures=new JsonArray();
        for(String name:List.of("slabs","stairs","closed"))if(images.containsKey(name))pictures.add(images.get(name));
        p.add("images",pictures);
        try{Files.writeString(directory.resolve("gameplay-stonecutting-fixture.json"),p.toString(),StandardOpenOption.CREATE_NEW);}
        catch(IOException e){p.addProperty("failure",e.toString());p.addProperty("result","failed");}
        completed.accept(p);
    }
    void close(){if(stopped)return;stopped=true;if(!done)cleanup(MinecraftClient.getInstance());}
}
