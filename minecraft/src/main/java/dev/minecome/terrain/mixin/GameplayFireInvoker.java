package dev.minecome.terrain.mixin;

import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.EntityRenderDispatcher;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Pinned Yarn 1.21.1+build.3 EntityRenderDispatcher.render byte 108.
 * Only expose the fire pass. The dispatcher would also add a terrain
 * shadow and the debug pass to our separately rendered world layer. */
@Mixin(EntityRenderDispatcher.class)
public interface GameplayFireInvoker {
    @Invoker("renderFire")
    void minecome$renderFire(MatrixStack matrices,VertexConsumerProvider vertices,
                             Entity entity,Quaternionf rotation);
}
