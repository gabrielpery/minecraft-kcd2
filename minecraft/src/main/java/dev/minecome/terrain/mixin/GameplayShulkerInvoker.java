package dev.minecome.terrain.mixin;

import net.minecraft.block.BlockState;
import net.minecraft.block.ShulkerBoxBlock;
import net.minecraft.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Yarn 1.21.1+build.3 ShulkerBoxBlock.canOpen (0..48) tests the actual
 * lid extension in the facing direction, including the current animation. */
@Mixin(ShulkerBoxBlock.class)
public interface GameplayShulkerInvoker {
    @Invoker("canOpen")
    static boolean minecome$canOpen(BlockState state,World world,BlockPos pos,ShulkerBoxBlockEntity box){
        throw new AssertionError("Shulker invoker missing");
    }
}
