package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.minecome.hud.GameplaySession;
import net.minecraft.block.BlockState;
import net.minecraft.block.PistonBlock;
import net.minecraft.block.piston.PistonHandler;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Inspected Yarn 1.21.1+build.3 PistonBlock.onSyncedBlockEvent (0..571).
 * Events 0/1/2 extend, contract or drop the load after a short pulse.
 * move (0..66) clears an old head before computing a sticky pull.
 * Observe that exact handler, not tryMove's earlier power probe. */
@Mixin(PistonBlock.class)
public abstract class GroundPistonMixin {
    @WrapMethod(method="onSyncedBlockEvent")
    private boolean minecome$event(BlockState state,World world,BlockPos pos,int type,int data,Operation<Boolean> original){
        if(world instanceof ServerWorld level){
            if(GameplaySession.deferWorldUpdates(level))return false;
            var owner=GameplaySession.worldController();
            if(owner!=null)return owner.pistonEvent(level,pos,state,type,data,()->original.call(state,world,pos,type,data));
        }
        return original.call(state,world,pos,type,data);
    }
    @WrapOperation(method="move",at=@At(value="INVOKE",target="Lnet/minecraft/block/piston/PistonHandler;calculatePush()Z"))
    private boolean minecome$path(PistonHandler handler,Operation<Boolean> original,World world){
        if(!original.call(handler))return false;
        if(!(world instanceof ServerWorld level))return true;
        var owner=GameplaySession.worldController();
        return owner==null||owner.pistonPath(level,handler);
    }
}
