package dev.minecome.hud.mixin;

import net.minecraft.client.sound.SoundManager;
import net.minecraft.client.sound.SoundSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Yarn 1.21.1+build.3 SoundManager.soundSystem. The manager calls
 * stopAll for zero master volume. SoundSystem.updateSoundVolume at
 * offsets 12..23 only changes the listener for the master category.
 * See runtime/evidence/audio-source-20261227/{SoundManager,SoundSystem}.txt. */
@Mixin(SoundManager.class)
public interface GameplaySoundManagerAccessor {
    @Accessor("soundSystem") SoundSystem minecome$soundSystem();
}
