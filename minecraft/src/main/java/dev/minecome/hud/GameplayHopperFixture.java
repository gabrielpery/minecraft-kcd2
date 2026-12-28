package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayWorld;
import dev.minecome.hud.mixin.HudHandledScreenAccessor;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.block.Blocks;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.HopperBlock;
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.block.entity.HopperBlockEntity;
import net.minecraft.block.enums.ChestType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.gui.screen.ingame.HopperScreen;
import net.minecraft.entity.ItemEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.HopperScreenHandler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** Standalone Survival lock, transfer and reload. Inspected Yarn 1.21.1+build.3
 * HopperScreenHandler.<init> (13..184): five container slots precede the player.
 * HopperBlockEntity.insertAndExtract (16..86) gates on ENABLED and sets eight
 * ticks of cooldown. insert (72..87) removes one item. Only vanilla inputs
 * change the world. Physical inventory reads run on the integrated server. */
public final class GameplayHopperFixture {
    private static final int GEMS=7;
    private static final List<String> SETUP=List.of(
            "gamemode survival",
            "item replace entity @s hotbar.0 with minecraft:chest",
            "item replace entity @s hotbar.1 with minecraft:hopper",
            "item replace entity @s hotbar.2 with minecraft:cobblestone",
            "item replace entity @s hotbar.3 with minecraft:redstone_block",
            "item replace entity @s hotbar.4 with minecraft:iron_pickaxe",
            "item replace entity @s hotbar.5 with minecraft:diamond "+GEMS);
    private enum Stage {START, SETUP, CHEST, SNEAK, HOPPER, SELECT_BASE, BASE, SELECT_POWER, POWER,
        SELECT_MENU, OPEN, PICKUP, LOCK, CLOSED, PICKAXE, BREAK, TRANSFER, SAVE, CHEST_MENU, CLOSE}
    private record Stock(int chests,int hoppers,int cobble,int redstone,int picks,int damage,int diamonds){
        static final Stock EMPTY=new Stock(0,0,0,0,0,0,0), INITIAL=new Stock(1,1,1,1,1,0,GEMS);
        static Stock read(Inventory inv){
            return new Stock(inv.count(Items.CHEST),inv.count(Items.HOPPER),inv.count(Items.COBBLESTONE),
                    inv.count(Items.REDSTONE_BLOCK),inv.count(Items.IRON_PICKAXE),inv.getStack(4).getDamage(),inv.count(Items.DIAMOND));
        }
    }
    private record State(long at,int tick,String mode,Vec3d pos,int selected,boolean sneaking,Stock held,
                         int menu,int handler,int cursor,int chest,int hopper,boolean support,boolean powered,
                         boolean enabled,int loose){
        boolean installed(){return chest>=0&&hopper>=0&&support&&enabled!=powered;}
        boolean locked(){return installed()&&powered&&hopper==GEMS&&chest==0;}
        boolean delivered(){return installed()&&enabled&&hopper==0&&chest==GEMS;}
        void balance(){
            // Only the mined power source may be loose or picked up on reload.
            if(held.chests()+(chest>=0?1:0)!=1||held.hoppers()+(hopper>=0?1:0)!=1||
                    held.cobble()+(support?1:0)!=1||held.redstone()+loose+(powered?1:0)!=1||
                    held.picks()!=1||held.diamonds()+cursor+Math.max(0,chest)+Math.max(0,hopper)!=GEMS)
                throw new IllegalStateException("Hopper inventory imbalance "+this);
        }
        JsonObject json(){
            var j=new JsonObject();j.addProperty("tick",tick);j.addProperty("mode",mode);j.addProperty("handler",handler);
            j.addProperty("menu_slots",menu);j.addProperty("cursor",cursor);j.addProperty("chest_diamonds",chest);
            j.addProperty("hopper_diamonds",hopper);j.addProperty("player_diamonds",held.diamonds());
            j.addProperty("installed",installed());j.addProperty("enabled",enabled);j.addProperty("powered",powered);
            j.addProperty("pickaxe_damage",held.damage());j.addProperty("player_redstone_blocks",held.redstone());
            j.addProperty("dropped_redstone_blocks",loose);return j;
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
    private final boolean reopen;
    private final AtomicReference<State> observed=new AtomicReference<>();
    private final AtomicReference<String> failure=new AtomicReference<>();
    private final AtomicBoolean observing=new AtomicBoolean();
    private final ArrayBlockingQueue<Sample> samples=new ArrayBlockingQueue<>(2);
    private final Map<String,JsonObject> images=new ConcurrentHashMap<>();
    private final Set<String> queued=new LinkedHashSet<>();
    private final JsonArray commands=new JsonArray();
    private final JsonObject checks=new JsonObject();
    private MinecraftServer server;
    private Object world,player;
    private UUID playerId;
    private BlockPos chest,hopper,support,power;
    private HudVanillaUiAdapter ui;
    private Vec3d aim;
    private volatile boolean closing,finished;
    private long begun,stageAt,events;
    private int clicks,lastTick=-1;
    private Stage stage=Stage.START;
    private String capture;
    private State menuStart,partial;
    private boolean shift,walking;

    public GameplayHopperFixture(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,
            HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completed)throws IOException{
        if(!Set.of("hopper-build","hopper-reopen").contains(mode)||!Boolean.getBoolean("minecome.gameplayWorldBlocks")||
                !Boolean.getBoolean("minecome.gameplayStandalone"))throw new IllegalArgumentException("Standalone hopper fixture required");
        this.mode=mode;this.blocks=blocks;this.movement=movement;this.save=save;this.identity=identity;
        this.directory=directory.toRealPath();this.completed=completed;reopen=mode.equals("hopper-reopen");
        save.verifyOwnership();witness=save.directory().resolve("minecome-hopper-fixture.json");
        if(save.newlyCreated()==reopen||Files.exists(this.directory.resolve("host-view.json"))||
                Files.exists(this.directory.resolve("gameplay-hopper-fixture.json"))||
                (reopen?!Files.isRegularFile(witness,LinkOption.NOFOLLOW_LINKS)||Files.size(witness)>4096:
                        Files.exists(witness,LinkOption.NOFOLLOW_LINKS)))throw new IOException("Wrong hopper save or output directory");
        var worker=new Thread(this::writeLoop,"MineComeHopperFixture");worker.setDaemon(true);worker.start();
    }
    private JsonObject witnessData(State s){
        var j=new JsonObject();j.addProperty("kind","minecome_hopper_witness_v1");
        j.addProperty("world_id",save.id().toString());j.addProperty("player_id",playerId.toString());
        j.addProperty("hopper",s.hopper());j.addProperty("chest",s.chest());j.addProperty("damage",s.held().damage());
        return j;
    }
    private void begin(MinecraftClient c)throws IOException{
        if(!c.isOnThread()||c.world==null||c.player==null||c.getServer()==null||!c.isIntegratedServerRunning())
            throw new IllegalStateException("Owned integrated client required");
        save.verifyOwnership();world=c.world;player=c.player;server=c.getServer();playerId=c.player.getUuid();
        ui=new HudVanillaUiAdapter(c,true,true);
        chest=new BlockPos(2,64,0);hopper=chest.up();support=chest.north();power=support.up();
        for(var pos:List.of(chest,support)){
            var v=Vec3d.ofCenter(pos);
            if(!movement.surface().containsFeet(v.x,v.z,.3)||movement.surface().heightAt(v.x,v.z)!=pos.getY())
                throw new IllegalStateException("Unexpected hopper terrain");
        }
        begun=stageAt=System.nanoTime();
    }
    private void owner(MinecraftClient c){
        if(!c.isOnThread()||c.world!=world||c.player!=player||c.getServer()!=server||!c.isIntegratedServerRunning())
            throw new IllegalStateException("Hopper fixture owner changed");
    }
    public void beforeTick(MinecraftClient c){
        if(closing||finished||begun==0)return;
        try{owner(c);movement.authority(c,System.nanoTime(),true);refreshAim(c);}
        catch(Exception e){finish(c,e.toString());}
    }
    public GameplayWorldRenderer.View view(){
        var c=MinecraftClient.getInstance();if(begun==0||closing||finished||c.player!=player)return null;
        var eye=c.player.getEyePos();var f=Vec3d.ofCenter(chest).add(0,.5,-.5).subtract(eye).normalize();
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
                throw new IllegalStateException("Hopper timeout at "+stage+" "+blocks.evidence(c).get("last_result")+" "+s);
            if(s==null||s.tick()==lastTick||s.at()<stageAt||now<s.at()||now-s.at()>500_000_000L)return;
            lastTick=s.tick();
            if(stage!=Stage.START&&stage!=Stage.SETUP){
                if(!s.mode().equals("survival"))throw new IllegalStateException("Left Survival");
                s.balance();
            }
            advance(c,s);
        }catch(Exception e){finish(c,e.toString());}
    }
    private void next(Stage value){stage=value;stageAt=System.nanoTime();aim=null;capture=null;}
    private void advance(MinecraftClient c,State s)throws IOException{
        switch(stage){
            case START->{
                if(reopen){
                    if(!movement.evidence(c).get("resume_position_restored").getAsBoolean())return;
                    s.balance();
                    if(!s.mode().equals("survival")||!s.delivered()||s.held().damage()!=1||s.menu()!=0||
                            !JsonParser.parseString(Files.readString(witness)).equals(witnessData(s)))
                        throw new IllegalStateException("Hopper save, contents or player changed "+s);
                    if(!matches(c,s))return;
                    checks.add("reloaded",s.json());key(c,'9');next(Stage.SELECT_MENU);
                }else{
                    if(!s.mode().equals("creative")||!s.held().equals(Stock.EMPTY)||s.loose()!=0||s.menu()!=0||
                            s.chest()!=-1||s.hopper()!=-1||s.support()||s.powered()||!blocks.ownedBlocks().isEmpty())
                        throw new IllegalStateException("Initial hopper area or stock differs "+s);
                    next(Stage.SETUP);
                }
            }
            case SETUP->{
                if(commands.size()<SETUP.size()){command(c,SETUP.get(commands.size()));return;}
                if(!s.mode().equals("survival")||!s.held().equals(Stock.INITIAL)||!Stock.read(c.player.getInventory()).equals(s.held())||
                        !selected(c,s,0,Items.CHEST))return;
                use(c,Stage.CHEST,Vec3d.ofCenter(chest).add(0,-.5,0));
            }
            case CHEST->{
                if(blocks.hasPendingAction()||s.chest()!=0||!blocks.ownedBlocks().equals(Set.of(chest))||!validChest(c.world))return;
                key(c,'2');sneak(c,true);next(Stage.SNEAK);
            }
            case SNEAK->{
                if(!s.sneaking()||!c.player.isSneaking()||!selected(c,s,1,Items.HOPPER))return;
                use(c,Stage.HOPPER,Vec3d.ofCenter(chest).add(0,.375,0));
            }
            case HOPPER->{
                if(blocks.hasPendingAction()||s.hopper()!=0||!s.enabled()||!validHopper(c.world,true)||
                        !blocks.ownedBlocks().equals(Set.of(chest,hopper)))return;
                sneak(c,false);key(c,'3');next(Stage.SELECT_BASE);
            }
            case SELECT_BASE->{
                if(s.sneaking()||c.player.isSneaking()||!selected(c,s,2,Items.COBBLESTONE))return;
                use(c,Stage.BASE,Vec3d.ofCenter(support).add(0,-.5,0));
            }
            case BASE->{
                if(!matches(c,s)||!s.enabled())return;
                key(c,'4');next(Stage.SELECT_POWER);
            }
            case SELECT_POWER->{
                if(selected(c,s,3,Items.REDSTONE_BLOCK))use(c,Stage.POWER,Vec3d.ofCenter(support).add(0,.5,0));
            }
            case POWER->{
                if(!matches(c,s)||!s.powered()||!image("powered"))return;
                key(c,'9');next(Stage.SELECT_MENU);
            }
            case SELECT_MENU->{
                if(!selected(c,s,8,Items.AIR)||!matches(c,s))return;
                use(c,Stage.OPEN,Vec3d.ofCenter(hopper).add(0,.25,0));
            }
            case OPEN->{
                if(!menuReady(c,s,5)||s.hopper()!=0)return;
                if(reopen){
                    if(!s.delivered()||!image("empty"))return;
                    checks.add("empty",s.json());key(c,'E');next(Stage.CLOSED);
                }else{
                    if(!s.powered()||s.chest()!=0||s.held().diamonds()!=GEMS)return;
                    var from=c.player.currentScreenHandler.slots.stream().filter(slot->slot.inventory==c.player.getInventory()&&
                            slot.getIndex()==5&&slot.getStack().isOf(Items.DIAMOND)).findFirst().orElseThrow();
                    click(c,from.id);next(Stage.PICKUP);
                }
            }
            case PICKUP->{
                if(s.menu()!=5||s.cursor()!=GEMS||s.held().diamonds()!=0||!s.powered()||!menuReady(c,s,5))return;
                click(c,0);next(Stage.LOCK);
            }
            case LOCK->{
                if(!s.locked()||!menuReady(c,s,5))return;
                if(menuStart==null){menuStart=s;checks.add("deposit",s.json());walk(c,true);}
                if(s.pos().distanceTo(menuStart.pos())>.02||c.player.getPos().distanceTo(menuStart.pos())>.02)
                    throw new IllegalStateException("Movement escaped the hopper screen");
                if(s.tick()-menuStart.tick()<20||!image("locked"))return;
                checks.add("locked",s.json());walk(c,false);key(c,'E');next(Stage.CLOSED);
            }
            case CLOSED->{
                if(c.currentScreen!=null||s.menu()!=0||!matches(c,s))return;
                if(reopen&&s.delivered())use(c,Stage.CHEST_MENU,Vec3d.ofCenter(chest));
                else if(!reopen&&s.locked()){key(c,'5');next(Stage.PICKAXE);}
            }
            case PICKAXE->{
                if(!selected(c,s,4,Items.IRON_PICKAXE)||!s.locked())return;
                next(Stage.BREAK);aim=Vec3d.ofCenter(power);refreshAim(c);blocks.event(c,event(7,0));
            }
            case BREAK->{
                if(blocks.hasPendingAction()||!c.world.getBlockState(power).isAir())return;
                blocks.event(c,event(8,0));next(Stage.TRANSFER);
            }
            case TRANSFER->{
                if(!matches(c,s)||s.powered()||s.held().damage()!=1||s.menu()!=0)return;
                if(s.held().diamonds()!=0||s.cursor()!=0)throw new IllegalStateException("Transfer touched player");
                if(s.chest()>0&&s.hopper()>0&&partial==null){partial=s;checks.add("transferring",s.json());}
                if(!s.delivered())return;
                if(partial==null)throw new IllegalStateException("No intermediate hopper transfer observed");
                checks.add("delivered",s.json());next(Stage.SAVE);
            }
            case SAVE->{
                if(!s.delivered()||!matches(c,s)||c.currentScreen!=null||s.menu()!=0||!image("saved"))return;
                save.verifyOwnership();Files.writeString(witness,witnessData(s).toString(),StandardOpenOption.CREATE_NEW);
                finish(c,null);
            }
            case CHEST_MENU->{
                if(!s.delivered()||!menuReady(c,s,27)||!image("received"))return;
                checks.add("received",s.json());key(c,'E');next(Stage.CLOSE);
            }
            case CLOSE->{
                if(c.currentScreen!=null||s.menu()!=0||!s.delivered()||!matches(c,s)||!image("resumed"))return;
                finish(c,null);
            }
        }
    }
    private boolean validChest(World w){
        var state=w.getBlockState(chest);
        return state.isOf(Blocks.CHEST)&&state.get(ChestBlock.CHEST_TYPE)==ChestType.SINGLE&&
                state.get(ChestBlock.FACING)==Direction.WEST&&!state.get(ChestBlock.WATERLOGGED)&&
                w.getBlockEntity(chest) instanceof ChestBlockEntity be&&be.size()==27&&!be.isRemoved();
    }
    private boolean validHopper(World w,boolean enabled){
        var state=w.getBlockState(hopper);
        return state.isOf(Blocks.HOPPER)&&state.get(HopperBlock.FACING)==Direction.DOWN&&state.get(HopperBlock.ENABLED)==enabled&&
                w.getBlockEntity(hopper) instanceof HopperBlockEntity be&&be.size()==5&&!be.isRemoved();
    }
    private boolean matches(MinecraftClient c,State s){
        return !blocks.hasPendingAction()&&s.installed()&&validChest(c.world)&&validHopper(c.world,s.enabled())&&
                c.world.getBlockState(support).isOf(Blocks.COBBLESTONE)&&
                (s.powered()?c.world.getBlockState(power).isOf(Blocks.REDSTONE_BLOCK):c.world.getBlockState(power).isAir())&&
                blocks.ownedBlocks().equals(s.powered()?Set.of(chest,hopper,support,power):Set.of(chest,hopper,support))&&
                Stock.read(c.player.getInventory()).equals(s.held());
    }
    private static int gems(ItemStack stack){
        if(!stack.isEmpty()&&!stack.isOf(Items.DIAMOND))throw new IllegalStateException("Unexpected hopper stack "+stack);
        return stack.getCount();
    }
    private static int contents(Inventory inv){
        for(int i=1;i<inv.size();i++)if(!inv.getStack(i).isEmpty())throw new IllegalStateException("Unexpected occupied slot "+i);
        return gems(inv.getStack(0));
    }
    private void observe(){
        if(!observing.compareAndSet(false,true))return;
        server.execute(()->{
            try{
                if(closing||finished)return;
                var p=server.getPlayerManager().getPlayer(playerId);var w=server.getOverworld();
                if(!server.isOnThread()||p==null||p.getWorld()!=w||!p.getUuid().equals(playerId)||
                        !save.saveName().equals(server.getSaveProperties().getLevelName()))throw new IllegalStateException("Hopper server owner changed");
                int tick=server.getTicks();var previous=observed.get();if(previous!=null&&previous.tick()==tick)return;
                boolean enabled=w.getBlockState(hopper).isOf(Blocks.HOPPER)&&w.getBlockState(hopper).get(HopperBlock.ENABLED);
                boolean powered=w.getBlockState(power).isOf(Blocks.REDSTONE_BLOCK),base=w.getBlockState(support).isOf(Blocks.COBBLESTONE);
                if(!w.getBlockState(chest).isAir()&&!validChest(w)||!w.getBlockState(hopper).isAir()&&!validHopper(w,enabled)||
                        !w.getBlockState(support).isAir()&&!base||!w.getBlockState(power).isAir()&&!powered)
                    throw new IllegalStateException("Unexpected hopper layout, facing or block entity");
                var box=(ChestBlockEntity)w.getBlockEntity(chest);var funnel=(HopperBlockEntity)w.getBlockEntity(hopper);
                var h=p.currentScreenHandler;int slots=0;
                if(h instanceof HopperScreenHandler)slots=5;
                else if(h instanceof GenericContainerScreenHandler m&&m.getRows()==3&&m.getInventory()==box)slots=27;
                else if(h!=p.playerScreenHandler)throw new IllegalStateException("Unexpected hopper handler");
                if(slots!=0){
                    var inventory=slots==5?funnel:box;
                    if(h.syncId<=0||h.slots.size()!=slots+36||inventory==null)throw new IllegalStateException("Missing container");
                    for(int i=0;i<slots;i++)if(h.getSlot(i).inventory!=inventory||h.getSlot(i).getIndex()!=i)
                        throw new IllegalStateException("Handler not bound to the placed container");
                }
                int loose=0;
                for(var item:w.getEntitiesByClass(ItemEntity.class,new Box(chest).expand(8),e->!e.isRemoved()&&!e.getStack().isEmpty())){
                    if(!item.getStack().isOf(Items.REDSTONE_BLOCK))throw new IllegalStateException("Unexpected loose item "+item.getStack());
                    loose+=item.getStack().getCount();
                }
                observed.set(new State(System.nanoTime(),tick,p.interactionManager.getGameMode().getName(),p.getPos(),
                        p.getInventory().selectedSlot,p.isSneaking(),Stock.read(p.getInventory()),slots,slots==0?0:h.syncId,
                        gems(h.getCursorStack()),box==null?-1:contents(box),funnel==null?-1:contents(funnel),base,powered,enabled,loose));
            }catch(Exception e){failure.compareAndSet(null,e.toString());}finally{observing.set(false);}
        });
    }
    private boolean menuReady(MinecraftClient c,State s,int slots){
        if(!matches(c,s)||s.menu()!=slots)return false;
        var h=c.player.currentScreenHandler;
        if(slots==5){
            if(!(c.currentScreen instanceof HopperScreen screen)||screen.getScreenHandler()!=h)return false;
        }else if(!(c.currentScreen instanceof GenericContainerScreen screen)||screen.getScreenHandler()!=h||
                screen.getScreenHandler().getRows()!=3)return false;
        if(h.syncId!=s.handler()||h.slots.size()!=slots+36||gems(h.getCursorStack())!=s.cursor())return false;
        var inv=h.getSlot(0).inventory;
        return inv.size()==slots&&contents(inv)==(slots==5?s.hopper():s.chest());
    }
    private static boolean selected(MinecraftClient c,State s,int slot,Item item){
        var stack=c.player.getMainHandStack();
        return s.selected()==slot&&c.player.getInventory().selectedSlot==slot&&(item==Items.AIR?stack.isEmpty():stack.isOf(item));
    }
    private void refreshAim(MinecraftClient c){
        if(aim==null||c.currentScreen!=null)return;
        var eye=c.player.getEyePos();var delta=aim.subtract(eye);double distance=delta.length();
        if(distance<=0||distance>4.5)throw new IllegalStateException("Hopper target outside vanilla reach");
        boolean ground=stage==Stage.CHEST||stage==Stage.BASE;
        blocks.aim(new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,delta.normalize(),4.5,true,ground?distance:-1,ground));
    }
    private void use(MinecraftClient c,Stage stage,Vec3d target){
        next(stage);aim=target;refreshAim(c);blocks.event(c,event(7,1));blocks.event(c,event(8,1));
    }
    private void click(MinecraftClient c,int id){
        var screen=c.currentScreen;var origin=(HudHandledScreenAccessor)screen;
        var slot=c.player.currentScreenHandler.getSlot(id);
        float x=(origin.minecome$originX()+slot.x+8f)/screen.width,y=(origin.minecome$originY()+slot.y+8f)/screen.height;
        if(x<=0||x>=1||y<=0||y>=1)throw new IllegalStateException("Hopper slot outside current screen");
        for(int kind:new int[]{4,5})ui.apply(c,new HudInputProtocol.Event(++events,System.currentTimeMillis(),kind,0,x,y,0));
        clicks++;
    }
    private void command(MinecraftClient c,String text){
        movement.suspend(c);key(c,0xbf);
        if(!HudVanillaUiAdapter.chat(c.currentScreen))throw new IllegalStateException("No chat screen");
        text.codePoints().forEach(cp->ui.apply(c,event(9,cp)));
        if(!ui.chatText(c).equals("/"+text))throw new IllegalStateException("Hopper setup command differs");
        ui.apply(c,event(10,13));ui.apply(c,event(11,13));
        if(c.currentScreen!=null)throw new IllegalStateException("Hopper command did not submit");
        commands.add("/"+text);
    }
    private HudInputProtocol.Event event(int kind,int code){return new HudInputProtocol.Event(++events,System.currentTimeMillis(),kind,code,0,0,0);}
    private void key(MinecraftClient c,int code){ui.apply(c,event(1,code));ui.apply(c,event(2,code));}
    private void sneak(MinecraftClient c,boolean down){
        if(shift==down)return;
        shift=down;movement.event(c,event(down?1:2,0x10),System.nanoTime());
    }
    private void walk(MinecraftClient c,boolean down){
        if(walking==down)return;
        walking=down;movement.event(c,event(down?1:2,'W'),System.nanoTime());
    }
    private static String screenKind(String name){
        return switch(name){case "locked","empty"->"HopperScreen";case "received"->"GenericContainerScreen";default->"none";};
    }
    private boolean image(String name){
        capture=name;var picture=images.get(name);if(picture==null)return false;
        if(picture.get("hud_pixels").getAsLong()<1000||
                screenKind(name).equals("none")&&picture.get("world_pixels").getAsLong()<100)
            throw new IllegalStateException("Missing hopper pixels "+name);
        return true;
    }
    public String captureStage(){return closing||finished||capture==null||queued.contains(capture)?null:capture;}
    public void captured(HudReadback.Completed frame){
        var name=captureStage();if(name==null)return;
        var meta=JsonParser.parseString(frame.metadata()).getAsJsonObject();
        boolean menu=!screenKind(name).equals("none");
        if(!meta.has("hopper_fixture_stage")||!meta.get("hopper_fixture_stage").getAsString().equals(name)||
                !meta.get("screen_kind").getAsString().equals(screenKind(name))||meta.get("screen").getAsInt()!=(menu?1:0)||
                meta.get("frame_format").getAsInt()!=2||menu&&!meta.get("state").getAsString().equals("inventory")||
                !menu&&meta.get("rendered_world_blocks").getAsInt()!=(name.equals("powered")?4:3))return;
        queued.add(name);
        if(!samples.offer(new Sample(name,frame)))failure.compareAndSet(null,"Hopper capture queue full");
    }
    private void writeLoop(){
        long sequence=0;
        try{
            while(!closing){
                var sample=samples.poll();
                if(sample!=null)images.put(sample.name(),GameplayWorkstationFiles.writeImage(directory,"hopper",sample.name(),
                        sample.frame(),screenKind(sample.name()).equals("none")));
                GameplayWorkstationFiles.publishView(directory,identity,movement,++sequence,new Vec3d(1,0,0));
                Thread.sleep(25);
            }
        }catch(Exception e){failure.compareAndSet(null,e.toString());}
    }
    private void release(MinecraftClient c){
        sneak(c,false);walk(c,false);movement.suspend(c);blocks.suspend(c);if(ui!=null)ui.releaseAndClose(c);
    }
    private void finish(MinecraftClient c,String error){
        if(finished)return;finished=true;
        try{release(c);}catch(Exception e){error=e.toString();}
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_hopper_fixture_v1");
        j.addProperty("mode",mode);j.addProperty("world_id",save.id().toString());j.addProperty("player_id",String.valueOf(playerId));
        j.addProperty("result",error==null?"passed":"failed");j.addProperty("failure",error);j.addProperty("stage",stage.name());
        j.addProperty("actual_minecraft",true);j.addProperty("standalone_scripted",true);
        j.addProperty("native_input_verified",false);j.addProperty("live_kcd_verified",false);
        j.addProperty("direct_command_api_used",false);j.addProperty("position_writes_used",false);
        j.addProperty("direct_world_inventory_entity_writes",false);
        j.addProperty("resume_verified",error==null&&reopen);j.addProperty("inventory_suppression_verified",error==null&&!reopen);
        j.addProperty("render_pixels_verified",error==null);j.addProperty("mouse_clicks",clicks);
        j.add("submitted_commands",commands);j.add("checks",checks);
        var s=observed.get();if(s!=null)j.add("final_state",s.json());
        if(ui!=null)j.add("pointer",ui.pointerDiagnostics());
        var frames=new JsonArray();for(String name:queued)if(images.containsKey(name))frames.add(images.get(name));
        j.add("images",frames);
        try{
            save.verifyOwnership();Files.writeString(directory.resolve("gameplay-hopper-fixture.json"),j.toString(),StandardOpenOption.CREATE_NEW);
        }catch(IOException e){j.addProperty("result","failed");j.addProperty("failure",e.toString());}
        completed.accept(j);
    }
    public void close(){
        if(closing)return;closing=true;
        var c=MinecraftClient.getInstance();if(c.isOnThread()&&c.player==player&&!finished)release(c);
    }
}
