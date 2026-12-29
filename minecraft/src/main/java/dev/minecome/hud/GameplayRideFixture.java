package dev.minecome.hud;

import com.google.gson.JsonObject;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.vehicle.MinecartEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import java.util.List;

/** Propel a real passenger cart, use Shift, board again, then stop Play in the seat. */
final class GameplayRideFixture extends GameplayScenarioFixture<GameplayRideFixture.Body> {
    private record Piece(int x,int z,int slot,Block block){
        BlockPos pos(){return new BlockPos(x,64,z);}
    }
    private static final List<Piece> ROUTE=List.of(
            new Piece(0,-3,0,Blocks.REDSTONE_BLOCK),new Piece(3,-2,1,Blocks.STONE),
            new Piece(-2,-2,2,Blocks.RAIL),new Piece(-1,-2,3,Blocks.POWERED_RAIL),
            new Piece(0,-2,3,Blocks.POWERED_RAIL),new Piece(1,-2,3,Blocks.POWERED_RAIL),
            new Piece(2,-2,2,Blocks.RAIL));
    private static final List<Piece> EDGE=java.util.stream.Stream.concat(
            ROUTE.stream().filter(p->p.slot!=1),java.util.stream.Stream.of(new Piece(3,-2,1,Blocks.RAIL))).toList();
    private static final List<String> START=List.of("gamemode survival","clear @s",
            "item replace entity @s hotbar.0 with minecraft:redstone_block",
            "item replace entity @s hotbar.1 with minecraft:stone",
            "item replace entity @s hotbar.2 with minecraft:rail 2",
            "item replace entity @s hotbar.3 with minecraft:powered_rail 3",
            "item replace entity @s hotbar.4 with minecraft:minecart");
    record Body(int cells,int powered,int slot,int carts,String uuid,Vec3d cart,Vec3d feet,boolean riding,boolean grounded){
        static Body read(PlayerEntity p,List<Piece> route){
            int cells=0,powered=0;
            for(var piece:route){
                var state=p.getWorld().getBlockState(piece.pos());
                if(!state.isOf(piece.block))continue;
                cells++;if(state.isOf(Blocks.POWERED_RAIL)&&state.get(Properties.POWERED))powered++;
            }
            var carts=p.getWorld().getEntitiesByClass(MinecartEntity.class,p.getBoundingBox().expand(8),MinecartEntity::isAlive);
            var seat=carts.size()==1?carts.getFirst():null;
            return new Body(cells,powered,p.getInventory().selectedSlot,carts.size(),seat==null?"":seat.getUuidAsString(),
                    seat==null?Vec3d.ZERO:seat.getPos(),p.getPos(),seat!=null&&p.getVehicle()==seat,p.isOnGround());
        }
    }
    private int sent,placed,requested=-1;
    private final boolean reopen,edge;
    private final List<Piece> route;
    private Vec3d seat=Vec3d.ofBottomCenter(ROUTE.get(2).pos());
    private String id;
    private double start;
    GameplayRideFixture(Setup setup){
        super(setup);reopen=setup.mode().endsWith("-reopen");edge=setup.mode().startsWith("ride-edge");
        route=edge?EDGE:ROUTE;
    }
    private boolean reached(double x){return edge?x>=3.5099&&x<=3.510001:x>=2.50&&x<=2.510001;}
    @Override Body read(ServerPlayerEntity p){return Body.read(p,route);}
    @Override String detail(MinecraftClient c){return "local="+Body.read(c.player,route)+" placed="+placed;}
    @Override Vec3d look(MinecraftClient c){
        return c.player.hasVehicle()?new Vec3d(1,-.25,0):seat.add(0,.32,0).subtract(c.player.getEyePos());
    }
    @Override boolean acceptsImage(String name,JsonObject meta){
        return meta.get("world_carts").getAsInt()==1;
    }
    private boolean select(MinecraftClient c,Body b,int slot){
        if(requested!=slot){requested=slot;key(c,'1'+slot);return false;}
        return b.slot==slot&&c.player.getInventory().selectedSlot==slot;
    }
    private void press(MinecraftClient c,Vec3d point){
        aim(c,point,false);GameplaySession.worldButton(c,event(7,1));GameplaySession.worldButton(c,event(8,1));
    }
    @Override void advance(MinecraftClient c,Body b){
        if(c.currentScreen!=null)return;
        var local=Body.read(c.player,route);
        if(local.cells!=b.cells||local.powered!=b.powered||local.carts!=b.carts||local.riding!=b.riding||
                !local.uuid.equals(b.uuid))return;
        if(b.carts==1){
            seat=local.cart;
            if(id==null){id=b.uuid;checks.addProperty("id",id);}
            if(!b.uuid.equals(id)||Math.abs(b.cart.z+1.5)>.05||b.cart.y<63.94||b.cart.y>64.24||b.cart.x>3.510001)
                throw new IllegalStateException("Cart left track "+b);
        }
        switch(stage){
            case "start" -> {
                if(reopen){
                    if(b.cells!=7||b.powered!=3||b.carts!=1||b.riding||!b.grounded||!reached(b.cart.x)||
                            b.feet.x<.5||b.feet.distanceTo(b.cart)>2.85||local.feet.distanceTo(b.feet)>.1||
                            !image("returned"))return;
                    checks.addProperty("resumed_x",b.feet.x);checks.addProperty("cart_x",b.cart.x);
                    checks.addProperty("grounded",true);pass(c);return;
                }
                if(sent<START.size()){command(c,edge?START.get(sent++).replace(":stone",":rail"):START.get(sent++));return;}
                next("build");
            }
            case "build" -> {
                if(b.cells!=placed||blocks.ownedBlocks().size()!=placed)return;
                if(placed==route.size()){
                    if(b.powered!=3||!select(c,b,4))return;
                    press(c,seat.add(0,.05,0));next("ready");return;
                }
                var part=route.get(placed);if(!select(c,b,part.slot))return;
                use(c,Vec3d.ofBottomCenter(part.pos()),true);placed++;next("build");
            }
            case "ready" -> {
                if(b.carts!=1||b.riding||b.cart.x> -1.45||!image("ready"))return;
                start=b.cart.x;press(c,seat.add(0,.32,0));next("boarded");
            }
            case "boarded" -> {
                if(!b.riding||elapsed()<3)return;
                hold(c,'W');next("moving");
            }
            case "moving" -> {
                if(!b.riding)throw new IllegalStateException("Unexpected dismount");
                if(!reached(b.cart.x))return;
                hold(c);checks.addProperty("distance",b.cart.x-start);next("arrived");
            }
            case "arrived" -> {
                if(!b.riding||elapsed()<18||!reached(b.cart.x)||b.feet.distanceTo(b.cart)>.65||!image("seat"))return;
                checks.addProperty("edge",edge);hold(c,0x10);next("exit");
            }
            case "exit" -> {
                if(b.riding)return;
                hold(c);
                if(!b.grounded||!local.grounded||local.feet.distanceTo(b.feet)>.1||b.feet.distanceTo(b.cart)>2.85)return;
                checks.addProperty("shift_exit",true);next("return");
            }
            case "return" -> {
                if(elapsed()<15||!image("outside"))return;
                press(c,seat.add(0,.32,0));next("mounted_stop");
            }
            case "mounted_stop" -> {
                if(!b.riding||elapsed()<8)return;
                checks.addProperty("stopped_aboard",true);pass(c);
            }
            default -> throw new IllegalStateException(stage);
        }
    }
}
