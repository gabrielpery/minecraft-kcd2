package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.vehicle.AbstractMinecartEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.HopperScreenHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import java.util.List;
import java.util.TreeSet;

/** Exercise cart placement, both vanilla storage menus, retrieval and removal. */
final class GameplayCartFixture extends GameplayScenarioFixture<GameplayCartFixture.Body> {
    private static final List<BlockPos> CELLS=List.of(new BlockPos(2,64,0),new BlockPos(0,64,-2),new BlockPos(-2,64,0));
    private static final List<String> START=List.of("gamemode survival","clear @s",
            "item replace entity @s hotbar.0 with minecraft:rail 6",
            "item replace entity @s hotbar.1 with minecraft:chest_minecart",
            "item replace entity @s hotbar.2 with minecraft:hopper_minecart",
            "item replace entity @s hotbar.3 with minecraft:minecart",
            "item replace entity @s hotbar.4 with minecraft:diamond 5",
            "item replace entity @s hotbar.5 with minecraft:iron_ingot 7");
    private static int count(Inventory inv,Item item){
        int n=0;
        for(int i=0;i<inv.size();i++){var s=inv.getStack(i);if(s.isOf(item))n+=s.getCount();}
        return n;
    }
    record Body(int rails,int tracks,int cartItems,int carts,int mask,String ids,int slot,int menu,int cursor,
                int gems,int ingots,int chest,int hopper,boolean creative){
        static Body read(PlayerEntity p){
            var inv=p.getInventory();var h=p.currentScreenHandler;var world=p.getWorld();
            int tracks=0,chest=0,hopper=0,mask=0;
            for(var pos:CELLS)if(world.getBlockState(pos).isOf(Blocks.RAIL))tracks++;
            var ids=new TreeSet<String>();
            for(var cart:world.getEntitiesByClass(AbstractMinecartEntity.class,p.getBoundingBox().expand(5),AbstractMinecartEntity::isAlive)){
                ids.add(cart.getUuidAsString());
                if(cart.getType()==EntityType.CHEST_MINECART){
                    if(!world.isClient)chest+=count((Inventory)cart,Items.DIAMOND);mask|=1;
                }else if(cart.getType()==EntityType.HOPPER_MINECART){
                    if(!world.isClient)hopper+=count((Inventory)cart,Items.IRON_INGOT);mask|=2;
                }else if(cart.getType()==EntityType.MINECART)mask|=4;
            }
            return new Body(count(inv,Items.RAIL),tracks,count(inv,Items.CHEST_MINECART)+count(inv,Items.HOPPER_MINECART)+
                    count(inv,Items.MINECART),ids.size(),mask,String.join(",",ids),inv.selectedSlot,
                    h instanceof HopperScreenHandler?5:h instanceof GenericContainerScreenHandler?27:h==p.playerScreenHandler?0:-1,
                    h.getCursorStack().getCount(),count(inv,Items.DIAMOND),count(inv,Items.IRON_INGOT),chest,hopper,p.isCreative());
        }
        boolean synced(Body b){
            return rails==b.rails&&tracks==b.tracks&&cartItems==b.cartItems&&carts==b.carts&&mask==b.mask&&ids.equals(b.ids)&&
                    slot==b.slot&&menu==b.menu&&cursor==b.cursor&&gems==b.gems&&ingots==b.ingots&&creative==b.creative;
        }
    }
    private final boolean reopen;
    private int sent,placed,which,requested=-1;
    GameplayCartFixture(Setup setup){super(setup);reopen=setup.mode().endsWith("-reopen");}
    @Override Body read(ServerPlayerEntity p){return Body.read(p);}
    @Override String detail(MinecraftClient c){return "local="+Body.read(c.player)+" placed="+placed+" which="+which;}
    private boolean select(MinecraftClient c,Body b,int slot){
        if(requested!=slot){requested=slot;key(c,'1'+slot);return false;}
        return slot==b.slot;
    }
    private Vec3d center(){return Vec3d.ofBottomCenter(CELLS.get(Math.min(2,which))).add(0,.4,0);}
    @Override Vec3d look(MinecraftClient c){return center().subtract(c.player.getEyePos());}
    @Override GameplayBlocks.Aim renderAim(){
        var c=MinecraftClient.getInstance();
        return new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),c.player.getEyePos(),look(c).normalize(),4.5,true,-1,false);
    }
    @Override boolean acceptsImage(String name,JsonObject meta){
        return meta.get("world_carts").getAsInt()==(name.equals("removed")?2:3)&&
                (name.equals("removed")||!meta.get("world_block_outline").getAsBoolean());
    }
    private void press(MinecraftClient c,Vec3d point,int code){
        aim(c,point,false);
        GameplaySession.worldButton(c,event(7,code));GameplaySession.worldButton(c,event(8,code));
    }
    private void inventory(MinecraftClient c,Body b){
        int slots=which==0?27:5,amount=which==0?5:7;
        if(b.menu!=slots||c.currentScreen==null)return;
        var h=c.player.currentScreenHandler;
        int hot=slots+27+4+which;
        int from=reopen?0:hot,to=reopen?hot:0;
        switch(stage){
            case "inventory" -> {
                var stack=h.getSlot(from).getStack();
                if(!stack.isOf(which==0?Items.DIAMOND:Items.IRON_INGOT)||stack.getCount()!=amount||
                        !h.getSlot(to).getStack().isEmpty()||b.cursor!=0||!image(which==0?"chest":"hopper"))return;
                click(c,from,0);next("pickup");
            }
            case "pickup" -> {
                if(b.cursor!=amount||!h.getSlot(from).getStack().isEmpty())return;
                click(c,to,0);next("transfer");
            }
            case "transfer" -> {
                if(b.cursor!=0||h.getSlot(to).getStack().getCount()!=amount||(which==0?b.chest:b.hopper)!=(reopen?0:amount))return;
                key(c,'E');next("close");
            }
            default -> throw new IllegalStateException(stage);
        }
    }
    @Override void advance(MinecraftClient c,Body b){
        if(!b.synced(Body.read(c.player)))return;
        if(stage.equals("inventory")||stage.equals("pickup")||stage.equals("transfer")){inventory(c,b);return;}
        if(b.menu!=0||c.currentScreen!=null)return;
        switch(stage){
            case "start" -> {
                if(reopen){
                    if(b.tracks!=3||b.mask!=7||b.carts!=3||b.cartItems!=0||b.chest!=5||b.hopper!=7)return;
                    next("open");return;
                }
                if(sent<START.size()){command(c,START.get(sent++));return;}
                if(b.creative||b.rails!=6||b.cartItems!=3||b.gems!=5||b.ingots!=7)return;
                next("rails");
            }
            case "rails" -> {
                if(b.tracks!=placed||b.rails!=6-placed||!select(c,b,0))return;
                if(placed==3){next("carts");return;}
                use(c,Vec3d.ofBottomCenter(CELLS.get(placed++)),true);next("rails");
            }
            case "carts" -> {
                if(b.carts!=which||b.cartItems!=3-which||b.mask!=(1<<which)-1)return;
                if(which==3){which=0;next("open");return;}
                if(!select(c,b,which+1))return;
                press(c,Vec3d.ofBottomCenter(CELLS.get(which)).add(0,.05,0),1);which++;next("carts");
            }
            case "open" -> {
                if(b.tracks!=3||b.rails!=3||b.mask!=7||b.carts!=3||b.cartItems!=0||!select(c,b,3))return;
                if(which==0&&!image("fleet"))return;
                checks.addProperty("ids",b.ids);press(c,center(),1);next("inventory");
            }
            case "close" -> {
                if(which==0){which=1;next("open");return;}
                if(b.chest!=(reopen?0:5)||b.hopper!=(reopen?0:7)||b.gems!=(reopen?5:0)||b.ingots!=(reopen?7:0))return;
                checks.addProperty("diamonds",b.chest+b.gems);checks.addProperty("iron",b.hopper+b.ingots);
                if(reopen){which=2;command(c,"gamemode creative");next("remove");}else pass(c);
            }
            case "remove" -> {
                if(!b.creative)return;
                press(c,center(),0);next("gone");
            }
            case "gone" -> {
                if(b.carts!=2||b.mask!=3||b.tracks!=3||!image("removed"))return;
                checks.addProperty("remaining",b.carts);pass(c);
            }
            default -> throw new IllegalStateException(stage);
        }
    }
}
