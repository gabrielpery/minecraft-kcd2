package dev.minecome.hud.mixin;

import dev.minecome.hud.GameplaySession;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ingame.AbstractSignEditScreen;
import net.minecraft.client.gui.screen.ingame.SignEditScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Yarn 1.21.1+build.3 AbstractSignEditScreen.render (0..43) draws
 * the title at y=40. keyPressed advances a row on Enter and close()
 * finishes the edit. Play uses keyboard entry on this screen. */
@Mixin(AbstractSignEditScreen.class)
public abstract class HudSignEditorMixin {
    @Inject(method="render",at=@At("RETURN"))
    private void minecome$signControls(DrawContext context,int mouseX,int mouseY,float delta,CallbackInfo ci){
        var client=MinecraftClient.getInstance();
        if(client.currentScreen!=(Object)this||!(client.currentScreen instanceof SignEditScreen)||
                GameplaySession.worldController()==null)return;
        String hint="Enter  Next line     Esc  Save and close";
        int x=context.getScaledWindowWidth()/2,half=client.textRenderer.getWidth(hint)/2+6;
        context.fill(x-half,10,x+half,25,0xd0101010);
        context.drawCenteredTextWithShadow(client.textRenderer,hint,x,14,0xfff8e3aa);
    }
}
