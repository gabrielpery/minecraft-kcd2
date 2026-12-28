package dev.minecome.terrain.mixin;

import dev.minecome.terrain.GameplayNavigation;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.entity.ai.pathing.PathContext;
import net.minecraft.entity.ai.pathing.PathNodeType;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.CollisionView;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Yarn 1.21.1+build.3 PathContext.getNodeType caches real states in the
 * ServerWorld. Apply per-search support AFTER that cache. LandPathNodeMaker
 * recognises an open node over a blocked floor as walkable. */
@Mixin(PathContext.class)
public abstract class GroundPathContextMixin {
    @Shadow @Final private CollisionView world;
    @Unique private GroundSurface minecome$ground;

    @Inject(method="<init>",at=@At("RETURN"))
    private void minecome$bind(CollisionView view,MobEntity mob,CallbackInfo ci){
        minecome$ground=GameplayNavigation.forMob(mob);
    }

    @Inject(method="getNodeType",at=@At("RETURN"),cancellable=true)
    private void minecome$groundNode(int x,int y,int z,CallbackInfoReturnable<PathNodeType> ci){
        if(minecome$ground!=null&&ci.getReturnValue()==PathNodeType.OPEN
                &&GameplayNavigation.supports(minecome$ground,x,y,z)&&world.getBlockState(new BlockPos(x,y,z)).isAir()){
            ci.setReturnValue(PathNodeType.BLOCKED);
        }
    }
}
