package dev.minecome.terrain.mixin;

import net.minecraft.client.network.ClientPlayerInteractionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Yarn 1.21.1+build.3 ClientPlayerInteractionManager.tick invokes this
 * before vanilla hotkeys. A bridged key can arrive between client ticks. */
@Mixin(ClientPlayerInteractionManager.class)
public interface GameplaySlotInvoker {
    @Invoker("syncSelectedSlot") void minecome$syncSelectedSlot();
}
