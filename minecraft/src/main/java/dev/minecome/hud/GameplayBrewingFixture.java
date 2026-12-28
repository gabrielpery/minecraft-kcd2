package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayWorld;
import dev.minecome.hud.mixin.HudHandledScreenAccessor;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.block.Blocks;
import net.minecraft.block.BrewingStandBlock;
import net.minecraft.block.entity.BrewingStandBlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.BrewingStandScreen;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.potion.Potions;
import net.minecraft.screen.BrewingStandScreenHandler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** Survival menu input and a vanilla brew split across two isolated launches.
 * Yarn 1.21.1+build.3 BrewingStandScreenHandler constructor 43..133 defines bottles
 * 0..2, ingredient 3, fuel 4. BrewingStandBlockEntity.tick 14..215 uses 20 charges
 * per powder, one per 400-tick brew. readNbt 29..76 restores BrewTime and Fuel.
 * The observer reads the server entity and never edits it or its inventory. */
public final class GameplayBrewingFixture {
    private static final String WITNESS="minecome-brewing-fixture.json";
    private static final List<String> COMMANDS=List.of(
            "gamemode survival",
            "item replace entity @s hotbar.0 with minecraft:brewing_stand",
            "item replace entity @s hotbar.1 with minecraft:potion[potion_contents={potion:\"minecraft:water\"}]",
            "item replace entity @s hotbar.2 with minecraft:nether_wart",
            "item replace entity @s hotbar.3 with minecraft:blaze_powder");
    private static final List<String> CAPTURES=List.of("brewing","saved","resumed","result","collected");
    private enum Stage { START, SETUP, PLACE, SELECT, OPEN, ACTIVE, SAVE, FINISH, WITHDRAW, CLOSE }
    private record Sample(String stage,HudReadback.Completed frame){}
    private record ItemsHeld(int stands,int water,int awkward,int wart,int powder){
        static final ItemsHeld EMPTY=new ItemsHeld(0,0,0,0,0), STOCK=new ItemsHeld(1,1,0,1,1),
                FINAL=new ItemsHeld(0,0,1,0,0);
    }
    private record State(long at,int tick,UUID player,String mode,Vec3d pos,int selected,ItemsHeld held,
                         int handler,int cursor,boolean stand,int mask,String bottle,int wart,int powder,int fuel,int time){
        boolean clear(){return cursor==0&&held.equals(ItemsHeld.EMPTY)&&powder==0&&fuel==19&&mask==1;}
        boolean active(){return clear()&&time>0&&time<=400&&wart==1&&bottle.equals("water");}
        boolean ready(){return clear()&&time==0&&wart==0&&bottle.equals("awkward");}
        boolean collected(){return cursor==0&&held.equals(ItemsHeld.FINAL)&&powder==0&&fuel==19&&mask==0&&
                time==0&&wart==0&&bottle.equals("empty");}
    }
    private final String mode;
    private final GameplayBlocks blocks;
    private final GameplayMovement movement;
    private final GameplayWorld save;
    private final HudInputProtocol.Identity identity;
    private final Path directory,witness;
    private final Consumer<JsonObject> completed;
    private final JsonObject expected;
    private final AtomicReference<State> observed=new AtomicReference<>();
    private final AtomicReference<String> failure=new AtomicReference<>();
    private final AtomicBoolean observing=new AtomicBoolean();
    private final ArrayBlockingQueue<Sample> samples=new ArrayBlockingQueue<>(2);
    private final Map<String,JsonObject> images=new ConcurrentHashMap<>();
    private final Set<String> queued=new HashSet<>();
    private final List<String> commands=new ArrayList<>();
    private final ArrayDeque<Integer> clicks=new ArrayDeque<>();
    private MinecraftServer server;
    private Object world,player;
    private UUID playerId;
    private BlockPos base;
    private Vec3d aim;
    private HudVanillaUiAdapter ui;
    private volatile boolean closing,finished;
    private boolean walking;
    private long begun,stageAt,events;
    private int lastClickTick=-5,mouseClicks,ticks;
    private Stage stage=Stage.START;
    private State first,opened,product;

    public GameplayBrewingFixture(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,
            HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completed)throws IOException{
        if(!Set.of("brewing","brewing-resume").contains(mode)||!Boolean.getBoolean("minecome.gameplayWorldBlocks")||
                !Boolean.getBoolean("minecome.gameplayStandalone"))throw new IllegalArgumentException("Standalone brewing fixture required");
        this.mode=mode;this.blocks=blocks;this.movement=movement;this.save=save;this.identity=identity;
        this.directory=directory.toRealPath();this.completed=completed;
        save.verifyOwnership();witness=save.directory().resolve(WITNESS);
        if(Files.exists(this.directory.resolve("host-view.json"))||Files.exists(this.directory.resolve("gameplay-brewing-fixture.json")))
            throw new IOException("Brewing fixture output exists");
        if(mode.equals("brewing")){
            if(!save.newlyCreated()||Files.exists(witness,LinkOption.NOFOLLOW_LINKS))throw new IOException("New owned brewing save required");
            expected=null;
        }else{
            if(save.newlyCreated()||!Files.isRegularFile(witness,LinkOption.NOFOLLOW_LINKS)||Files.size(witness)>8192)
                throw new IOException("Missing brewing witness");
            expected=JsonParser.parseString(Files.readString(witness)).getAsJsonObject();
            if(!expected.get("kind").getAsString().equals("minecome_brewing_witness_v1")||
                    !expected.get("world_id").getAsString().equals(save.id().toString())||
                    expected.get("remaining").getAsInt()<=0||expected.get("remaining").getAsInt()>=400)
                throw new IOException("Saved brew differs");
        }
        var worker=new Thread(this::writeLoop,"MineComeBrewingFixture");worker.setDaemon(true);worker.start();
    }

    public void beforeTick(MinecraftClient c){
        if(closing||finished||begun==0)return;
        try{owner(c);movement.authority(c,System.nanoTime(),true);refreshAim(c);}
        catch(Exception e){complete(c,false,e.toString());}
    }
    public GameplayWorldRenderer.View view(){
        var c=MinecraftClient.getInstance();if(begun==0||closing||finished||c.player!=player)return null;
        var eye=c.player.getEyePos();var f=Vec3d.ofCenter(base).subtract(eye).normalize();
        var right=f.crossProduct(new Vec3d(0,1,0)).normalize();
        return new GameplayWorldRenderer.View(eye,f,right.crossProduct(f).normalize(),Math.toRadians(70));
    }
    public GameplayBlocks.Aim renderAim(){return null;}
    private void begin(MinecraftClient c)throws IOException{
        if(!c.isOnThread()||c.world==null||c.player==null||c.getServer()==null||!c.isIntegratedServerRunning())
            throw new IllegalStateException("Owned integrated client required");
        save.verifyOwnership();world=c.world;player=c.player;server=c.getServer();playerId=c.player.getUuid();
        ui=new HudVanillaUiAdapter(c,true,true);
        if(!movement.surface().containsFeet(2.5,.5,.3))throw new IllegalStateException("Brewing target lacks terrain");
        base=BlockPos.ofFloored(2.5,movement.surface().heightAt(2.5,.5),.5);
        begun=stageAt=System.nanoTime();
    }
    public void tick(MinecraftClient c){
        if(closing||finished)return;
        try{
            if(failure.get()!=null)throw new IllegalStateException(failure.get());
            if(!movement.ready()||!blocks.ready())return;
            if(begun==0)begin(c);
            owner(c);long now=System.nanoTime();var s=observed.get();
            if((stage==Stage.PLACE||stage==Stage.OPEN)&&now-stageAt>3_000_000_000L&&
                    !blocks.hasPendingAction()&&blocks.evidence(c).get("rejections").getAsLong()>0)
                throw new IllegalStateException("Brewing action refused at "+stage+": "+blocks.evidence(c).get("last_result"));
            if(now-begun>76_000_000_000L||now-stageAt>43_000_000_000L)
                throw new IllegalStateException("Brewing timeout at "+stage+" state="+s);
            observe();
            if(s==null||s.at()<stageAt||now<s.at()||now-s.at()>500_000_000L)return;
            if(!s.player().equals(playerId)||s.handler()<0)throw new IllegalStateException("Unexpected server player or menu");
            ticks++;
            if(s.tick()-lastClickTick<2)return;
            if(!clicks.isEmpty()){click(c,clicks.removeFirst());lastClickTick=s.tick();return;}
            advance(c,s);
        }catch(Exception e){complete(c,false,e.toString());}
    }
    private void next(Stage value){stage=value;stageAt=System.nanoTime();ticks=0;}

    private void advance(MinecraftClient c,State s)throws IOException{
        if(stage!=Stage.START&&stage!=Stage.SETUP&&!s.mode().equals("survival"))
            throw new IllegalStateException("Left Survival during brewing");
        switch(stage){
            case START->{
                if(expected==null){
                    if(!s.mode().equals("creative")||!s.held().equals(ItemsHeld.EMPTY)||s.stand()||!blocks.ownedBlocks().isEmpty())
                        throw new IllegalStateException("Unexpected initial inventory or blocks");
                    next(Stage.SETUP);
                }else{
                    if(!movement.evidence(c).get("resume_position_restored").getAsBoolean())return;
                    if(!playerId.toString().equals(expected.get("player_id").getAsString())||!s.mode().equals("survival")||
                            !s.active()||s.time()>expected.get("remaining").getAsInt()||!matches(c,s))
                        throw new IllegalStateException("Active brew failed to persist: "+s);
                    first=s;key(c,'9');next(Stage.SELECT);
                }
            }
            case SETUP->{
                if(commands.size()<COMMANDS.size()){command(c,COMMANDS.get(commands.size()));return;}
                if(!s.mode().equals("survival")||!s.held().equals(ItemsHeld.STOCK)||!held(c.player).equals(s.held())||
                        !c.player.getMainHandStack().isOf(Items.BREWING_STAND))return;
                next(Stage.PLACE);aim=new Vec3d(2.5,movement.surface().heightAt(2.5,.5),.5);rightClick(c);
            }
            case PLACE->{
                if(blocks.hasPendingAction()||!matches(c,s)||s.held().stands()!=0||s.mask()!=0)return;
                key(c,'9');next(Stage.SELECT);
            }
            case SELECT->{
                if(s.selected()!=8||c.player.getInventory().selectedSlot!=8||!c.player.getMainHandStack().isEmpty())return;
                aim=Vec3d.ofCenter(base);rightClick(c);next(Stage.OPEN);
            }
            case OPEN->{
                if(!(c.currentScreen instanceof BrewingStandScreen)||s.handler()==0)return;
                var h=handler(c);
                if(h.syncId!=s.handler()||blocks.hasPendingAction())return;
                aim=null;
                if(expected==null){
                    // Use a normal click on the source and destination. Bottle
                    // first so the saved block state must reflect that slot.
                    for(int i=1;i<=3;i++){clicks.add(playerSlot(h,c,i));clicks.add(i==1?0:i+1);}
                }
                next(Stage.ACTIVE);
            }
            case ACTIVE->{
                if(!s.active()||!matches(c,s)||!menuMatches(c,s))return;
                if(opened==null){opened=s;if(first==null)first=s;setWalking(c,true);}
                if(s.pos().distanceTo(opened.pos())>.02||c.player.getPos().distanceTo(opened.pos())>.02)
                    throw new IllegalStateException("Movement escaped the brewing screen");
                String name=expected==null?"brewing":"resumed";
                if(s.tick()-opened.tick()<10||s.time()>=opened.time()||!captured(name))return;
                setWalking(c,false);
                if(expected==null){key(c,'E');next(Stage.SAVE);}else next(Stage.FINISH);
            }
            case SAVE->{
                if(c.currentScreen!=null||s.handler()!=0||!s.active()||!matches(c,s)||!captured("saved"))return;
                var proof=new JsonObject();proof.addProperty("kind","minecome_brewing_witness_v1");
                proof.addProperty("world_id",save.id().toString());proof.addProperty("player_id",playerId.toString());
                proof.addProperty("remaining",s.time());
                save.verifyOwnership();Files.writeString(witness,proof.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
                complete(c,true,null);
            }
            case FINISH->{
                if(!s.ready()||!matches(c,s)||!menuMatches(c,s))return;
                if(s.tick()-first.tick()+1<first.time())throw new IllegalStateException("Brew completed before vanilla duration");
                if(product==null)product=s;
                if(!captured("result"))return;
                clicks.add(0);clicks.add(playerSlot(handler(c),c,1));next(Stage.WITHDRAW);
            }
            case WITHDRAW->{
                if(!s.collected()||!matches(c,s)||!menuMatches(c,s))return;
                key(c,'E');next(Stage.CLOSE);
            }
            case CLOSE->{
                if(c.currentScreen!=null||s.handler()!=0||!s.collected()||!matches(c,s)||!held(c.player).equals(s.held())||
                        !bottle(c.player.getInventory().getStack(1)).equals("awkward")||!captured("collected"))return;
                complete(c,true,null);
            }
        }
    }

    private static String bottle(ItemStack stack){
        if(stack.isEmpty())return "empty";
        var contents=stack.get(DataComponentTypes.POTION_CONTENTS);
        if(stack.isOf(Items.POTION)&&stack.getCount()==1&&contents!=null){
            if(contents.matches(Potions.WATER))return "water";
            if(contents.matches(Potions.AWKWARD))return "awkward";
        }
        throw new IllegalStateException("Unexpected brewing bottle "+stack);
    }
    private static ItemsHeld held(PlayerEntity p){
        int stands=0,water=0,awkward=0,wart=0,powder=0;
        for(int i=0;i<p.getInventory().size();i++){
            var stack=p.getInventory().getStack(i);
            if(stack.isOf(Items.BREWING_STAND))stands+=stack.getCount();
            else if(stack.isOf(Items.POTION)){if(bottle(stack).equals("water"))water++;else awkward++;}
            else if(stack.isOf(Items.NETHER_WART))wart+=stack.getCount();
            else if(stack.isOf(Items.BLAZE_POWDER))powder+=stack.getCount();
        }
        return new ItemsHeld(stands,water,awkward,wart,powder);
    }
    private static int mask(net.minecraft.block.BlockState state){
        int result=0;for(int i=0;i<3;i++)if(state.get(BrewingStandBlock.BOTTLE_PROPERTIES[i]))result|=1<<i;
        return result;
    }
    private boolean matches(MinecraftClient c,State s){
        var block=c.world.getBlockState(base);
        return s.stand()&&block.isOf(Blocks.BREWING_STAND)&&mask(block)==s.mask()&&blocks.ownedBlocks().equals(Set.of(base));
    }
    private boolean menuMatches(MinecraftClient c,State s){
        var h=handler(c);var wart=h.getSlot(3).getStack();
        return h.syncId==s.handler()&&h.getCursorStack().isEmpty()&&h.getFuel()==s.fuel()&&
                (s.time()==0?h.getBrewTime()==0:h.getBrewTime()>0&&h.getBrewTime()<=400)&&
                bottle(h.getSlot(0).getStack()).equals(s.bottle())&&h.getSlot(1).getStack().isEmpty()&&
                h.getSlot(2).getStack().isEmpty()&&h.getSlot(4).getStack().isEmpty()&&held(c.player).equals(s.held())&&
                wart.getCount()==s.wart()&&(wart.isEmpty()||wart.isOf(Items.NETHER_WART));
    }
    private void observe(){
        if(!observing.compareAndSet(false,true))return;
        server.execute(()->{
            try{
                if(closing||finished)return;
                var p=server.getPlayerManager().getPlayer(playerId);var w=server.getOverworld();
                if(!server.isOnThread()||p==null||p.getWorld()!=w||!save.saveName().equals(server.getSaveProperties().getLevelName()))
                    throw new IllegalStateException("Brewing server owner changed");
                int tick=server.getTicks();var previous=observed.get();if(previous!=null&&previous.tick()==tick)return;
                var h=p.currentScreenHandler;var block=w.getBlockState(base);
                boolean present=block.isOf(Blocks.BREWING_STAND);
                int fuel=0,time=0,wart=0,powder=0;String potion="empty";
                if(present){
                    if(!(w.getBlockEntity(base) instanceof BrewingStandBlockEntity be)||be.size()!=5||
                            !be.getStack(1).isEmpty()||!be.getStack(2).isEmpty()||
                            !(be.getStack(3).isEmpty()||be.getStack(3).isOf(Items.NETHER_WART))||
                            !(be.getStack(4).isEmpty()||be.getStack(4).isOf(Items.BLAZE_POWDER)))
                        throw new IllegalStateException("Unexpected stand contents");
                    potion=bottle(be.getStack(0));wart=be.getStack(3).getCount();powder=be.getStack(4).getCount();
                    var nbt=be.createNbt(w.getRegistryManager());fuel=nbt.getByte("Fuel");time=nbt.getShort("BrewTime");
                }
                observed.set(new State(System.nanoTime(),tick,p.getUuid(),p.interactionManager.getGameMode().getName(),
                        p.getPos(),p.getInventory().selectedSlot,held(p),h instanceof BrewingStandScreenHandler?h.syncId:
                        h==p.playerScreenHandler?0:-1,h.getCursorStack().getCount(),present,present?mask(block):0,potion,wart,powder,fuel,time));
            }catch(Exception e){failure.compareAndSet(null,e.toString());}finally{observing.set(false);}
        });
    }

    private void owner(MinecraftClient c){
        if(!c.isOnThread()||c.world!=world||c.player!=player||c.getServer()!=server||!c.isIntegratedServerRunning())
            throw new IllegalStateException("Brewing fixture owner changed");
    }
    private void refreshAim(MinecraftClient c){
        if(aim==null||c.currentScreen!=null)return;
        var eye=c.player.getEyePos();var delta=aim.subtract(eye);double distance=delta.length();
        if(distance<=0||distance>4.5)throw new IllegalStateException("Brewing target outside vanilla reach");
        boolean terrain=stage==Stage.PLACE;
        blocks.aim(new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,delta.normalize(),4.5,true,terrain?distance:-1,terrain));
    }
    private BrewingStandScreenHandler handler(MinecraftClient c){
        if(!(c.currentScreen instanceof BrewingStandScreen screen))throw new IllegalStateException("No brewing screen");
        var h=screen.getScreenHandler();
        if(h!=c.player.currentScreenHandler||h.syncId<=0||h.slots.size()!=41)throw new IllegalStateException("Wrong brewing menu");
        return h;
    }
    private static int playerSlot(BrewingStandScreenHandler h,MinecraftClient c,int index){
        return h.slots.stream().filter(s->s.inventory==c.player.getInventory()&&s.getIndex()==index).findFirst().orElseThrow().id;
    }
    private void click(MinecraftClient c,int slotId){
        var slot=handler(c).getSlot(slotId);var screen=c.currentScreen;var origin=(HudHandledScreenAccessor)screen;
        float x=(origin.minecome$originX()+slot.x+8f)/screen.width,y=(origin.minecome$originY()+slot.y+8f)/screen.height;
        if(x<=0||x>=1||y<=0||y>=1)throw new IllegalStateException("Brewing slot outside current screen");
        for(int kind:new int[]{4,5})ui.apply(c,new HudInputProtocol.Event(++events,System.currentTimeMillis(),kind,0,x,y,0));
        mouseClicks++;
    }
    private void command(MinecraftClient c,String text){
        movement.suspend(c);key(c,0xbf);
        if(!HudVanillaUiAdapter.chat(c.currentScreen))throw new IllegalStateException("No chat screen");
        text.codePoints().forEach(cp->ui.apply(c,event(9,cp)));
        if(!ui.chatText(c).equals("/"+text))throw new IllegalStateException("Brewing setup command differs");
        ui.apply(c,event(10,13));ui.apply(c,event(11,13));
        if(c.currentScreen!=null)throw new IllegalStateException("Brewing command did not submit");
        commands.add("/"+text);
    }
    private HudInputProtocol.Event event(int kind,int code){return new HudInputProtocol.Event(++events,System.currentTimeMillis(),kind,code,0,0,0);}
    private void key(MinecraftClient c,int code){ui.apply(c,event(1,code));ui.apply(c,event(2,code));}
    private void rightClick(MinecraftClient c){refreshAim(c);blocks.event(c,event(7,1));blocks.event(c,event(8,1));}
    private void setWalking(MinecraftClient c,boolean held){
        if(walking==held)return;
        walking=held;movement.event(c,event(held?1:2,'W'),System.nanoTime());
    }
    public String captureStage(){
        if(closing||finished||begun==0||ticks<5)return null;
        String name=switch(stage){
            case ACTIVE->opened==null?null:expected==null?"brewing":"resumed";
            case SAVE->"saved";
            case FINISH->product==null?null:"result";
            case CLOSE->"collected";
            default->null;
        };
        if(name==null||queued.contains(name))return null;
        var screen=MinecraftClient.getInstance().currentScreen;
        if(menuImage(name)?!(screen instanceof BrewingStandScreen):screen!=null)return null;
        return name;
    }
    public void captured(HudReadback.Completed frame){
        if(closing||finished)return;
        var meta=JsonParser.parseString(frame.metadata()).getAsJsonObject();
        if(!meta.has("brewing_fixture_stage"))return;
        var name=meta.get("brewing_fixture_stage").getAsString();
        if(CAPTURES.contains(name)&&queued.add(name)&&!samples.offer(new Sample(name,frame)))
            failure.compareAndSet(null,"Brewing capture queue full");
    }
    private static boolean menuImage(String name){return !name.equals("saved")&&!name.equals("collected");}
    private boolean captured(String name){
        var image=images.get(name);if(image==null)return false;
        var m=image.getAsJsonObject("metadata");boolean menu=menuImage(name);
        if(!m.get("screen_kind").getAsString().equals(menu?"BrewingStandScreen":"none")||
                m.get("frame_format").getAsInt()!=2||m.get("screen").getAsInt()!=(menu?1:0)||
                menu&&!m.get("state").getAsString().equals("inventory")||
                image.get("hud_pixels").getAsLong()<1000||!menu&&image.get("world_pixels").getAsLong()<100)
            throw new IllegalStateException("Brewing frame lacks expected menu or model: "+name);
        return true;
    }
    private void writeSample(Sample sample)throws Exception{
        var f=sample.frame();var layers=f.layersBottomUp();HudLayerPixels.require(layers,f.width(),f.height());
        int plane=HudPixels.byteSize(f.width(),f.height()),hud=0,worldPixels=0;
        for(int i=3;i<plane;i+=4){if((layers[i]&255)>8)hud++;if((layers[plane+i]&255)>8)worldPixels++;}
        byte[] png=HudPixels.png(HudPixels.straightTopLeft(f.bottomUp(),f.width(),f.height()),f.width(),f.height());
        String file="brewing-"+sample.stage()+".png";Files.write(directory.resolve(file),png,StandardOpenOption.CREATE_NEW);
        var j=new JsonObject();j.addProperty("stage",sample.stage());j.addProperty("file",file);
        j.addProperty("sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png)));
        j.addProperty("hud_pixels",hud);j.addProperty("world_pixels",worldPixels);
        j.add("metadata",JsonParser.parseString(f.metadata()));images.put(sample.stage(),j);
    }
    private static JsonObject vector(Vec3d v){
        var j=new JsonObject();j.addProperty("x",v.x);j.addProperty("y",v.y);j.addProperty("z",v.z);return j;
    }
    private static JsonObject state(State s){
        var j=new JsonObject();j.addProperty("tick",s.tick());j.addProperty("mode",s.mode());j.addProperty("handler",s.handler());
        j.addProperty("cursor",s.cursor());j.addProperty("stand",s.stand());j.addProperty("bottle_mask",s.mask());
        j.addProperty("bottle",s.bottle());j.addProperty("nether_wart",s.wart());j.addProperty("blaze_powder",s.powder());
        j.addProperty("fuel",s.fuel());j.addProperty("remaining",s.time());j.addProperty("player_stands",s.held().stands());
        j.addProperty("player_water",s.held().water());j.addProperty("player_awkward",s.held().awkward());
        j.addProperty("player_wart",s.held().wart());j.addProperty("player_powder",s.held().powder());return j;
    }
    private void release(MinecraftClient c){
        setWalking(c,false);movement.suspend(c);blocks.suspend(c);if(ui!=null)ui.releaseAndClose(c);
    }
    private void complete(MinecraftClient c,boolean passed,String error){
        if(finished)return;finished=true;
        try{release(c);}catch(Exception e){passed=false;error=e.toString();}
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_brewing_fixture_v1");
        j.addProperty("mode",mode);j.addProperty("world_id",save.id().toString());j.addProperty("player_id",String.valueOf(playerId));
        j.addProperty("result",passed?"passed":"failed");j.addProperty("failure",error);j.addProperty("stage",stage.name());
        j.addProperty("actual_minecraft",true);j.addProperty("standalone_scripted",true);
        j.addProperty("native_input_verified",false);j.addProperty("live_kcd_verified",false);
        j.addProperty("direct_command_api_used",false);j.addProperty("position_writes_used",false);
        j.addProperty("direct_world_inventory_entity_writes",false);j.addProperty("brewing_timer_writes_used",false);
        j.addProperty("resume_verified",passed&&expected!=null);j.addProperty("inventory_suppression_verified",passed);
        j.addProperty("render_pixels_verified",passed);j.addProperty("mouse_clicks",mouseClicks);
        if(first!=null)j.add("first_active",state(first));
        if(opened!=null)j.add("menu_active",state(opened));
        if(product!=null)j.add("result_state",state(product));
        var s=observed.get();if(s!=null)j.add("final_state",state(s));
        if(ui!=null)j.add("pointer",ui.pointerDiagnostics());
        var inputs=new JsonArray();commands.forEach(inputs::add);j.add("submitted_commands",inputs);
        var frames=new JsonArray();for(String key:CAPTURES)if(images.containsKey(key))frames.add(images.get(key).deepCopy());
        j.add("images",frames);
        try{
            save.verifyOwnership();
            Files.writeString(directory.resolve("gameplay-brewing-fixture.json"),j.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        }catch(IOException e){j.addProperty("result","failed");j.addProperty("failure",e.toString());}
        completed.accept(j);
    }
    private void writeLoop(){
        long sequence=0;
        try{
            while(!closing){
                var sample=samples.poll();if(sample!=null)writeSample(sample);
                var p=new JsonObject();p.addProperty("schema",1);p.addProperty("source_kind","standalone_hud_physical_view_fixture");
                p.addProperty("run",identity.run());p.addProperty("patch_run",movement.surface().run());
                p.addProperty("patch_sha256",movement.surface().sha256());p.addProperty("target_pid",identity.targetPid());
                p.addProperty("target_start_filetime",Long.toUnsignedString(identity.targetStart()));
                p.addProperty("seq",++sequence);p.addProperty("utc_ms",System.currentTimeMillis());
                p.add("forward",vector(new Vec3d(1,0,0)));p.add("up",vector(new Vec3d(0,0,1)));
                Path temp=directory.resolve("host-view-fixture.tmp");
                Files.writeString(temp,p.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING);
                HudFixtureCameraFiles.replace(temp,directory.resolve("host-view.json"));Thread.sleep(25);
            }
        }catch(Exception e){failure.compareAndSet(null,e.toString());}
    }
    public void close(){
        if(closing)return;closing=true;
        var c=MinecraftClient.getInstance();if(c.isOnThread()&&c.player==player&&!finished)release(c);
    }
}
