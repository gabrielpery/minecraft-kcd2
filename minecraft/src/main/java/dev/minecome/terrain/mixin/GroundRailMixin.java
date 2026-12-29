package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.minecome.hud.GameplaySession;
import net.minecraft.block.AbstractRailBlock;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.BlockView;
import net.minecraft.world.WorldView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(AbstractRailBlock.class)
public abstract class GroundRailMixin {
    // Yarn 1.21.1+build.3 AbstractRailBlock.shouldDropRail 0..12 checks
    // the floor again on every neighbour update. Offsets 54..119 are
    // separate slope buttresses and must still require real support.
    @WrapOperation(method="shouldDropRail",at=@At(value="INVOKE",ordinal=0,
            target="Lnet/minecraft/block/AbstractRailBlock;hasTopRim(Lnet/minecraft/world/BlockView;Lnet/minecraft/util/math/BlockPos;)Z"),require=1)
    private static boolean minecome$railBase(BlockView world,BlockPos below,Operation<Boolean> vanilla){
        if(vanilla.call(world,below))return true;
        if(!(world instanceof WorldView view))return false;
        var pos=below.up();var state=view.getBlockState(pos);
        return state.getBlock() instanceof AbstractRailBlock&&GameplaySession.coverFloor(state,view,pos);
    }
}
