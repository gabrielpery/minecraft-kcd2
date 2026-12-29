package dev.minecome.hud.mixin;

import net.minecraft.block.entity.SignBlockEntity;
import net.minecraft.client.gui.screen.ingame.AbstractSignEditScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Yarn 1.21.1+build.3 AbstractSignEditScreen.removed (0..58) sends
 * UpdateSignC2SPacket for this exact blockEntity and its edited side. */
@Mixin(AbstractSignEditScreen.class)
public interface HudSignScreenAccessor {
    @Accessor("blockEntity") SignBlockEntity minecome$signEntity();
}
