package dev.minecome.hud;

import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.List;

/** A seven-block stall shared by the trading and curing checks. Spawn via
 * the back wall after closing the front so even an active mob is contained. */
abstract class GameplayStallFixture<S> extends GameplayScenarioFixture<S> {
    final BlockPos HOME;
    private final List<BlockPos> wallsInOrder;
    final int built(PlayerEntity p){
        int n=0;
        for(var pos:wallsInOrder){
            var expected=n==0?Blocks.FLETCHING_TABLE:n==6?Blocks.OAK_FENCE:Blocks.STONE;
            if(!p.getWorld().getBlockState(pos).isOf(expected))break;
            n++;
        }
        return n;
    }
    final boolean reopen;
    int index;
    private int requested=-1;

    GameplayStallFixture(Setup s){
        super(s);reopen=s.mode().endsWith("-reopen");heading=new Vec3d(1,-.23,.17);
        // On the Trosky spawn slope the front fence needs the next row
        // south to share a base Y with the three full-height walls.
        HOME=new BlockPos(2,64,connected?1:0);
        wallsInOrder=List.of(HOME.east(),HOME.east().up(),HOME.north(),
                HOME.north().up(),HOME.south(),HOME.south().up(),HOME.west());
    }
    final boolean select(MinecraftClient c,int selected,int slot){
        if(requested!=slot){requested=slot;key(c,'1'+slot);return false;}
        return selected==slot&&c.player.getInventory().selectedSlot==slot;
    }
    final void build(MinecraftClient c,int walls,int selected,String after){
        if(walls!=index)return;
        if(index==wallsInOrder.size()){
            if(!select(c,selected,2))return;
            // Aim through the middle of the stall. From a diagonal the
            // unadjusted centre of the back face clips the north wall.
            var back=Vec3d.ofCenter(HOME.east().up()).add(-.48,.19,0);
            var eye=c.player.getEyePos();
            var centre=Vec3d.ofCenter(HOME);
            double z=eye.z+(centre.z-eye.z)*(back.x-eye.x)/(centre.x-eye.x);
            use(c,new Vec3d(back.x,back.y,z),false);
            next(after);return;
        }
        if(!select(c,selected,index==0?1:index==6?3:0))return;
        var pos=wallsInOrder.get(index++);
        if(pos.getY()==HOME.getY()){
            var at=Vec3d.ofBottomCenter(pos);
            use(c,new Vec3d(at.x,movement.surface().heightAt(at.x,at.z),at.z),true);
        }
        else use(c,Vec3d.ofCenter(pos.down()).add(0,.49,0),false);
        next("walls");
    }
    @Override boolean acceptsImage(String name,com.google.gson.JsonObject meta){
        return meta.get("world_mobs").getAsInt()==1&&meta.get("world_block_pixels").getAsBoolean();
    }
}
