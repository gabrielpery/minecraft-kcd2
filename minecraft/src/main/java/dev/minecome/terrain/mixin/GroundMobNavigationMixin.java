package dev.minecome.terrain.mixin;

import dev.minecome.terrain.GameplayNavigation;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.ai.pathing.EntityNavigation;
import net.minecraft.entity.ai.pathing.MobNavigation;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.WorldChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Yarn 1.21.1+build.3 MobNavigation.findPathTo(BlockPos,int) searches the
 * target column for the first solid floor. Only its local read sees support. */
@Mixin(MobNavigation.class)
public abstract class GroundMobNavigationMixin extends EntityNavigation {
    protected GroundMobNavigationMixin(MobEntity mob,World world){super(mob,world);}

    @WrapOperation(method="findPathTo(Lnet/minecraft/util/math/BlockPos;I)Lnet/minecraft/entity/ai/pathing/Path;",
        at=@At(value="INVOKE",target="Lnet/minecraft/world/chunk/WorldChunk;getBlockState(Lnet/minecraft/util/math/BlockPos;)Lnet/minecraft/block/BlockState;"))
    private BlockState minecome$targetSupport(WorldChunk chunk,BlockPos pos,Operation<BlockState> original){
        var state=original.call(chunk,pos);
        return state.isAir()&&GameplayNavigation.supports(GameplayNavigation.forMob(entity),pos.getX(),pos.getY(),pos.getZ())
                ?Blocks.STONE.getDefaultState():state;
    }
}
