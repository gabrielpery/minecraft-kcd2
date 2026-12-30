package dev.minecome.hud.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.minecome.hud.HudStreamLab;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;

/** Inspected1.21.1 flipFrame keeps both event polls, replayQueue and Tessellator.clear. */
@Mixin(value=RenderSystem.class,remap=false)
public abstract class HudOffscreenPresentationMixin {
    @Redirect(method="flipFrame(J)V",at=@At(value="INVOKE",target="Lorg/lwjgl/glfw/GLFW;glfwSwapBuffers(J)V",remap=false),remap=false)
    private static void minecome$ownedOffscreenSwap(long window){
        if(!HudStreamLab.skipDesktopSwap(window)&&!dev.minecome.hud.GameplaySession.skipDesktopSwap(window))GLFW.glfwSwapBuffers(window);
    }
    // Yarn 1.21.1+build.3 RenderSystem.limitDisplayFPS, javap 0..36:
    // local 1 is lastDrawTime + 1/fps. Its first load at 13 is the
    // comparison after each wake. The first verified walking edge or its
    // returned camera may shorten one wait. Vanilla records the real time.
    @ModifyVariable(method="limitDisplayFPS(I)V",at=@At(value="LOAD",ordinal=0),index=1,remap=false,require=1,allow=1)
    private static double minecome$walkDeadline(double deadline){
        return dev.minecome.hud.GameplaySession.walkDeadline(deadline);
    }
    // Inspected 1.21.1 RenderSystem.limitDisplayFPS(I)V bytecode 0..36.
    // The call at 22 is inside the vanilla absolute-deadline loop. Returning
    // early still lets vanilla re-read glfwGetTime and wait out the remainder.
    @Redirect(method="limitDisplayFPS(I)V",at=@At(value="INVOKE",target="Lorg/lwjgl/glfw/GLFW;glfwWaitEventsTimeout(D)V",remap=false),remap=false)
    private static void minecome$pollReadyFrame(double seconds){
        if(!dev.minecome.hud.GameplaySession.pollDuringLimiter(seconds))GLFW.glfwWaitEventsTimeout(seconds);
    }
}
