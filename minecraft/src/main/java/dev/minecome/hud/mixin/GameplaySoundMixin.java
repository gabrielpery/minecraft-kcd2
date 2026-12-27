package dev.minecome.hud.mixin;

import dev.minecome.hud.GameplayAudio;
import net.minecraft.client.sound.SoundInstance;
import net.minecraft.client.sound.SoundSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Yarn 1.21.1+build.3 SoundSystem.play(SoundInstance), including delayed sounds.
 * Inspect runtime/evidence/audio-source-20261227/SoundSystem.txt. Only the final
 * return (600) follows source allocation, volume checks and buffer submission.
 */
@Mixin(SoundSystem.class)
public abstract class GameplaySoundMixin {
    @Inject(method="play(Lnet/minecraft/client/sound/SoundInstance;)V",at=@At("HEAD"),cancellable=true)
    private void minecome$effectsOnly(SoundInstance sound,CallbackInfo info){
        if(!GameplayAudio.allow(sound))info.cancel();
    }
    @Inject(method="play(Lnet/minecraft/client/sound/SoundInstance;)V",at=@At("TAIL"))
    private void minecome$submitted(SoundInstance sound,CallbackInfo info){
        GameplayAudio.submitted(sound);
    }
}
