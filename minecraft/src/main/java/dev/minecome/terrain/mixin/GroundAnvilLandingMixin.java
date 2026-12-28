package dev.minecome.terrain.mixin;

import dev.minecome.hud.GameplaySession;
import net.minecraft.block.AnvilBlock;
import net.minecraft.block.BlockState;
import net.minecraft.entity.FallingBlockEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Yarn 1.21.1+build.3 AnvilBlock.configureFallingBlockEntity and onLanding.
 * FallingBlockEntity.tick invokes onLanding only after setBlockState succeeds.
 * See runtime/evidence/anvil-source-20261218/{AnvilBlock,FallingBlockEntity}.txt. */
@Mixin(AnvilBlock.class)
public abstract class GroundAnvilLandingMixin {
    @Inject(method="configureFallingBlockEntity",at=@At("RETURN"))
    private void minecome$track(FallingBlockEntity entity,CallbackInfo ci){
        var owner=GameplaySession.gravity();
        if(owner!=null)owner.spawned(entity);
    }
    @Inject(method="onLanding",at=@At("RETURN"))
    private void minecome$land(World world,BlockPos pos,BlockState state,BlockState previous,FallingBlockEntity entity,CallbackInfo ci){
        var owner=GameplaySession.gravity();
        if(owner!=null)owner.landed(world,pos,state,entity);
    }
}
