package dev.minecome.hud;

import dev.minecome.terrain.mixin.GameplayFireInvoker;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.EntityRenderDispatcher;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.MathHelper;
import org.joml.Quaternionf;

final class GameplayEntityFire {
    private GameplayEntityFire(){}

    // Yarn 1.21.1+build.3 EntityRenderDispatcher.render (79..108),
    // getRotation (0..4). The matrix already includes the model's current
    // position and offset. In particular an arrow's fire must use the same
    // interpolated flight segment as its shaft, even during a delayed reply.
    static boolean draw(EntityRenderDispatcher dispatcher,Entity entity,
                        MatrixStack matrices,VertexConsumerProvider vertices){
        if(!entity.doesRenderOnFire())return false;
        var facing=MathHelper.rotateAround(MathHelper.Y_AXIS,dispatcher.getRotation(),new Quaternionf());
        ((GameplayFireInvoker)dispatcher).minecome$renderFire(matrices,vertices,entity,facing);
        return true;
    }
}
