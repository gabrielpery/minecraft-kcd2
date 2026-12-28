package dev.minecome.terrain.mixin;

import dev.minecome.hud.GameplaySession;
import net.minecraft.block.BlockState;
import net.minecraft.block.DoorBlock;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Inspected Yarn 1.21.1+build.3 DoorBlock.canPlaceAt (0..47) and
 * getStateForNeighborUpdate (94..122). Supply a virtual floor only
 * when vanilla finds no supporting face under an owned lower panel. */
@Mixin(DoorBlock.class)
public abstract class GroundDoorMixin {
    @Inject(method="canPlaceAt(Lnet/minecraft/block/BlockState;Lnet/minecraft/world/WorldView;Lnet/minecraft/util/math/BlockPos;)Z",
            at=@At("RETURN"),cancellable=true)
    private void minecome$doorFloor(BlockState state,WorldView world,BlockPos pos,CallbackInfoReturnable<Boolean> result){
        if(!result.getReturnValueZ()&&GameplaySession.doorFloor(state,world,pos))result.setReturnValue(true);
    }
}
