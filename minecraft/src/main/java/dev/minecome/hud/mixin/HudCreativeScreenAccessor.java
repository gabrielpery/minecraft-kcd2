package dev.minecome.hud.mixin;

import net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.*;

/** Exact Yarn 1.21.1 creative scrollbar state, inspected in the cached named jar. */
@Mixin(CreativeInventoryScreen.class)
public interface HudCreativeScreenAccessor {
    @Accessor("scrollPosition") float minecome$scrollPosition();
    @Accessor("scrolling") void minecome$setScrolling(boolean scrolling);
    @Invoker("hasScrollbar") boolean minecome$hasScrollbar();
}
