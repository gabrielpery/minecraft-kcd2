package dev.minecome.hud.mixin;

import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.screen.slot.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import java.util.Set;

/** Yarn 1.21.1 GUI origin and uncommitted client-side pointer gesture. */
@Mixin(HandledScreen.class)
public interface HudHandledScreenAccessor {
    @Accessor("x") int minecome$originX();
    @Accessor("y") int minecome$originY();
    @Accessor("cursorDragging") void minecome$setCursorDragging(boolean dragging);
    @Accessor("cursorDragSlots") Set<Slot> minecome$cursorDragSlots();
    @Accessor("doubleClicking") void minecome$setDoubleClicking(boolean doubleClicking);
    @Accessor("lastClickedButton") void minecome$setLastClickedButton(int button);
    @Accessor("cancelNextRelease") void minecome$setCancelNextRelease(boolean cancel);
}
