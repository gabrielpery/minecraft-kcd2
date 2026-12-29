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
    static final BlockPos HOME=new BlockPos(2,64,0);
    private static final List<BlockPos> WALLS=List.of(HOME.east(),HOME.east().up(),HOME.north(),
            HOME.north().up(),HOME.south(),HOME.south().up(),HOME.west());
    static int built(PlayerEntity p){
        int n=0;
        for(var pos:WALLS){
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
    }
    final boolean select(MinecraftClient c,int selected,int slot){
        if(requested!=slot){requested=slot;key(c,'1'+slot);return false;}
        return selected==slot&&c.player.getInventory().selectedSlot==slot;
    }
    final void build(MinecraftClient c,int walls,int selected,String after){
        if(walls!=index)return;
        if(index==WALLS.size()){
            if(!select(c,selected,2))return;
            use(c,Vec3d.ofCenter(HOME.east().up()).add(-.48,.19,0),false);
            next(after);return;
        }
        if(!select(c,selected,index==0?1:index==6?3:0))return;
        var pos=WALLS.get(index++);
        if(pos.getY()==64)use(c,Vec3d.ofBottomCenter(pos),true);
        else use(c,Vec3d.ofCenter(pos.down()).add(0,.49,0),false);
        next("walls");
    }
    @Override boolean acceptsImage(String name,com.google.gson.JsonObject meta){
        return meta.get("world_mobs").getAsInt()==1&&meta.get("world_block_pixels").getAsBoolean();
    }
}
