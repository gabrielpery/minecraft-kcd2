package dev.minecome.terrain.mixin;

import dev.minecome.hud.GameplaySession;
import net.minecraft.block.ScaffoldingBlock;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.BlockView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Yarn 1.21.1+build.3 ScaffoldingBlock.calculateDistance 0..64
 * returns zero for a solid upper face immediately underneath. */
@Mixin(ScaffoldingBlock.class)
public abstract class GroundScaffoldMixin {
    @Inject(method="calculateDistance",at=@At("HEAD"),cancellable=true)
    private static void minecome$groundDistance(BlockView world,BlockPos pos,CallbackInfoReturnable<Integer> result){
        var owner=GameplaySession.worldController();
        if(owner!=null&&owner.scaffoldFloor(world,pos))result.setReturnValue(0);
    }
}
