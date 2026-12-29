package dev.minecome.terrain.mixin;

import dev.minecome.hud.GameplaySession;
import net.minecraft.block.BlockState;
import net.minecraft.block.ConcretePowderBlock;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.WorldAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Yarn 1.21.1+build.3 ConcretePowderBlock.getStateForNeighborUpdate
 * (0..17) returns the solid state only when hardensOnAnySide succeeds.
 * Preserve the vanilla result and witness only this update's own cell. */
@Mixin(ConcretePowderBlock.class)
public abstract class GroundPowderMixin {
    @Inject(method="getStateForNeighborUpdate",at=@At("RETURN"))
    private void minecome$harden(BlockState state,Direction facing,BlockState neighbor,WorldAccess level,
            BlockPos pos,BlockPos adjacent,CallbackInfoReturnable<BlockState> result){
        if(level.isClient()||result.getReturnValue()==state)return;
        var owner=GameplaySession.worldController();
        if(owner!=null)owner.powderReaction(level,pos,state,result.getReturnValue());
    }
}
