package dev.minecome.hud.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Yarn 1.21.1+build.3 FireworksSparkParticle.Explosion is package-private.
 * Identify only its normal animated sheet particles, never the no-render
 * FireworkParticle emitter. See the pinned Explosion and Flash bytecode
 * under runtime/evidence/latency-20261229/. */
@Mixin(targets="net.minecraft.client.particle.FireworksSparkParticle$Explosion")
public interface HudFireworkSpark {
    @Accessor("trail") boolean minecome$hasTrail();
}
