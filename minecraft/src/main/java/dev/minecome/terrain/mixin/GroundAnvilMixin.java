package dev.minecome.terrain.mixin;

import dev.minecome.hud.GameplaySession;
import dev.minecome.gameplay.GameplayBlocks;
import net.minecraft.entity.FallingBlockEntity;
import net.minecraft.block.BlockState;
import net.minecraft.block.FallingBlock;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.random.Random;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Yarn 1.21.1+build.3 FallingBlock.scheduledTick checks the block below,
 * bypassing collision shapes. See runtime/evidence/anvil-source-20261218/FallingBlock.txt. */
@Mixin(FallingBlock.class)
public abstract class GroundAnvilMixin {
    @Inject(method="scheduledTick",at=@At("HEAD"),cancellable=true)
    private void minecome$groundSupport(BlockState state,ServerWorld world,BlockPos pos,Random random,CallbackInfo ci){
        if(!GameplayBlocks.falling(state))return;
        var owner=GameplaySession.gravity();
        if(owner!=null&&owner.holdBlock(world,pos,state))ci.cancel();
    }
    // Yarn 1.21.1+build.3 FallingBlock.scheduledTick creates the real
    // entity at 29 then calls this method at 37. ColoredFallingBlock
    // inherits it. AnvilBlock has its own override and registration.
    @Inject(method="configureFallingBlockEntity",at=@At("RETURN"))
    private void minecome$trackGranular(FallingBlockEntity entity,CallbackInfo ci){
        if(!GameplayBlocks.granular(entity.getBlockState()))return;
        var owner=GameplaySession.gravity();
        if(owner!=null)owner.spawned(entity);
    }
}
