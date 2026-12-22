package dev.minecome.terrain.mixin;

import dev.minecome.hud.GameplaySession;
import net.minecraft.block.AnvilBlock;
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
    private void minecome$anvilSupport(BlockState state,ServerWorld world,BlockPos pos,Random random,CallbackInfo ci){
        if(!(state.getBlock() instanceof AnvilBlock))return;
        var owner=GameplaySession.anvils();
        if(owner!=null&&owner.holdBlock(world,pos,state))ci.cancel();
    }
}
