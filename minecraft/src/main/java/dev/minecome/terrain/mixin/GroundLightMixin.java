package dev.minecome.terrain.mixin;

import dev.minecome.hud.GameplaySession;
import net.minecraft.block.AbstractTorchBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.LanternBlock;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Yarn 1.21.1+build.3 AbstractTorchBlock.canPlaceAt (0..11) and
 * LanternBlock.canPlaceAt call sideCoversSmallSquare on their support.
 * Restore only a standing light on captured ground when that cell is air. */
@Mixin({AbstractTorchBlock.class,LanternBlock.class})
public abstract class GroundLightMixin {
    @Inject(method="canPlaceAt(Lnet/minecraft/block/BlockState;Lnet/minecraft/world/WorldView;Lnet/minecraft/util/math/BlockPos;)Z",
            at=@At("RETURN"),cancellable=true)
    private void minecome$lightFloor(BlockState state,WorldView world,BlockPos pos,CallbackInfoReturnable<Boolean> result){
        if(!result.getReturnValueZ()&&GameplaySession.lightFloor(state,world,pos))result.setReturnValue(true);
    }
}
