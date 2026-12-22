package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.minecome.hud.GameplaySession;
import net.minecraft.block.BlockState;
import net.minecraft.entity.FallingBlockEntity;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Yarn 1.21.1+build.3 FallingBlockEntity.tick, landing pos at 77 and support test at 326.
 * See runtime/evidence/anvil-source-20261218/FallingBlockEntity.txt. */
@Mixin(FallingBlockEntity.class)
public abstract class GroundFallingAnvilMixin {
    @Inject(method="tick",at=@At("HEAD"),cancellable=true)
    private void minecome$pause(CallbackInfo ci){
        var entity=(FallingBlockEntity)(Object)this;
        if(entity.getWorld().isClient)return;
        var owner=GameplaySession.anvils();
        if(owner!=null&&owner.pause(entity))ci.cancel();
    }
    @WrapOperation(method="tick",at=@At(value="INVOKE",target="Lnet/minecraft/entity/FallingBlockEntity;getBlockPos()Lnet/minecraft/util/math/BlockPos;"))
    private BlockPos minecome$landingCell(FallingBlockEntity entity,Operation<BlockPos> original){
        var pos=original.call(entity);
        var owner=GameplaySession.anvils();
        return owner==null?pos:owner.landingCell(entity,pos);
    }
    @WrapOperation(method="tick",at=@At(value="INVOKE",target="Lnet/minecraft/block/FallingBlock;canFallThrough(Lnet/minecraft/block/BlockState;)Z"))
    private boolean minecome$landingSupport(BlockState state,Operation<Boolean> original){
        var owner=GameplaySession.anvils();
        boolean vanilla=original.call(state);
        return owner==null?vanilla:owner.canFallThrough((FallingBlockEntity)(Object)this,vanilla);
    }
}
