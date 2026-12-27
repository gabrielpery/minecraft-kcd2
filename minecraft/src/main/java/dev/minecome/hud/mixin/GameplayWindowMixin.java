package dev.minecome.hud.mixin;

import dev.minecome.hud.GameplayWindowStartup;
import net.minecraft.client.util.Window;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Pinned Yarn 1.21.1+build.3 Window.<init> 203..281 sets GLFW hints then
 * creates its sole window at 278. See docs/GAMEPLAY_SESSION.md. */
@Mixin(Window.class)
public abstract class GameplayWindowMixin {
    @Redirect(method="<init>(Lnet/minecraft/client/WindowEventHandler;Lnet/minecraft/client/util/MonitorTracker;Lnet/minecraft/client/WindowSettings;Ljava/lang/String;Ljava/lang/String;)V",
        at=@At(value="INVOKE",target="Lorg/lwjgl/glfw/GLFW;glfwCreateWindow(IILjava/lang/CharSequence;JJ)J",remap=false))
    private long minecome$createWindow(int width,int height,CharSequence title,long monitor,long share){
        return GameplayWindowStartup.create(width,height,title,monitor,share);
    }
}
