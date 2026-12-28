package dev.minecome.hud.mixin;

import java.util.Map;
import java.util.Queue;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleManager;
import net.minecraft.client.particle.ParticleTextureSheet;
import net.minecraft.client.world.ClientWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read-only on the render thread. Inspected Yarn 1.21.1+build.3
 * ParticleManager.world, particles and renderParticles offsets 40..65.
 * The manager retains sole ownership of emission, age and removal. */
@Mixin(ParticleManager.class)
public interface HudParticleAccessor {
    @Accessor("world") ClientWorld minecome$world();
    @Accessor("particles") Map<ParticleTextureSheet,Queue<Particle>> minecome$particles();
}
