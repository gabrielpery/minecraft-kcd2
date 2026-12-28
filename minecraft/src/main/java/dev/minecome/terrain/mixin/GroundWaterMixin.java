package dev.minecome.terrain.mixin;

import dev.minecome.hud.GameplaySession;
import net.minecraft.block.BlockState;
import net.minecraft.fluid.FlowableFluid;
import net.minecraft.fluid.Fluid;
import net.minecraft.fluid.FluidState;
import net.minecraft.fluid.WaterFluid;
import net.minecraft.fluid.LavaFluid;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.BlockView;
import net.minecraft.world.World;
import net.minecraft.world.WorldAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Yarn 1.21.1+build.3 FlowableFluid.tryFlow, canFlowDownTo, canFlowThrough,
 * canFlow and flow. Use the same floor in the path search and the actual
 * spill. A full channel can redirect sideways, as on a solid block. */
@Mixin(FlowableFluid.class)
public abstract class GroundWaterMixin {
    @Inject(method="onScheduledTick",at=@At("HEAD"),cancellable=true)
    private void minecome$holdWhileOpening(World level,BlockPos pos,FluidState state,CallbackInfo ci){
        if(((Object)this instanceof WaterFluid||(Object)this instanceof LavaFluid)&&GameplaySession.deferWorldUpdates(level)){
            level.scheduleFluidTick(pos,state.getFluid(),state.getFluid().getTickRate(level));
            ci.cancel();
        }
    }

    @Inject(method="canFill",at=@At("HEAD"),cancellable=true)
    private void minecome$waterSpace(BlockView level,BlockPos pos,BlockState state,Fluid fluid,CallbackInfoReturnable<Boolean> cir){
        boolean lava=(Object)this instanceof LavaFluid;
        if(!lava&&!((Object)this instanceof WaterFluid))return;
        var controller=GameplaySession.worldController();
        if(controller!=null&&!controller.fluidSpace(level,pos,state,lava))cir.setReturnValue(false);
    }

    @Inject(method="flow",at=@At("HEAD"),cancellable=true)
    private void minecome$beforeFlow(WorldAccess level,BlockPos pos,BlockState state,Direction direction,FluidState next,CallbackInfo ci){
        boolean lava=(Object)this instanceof LavaFluid;
        if(!lava&&!((Object)this instanceof WaterFluid))return;
        var controller=GameplaySession.worldController();
        if(controller!=null&&!controller.fluidFlow(level,pos,state,direction,lava))ci.cancel();
    }

    @Inject(method="flow",at=@At("RETURN"))
    private void minecome$afterFlow(WorldAccess level,BlockPos pos,BlockState state,Direction direction,FluidState next,CallbackInfo ci){
        boolean lava=(Object)this instanceof LavaFluid;
        if(!lava&&!((Object)this instanceof WaterFluid))return;
        var controller=GameplaySession.worldController();
        if(controller!=null)controller.fluidAdded(level,pos,direction,lava,next.getBlockState());
    }
}
