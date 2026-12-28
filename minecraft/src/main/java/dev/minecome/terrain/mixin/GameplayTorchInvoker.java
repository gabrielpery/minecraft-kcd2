package dev.minecome.terrain.mixin;

import net.minecraft.block.BlockState;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.VerticallyAttachableBlockItem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Yarn 1.21.1+build.3 VerticallyAttachableBlockItem.getPlacementState
 * (0..144) chooses a wall or standing torch before dispatching the click. */
@Mixin(VerticallyAttachableBlockItem.class)
public interface GameplayTorchInvoker {
    @Invoker("getPlacementState")
    BlockState minecome$torchState(ItemPlacementContext context);
}
