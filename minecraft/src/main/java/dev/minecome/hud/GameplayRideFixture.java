package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.terrain.GameplayTerrain;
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

/** Ride and dismount. The connected check walks away under the host's first-person view. */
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
    // The Trosecko tools start faces north. Lay the downhill end first so
    // a nearer rail or power block cannot intercept a later ground click.
    private static final Piece PLATFORM=new Piece(1,0,2,Blocks.RAIL);
    private static final List<Piece> NATIVE=List.of(
            new Piece(1,-4,1,Blocks.STONE),new Piece(1,-3,2,Blocks.RAIL),
            new Piece(1,-2,3,Blocks.POWERED_RAIL),new Piece(1,-1,3,Blocks.POWERED_RAIL),
            PLATFORM,new Piece(0,-2,0,Blocks.REDSTONE_BLOCK));
    private static final List<String> START=List.of("gamemode survival","clear @s",
            "item replace entity @s hotbar.0 with minecraft:redstone_block",
            "item replace entity @s hotbar.1 with minecraft:stone",
            "item replace entity @s hotbar.2 with minecraft:rail 2",
            "item replace entity @s hotbar.3 with minecraft:powered_rail 3",
            "item replace entity @s hotbar.4 with minecraft:minecart");
    record Body(int cells,int powered,int slot,int carts,String uuid,Vec3d cart,Vec3d feet,boolean riding,boolean grounded,boolean survival){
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
                    seat==null?Vec3d.ZERO:seat.getPos(),p.getPos(),seat!=null&&p.getVehicle()==seat,p.isOnGround(),
                    !p.isCreative()&&!p.isSpectator()&&p.getAbilities().allowModifyWorld);
        }
    }
    private int sent,placed,requested=-1;
    private final boolean reopen,edge;
    private final List<Piece> route;
    private Vec3d seat=Vec3d.ofBottomCenter(ROUTE.get(2).pos());
    private String id;
    private double start;
    private Vec3d feetBefore,cameraBefore;
    GameplayRideFixture(Setup setup){
        super(setup);reopen=setup.mode().endsWith("-reopen");edge=setup.mode().startsWith("ride-edge");
        route=connected?NATIVE:edge?EDGE:ROUTE;
        if(connected)seat=Vec3d.ofBottomCenter(PLATFORM.pos());
    }
    @Override void begin(MinecraftClient c){
        if(!connected)return;
        if(!setup.save().newlyCreated()||!blocks.ownedBlocks().isEmpty()||
                !(movement.surface() instanceof GameplayTerrain terrain)||connectedView.forward().z>-.90)
            throw new IllegalStateException("Ride needs a new north-facing Trosecko Explore session");
        for(var part:route){
            var at=Vec3d.ofBottomCenter(part.pos());
            if(!terrain.containsFeet(at.x,at.z,.5))throw new IllegalStateException("Track outside captured terrain");
            double floor=terrain.heightAt(at.x,at.z);
            // GameplayBlocks.floorComponentY uses the button support rule for rails.
            double y=part.slot>=2?Math.ceil(floor-.05):GameplayBlocks.fullCubeBaseY(terrain,floor);
            if(y!=at.y||new Vec3d(at.x,floor,at.z).distanceTo(c.player.getEyePos())>4.5)
                throw new IllegalStateException("Unreachable or uneven track at "+part.pos()+" floor="+floor);
        }
    }
    private double along(Vec3d cart){return connected?-cart.z:cart.x;}
    private boolean reached(double x){return edge?x>=3.5099&&x<=3.510001:x>=2.50&&x<=2.510001;}
    @Override Body read(ServerPlayerEntity p){return Body.read(p,route);}
    @Override String detail(MinecraftClient c){
        return "local="+Body.read(c.player,route)+" placed="+placed+
                (connected?" camera="+connectedView.origin()+" cart="+blocks.evidence(c).get("cart_last_action"):"");
    }
    @Override Vec3d look(MinecraftClient c){
        return c.player.hasVehicle()?new Vec3d(1,-.25,0):seat.add(0,.32,0).subtract(c.player.getEyePos());
    }
    @Override boolean acceptsImage(String name,JsonObject meta){
        return meta.get("world_carts").getAsInt()==1&&(!connected||
                id.equals(meta.getAsJsonArray("world_cart_details").get(0).getAsJsonObject().get("id").getAsString()));
    }
    private boolean select(MinecraftClient c,Body b,int slot){
        if(requested!=slot){requested=slot;key(c,'1'+slot);return false;}
        return b.slot==slot&&c.player.getInventory().selectedSlot==slot;
    }
    private void press(MinecraftClient c,Vec3d point){
        aim(c,point,false);GameplaySession.worldButton(c,event(7,1));GameplaySession.worldButton(c,event(8,1));
    }
    private void baseline(Body b){
        feetBefore=b.feet;cameraBefore=connectedView.origin();
    }
    private boolean followed(Body b,boolean riding){
        var moved=b.feet.subtract(feetBefore);
        var host=connectedView.origin().subtract(cameraBefore);
        double error=host.subtract(moved).horizontalLength();
        if(moved.horizontalLength()<(riding?2.95:.15)||host.horizontalLength()<(riding?2.85:.15)||error>.10)return false;
        if(riding&&Math.abs(-moved.z-(along(b.cart)-start))>.05)return false;
        checks.addProperty(riding?"rider_distance_m":"walk_after_exit_m",moved.horizontalLength());
        checks.addProperty(riding?"host_ride_m":"host_after_exit_m",host.horizontalLength());
        checks.addProperty(riding?"ride_camera_error_m":"walk_camera_error_m",error);
        return true;
    }
    @Override void advance(MinecraftClient c,Body b){
        if(c.currentScreen!=null)return;
        var local=Body.read(c.player,route);
        if(local.cells!=b.cells||local.powered!=b.powered||local.carts!=b.carts||local.riding!=b.riding||
                !local.uuid.equals(b.uuid))return;
        if(connected&&!stage.equals("start")&&(!local.survival||!b.survival))
            throw new IllegalStateException("Ride left Survival");
        if(b.carts==1){
            seat=local.cart;
            if(id==null){id=b.uuid;checks.addProperty("id",id);}
            boolean offLine=connected?Math.abs(b.cart.x-1.5)>.05||along(b.cart)<-.51||along(b.cart)>2.510001:
                    Math.abs(b.cart.z+1.5)>.05||b.cart.x>3.510001;
            if(!b.uuid.equals(id)||offLine||b.cart.y<63.94||b.cart.y>64.24)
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
                if(connected){
                    if(!local.survival||!b.survival||!b.grounded||!local.grounded)return;
                    checks.addProperty("survival",true);
                }
                next("build");
            }
            case "build" -> {
                if(b.cells!=placed||blocks.ownedBlocks().size()!=placed||connected&&!blocks.itemKeyReady(c))return;
                if(placed==route.size()){
                    if(b.powered!=(connected?2:3)||!select(c,b,4))return;
                    if(connected)checks.addProperty("powered",b.powered);
                    press(c,seat.add(0,.05,0));next("ready");return;
                }
                var part=route.get(placed);if(!select(c,b,part.slot))return;
                var at=Vec3d.ofBottomCenter(part.pos());
                if(connected)at=new Vec3d(at.x,movement.surface().heightAt(at.x,at.z),at.z);
                use(c,at,true);
                if(connected&&!blocks.hasPendingAction())
                    throw new IllegalStateException("Track placement refused at "+at+" result="+blocks.evidence(c).get("last_result"));
                placed++;next("build");
            }
            case "ready" -> {
                if(b.carts!=1||b.riding||along(b.cart)>(connected?-.45:-1.45)||!image("ready")||
                        connected&&!blocks.itemKeyReady(c))return;
                start=along(b.cart);press(c,seat.add(0,.32,0));next("boarded");
            }
            case "boarded" -> {
                if(!b.riding||elapsed()<3)return;
                if(connected){
                    if(elapsed()<12||local.feet.distanceTo(b.feet)>.1||b.feet.distanceTo(b.cart)>.65||
                            connectedView.origin().subtract(b.feet).horizontalLength()>.2)return;
                    baseline(b);
                }
                hold(c,'W');next("moving");
            }
            case "moving" -> {
                if(!b.riding)throw new IllegalStateException("Unexpected dismount");
                if(!reached(along(b.cart)))return;
                hold(c);checks.addProperty("distance",along(b.cart)-start);next("arrived");
            }
            case "arrived" -> {
                if(!b.riding||elapsed()<18||!reached(along(b.cart))||b.feet.distanceTo(b.cart)>.65||
                        connected&&(local.feet.distanceTo(b.feet)>.1||!followed(b,true))||!image("seat"))return;
                checks.addProperty("edge",edge);hold(c,0x10);next("exit");
            }
            case "exit" -> {
                if(b.riding)return;
                hold(c);
                if(!b.grounded||!local.grounded||local.feet.distanceTo(b.feet)>.1||b.feet.distanceTo(b.cart)>2.85)return;
                checks.addProperty("shift_exit",true);next("return");
            }
            case "return" -> {
                if(elapsed()<15)return;
                if(connected){
                    if(b.riding||!b.grounded||!local.grounded||local.feet.distanceTo(b.feet)>.1||
                            connectedView.origin().subtract(b.feet).horizontalLength()>.2)return;
                    // Back away before framing the cart. Shift lands beside it
                    // and this fixture does not turn the host camera.
                    baseline(b);hold(c,'S');next("step");return;
                }
                if(!image("outside"))return;
                press(c,seat.add(0,.32,0));next("mounted_stop");
            }
            case "step" -> {
                if(elapsed()<4)return;
                hold(c);next("camera");
            }
            case "camera" -> {
                if(elapsed()<15||b.riding||!b.grounded||!local.grounded||b.carts!=1||
                        local.feet.distanceTo(b.feet)>.1||!followed(b,false)||!image("outside"))return;
                pass(c);
            }
            case "mounted_stop" -> {
                if(!b.riding||elapsed()<8)return;
                checks.addProperty("stopped_aboard",true);pass(c);
            }
            default -> throw new IllegalStateException(stage);
        }
    }
}
