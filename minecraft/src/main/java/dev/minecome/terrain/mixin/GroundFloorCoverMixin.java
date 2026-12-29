package dev.minecome.terrain.mixin;

import dev.minecome.hud.GameplaySession;
import net.minecraft.block.AbstractPressurePlateBlock;
import net.minecraft.block.AbstractRailBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.CarpetBlock;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Yarn 1.21.1+build.3 AbstractPressurePlateBlock, AbstractRailBlock (0..8) and CarpetBlock
 * canPlaceAt/getStateForNeighborUpdate normally require a real block below.
 * A floor captured by Play has collision but no Minecraft block state. */
@Mixin({AbstractPressurePlateBlock.class,CarpetBlock.class,AbstractRailBlock.class})
public abstract class GroundFloorCoverMixin {
    @Inject(method="canPlaceAt",at=@At("RETURN"),cancellable=true)
    private void minecome$floor(BlockState state,WorldView world,BlockPos pos,CallbackInfoReturnable<Boolean> result){
        if(!result.getReturnValueZ()&&GameplaySession.coverFloor(state,world,pos))result.setReturnValue(true);
    }
}
