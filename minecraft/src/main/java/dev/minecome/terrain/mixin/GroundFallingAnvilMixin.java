package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.minecome.hud.GameplaySession;
import dev.minecome.terrain.GroundCollision;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import dev.minecome.gameplay.GameplayBlocks;
import net.minecraft.block.LandingBlock;
import net.minecraft.world.World;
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
    // Inspected Yarn 1.21.1+build.3 FallingBlockEntity.tick 42..45.
    @ModifyArg(method="tick",at=@At(value="INVOKE",target="Lnet/minecraft/entity/FallingBlockEntity;move(Lnet/minecraft/entity/MovementType;Lnet/minecraft/util/math/Vec3d;)V"),index=1)
    private Vec3d minecome$terrainEdge(Vec3d velocity){
        var entity=(FallingBlockEntity)(Object)this;
        if(!GameplayBlocks.falling(entity.getBlockState()))return velocity;
        return GroundCollision.supportedMotion(entity,velocity);
    }
    @Inject(method="tick",at=@At("HEAD"),cancellable=true)
    private void minecome$pause(CallbackInfo ci){
        var entity=(FallingBlockEntity)(Object)this;
        if(entity.getWorld().isClient)return;
        var owner=GameplaySession.gravity();
        if(owner!=null&&owner.pause(entity))ci.cancel();
    }
    @WrapOperation(method="tick",at=@At(value="INVOKE",target="Lnet/minecraft/entity/FallingBlockEntity;getBlockPos()Lnet/minecraft/util/math/BlockPos;"))
    private BlockPos minecome$landingCell(FallingBlockEntity entity,Operation<BlockPos> original){
        var pos=original.call(entity);
        var owner=GameplaySession.gravity();
        return owner==null?pos:owner.landingCell(entity,pos);
    }
    @WrapOperation(method="tick",at=@At(value="INVOKE",target="Lnet/minecraft/block/FallingBlock;canFallThrough(Lnet/minecraft/block/BlockState;)Z"))
    private boolean minecome$landingSupport(BlockState state,Operation<Boolean> original){
        var owner=GameplaySession.gravity();
        boolean vanilla=original.call(state);
        return owner==null?vanilla:owner.canFallThrough((FallingBlockEntity)(Object)this,vanilla);
    }
    // Yarn 1.21.1+build.3 FallingBlockEntity.tick 77..228 replaces the
    // landing cell on a fast powder/water hit. 326..346 lets that hit
    // bypass canFallThrough. At 446 the final cell and flags are available.
    @WrapOperation(method="tick",at=@At(value="INVOKE",target="Lnet/minecraft/world/World;setBlockState(Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/block/BlockState;I)Z"))
    private boolean minecome$writeLanding(World world,BlockPos pos,BlockState state,int flags,Operation<Boolean> original){
        var owner=GameplaySession.gravity();
        if(owner!=null&&!owner.allowPowderLanding(world,pos,state,(FallingBlockEntity)(Object)this))return false;
        return original.call(world,pos,state,flags);
    }
    // Yarn 1.21.1+build.3 FallingBlockEntity.tick 446..512 only reaches
    // LandingBlock.onLanding after a successful world write. The three
    // ColoredFallingBlock variants inherit the interface's empty method.
    // ConcretePowderBlock.onLanding may then replace powder with concrete.
    @WrapOperation(method="tick",at=@At(value="INVOKE",target="Lnet/minecraft/block/LandingBlock;onLanding(Lnet/minecraft/world/World;Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/block/BlockState;Lnet/minecraft/block/BlockState;Lnet/minecraft/entity/FallingBlockEntity;)V"))
    private void minecome$landGranular(LandingBlock landing,World world,BlockPos pos,BlockState state,
            BlockState previous,FallingBlockEntity entity,Operation<Void> original){
        original.call(landing,world,pos,state,previous,entity);
        if(world.isClient||!GameplayBlocks.granular(state))return;
        var owner=GameplaySession.gravity();
        if(owner!=null)owner.landed(world,pos,state,entity);
    }
}
