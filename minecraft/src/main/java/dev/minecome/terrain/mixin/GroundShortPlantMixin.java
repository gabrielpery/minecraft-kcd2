package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.minecome.hud.GameplaySession;
import net.minecraft.block.BlockState;
import net.minecraft.block.ShortPlantBlock;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Yarn 1.21.1+build.3 ShortPlantBlock.grow 2..57 selects grass/fern,
 * checks air above and writes the two halves in TallPlantBlock.placeAt.
 * GrassBlock.grow 194 also takes this path during a spread. */
@Mixin(ShortPlantBlock.class)
public abstract class GroundShortPlantMixin {
    @WrapOperation(method="grow",at=@At(value="INVOKE",target=
            "Lnet/minecraft/block/TallPlantBlock;placeAt(Lnet/minecraft/world/WorldAccess;Lnet/minecraft/block/BlockState;Lnet/minecraft/util/math/BlockPos;I)V"))
    private void minecome$raise(WorldAccess level,BlockState state,BlockPos pos,int flags,Operation<Void> original){
        if(level instanceof ServerWorld world){
            if(GameplaySession.deferWorldUpdates(world))return;
            var blocks=GameplaySession.worldController();
            if(blocks!=null){
                blocks.raisePlant(world,pos,state,()->original.call(level,state,pos,flags));
                return;
            }
        }
        original.call(level,state,pos,flags);
    }
}
