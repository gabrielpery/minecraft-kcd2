package dev.minecome.terrain.mixin;

import dev.minecome.hud.GameplaySession;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.ButtonBlock;
import net.minecraft.block.WallMountedBlock;
import net.minecraft.block.enums.BlockFace;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Yarn 1.21.1+build.3 WallMountedBlock.getPlacementState and
 * getStateForNeighborUpdate both call the instance canPlaceAt for buttons
 * and levers. Supply only a captured floor when vanilla sees AIR below. */
@Mixin(WallMountedBlock.class)
public abstract class GroundButtonMixin {
    @Inject(method="canPlaceAt(Lnet/minecraft/block/BlockState;Lnet/minecraft/world/WorldView;Lnet/minecraft/util/math/BlockPos;)Z",
            at=@At("RETURN"),cancellable=true)
    private void minecome$buttonFloor(BlockState state,WorldView world,BlockPos pos,CallbackInfoReturnable<Boolean> result){
        if(!result.getReturnValueZ()&&(state.getBlock() instanceof ButtonBlock||state.isOf(Blocks.LEVER))&&
                state.get(WallMountedBlock.FACE)==BlockFace.FLOOR&&GameplaySession.buttonFloor(world,pos))
            result.setReturnValue(true);
    }
}
