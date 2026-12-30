package dev.minecome.hud.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.minecome.hud.GameplaySession;
import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import net.minecraft.client.gui.screen.DeathScreen;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Yarn 1.21.1+build.3, DeathScreen.onTitleScreenButtonClicked, offsets
 * 12..55 in runtime/evidence/respawn-source-20261108/DeathScreen.txt.
 * Preserve vanilla's prompt, labels, twenty-tick lock and Respawn callback.
 * Only the owned game's confirmation needs a non-pausing screen and an
 * orderly bridge shutdown before Minecraft disconnects. */
@Mixin(DeathScreen.class)
public abstract class GameplayDeathPromptMixin {
    @WrapOperation(method="onTitleScreenButtonClicked()V",
        at=@At(value="NEW",target="net/minecraft/client/gui/screen/DeathScreen$TitleScreenConfirmScreen"),
        require=1)
    private DeathScreen.TitleScreenConfirmScreen minecome$confirmDeathExit(
            BooleanConsumer choice,Text title,Text message,Text yes,Text no,
            Operation<DeathScreen.TitleScreenConfirmScreen> original){
        var prompt=GameplaySession.deathPrompt((DeathScreen)(Object)this,choice,title,message,yes,no);
        return prompt!=null?prompt:original.call(choice,title,message,yes,no);
    }
}
