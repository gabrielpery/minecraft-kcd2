package dev.minecome.terrain.mixin;

import dev.minecome.hud.GameplaySession;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.fluid.FluidState;
import net.minecraft.fluid.LavaFluid;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.World;
import net.minecraft.world.WorldAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Yarn 1.21.1+build.3 LavaFluid.flow writes stone at 57 on a downward
 * water hit, bypassing the normal FlowableFluid.flow at 78. */
@Mixin(LavaFluid.class)
public abstract class GroundLavaMixin {
    @Inject(method="flow",at=@At("HEAD"),cancellable=true)
    private void minecome$down(WorldAccess world,BlockPos pos,BlockState state,Direction dir,FluidState next,CallbackInfo ci){
        if(dir!=Direction.DOWN||!state.isOf(Blocks.WATER))return;
        var owner=GameplaySession.worldController();
        if(owner!=null&&!owner.fluidFlow(world,pos,state,dir,true))ci.cancel();
    }
    @Inject(method="flow",at=@At("RETURN"))
    private void minecome$stone(WorldAccess world,BlockPos pos,BlockState state,Direction dir,FluidState next,CallbackInfo ci){
        if(dir!=Direction.DOWN||!state.isOf(Blocks.WATER))return;
        var owner=GameplaySession.worldController();
        if(owner!=null)owner.fluidSolidified(world,pos,state);
    }
    // LavaFluid.onRandomTick (4..218) only handles spontaneous ignition.
    // Do not create an untracked chain of fire blocks in the owned world.
    // Contact damage, burn time, bucket use and fluid ticks stay vanilla.
    @Inject(method="onRandomTick",at=@At("HEAD"),cancellable=true)
    private void minecome$ignition(World world,BlockPos pos,FluidState state,Random random,CallbackInfo ci){
        var owner=GameplaySession.worldController();
        if(owner!=null&&owner.worldUpdatesReady(world)||GameplaySession.deferWorldUpdates(world))ci.cancel();
    }
}
