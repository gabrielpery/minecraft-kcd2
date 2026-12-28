package dev.minecome.hud;

import com.google.gson.JsonObject;
import net.minecraft.block.*;
import net.minecraft.block.entity.BarrelBlockEntity;
import net.minecraft.block.entity.DropperBlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.Generic3x3ContainerScreen;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.entity.ItemEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;
import net.minecraft.world.World;

import java.util.List;
import java.util.Set;

/** A barrel's opening and closing each give the observer a distinct
 * neighbor update. Minecraft's own ticks must transfer exactly one item
 * on each edge, including after closing and reopening the whole save. */
final class GameplayObserverFixture extends GameplayScenarioFixture<GameplayObserverFixture.State> {
    private static final BlockPos OUT=new BlockPos(3,64,-2),DROP=OUT.south(),EYE=DROP.south(),IN=EYE.south();
    private static final List<String> SUPPLY=List.of("gamemode survival",
            "item replace entity @s hotbar.0 with minecraft:barrel 2",
            "item replace entity @s hotbar.1 with minecraft:dropper",
            "item replace entity @s hotbar.2 with minecraft:observer",
            "item replace entity @s hotbar.3 with minecraft:diamond 6");
    private final boolean reopen;
    private int supplied,pulses,triggers;
    private boolean powered,triggered;

    record Row(BlockState out,BlockState drop,BlockState eye,BlockState in){
        static Row read(World w){return new Row(w.getBlockState(OUT),w.getBlockState(DROP),
                w.getBlockState(EYE),w.getBlockState(IN));}
        boolean circuit(){
            return out.isOf(Blocks.BARREL)&&in.isOf(Blocks.BARREL)&&drop.isOf(Blocks.DROPPER)&&
                    drop.get(DispenserBlock.FACING)==Direction.NORTH&&eye.isOf(Blocks.OBSERVER)&&
                    eye.get(ObserverBlock.FACING)==Direction.SOUTH;
        }
        boolean high(){return eye.isOf(Blocks.OBSERVER)&&eye.get(ObserverBlock.POWERED);}
        boolean triggered(){return drop.isOf(Blocks.DROPPER)&&drop.get(DispenserBlock.TRIGGERED);}
    }
    record State(Row row,int selected,int sync,int bag,int cursor,int remaining,int received,
                 int pulses,int triggers,Direction facing,boolean survival){}
    GameplayObserverFixture(Setup setup){
        super(setup);reopen=setup.mode().endsWith("-reopen");heading=new Vec3d(0,0,1);
    }
    // Only the integrated server thread observes the pulse edges and inventories.
    @Override State read(ServerPlayerEntity p){
        var w=p.getWorld();var row=Row.read(w);
        if(!powered&&row.high())pulses++;
        if(!triggered&&row.triggered())triggers++;
        powered=row.high();triggered=row.triggered();
        var menu=p.currentScreenHandler;
        var cursor=menu.getCursorStack();
        if(!w.getEntitiesByClass(ItemEntity.class,p.getBoundingBox().expand(6),
                e->e.getStack().isOf(Items.DIAMOND)).isEmpty())throw new IllegalStateException("Item missed output barrel");
        if(w.getBlockEntity(IN) instanceof BarrelBlockEntity input&&!input.isEmpty())
            throw new IllegalStateException("Watched barrel received an item");
        return new State(row,p.getInventory().selectedSlot,menu.syncId,p.getInventory().count(Items.DIAMOND),
                cursor.isOf(Items.DIAMOND)?cursor.getCount():0,
                w.getBlockEntity(DROP) instanceof DropperBlockEntity d?d.count(Items.DIAMOND):-1,
                w.getBlockEntity(OUT) instanceof BarrelBlockEntity out?out.count(Items.DIAMOND):-1,
                pulses,triggers,p.getHorizontalFacing(),p.interactionManager.getGameMode()==GameMode.SURVIVAL);
    }
    @Override String detail(MinecraftClient c){return "screen="+c.currentScreen+" row="+Row.read(c.world)+
            " cells="+blocks.ownedBlocks()+" player="+c.player.getPos();}
    @Override Vec3d look(MinecraftClient c){
        return Vec3d.ofCenter(DROP).add(0,0,.5).subtract(c.player.getEyePos());
    }
    private boolean menu(MinecraftClient c,State s,boolean dropper){
        var handler=c.player.currentScreenHandler;
        return s.sync>0&&handler.syncId==s.sync&&(dropper?
                c.currentScreen instanceof Generic3x3ContainerScreen&&handler.slots.size()==45:
                c.currentScreen instanceof GenericContainerScreen&&handler.slots.size()==63);
    }
    private boolean ready(State s,int received){
        return s.row.circuit()&&!s.row.high()&&!s.row.triggered()&&
                s.received==received&&s.remaining==6-received&&s.cursor==0&&s.bag==0&&
                blocks.ownedBlocks().equals(Set.of(IN,OUT,EYE,DROP));
    }
    private void mark(State s){
        var j=new JsonObject();j.addProperty("dropper",s.remaining);j.addProperty("output",s.received);
        j.addProperty("pulses",s.pulses);j.addProperty("triggers",s.triggers);
        j.addProperty("watched_open",s.row.in.get(BarrelBlock.OPEN));
        j.addProperty("output_open",s.row.out.get(BarrelBlock.OPEN));
        j.addProperty("sync",s.sync);checks.add(stage,j);
    }
    private void place(MinecraftClient c,BlockPos pos,String name){
        use(c,Vec3d.ofBottomCenter(pos),true);next(name);
    }
    private void open(MinecraftClient c,BlockPos pos,String name){
        use(c,Vec3d.ofCenter(pos),false);next(name);
    }
    @Override void advance(MinecraftClient c,State s){
        if(!reopen&&supplied<SUPPLY.size()){command(c,SUPPLY.get(supplied++));return;}
        if(elapsed()<3||!s.survival||s.facing!=Direction.SOUTH||c.player.getHorizontalFacing()!=Direction.SOUTH||
                !s.row.equals(Row.read(c.world))||s.selected!=c.player.getInventory().selectedSlot||
                s.bag!=c.player.getInventory().count(Items.DIAMOND))return;
        int base=reopen?2:0;
        switch(stage){
            case "start"->{
                if(s.sync!=0)return;
                if(reopen){
                    if(!ready(s,2)||elapsed()<12||!image("restored"))return;
                    mark(s);open(c,DROP,"inspect");
                }else if(s.selected==0&&s.bag==6)place(c,OUT,"receiver");
            }
            case "receiver"->{if(s.received==0)place(c,IN,"watched");}
            case "watched"->{if(s.row.in.isOf(Blocks.BARREL)){key(c,'2');next("select_dropper");}}
            case "select_dropper"->{if(s.selected==1)place(c,DROP,"placed");}
            case "placed"->{if(s.remaining==0){key(c,'3');next("select_observer");}}
            case "select_observer"->{if(s.selected==2)place(c,EYE,"joined");}
            case "joined"->{
                if(!s.row.circuit()||elapsed()<10||!image("joined"))return;
                mark(s);open(c,DROP,"inspect");
            }
            case "inspect"->{
                if(!menu(c,s,true))return;
                // Generic3x3ContainerScreenHandler has 9 container slots,
                // 27 player slots, then hotbar slots 36..44.
                if(reopen){
                    var stack=c.player.currentScreenHandler.getSlot(4).getStack();
                    if(!ready(s,2)||!stack.isOf(Items.DIAMOND)||stack.getCount()!=4||!image("inspect"))return;
                    mark(s);key(c,'E');next("armed");
                }else if(s.bag==6){click(c,39,0);next("holding");}
            }
            case "holding"->{if(s.cursor==6&&s.bag==0){click(c,4,0);next("loaded");}}
            case "loaded"->{
                if(!ready(s,0)||!menu(c,s,true)||!image("loaded"))return;
                mark(s);key(c,'E');next("armed");
            }
            case "armed"->{
                if(s.sync!=0||c.currentScreen!=null||!ready(s,base)||elapsed()<10)return;
                mark(s);open(c,IN,"rising");
            }
            case "rising"->{
                if(!menu(c,s,false)||!s.row.in.get(BarrelBlock.OPEN)||!ready(s,base+1)||elapsed()<15||!image("rising"))return;
                mark(s);key(c,'E');next("falling");
            }
            case "falling"->{
                if(c.currentScreen!=null||s.sync!=0||!ready(s,base+2)||s.row.in.get(BarrelBlock.OPEN)||
                        elapsed()<15||!image("falling"))return;
                mark(s);open(c,OUT,"received");
            }
            case "received"->{
                if(!menu(c,s,false)||!s.row.out.get(BarrelBlock.OPEN)||!ready(s,base+2)||elapsed()<10)return;
                var stack=c.player.currentScreenHandler.getSlot(0).getStack();
                if(!stack.isOf(Items.DIAMOND)||stack.getCount()!=base+2||!image("received"))return;
                mark(s);key(c,'E');next("quiet");
            }
            case "quiet"->{
                if(s.sync!=0||c.currentScreen!=null||!ready(s,base+2)||s.row.out.get(BarrelBlock.OPEN)||elapsed()<15)return;
                mark(s);pass(c);
            }
            default->throw new IllegalStateException(stage);
        }
    }
}
