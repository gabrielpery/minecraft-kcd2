package dev.minecome.hud.mixin;

import dev.minecome.hud.GameplaySession;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.AnvilScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Yarn 1.21.1+build.3 AnvilScreen.drawForeground uses screen-local
 * coordinates. See runtime/evidence/anvil-source-20261218/AnvilScreen.txt. */
@Mixin(AnvilScreen.class)
public abstract class HudAnvilScreenMixin {
    @Inject(method="drawForeground",at=@At("RETURN"))
    private void minecome$nameControls(DrawContext context,int mouseX,int mouseY,CallbackInfo ci){
        String hint=GameplaySession.anvilHint();
        if(hint==null)return;
        context.fill(0,-16,176,-2,0xe0101010);
        context.drawCenteredTextWithShadow(MinecraftClient.getInstance().textRenderer,hint,88,-13,0xffffffff);
    }
}
