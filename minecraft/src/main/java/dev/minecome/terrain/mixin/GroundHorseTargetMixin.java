package dev.minecome.terrain.mixin;

import dev.minecome.gameplay.GameplayChunks;
import dev.minecome.terrain.GameplayNavigation;
import net.minecraft.entity.ai.pathing.EntityNavigation;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.passive.HorseEntity;
import net.minecraft.util.math.BlockPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Yarn 1.21.1+build.3 HorseBondWithPlayerGoal.canStart 23..31 asks
 * NoPenaltyTargeting.tryMake 32..46 for a reachable target. Before path
 * search, NavigationConditions.isInvalidPosition calls this opaque cube
 * check (EntityNavigation.isValidPosition 0..21). A terrain slab is AIR. */
@Mixin(EntityNavigation.class)
public abstract class GroundHorseTargetMixin {
    @Shadow @Final protected MobEntity entity;

    @Inject(method="isValidPosition",at=@At("RETURN"),cancellable=true)
    private void minecome$horseTarget(BlockPos pos,CallbackInfoReturnable<Boolean> result){
        if(result.getReturnValueZ()||!(entity instanceof HorseEntity horse))return;
        var surface=GameplayNavigation.forMob(horse);
        if(!GameplayNavigation.supports(surface,pos.getX(),pos.getY()-1,pos.getZ())||
                !surface.containsFeet(pos.getX()+.5,pos.getZ()+.5,horse.getWidth()*.5))return;
        var world=horse.getWorld();
        if(GameplayChunks.loaded(world,pos)&&world.isAir(pos.down())&&world.isAir(pos)&&world.isAir(pos.up()))
            result.setReturnValue(true);
    }
}
