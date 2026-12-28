package dev.minecome.hud;

import com.google.gson.JsonObject;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.GenericContainerScreen;
import net.minecraft.client.gui.screen.ingame.ShulkerBoxScreen;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ContainerComponent;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.ShulkerBoxScreenHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import java.util.List;
import java.util.Set;

/** Two Survival launches. All edits go through commands, clicks and held
 * controls. In particular the item carried across saves is a real mined drop. */
final class GameplayPortableFixture extends GameplayScenarioFixture<GameplayPortableFixture.State> {
    private static final BlockPos FIRST=new BlockPos(2,64,-1),SECOND=FIRST.south();
    private static final BlockPos SOURCE=new BlockPos(1,64,1),MOVED=SOURCE.south();
    private static final List<String> SUPPLY=List.of(
        "gamemode survival",
        "item replace entity @s hotbar.0 with minecraft:ender_chest 2",
        "item replace entity @s hotbar.1 with minecraft:cyan_shulker_box",
        "item replace entity @s hotbar.2 with minecraft:diamond 7",
        "item replace entity @s hotbar.3 with minecraft:emerald 16",
        "item replace entity @s hotbar.4 with minecraft:diamond_pickaxe",
        "item replace entity @s hotbar.5 with minecraft:shulker_box");
    private final boolean reopen;
    private int supplied;
    private boolean sawDrop;
    private BlockPos aimAt=FIRST;
    record Bag(int chests,int boxes,int plain,int diamonds,int emeralds,int contents,int boxSlot,int wear){
        static Bag read(PlayerEntity p){
            var inv=p.getInventory();
            int packed=0,slot=-1,wear=-1;
            for(int i=0;i<36;i++){
                var stack=inv.getStack(i);
                if(stack.isOf(Items.CYAN_SHULKER_BOX)){packed+=inside(stack);slot=i;}
                if(stack.isOf(Items.DIAMOND_PICKAXE))wear=stack.getDamage();
            }
            return new Bag(inv.count(Items.ENDER_CHEST),inv.count(Items.CYAN_SHULKER_BOX),
                inv.count(Items.SHULKER_BOX),inv.count(Items.DIAMOND),inv.count(Items.EMERALD),packed,slot,wear);
        }
    }
    private static int inside(ItemStack stack){
        int sum=0;
        for(var item:stack.getOrDefault(DataComponentTypes.CONTAINER,ContainerComponent.DEFAULT).iterateNonEmpty()){
            if(!item.isOf(Items.EMERALD))throw new IllegalStateException("Unexpected packed item");
            sum+=item.getCount();
        }
        return sum;
    }
    record State(Bag bag,int selected,int stored,int source,int moved,int drops,int mined,
                 int sync,int heldEmeralds,int heldDiamonds,int heldPlain,boolean sneak,boolean survival){}
    GameplayPortableFixture(Setup setup){
        super(setup);reopen=setup.mode().endsWith("-reopen");
        heading=new Vec3d(1,0,1).normalize();
    }
    private static int stored(ServerPlayerEntity p,BlockPos pos){
        if(!(p.getWorld().getBlockEntity(pos) instanceof ShulkerBoxBlockEntity box))return -1;
        if(box.count(Items.SHULKER_BOX)!=0)throw new IllegalStateException("Nested box");
        return box.count(Items.EMERALD);
    }
    @Override State read(ServerPlayerEntity p){
        int dropped=0;
        for(var e:p.getWorld().getEntitiesByClass(ItemEntity.class,p.getBoundingBox().expand(5),
            e->e.getStack().isOf(Items.CYAN_SHULKER_BOX)))dropped+=inside(e.getStack());
        var menu=p.currentScreenHandler;
        var held=menu.getCursorStack();
        return new State(Bag.read(p),p.getInventory().selectedSlot,p.getEnderChestInventory().count(Items.DIAMOND),
            stored(p,SOURCE),stored(p,MOVED),dropped,p.getStatHandler().getStat(Stats.MINED,Blocks.CYAN_SHULKER_BOX),
            menu.syncId,held.isOf(Items.EMERALD)?held.getCount():0,held.isOf(Items.DIAMOND)?held.getCount():0,
            held.isOf(Items.SHULKER_BOX)?held.getCount():0,p.isSneaking(),p.interactionManager.getGameMode()==net.minecraft.world.GameMode.SURVIVAL);
    }
    @Override Vec3d look(MinecraftClient c){return Vec3d.ofCenter(aimAt).subtract(c.player.getEyePos());}
    @Override void inputTick(MinecraftClient c){
        if(stage.equals("mine"))aim(c,Vec3d.ofCenter(SOURCE),false);
    }
    @Override String detail(MinecraftClient c){return "screen="+c.currentScreen+" bag="+Bag.read(c.player)+" pos="+c.player.getPos()+" cells="+blocks.ownedBlocks();}
    private void place(MinecraftClient c,BlockPos pos,String step){
        aimAt=pos;use(c,Vec3d.ofBottomCenter(pos),true);next(step);
    }
    private void open(MinecraftClient c,BlockPos pos,String step){
        aimAt=pos;use(c,Vec3d.ofCenter(pos),false);next(step);
    }
    private boolean menu(MinecraftClient c,State s,boolean box){
        var menu=c.player.currentScreenHandler;
        return s.sync>0&&s.sync==menu.syncId&&menu.slots.size()==63&&
            (box?c.currentScreen instanceof ShulkerBoxScreen&&menu instanceof ShulkerBoxScreenHandler:
                 c.currentScreen instanceof GenericContainerScreen&&menu instanceof GenericContainerScreenHandler);
    }
    private void clickNext(MinecraftClient c,int slot,String name){click(c,slot,0);next(name);}
    private boolean cell(MinecraftClient c,BlockPos pos,net.minecraft.block.Block block){
        return blocks.ownedBlocks().contains(pos)&&c.world.getBlockState(pos).isOf(block);
    }
    private void mark(State s){
        var j=new JsonObject();j.addProperty("stored",s.stored);j.addProperty("packed",s.bag.contents);
        j.addProperty("diamonds",s.bag.diamonds);j.addProperty("emeralds",s.bag.emeralds);
        j.addProperty("source",s.source);j.addProperty("moved",s.moved);j.addProperty("drops",s.drops);
        j.addProperty("wear",s.bag.wear);j.addProperty("mined",s.mined);
        j.addProperty("owned",blocks.ownedCount());j.addProperty("sync",s.sync);checks.add(stage,j);
    }
    @Override void advance(MinecraftClient c,State s){
        if(!reopen&&supplied<SUPPLY.size()){command(c,SUPPLY.get(supplied++));return;}
        if(!s.survival||elapsed()<3||!s.bag.equals(Bag.read(c.player))||
           s.selected!=c.player.getInventory().selectedSlot)return;
        if(s.drops>0){
            if(s.drops!=16)throw new IllegalStateException("Mined payload differs");
            sawDrop=true;
        }
        if(reopen){restore(c,s);return;}
        switch(stage){
            case "start"->{
                if(!s.bag.equals(new Bag(2,1,1,7,16,0,1,0))||s.stored!=0||s.sync!=0||s.selected!=0)return;
                place(c,FIRST,"first");
            }
            case "first"->{
                if(s.bag.chests!=1||!cell(c,FIRST,Blocks.ENDER_CHEST))return;
                place(c,SECOND,"pair");
            }
            case "pair"->{
                if(s.bag.chests!=0||!cell(c,SECOND,Blocks.ENDER_CHEST)||!image("pair"))return;
                open(c,FIRST,"ender");
            }
            case "ender"->{
                if(menu(c,s,false))clickNext(c,56,"diamonds");
            }
            case "diamonds"->{if(s.heldDiamonds==7)clickNext(c,8,"banked");}
            case "banked"->{
                if(s.stored!=7||s.heldDiamonds!=0||s.bag.diamonds!=0||!image("banked"))return;
                mark(s);key(c,'E');next("shut");
            }
            case "shut"->{if(s.sync==0&&c.currentScreen==null){key(c,'2');next("select");}}
            case "select"->{if(s.selected==1)place(c,SOURCE,"cyan");}
            case "cyan"->{
                if(s.source!=0||s.bag.boxes!=0||!cell(c,SOURCE,Blocks.CYAN_SHULKER_BOX)||!image("cyan"))return;
                open(c,SOURCE,"box");
            }
            case "box"->{if(menu(c,s,true))clickNext(c,59,"nest");}
            case "nest"->{if(s.heldPlain==1)clickNext(c,0,"refused");}
            case "refused"->{
                if(s.heldPlain!=1||!c.player.currentScreenHandler.getSlot(0).getStack().isEmpty())
                    throw new IllegalStateException("Vanilla allowed a nested box");
                checks.addProperty("nesting_refused",true);clickNext(c,59,"replaced");
            }
            case "replaced"->{if(s.bag.plain==1&&s.heldPlain==0)clickNext(c,57,"gems");}
            case "gems"->{if(s.heldEmeralds==16)clickNext(c,26,"filled");}
            case "filled"->{
                if(s.source!=16||s.bag.emeralds!=0||s.heldEmeralds!=0||!image("filled"))return;
                mark(s);key(c,'E');next("close");
            }
            case "close"->{if(s.sync==0&&c.currentScreen==null){key(c,'5');next("pick");}}
            case "pick"->{
                if(s.selected!=4||elapsed()<12)return;
                aim(c,Vec3d.ofCenter(SOURCE),false);blocks.event(c,event(7,0));next("mine");
            }
            case "mine"->{
                if(s.mined!=1||s.source!=-1||s.bag.wear!=1)return;
                blocks.event(c,event(8,0));mark(s);next("drop");
            }
            case "drop"->{
                if(!sawDrop)return;
                if(s.bag.boxes==0&&c.player.getPos().squaredDistanceTo(Vec3d.ofBottomCenter(SOURCE))>1.2)hold(c,'W');
                else hold(c);
                if(s.bag.boxes!=1||s.bag.contents!=16||s.bag.boxSlot<0||s.bag.boxSlot>8||s.drops!=0)return;
                mark(s);key(c,'1'+s.bag.boxSlot);next("packed");
            }
            case "packed"->{
                if(s.bag.boxSlot!=s.selected||s.stored!=7||s.bag.contents!=16||
                    c.player.getVelocity().horizontalLengthSquared()>.0001||elapsed()<10||!image("packed"))return;
                if(!blocks.ownedBlocks().equals(Set.of(FIRST,SECOND)))throw new IllegalStateException("Unexpected stored cells");
                mark(s);pass(c);
            }
            default->throw new IllegalStateException(stage);
        }
    }
    private void restore(MinecraftClient c,State s){
        switch(stage){
            case "start"->{
                if(!cell(c,FIRST,Blocks.ENDER_CHEST)||!cell(c,SECOND,Blocks.ENDER_CHEST))return;
                if(s.stored!=7||s.bag.boxes!=1||s.bag.contents!=16||s.bag.diamonds!=0||
                   s.bag.emeralds!=0||s.bag.wear!=1||s.bag.plain!=1||s.drops!=0)
                    throw new IllegalStateException("Saved inventory changed: "+s);
                mark(s);key(c,'1'+s.bag.boxSlot);next("select");
            }
            case "select"->{if(s.selected==s.bag.boxSlot)place(c,MOVED,"placed");}
            case "placed"->{
                if(s.moved!=16||s.source!=-1||s.bag.boxes!=0||!cell(c,MOVED,Blocks.CYAN_SHULKER_BOX)||!image("moved"))return;
                mark(s);open(c,MOVED,"box");
            }
            case "box"->{
                if(menu(c,s,true)&&c.player.currentScreenHandler.getSlot(26).getStack().getCount()==16&&image("contents"))
                    clickNext(c,26,"gems");
            }
            case "gems"->{if(s.heldEmeralds==16)clickNext(c,57,"withdrawn");}
            case "withdrawn"->{
                if(s.moved==0&&s.bag.emeralds==16&&s.heldEmeralds==0){mark(s);key(c,'E');next("close");}
            }
            case "close"->{if(c.currentScreen==null&&s.sync==0)open(c,SECOND,"shared");}
            case "shared"->{
                if(!menu(c,s,false)||s.stored!=7||c.player.currentScreenHandler.getSlot(8).getStack().getCount()!=7||
                   !image("shared"))return;
                mark(s);clickNext(c,8,"diamonds");
            }
            case "diamonds"->{if(s.heldDiamonds==7)clickNext(c,56,"reclaimed");}
            case "reclaimed"->{
                if(s.heldDiamonds==0&&s.bag.diamonds==7&&s.stored==0){mark(s);key(c,'E');next("shut");}
            }
            case "shut"->{if(c.currentScreen==null&&s.sync==0){key(c,'6');hold(c,0x10);next("cover");}}
            case "cover"->{
                if(!s.sneak||!c.player.isSneaking()||s.selected!=5)return;
                aimAt=MOVED;use(c,Vec3d.ofBottomCenter(MOVED.up()),false);next("covered");
            }
            case "covered"->{
                if(!cell(c,MOVED.up(),Blocks.SHULKER_BOX)||s.bag.plain!=0)return;
                hold(c);next("release");
            }
            case "release"->{
                if(c.player.isSneaking()||s.sneak||!image("stacked"))return;
                open(c,MOVED,"blocked");
            }
            case "blocked"->{
                if(elapsed()<8)return;
                if(c.currentScreen!=null||s.sync!=0||s.bag.diamonds!=7||s.bag.emeralds!=16||
                   s.moved!=0||s.stored!=0||!blocks.evidence(c).get("last_result").getAsString().equals("chest_lid_blocked"))
                    throw new IllegalStateException("Blocked box use or final inventory differs: "+s);
                mark(s);pass(c);
            }
            default->throw new IllegalStateException(stage);
        }
    }
}
