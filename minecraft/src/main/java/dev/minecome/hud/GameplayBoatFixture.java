package dev.minecome.hud;

import com.google.gson.JsonObject;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.vehicle.BoatEntity;
import net.minecraft.entity.vehicle.ChestBoatEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.List;

/** Build the basin through the normal placement, mining and bucket paths.
 * No world edits, injected vehicles, inventory writes or position changes. */
final class GameplayBoatFixture extends GameplayScenarioFixture<GameplayBoatFixture.Body> {
    private static final List<String> START=List.of("clear @s",
            "item replace entity @s hotbar.0 with minecraft:stone",
            "item replace entity @s hotbar.1 with minecraft:water_bucket",
            "item replace entity @s hotbar.2 with minecraft:oak_chest_boat",
            "item replace entity @s hotbar.3 with minecraft:diamond 5",
            "item replace entity @s hotbar.4 with minecraft:diamond_axe",
            "gamemode survival");
    private static final List<BlockPos> FLOOR=pool();
    private static List<BlockPos> pool(){
        var result=new ArrayList<BlockPos>();
        for(int z=-3;z<3;z++)for(int x=-2;x<2;x++)result.add(new BlockPos(x,64,z));
        result.sort(java.util.Comparator.comparingDouble((BlockPos p)->-Vec3d.ofCenter(p).horizontalLengthSquared()));
        return List.copyOf(result);
    }
    private static int count(Inventory inv,Item item){
        int n=0;
        for(int i=0;i<inv.size();i++)if(inv.getStack(i).isOf(item))n+=inv.getStack(i).getCount();
        return n;
    }
    record Body(boolean creative,boolean flying,int slot,int menu,int cursor,int gems,int items,int stored,
                int stones,int sources,int deep,boolean riding,Vec3d feet,String id,Vec3d boat,float yaw,boolean wet){
        static Body read(PlayerEntity p){
            var inv=p.getInventory();var w=p.getWorld();var handler=p.currentScreenHandler;
            int stones=0,sources=0,deep=0;
            for(var pos:FLOOR){
                if(w.getBlockState(pos).isOf(Blocks.STONE))stones++;
                if(w.getBlockState(pos.up()).isOf(Blocks.WATER)&&w.getFluidState(pos.up()).isStill()){
                    sources++;
                    if(w.getBlockState(pos).isOf(Blocks.WATER))deep++;
                }
            }
            var fleet=w.getEntitiesByClass(BoatEntity.class,p.getBoundingBox().expand(12),BoatEntity::isAlive);
            if(fleet.size()>1)throw new IllegalStateException("Duplicate boat");
            var boat=fleet.isEmpty()?null:fleet.getFirst();
            if(boat!=null&&!(boat instanceof ChestBoatEntity))throw new IllegalStateException("Lost chest boat");
            return new Body(p.isCreative(),p.getAbilities().flying,inv.selectedSlot,
                    handler instanceof GenericContainerScreenHandler?27:handler==p.playerScreenHandler?0:-1,
                    handler.getCursorStack().getCount(),count(inv,Items.DIAMOND),count(inv,Items.OAK_CHEST_BOAT),
                    boat!=null&&!w.isClient?count((Inventory)boat,Items.DIAMOND):0,stones,sources,deep,
                    boat!=null&&boat==p.getVehicle(),p.getPos(),boat==null?"":boat.getUuidAsString(),
                    boat==null?Vec3d.ZERO:boat.getPos(),boat==null?0:boat.getYaw(),p.isTouchingWater());
        }
    }
    private final boolean reopen;
    private int sent,index,requested=-1,filled;
    private Vec3d point=new Vec3d(.05,65.88,-1.6);
    private String id;
    private double startZ;
    private float yaw;
    GameplayBoatFixture(Setup setup){
        super(setup);reopen=setup.mode().endsWith("-reopen");heading=new Vec3d(0,0,1);
    }
    @Override Body read(ServerPlayerEntity p){return Body.read(p);}
    @Override String detail(MinecraftClient c){
        var b=blocks.evidence(c);
        return "index="+index+" filled="+filled+" local="+Body.read(c.player)+" boat="+b.get("boat_last_action")+
                " pours="+b.get("water_pours")+" last="+b.get("last_result");
    }
    @Override Vec3d look(MinecraftClient c){
        return c.player.hasVehicle()?new Vec3d(0,-.35,1):point.subtract(c.player.getEyePos());
    }
    @Override boolean acceptsImage(String name,JsonObject meta){
        return meta.get("world_boats").getAsInt()==1&&meta.get("world_carts").getAsInt()==0&&
                meta.getAsJsonArray("world_boat_details").get(0).getAsJsonObject().get("id").getAsString().equals(id);
    }
    private boolean select(MinecraftClient c,Body b,int slot){
        if(requested!=slot){requested=slot;key(c,'1'+slot);return false;}
        return b.slot==slot&&c.player.getInventory().selectedSlot==slot;
    }
    private void press(MinecraftClient c,Vec3d target,int button){
        aim(c,target,false);
        GameplaySession.worldButton(c,event(7,button));GameplaySession.worldButton(c,event(8,button));
    }
    private void construct(MinecraftClient c,Body b){
        switch(stage){
            case "lift" -> {
                if(elapsed()<=2||elapsed()>=5&&elapsed()<=6)hold(c,32);else hold(c);
                if(elapsed()>10&&b.flying&&c.player.getAbilities().flying)next("hover");
            }
            case "hover" -> {
                hold(c);
                // Let each short nudge coast before comparing server height.
                if(Math.abs(c.player.getVelocity().y)>.005||b.feet.distanceTo(c.player.getPos())>.02)return;
                if(b.feet.y<65.03){hold(c,32);next("coast");return;}
                if(b.feet.y>65.74){hold(c,16);next("coast");return;}
                if(select(c,b,0))next("stone");
            }
            case "coast" -> {
                hold(c);next("hover");
            }
            case "stone" -> {
                if(b.stones!=index)return;
                if(index==FLOOR.size()){index=0;next("fill");return;}
                use(c,Vec3d.ofBottomCenter(FLOOR.get(index++)),true);next("stone");
            }
            case "fill" -> {
                if(!select(c,b,1))return;
                if(index>0&&!c.world.getFluidState(FLOOR.get(index-1).up()).isStill())return;
                while(index<FLOOR.size()&&c.world.getFluidState(FLOOR.get(index).up()).isStill())index++;
                if(index==FLOOR.size()){
                    if(b.sources==FLOOR.size()){index=0;next("open_bottom");}
                    return;
                }
                use(c,Vec3d.ofCenter(FLOOR.get(index++)).add(0,.49,0),false);filled++;next("fill");
            }
            case "open_bottom" -> {
                if(!select(c,b,0)||b.stones!=FLOOR.size()-index)return;
                if(index==FLOOR.size()-4){
                    if(b.deep!=index||b.sources!=FLOOR.size())return;
                    checks.addProperty("deep",b.deep);checks.addProperty("filled",filled);
                    command(c,START.getLast());next("launch");return;
                }
                press(c,Vec3d.ofCenter(FLOOR.get(index++)).add(0,.49,0),0);next("open_bottom");
            }
            default -> throw new IllegalStateException("Unknown pool stage");
        }
    }
    private void storage(MinecraftClient c,Body b){
        if(b.menu!=27||!(c.player.currentScreenHandler instanceof GenericContainerScreenHandler h))return;
        int from=reopen?0:57,to=reopen?57:0;
        switch(stage){
            case "chest" -> {
                hold(c);
                var stack=h.getSlot(from).getStack();
                if(!stack.isOf(Items.DIAMOND)||stack.getCount()!=5||b.cursor!=0||!h.getSlot(to).getStack().isEmpty())return;
                click(c,from,0);next("pickup");
            }
            case "pickup" -> {
                if(b.cursor!=5||!h.getSlot(from).getStack().isEmpty())return;
                click(c,to,0);next("store");
            }
            case "store" -> {
                if(b.cursor!=0||b.gems!=(reopen?5:0)||b.stored!=(reopen?0:5))return;
                key(c,'E');next("closed");
            }
            default -> throw new IllegalStateException("Unknown boat inventory stage");
        }
    }
    @Override void advance(MinecraftClient c,Body b){
        var local=Body.read(c.player);
        if(local.creative!=b.creative||local.menu!=b.menu||local.cursor!=b.cursor||local.gems!=b.gems||
                local.items!=b.items||!b.id.equals(local.id)||b.riding!=local.riding)return;
        if(!b.id.isEmpty()){
            if(id==null){id=b.id;checks.addProperty("id",id);}
            if(!id.equals(b.id)||!movement.surface().containsFeet(b.boat.x,b.boat.z,.6875)||
                    b.boat.y<63.99||b.boat.y>66.5)throw new IllegalStateException("Boat left pool "+b);
            point=local.boat.add(0,.24,0);
        }
        if(stage.equals("chest")||stage.equals("pickup")||stage.equals("store")){storage(c,b);return;}
        if(stage.equals("afloat_inventory")){
            if(!b.riding||b.menu!=27||!(c.player.currentScreenHandler instanceof GenericContainerScreenHandler h))return;
            if(!h.getSlot(0).getStack().isOf(Items.DIAMOND)||h.getSlot(0).getStack().getCount()!=5)return;
            checks.addProperty("aboard_inventory",true);key(c,'E');next("ready_to_row");return;
        }
        if(b.menu!=0||c.currentScreen!=null)return;
        switch(stage){
            case "start" -> {
                if(reopen){
                    if(b.creative||b.riding||b.id.isEmpty()||b.stored!=5||b.gems!=0||b.items!=0||
                            b.deep<16||b.feet.distanceTo(b.boat)>3||!image("returned"))return;
                    checks.addProperty("saved_cargo",b.stored);next("open");return;
                }
                if(sent<START.size()-1){command(c,START.get(sent++));return;}
                if(!b.creative||b.items!=1||b.gems!=5)return;
                next("lift");
            }
            case "lift","hover","coast","stone","fill","open_bottom" -> construct(c,b);
            case "launch" -> {
                if(b.creative||b.flying||!c.player.isOnGround()||!select(c,b,2))return;
                press(c,point.add(0,-.15,0),1);next("floating");
            }
            case "floating" -> {
                if(b.id.isEmpty()||b.items!=0||b.riding||b.boat.y<65.2||elapsed()<9||!image("floating"))return;
                startZ=b.boat.z;next("open");
            }
            case "open" -> {
                if(!select(c,b,2))return;
                hold(c,16);
                if(!c.player.shouldCancelInteraction()||elapsed()<5)return;
                press(c,point,1);next("chest");
            }
            case "closed" -> {
                if(c.player.shouldCancelInteraction()||elapsed()<6)return;
                if(reopen){
                    if(b.gems!=5||b.stored!=0||!select(c,b,4))return;
                    // Currents may carry the unoccupied hull and swimmer
                    // apart. Approach with real controls and keep reach.
                    var delta=point.subtract(c.player.getEyePos());
                    if(delta.lengthSquared()>2.1*2.1){
                        var towards=new Vec3d(delta.x,0,delta.z);
                        if(towards.lengthSquared()<1e-6)return;
                        heading=towards.normalize();hold(c,'W',32);return;
                    }
                    hold(c);
                    if(c.player.getAttackCooldownProgress(.5f)<.99f)return;
                    checks.addProperty("retrieved",b.gems);press(c,point,0);next("removed");return;
                }
                if(b.stored!=5)return;
                press(c,point,1);next("aboard");
            }
            case "aboard" -> {
                if(!b.riding||elapsed()<6)return;
                key(c,'E');next("afloat_inventory");
            }
            case "ready_to_row" -> {
                if(!b.riding||b.stored!=5||elapsed()<3)return;
                hold(c,'W');next("row");
            }
            case "row" -> {
                if(!b.riding)throw new IllegalStateException("Unexpected exit while rowing");
                if(b.boat.z-startZ<2.8)return;
                hold(c);checks.addProperty("distance",b.boat.z-startZ);yaw=b.yaw;next("turn");
            }
            case "turn" -> {
                if(!b.riding)return;
                if(elapsed()<6){hold(c,'A');return;}
                hold(c);
                if(elapsed()<20||Math.abs(b.yaw-yaw)<3||!image("rowed"))return;
                checks.addProperty("turned",Math.abs(b.yaw-yaw));checks.addProperty("end_z",b.boat.z);
                hold(c,16);next("exit");
            }
            case "exit" -> {
                if(b.riding)return;
                hold(c);
                if(b.feet.distanceTo(b.boat)>2.85)throw new IllegalStateException("Unsafe exit "+b);
                checks.addProperty("shift_exit",true);next("board_again");
            }
            case "board_again" -> {
                if(elapsed()<5||c.player.shouldCancelInteraction()||!b.wet||!local.wet)return;
                checks.addProperty("wet",true);press(c,point,1);next("stop");
            }
            case "stop" -> {
                if(!b.riding||b.stored!=5||elapsed()<10)return;
                checks.addProperty("stopped_aboard",true);pass(c);
            }
            case "removed" -> {
                if(!b.id.isEmpty()||b.gems!=5||elapsed()<10)return;
                checks.addProperty("broken",true);pass(c);
            }
            default -> throw new IllegalStateException("Unknown boat stage "+stage);
        }
    }
}
