package dev.minecome.terrain.mixin;

import dev.minecome.hud.GameplaySession;
import net.minecraft.block.BlockState;
import net.minecraft.block.FluidBlock;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Yarn 1.21.1+build.3 FluidBlock.receiveNeighborFluids returns false
 * only after the water or blue-ice reaction (114..125,154..165). */
@Mixin(FluidBlock.class)
public abstract class GroundSolidificationMixin {
    @Inject(method="receiveNeighborFluids",at=@At("RETURN"))
    private void minecome$cooled(World world,BlockPos pos,BlockState before,CallbackInfoReturnable<Boolean> ci){
        if(world.isClient||ci.getReturnValueZ())return;
        var owner=GameplaySession.worldController();
        if(owner!=null)owner.fluidSolidified(world,pos,before);
    }
}
