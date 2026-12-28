package dev.minecome.terrain.mixin;

import dev.minecome.terrain.GameplayNavigation;
import net.minecraft.entity.ai.pathing.LandPathNodeMaker;
import net.minecraft.entity.ai.pathing.PathNodeMaker;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Yarn 1.21.1+build.3 LandPathNodeMaker.getFeetY(BlockPos) reads the
 * collision shape below the node directly, bypassing the collision iterator. */
@Mixin(LandPathNodeMaker.class)
public abstract class GroundLandPathMixin extends PathNodeMaker {
    @Inject(method="getFeetY(Lnet/minecraft/util/math/BlockPos;)D",at=@At("RETURN"),cancellable=true)
    private void minecome$stepHeight(BlockPos pos,CallbackInfoReturnable<Double> ci){
        double vanilla=ci.getReturnValueD();
        double height=GameplayNavigation.feet(GameplayNavigation.forMob(entity),pos.getX(),pos.getY(),pos.getZ(),vanilla);
        if(height>vanilla)ci.setReturnValue(height);
    }
}
