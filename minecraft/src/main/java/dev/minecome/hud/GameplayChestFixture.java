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
import net.minecraft.block.entity.ChestBlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.entity.ItemEntity;
import net.minecraft.inventory.DoubleInventory;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import net.minecraft.screen.GenericContainerScreenHandler;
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

/** Standalone Survival two-chest storage, persisted split and mining check.
 * Yarn 1.21.1+build.3 ChestBlock.getPlacementState, DoubleInventory.isPart,
 * GenericContainerScreenHandler.getRows. Read the physical block entities on
 * the integrated server thread to find the diamond-bearing half, independently
 * of the slot order in the rendered menu. All edits use normal client input. */
public final class GameplayChestFixture {
    private static final String WITNESS="minecome-chest-fixture.json";
    private static final List<String> COMMANDS=List.of(
            "gamemode survival",
            "item replace entity @s hotbar.0 with minecraft:chest 2",
            "item replace entity @s hotbar.1 with minecraft:diamond 7",
            "item replace entity @s hotbar.2 with minecraft:cobblestone 16",
            "item replace entity @s hotbar.3 with minecraft:iron_axe",
            "item replace entity @s hotbar.4 with minecraft:oak_planks");
    private static final List<String> CAPTURES=List.of("single","paired","stored","resumed","split","remaining");
    private enum Stage {START, SETUP, FIRST, PAIR, SNEAK, COVER, ATTEMPT, BLOCKED, UNCOVER, CLEAR, SELECT, OPEN, DEPOSIT, CLOSED, AXE, BREAK, SPLIT, SINGLE, CLOSE}
    private record Sample(String stage,HudReadback.Completed frame){}
    private record Stock(int chests,int diamonds,int cobble,int axes,int wear,int planks){
        static final Stock EMPTY=new Stock(0,0,0,0,0,0), SETUP=new Stock(2,7,16,1,0,1),
                STORED=new Stock(0,0,0,1,1,0), MINED=new Stock(0,0,0,1,2,0),
                PLANK=new Stock(0,0,0,0,0,1), CONTENTS=new Stock(1,7,0,0,0,0);
        Stock plus(Stock other){
            return new Stock(chests+other.chests,diamonds+other.diamonds,cobble+other.cobble,
                    axes+other.axes,wear+other.wear,planks+other.planks);
        }
    }
    private record Half(String type,int diamonds,int cobble){
        boolean empty(){return diamonds==0&&cobble==0;}
        boolean gems(){return diamonds==7&&cobble==0;}
        boolean stone(){return diamonds==0&&cobble==16;}
        boolean single(){return type.equals("SINGLE");}
        boolean air(){return type.equals("AIR");}
        JsonObject json(){
            var j=new JsonObject();j.addProperty("type",type);j.addProperty("diamonds",diamonds);j.addProperty("cobble",cobble);return j;
        }
    }
    private record State(long at,int tick,UUID player,String mode,Vec3d pos,int selected,Stock held,
                         int handler,int rows,int cursor,Half south,Half north,Stock dropped,boolean sneaking,boolean covered){
        boolean pair(){return south.type().equals("LEFT")&&north.type().equals("RIGHT")||
                north.type().equals("LEFT")&&south.type().equals("RIGHT");}
        boolean loaded(){return pair()&&held.plus(dropped).equals(Stock.STORED.plus(Stock.PLANK))&&cursor==0&&!covered&&
                (south.gems()&&north.stone()||south.stone()&&north.gems());}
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
    private BlockPos base,north,toBreak,survivor;
    private Vec3d aim;
    private HudVanillaUiAdapter ui;
    private volatile boolean closing,finished,sawSplitDrops;
    private boolean walking,shift,lidBlocked;
    private long begun,stageAt,events;
    private int lastClickTick=-5,mouseClicks,ticks;
    private Stage stage=Stage.START;
    private State stored,reopened,split,remaining,start;

    public GameplayChestFixture(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,
            HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completed)throws IOException{
        if(!Set.of("chest","chest-resume").contains(mode)||!Boolean.getBoolean("minecome.gameplayWorldBlocks")||
                !Boolean.getBoolean("minecome.gameplayStandalone"))throw new IllegalArgumentException("Standalone chest fixture required");
        this.mode=mode;this.blocks=blocks;this.movement=movement;this.save=save;this.identity=identity;
        this.directory=directory.toRealPath();this.completed=completed;
        save.verifyOwnership();witness=save.directory().resolve(WITNESS);
        if(Files.exists(this.directory.resolve("host-view.json"))||Files.exists(this.directory.resolve("gameplay-chest-fixture.json")))
            throw new IOException("Chest fixture output exists");
        if(mode.equals("chest")){
            if(!save.newlyCreated()||Files.exists(witness,LinkOption.NOFOLLOW_LINKS))throw new IOException("New owned chest save required");
            expected=null;
        }else{
            if(save.newlyCreated()||!Files.isRegularFile(witness,LinkOption.NOFOLLOW_LINKS)||Files.size(witness)>8192)
                throw new IOException("Missing chest witness");
            expected=JsonParser.parseString(Files.readString(witness)).getAsJsonObject();
            if(!expected.get("kind").getAsString().equals("minecome_chest_witness_v1")||
                    !expected.get("world_id").getAsString().equals(save.id().toString())||
                    !expected.has("south")||!expected.has("north"))
                throw new IOException("Saved chest identity differs");
        }
        var worker=new Thread(this::writeLoop,"MineComeChestFixture");worker.setDaemon(true);worker.start();
    }

    public void beforeTick(MinecraftClient c){
        if(closing||finished||begun==0)return;
        try{owner(c);movement.authority(c,System.nanoTime(),true);refreshAim(c);}
        catch(Exception e){complete(c,false,e.toString());}
    }
    public GameplayWorldRenderer.View view(){
        var c=MinecraftClient.getInstance();if(begun==0||closing||finished||c.player!=player)return null;
        var eye=c.player.getEyePos();var f=Vec3d.ofCenter(base).add(0,0,-.5).subtract(eye).normalize();
        var right=f.crossProduct(new Vec3d(0,1,0)).normalize();
        return new GameplayWorldRenderer.View(eye,f,right.crossProduct(f).normalize(),Math.toRadians(70));
    }
    public GameplayBlocks.Aim renderAim(){return null;}
    private void begin(MinecraftClient c)throws IOException{
        if(!c.isOnThread()||c.world==null||c.player==null||c.getServer()==null||!c.isIntegratedServerRunning())
            throw new IllegalStateException("Owned integrated client required");
        save.verifyOwnership();world=c.world;player=c.player;server=c.getServer();playerId=c.player.getUuid();
        ui=new HudVanillaUiAdapter(c,true,true);
        if(!movement.surface().containsFeet(2.5,.5,.3))throw new IllegalStateException("Chest target lacks terrain");
        base=BlockPos.ofFloored(2.5,movement.surface().heightAt(2.5,.5),.5);north=base.north();
        if(base.getY()!=64||movement.surface().heightAt(2.5,-.5)!=64)throw new IllegalStateException("Unexpected chest terrain");
        begun=stageAt=System.nanoTime();
    }
    public void tick(MinecraftClient c){
        if(closing||finished)return;
        try{
            if(failure.get()!=null)throw new IllegalStateException(failure.get());
            if(!movement.ready()||!blocks.ready())return;
            if(begun==0)begin(c);
            owner(c);long now=System.nanoTime();var s=observed.get();
            if((stage==Stage.FIRST||stage==Stage.PAIR||stage==Stage.COVER||stage==Stage.OPEN||stage==Stage.SINGLE)&&now-stageAt>3_000_000_000L&&
                    !blocks.hasPendingAction()&&blocks.evidence(c).get("rejections").getAsLong()>(lidBlocked?1:0))
                throw new IllegalStateException("Chest action refused at "+stage+": "+blocks.evidence(c).get("last_result"));
            if(now-begun>76_000_000_000L||now-stageAt>14_000_000_000L)
                throw new IllegalStateException("Chest timeout at "+stage+" last="+blocks.evidence(c).get("last_result")+" state="+s);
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
            throw new IllegalStateException("Left Survival during chest check");
        switch(stage){
            case START->{
                if(expected==null){
                    if(!s.held().equals(Stock.EMPTY)||!s.dropped().equals(Stock.EMPTY)||!s.south().air()||
                            !s.north().air()||!blocks.ownedBlocks().isEmpty())throw new IllegalStateException("Initial chest area occupied");
                    next(Stage.SETUP);
                }else{
                    if(!movement.evidence(c).get("resume_position_restored").getAsBoolean())return;
                    if(!playerId.toString().equals(expected.get("player_id").getAsString())||!s.mode().equals("survival")||
                            !s.loaded()||!s.south().json().equals(expected.get("south"))||!s.north().json().equals(expected.get("north")))
                        throw new IllegalStateException("Chest halves or stored stacks changed across save: "+s);
                    if(!pairReady(c,s))return;
                    stored=s;key(c,'9');next(Stage.SELECT);
                }
            }
            case SETUP->{
                if(commands.size()<COMMANDS.size()){command(c,COMMANDS.get(commands.size()));return;}
                if(!s.mode().equals("survival")||!s.held().equals(Stock.SETUP)||!held(c.player).equals(s.held())||
                        !c.player.getMainHandStack().isOf(Items.CHEST))return;
                place(c,base,Stage.FIRST);
            }
            case FIRST->{
                if(blocks.hasPendingAction()||!s.south().single()||!s.north().air()||s.held().chests()!=1||
                        !blocks.ownedBlocks().equals(Set.of(base))||!clientMatches(c,base,s.south())||!image("single"))return;
                place(c,north,Stage.PAIR);
            }
            case PAIR->{
                if(!pairReady(c,s)||!s.south().empty()||!s.north().empty()||s.held().chests()!=0||!image("paired"))return;
                key(c,'5');sneak(c,true);next(Stage.SNEAK);
            }
            case SNEAK->{
                if(!c.player.isSneaking()||!s.sneaking()||s.selected()!=4||!c.player.getMainHandStack().isOf(Items.OAK_PLANKS))return;
                aim=Vec3d.ofCenter(north).add(0,.375,0);next(Stage.COVER);rightClick(c);
            }
            case COVER->{
                if(c.currentScreen!=null)throw new IllegalStateException("Sneaking opened the chest instead of placing");
                if(!s.covered()||blocks.hasPendingAction()||!blocks.ownedBlocks().equals(Set.of(base,north,north.up()))||
                        !c.world.getBlockState(north.up()).isOf(Blocks.OAK_PLANKS))return;
                sneak(c,false);key(c,'9');next(Stage.ATTEMPT);
            }
            case ATTEMPT->{
                if(s.sneaking()||c.player.isSneaking()||s.selected()!=8||!c.player.getMainHandStack().isEmpty())return;
                // The other half is covered. Even the unobstructed half must
                // remain closed, with neither a menu nor a fallback item use.
                aim=Vec3d.ofCenter(base);rightClick(c);next(Stage.BLOCKED);
            }
            case BLOCKED->{
                if(c.currentScreen!=null||s.handler()!=0||!s.covered()||blocks.hasPendingAction())
                    throw new IllegalStateException("Blocked double chest opened or dispatched an interaction");
                if(ticks<5)return;
                var b=blocks.evidence(c);
                if(!b.get("last_result").getAsString().equals("chest_lid_blocked")||b.get("rejections").getAsInt()!=1)
                    throw new IllegalStateException("Missing blocked-lid refusal: "+b.get("last_result"));
                lidBlocked=true;key(c,'4');next(Stage.UNCOVER);
            }
            case UNCOVER->{
                if(s.selected()!=3||!c.player.getMainHandStack().isOf(Items.IRON_AXE))return;
                aim=Vec3d.ofCenter(north.up());refreshAim(c);blocks.event(c,event(7,0));next(Stage.CLEAR);
            }
            case CLEAR->{
                if(!pairReady(c,s)||s.covered()||!c.world.getBlockState(north.up()).isAir())return;
                blocks.event(c,event(8,0));aim=null;
                if(s.held().wear()!=1||s.held().planks()+s.dropped().planks()!=1)throw new IllegalStateException("Cover did not drop normally");
                key(c,'9');next(Stage.SELECT);
            }
            case SELECT->{
                if(s.selected()!=8||!c.player.getMainHandStack().isEmpty()||!pairReady(c,s))return;
                aim=Vec3d.ofCenter(base);next(Stage.OPEN);rightClick(c);
            }
            case OPEN->{
                if(!menuReady(c,s,6)||!pairReady(c,s))return;
                aim=null;
                if(expected==null){
                    if(!s.south().empty()||!s.north().empty())throw new IllegalStateException("Unexpected stock before deposit");
                    var h=handler(c);
                    clicks.add(playerSlot(h,c,1));clicks.add(0);
                    clicks.add(playerSlot(h,c,2));clicks.add(27);
                }
                next(Stage.DEPOSIT);
            }
            case DEPOSIT->{
                if(!menuReady(c,s,6)||!s.loaded()||!held(c.player).equals(s.held())||!slots(handler(c),true))return;
                if(expected==null)stored=s;else reopened=s;
                if(!walking){start=s;setWalking(c,true);}
                if(s.pos().distanceTo(start.pos())>.02||c.player.getPos().distanceTo(start.pos())>.02)
                    throw new IllegalStateException("Movement escaped chest menu");
                if(s.tick()-start.tick()<6||!image(expected==null?"stored":"resumed"))return;
                setWalking(c,false);key(c,'E');next(Stage.CLOSED);
            }
            case CLOSED->{
                if(c.currentScreen!=null||s.handler()!=0||!pairReady(c,s))return;
                if(!s.loaded()||!s.south().equals(stored.south())||!s.north().equals(stored.north()))
                    throw new IllegalStateException("Closing changed stored stacks");
                if(expected==null){
                    var witnessData=new JsonObject();witnessData.addProperty("kind","minecome_chest_witness_v1");
                    witnessData.addProperty("world_id",save.id().toString());witnessData.addProperty("player_id",playerId.toString());
                    witnessData.add("south",s.south().json());witnessData.add("north",s.north().json());
                    save.verifyOwnership();Files.writeString(witness,witnessData.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
                    complete(c,true,null);return;
                }
                toBreak=s.south().gems()?base:north;survivor=toBreak.equals(base)?north:base;
                key(c,'4');next(Stage.AXE);
            }
            case AXE->{
                if(s.selected()!=3||!c.player.getMainHandStack().isOf(Items.IRON_AXE))return;
                aim=Vec3d.ofCenter(toBreak);refreshAim(c);blocks.event(c,event(7,0));next(Stage.BREAK);
            }
            case BREAK->{
                if(blocks.hasPendingAction()||!c.world.getBlockState(toBreak).isAir()||
                        !blocks.ownedBlocks().equals(Set.of(survivor)))return;
                blocks.event(c,event(8,0));aim=null;next(Stage.SPLIT);
            }
            case SPLIT->{
                if(!splitReady(c,s)||!image("split"))return;
                split=s;aim=Vec3d.ofCenter(survivor);next(Stage.SINGLE);rightClick(c);
            }
            case SINGLE->{
                if(!menuReady(c,s,3)||!splitReady(c,s)||!slots(handler(c),false)||!image("remaining"))return;
                remaining=s;aim=null;key(c,'E');next(Stage.CLOSE);
            }
            case CLOSE->{
                if(c.currentScreen!=null||s.handler()!=0||!splitReady(c,s))return;
                complete(c,true,null);
            }
        }
    }
    private void place(MinecraftClient c,BlockPos target,Stage step){
        next(step);aim=new Vec3d(target.getX()+.5,target.getY(),target.getZ()+.5);rightClick(c);
    }
    private boolean pairReady(MinecraftClient c,State s){
        return !blocks.hasPendingAction()&&s.pair()&&blocks.ownedBlocks().equals(Set.of(base,north))&&
                clientMatches(c,base,s.south())&&clientMatches(c,north,s.north());
    }
    private static boolean clientMatches(MinecraftClient c,BlockPos where,Half half){
        var state=c.world.getBlockState(where);
        return state.isOf(Blocks.CHEST)&&!state.get(ChestBlock.WATERLOGGED)&&state.get(ChestBlock.FACING)==Direction.WEST&&
                state.get(ChestBlock.CHEST_TYPE).name().equals(half.type())&&c.world.getBlockEntity(where) instanceof ChestBlockEntity;
    }
    private boolean splitReady(MinecraftClient c,State s){
        Half kept=survivor.equals(base)?s.south():s.north(),gone=toBreak.equals(base)?s.south():s.north();
        return gone.air()&&kept.single()&&kept.stone()&&clientMatches(c,survivor,kept)&&s.cursor()==0&&
                sawSplitDrops&&held(c.player).equals(s.held())&&
                s.held().plus(s.dropped()).equals(Stock.MINED.plus(Stock.CONTENTS).plus(Stock.PLANK))&&
                blocks.ownedBlocks().equals(Set.of(survivor));
    }
    private boolean menuReady(MinecraftClient c,State s,int rows){
        if(!(c.currentScreen instanceof GenericContainerScreen)||s.rows()!=rows||s.cursor()!=0||blocks.hasPendingAction())return false;
        var h=handler(c);
        return h.syncId==s.handler()&&h.getRows()==rows&&h.getCursorStack().isEmpty();
    }
    private static boolean slots(GenericContainerScreenHandler h,boolean pair){
        for(int i=0;i<h.getRows()*9;i++){
            var item=h.getSlot(i).getStack();
            if(pair&&i==0){if(!item.isOf(Items.DIAMOND)||item.getCount()!=7)return false;}
            else if(i==(pair?27:0)){if(!item.isOf(Items.COBBLESTONE)||item.getCount()!=16)return false;}
            else if(!item.isEmpty())return false;
        }
        return true;
    }
    private static Stock held(PlayerEntity p){
        int chests=0,gems=0,rocks=0,axes=0,wear=0,planks=0;
        for(int i=0;i<p.getInventory().size();i++){
            var s=p.getInventory().getStack(i);
            if(s.isOf(Items.CHEST))chests+=s.getCount();
            else if(s.isOf(Items.DIAMOND))gems+=s.getCount();
            else if(s.isOf(Items.COBBLESTONE))rocks+=s.getCount();
            else if(s.isOf(Items.OAK_PLANKS))planks+=s.getCount();
            else if(s.isOf(Items.IRON_AXE)){axes+=s.getCount();wear+=s.getDamage();}
        }
        return new Stock(chests,gems,rocks,axes,wear,planks);
    }
    private Stock drops(ServerWorld w){
        int chests=0,gems=0,rocks=0,planks=0;
        for(var item:w.getEntitiesByClass(ItemEntity.class,new Box(base).expand(8),e->!e.isRemoved()&&!e.getStack().isEmpty())){
            var s=item.getStack();
            if(s.isOf(Items.CHEST))chests+=s.getCount();
            else if(s.isOf(Items.DIAMOND))gems+=s.getCount();
            else if(s.isOf(Items.COBBLESTONE))rocks+=s.getCount();
            else if(s.isOf(Items.OAK_PLANKS))planks+=s.getCount();
            else throw new IllegalStateException("Unexpected drop "+s);
        }
        return new Stock(chests,gems,rocks,0,0,planks);
    }
    private static Half half(ServerWorld world,BlockPos where){
        var state=world.getBlockState(where);
        if(state.isAir())return new Half("AIR",0,0);
        if(!state.isOf(Blocks.CHEST)||state.get(ChestBlock.WATERLOGGED)||state.get(ChestBlock.FACING)!=Direction.WEST||
                !(world.getBlockEntity(where) instanceof ChestBlockEntity chest)||chest.size()!=27)
            throw new IllegalStateException("Unexpected chest at "+where+": "+state);
        for(int i=1;i<27;i++)if(!chest.getStack(i).isEmpty())throw new IllegalStateException("Unexpected chest slot "+i);
        var s=chest.getStack(0);
        if(!s.isEmpty()&&!s.isOf(Items.DIAMOND)&&!s.isOf(Items.COBBLESTONE))throw new IllegalStateException("Unexpected stack "+s);
        return new Half(state.get(ChestBlock.CHEST_TYPE).name(),s.isOf(Items.DIAMOND)?s.getCount():0,
                s.isOf(Items.COBBLESTONE)?s.getCount():0);
    }
    private void observe(){
        if(!observing.compareAndSet(false,true))return;
        server.execute(()->{
            try{
                if(closing||finished)return;
                var p=server.getPlayerManager().getPlayer(playerId);var w=server.getOverworld();
                if(!server.isOnThread()||p==null||p.getWorld()!=w||!save.saveName().equals(server.getSaveProperties().getLevelName()))
                    throw new IllegalStateException("Chest server owner changed");
                int tick=server.getTicks();var previous=observed.get();if(previous!=null&&previous.tick()==tick)return;
                var h=p.currentScreenHandler;
                int rows=0;
                if(h instanceof GenericContainerScreenHandler container){
                    rows=container.getRows();
                    var inv=container.getInventory();
                    if(rows==6){
                        if(!(inv instanceof DoubleInventory both)||!(w.getBlockEntity(base) instanceof ChestBlockEntity southHalf)||
                            !(w.getBlockEntity(north) instanceof ChestBlockEntity northHalf)||
                            !both.isPart(southHalf)||!both.isPart(northHalf))throw new IllegalStateException("Mismatched double chest handler");
                    }else if(rows!=3||inv!=w.getBlockEntity(base)&&inv!=w.getBlockEntity(north))
                        throw new IllegalStateException("Foreign chest menu");
                }else if(h!=p.playerScreenHandler)throw new IllegalStateException("Unexpected screen during chest check");
                // Items can move into pickup range before a later render or even across a restart.
                // Witness the split on the server, then conserve held + loose stacks at every step.
                var loose=drops(w);
                if(expected!=null&&loose.chests()==1&&loose.diamonds()==7)sawSplitDrops=true;
                observed.set(new State(System.nanoTime(),tick,p.getUuid(),p.interactionManager.getGameMode().getName(),
                        p.getPos(),p.getInventory().selectedSlot,held(p),rows==0?0:h.syncId,rows,h.getCursorStack().getCount(),
                        half(w,base),half(w,north),loose,p.isSneaking(),w.getBlockState(north.up()).isOf(Blocks.OAK_PLANKS)));
            }catch(Exception e){failure.compareAndSet(null,e.toString());}finally{observing.set(false);}
        });
    }
    private void owner(MinecraftClient c){
        if(!c.isOnThread()||c.world!=world||c.player!=player||c.getServer()!=server||!c.isIntegratedServerRunning())
            throw new IllegalStateException("Chest fixture owner changed");
    }
    private void refreshAim(MinecraftClient c){
        if(aim==null||c.currentScreen!=null)return;
        var eye=c.player.getEyePos();var delta=aim.subtract(eye);double distance=delta.length();
        if(distance<=0||distance>4.5)throw new IllegalStateException("Chest target outside vanilla reach");
        boolean terrain=stage==Stage.FIRST||stage==Stage.PAIR;
        blocks.aim(new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,delta.normalize(),4.5,true,terrain?distance:-1,terrain));
    }
    private GenericContainerScreenHandler handler(MinecraftClient c){
        if(!(c.currentScreen instanceof GenericContainerScreen screen))throw new IllegalStateException("No chest screen");
        var h=screen.getScreenHandler();
        if(h!=c.player.currentScreenHandler||h.syncId<=0||(h.getRows()!=3&&h.getRows()!=6)||
                h.slots.size()!=36+h.getRows()*9||h.getInventory().size()!=h.getRows()*9)throw new IllegalStateException("Wrong chest menu");
        return h;
    }
    private static int playerSlot(GenericContainerScreenHandler h,MinecraftClient c,int index){
        return h.slots.stream().filter(s->s.inventory==c.player.getInventory()&&s.getIndex()==index).findFirst().orElseThrow().id;
    }
    private void click(MinecraftClient c,int slotId){
        var slot=handler(c).getSlot(slotId);var screen=c.currentScreen;var origin=(HudHandledScreenAccessor)screen;
        float x=(origin.minecome$originX()+slot.x+8f)/screen.width,y=(origin.minecome$originY()+slot.y+8f)/screen.height;
        if(x<=0||x>=1||y<=0||y>=1)throw new IllegalStateException("Chest slot outside current screen");
        for(int kind:new int[]{4,5})ui.apply(c,new HudInputProtocol.Event(++events,System.currentTimeMillis(),kind,0,x,y,0));
        mouseClicks++;
    }
    private void command(MinecraftClient c,String text){
        movement.suspend(c);key(c,0xbf);
        if(!HudVanillaUiAdapter.chat(c.currentScreen))throw new IllegalStateException("No chat screen");
        text.codePoints().forEach(cp->ui.apply(c,event(9,cp)));
        if(!ui.chatText(c).equals("/"+text))throw new IllegalStateException("Chest setup command differs");
        ui.apply(c,event(10,13));ui.apply(c,event(11,13));
        if(c.currentScreen!=null)throw new IllegalStateException("Chest command did not submit");
        commands.add("/"+text);
    }
    private HudInputProtocol.Event event(int kind,int code){return new HudInputProtocol.Event(++events,System.currentTimeMillis(),kind,code,0,0,0);}
    private void key(MinecraftClient c,int code){ui.apply(c,event(1,code));ui.apply(c,event(2,code));}
    private void rightClick(MinecraftClient c){refreshAim(c);blocks.event(c,event(7,1));blocks.event(c,event(8,1));}
    private void setWalking(MinecraftClient c,boolean held){
        if(walking==held)return;
        walking=held;movement.event(c,event(held?1:2,'W'),System.nanoTime());
    }
    private void sneak(MinecraftClient c,boolean held){
        if(shift==held)return;
        shift=held;movement.event(c,event(held?1:2,0x10),System.nanoTime());
    }
    private String requestedImage;
    private boolean image(String name){
        var j=images.get(name);
        if(j==null){
            if(requestedImage==null){requestedImage=name;ticks=0;}
            return false;
        }
        requestedImage=null;
        var m=j.getAsJsonObject("metadata");boolean menu=menuImage(name);
        int rendered=name.equals("paired")?2:1;
        if(!m.get("screen_kind").getAsString().equals(menu?"GenericContainerScreen":"none")||
                m.get("frame_format").getAsInt()!=2||m.get("screen").getAsInt()!=(menu?1:0)||
                menu&&!m.get("state").getAsString().equals("inventory")||j.get("hud_pixels").getAsLong()<1000||
                !menu&&(m.get("rendered_world_blocks").getAsInt()!=rendered||
                        j.get("world_with_depth_pixels").getAsLong()<100||
                        !j.get("depth_finite_unit_range").getAsBoolean()))
            throw new IllegalStateException("Missing chest pixels or depth: "+name);
        return true;
    }
    private static boolean menuImage(String name){return name.equals("stored")||name.equals("resumed")||name.equals("remaining");}
    public String captureStage(){
        var name=requestedImage;
        if(closing||finished||name==null||ticks<5||queued.contains(name))return null;
        var c=MinecraftClient.getInstance();
        if(menuImage(name)){
            int rows=name.equals("remaining")?3:6;
            if(!(c.currentScreen instanceof GenericContainerScreen screen)||screen.getScreenHandler().getRows()!=rows||
                    !slots(screen.getScreenHandler(),rows==6))return null;
        }else if(c.currentScreen!=null)return null;
        return name;
    }
    public void captured(HudReadback.Completed frame){
        if(closing||finished)return;
        var meta=JsonParser.parseString(frame.metadata()).getAsJsonObject();
        if(!meta.has("chest_fixture_stage"))return;
        var name=meta.get("chest_fixture_stage").getAsString();
        if(CAPTURES.contains(name)&&queued.add(name)&&!samples.offer(new Sample(name,frame)))
            failure.compareAndSet(null,"Chest capture queue full");
    }
    private void writeSample(Sample sample)throws Exception{
        var f=sample.frame();var layers=f.layersBottomUp();HudLayerPixels.require(layers,f.width(),f.height());
        int plane=HudPixels.byteSize(f.width(),f.height()),hud=0,worldPixels=0,withDepth=0;
        var raw=ByteBuffer.wrap(layers).order(ByteOrder.LITTLE_ENDIAN);boolean valid=true;
        for(int i=0;i<plane;i+=4){
            float d=raw.getFloat(plane*2+i);valid&=Float.isFinite(d)&&d>=0&&d<=1;
            if((layers[i+3]&255)>8)hud++;
            if((layers[plane+i+3]&255)>8){worldPixels++;if(d>0&&d<1)withDepth++;}
        }
        byte[] png=HudPixels.png(HudPixels.straightTopLeft(f.bottomUp(),f.width(),f.height()),f.width(),f.height());
        String file="chest-"+sample.stage()+".png";Files.write(directory.resolve(file),png,StandardOpenOption.CREATE_NEW);
        var j=new JsonObject();j.addProperty("stage",sample.stage());j.addProperty("file",file);
        j.addProperty("sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png)));
        j.addProperty("hud_pixels",hud);j.addProperty("world_pixels",worldPixels);
        j.addProperty("world_with_depth_pixels",withDepth);j.addProperty("depth_finite_unit_range",valid);
        j.add("metadata",JsonParser.parseString(f.metadata()));images.put(sample.stage(),j);
    }
    private static JsonObject vector(Vec3d v){
        var j=new JsonObject();j.addProperty("x",v.x);j.addProperty("y",v.y);j.addProperty("z",v.z);return j;
    }
    private static JsonObject state(State s){
        var j=new JsonObject();j.addProperty("tick",s.tick());j.addProperty("mode",s.mode());j.addProperty("handler",s.handler());
        j.addProperty("rows",s.rows());j.addProperty("cursor",s.cursor());j.add("north",s.north().json());j.add("south",s.south().json());
        j.addProperty("axe_damage",s.held().wear());j.addProperty("player_chests",s.held().chests());
        j.addProperty("player_cobble",s.held().cobble());j.addProperty("player_diamonds",s.held().diamonds());
        j.addProperty("player_planks",s.held().planks());
        j.addProperty("dropped_chests",s.dropped().chests());j.addProperty("dropped_diamonds",s.dropped().diamonds());
        j.addProperty("dropped_cobble",s.dropped().cobble());j.addProperty("dropped_planks",s.dropped().planks());
        j.addProperty("covered",s.covered());return j;
    }
    private void release(MinecraftClient c){
        sneak(c,false);setWalking(c,false);movement.suspend(c);blocks.suspend(c);if(ui!=null)ui.releaseAndClose(c);
    }
    private void complete(MinecraftClient c,boolean passed,String error){
        if(finished)return;finished=true;
        try{release(c);}catch(Exception e){passed=false;error=e.toString();}
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_chest_fixture_v1");
        j.addProperty("mode",mode);j.addProperty("world_id",save.id().toString());j.addProperty("player_id",String.valueOf(playerId));
        j.addProperty("result",passed?"passed":"failed");j.addProperty("failure",error);j.addProperty("stage",stage.name());
        j.addProperty("actual_minecraft",true);j.addProperty("standalone_scripted",true);
        j.addProperty("native_input_verified",false);j.addProperty("live_kcd_verified",false);
        j.addProperty("direct_command_api_used",false);j.addProperty("position_writes_used",false);
        j.addProperty("direct_world_inventory_entity_writes",false);
        j.addProperty("resume_verified",passed&&expected!=null);j.addProperty("inventory_suppression_verified",passed);
        j.addProperty("blocked_lid_verified",lidBlocked);j.addProperty("split_drops_observed",sawSplitDrops);
        j.addProperty("render_pixels_verified",passed);j.addProperty("mouse_clicks",mouseClicks);
        if(stored!=null)j.add("stored",state(stored));
        if(reopened!=null)j.add("reopened",state(reopened));
        if(split!=null)j.add("split",state(split));
        if(remaining!=null)j.add("remaining",state(remaining));
        var s=observed.get();if(s!=null)j.add("final_state",state(s));
        if(ui!=null)j.add("pointer",ui.pointerDiagnostics());
        var inputs=new JsonArray();commands.forEach(inputs::add);j.add("submitted_commands",inputs);
        var frames=new JsonArray();for(String key:CAPTURES)if(images.containsKey(key))frames.add(images.get(key).deepCopy());
        j.add("images",frames);
        try{
            save.verifyOwnership();
            Files.writeString(directory.resolve("gameplay-chest-fixture.json"),j.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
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
