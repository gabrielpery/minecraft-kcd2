// SPDX-License-Identifier: GPL-3.0-or-later
package dev.minecome.hud;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.VertexSorter;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.LightmapTextureManager;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

/** A cutaway of the actual local player. No hand, world, input, or camera mutation. */
final class GameplayPortraitRenderer {
    private GameplayPortraitRenderer(){}
    record Placement(Vec3d head,float scale,float bodyYaw,float headYaw,float pitch){}
    private static float yaw(Vec3d v){return (float)Math.toDegrees(Math.atan2(-v.x,v.z));}

    static Placement place(GameplayPortrait.Sample shot){
        var dir=shot.forward().normalize();
        var up=shot.up().normalize();
        double distance=dir.dotProduct(shot.head());
        double lens=distance*Math.tan(shot.fov()*.5);
        if(!(distance>=.45&&distance<=12&&shot.head().dotProduct(shot.body())<-.12*distance&&
                Math.abs(shot.head().dotProduct(up))<=.63*lens&&
                Math.abs(shot.head().dotProduct(dir.crossProduct(up)))<=1.39*lens))return null;
        // A half-block head is wider than the actor's head. Preserve the
        // director's composition and reserve headroom for helmet and glint.
        float scale=(float)Math.min(1,1.18*lens);
        var centre=shot.head().add(up.multiply(.06*lens));
        float pitch=(float)Math.toDegrees(-Math.asin(Math.clamp(shot.gaze().y,-.55,.55)));
        return new Placement(centre,scale,yaw(shot.body()),yaw(shot.gaze()),pitch);
    }

    static boolean render(MinecraftClient client,Camera camera,float delta,GameplayPortrait.Sample shot){
        RenderSystem.assertOnRenderThread();
        var p=client.player;
        if(p==null||client.getCameraEntity()!=p||!p.isAlive()||p.isInvisible()||
           p.isSpectator()||p.isInSneakingPose()||p.isSleeping()||p.hasVehicle())return false;
        var at=place(shot);
        if(at==null)return false;
        var dispatcher=client.getEntityRenderDispatcher();
        var renderer=dispatcher.getRenderer(p);
        var vertices=client.getBufferBuilders().getEntityVertexConsumers();
        var savedProjection=new Matrix4f(RenderSystem.getProjectionMatrix());
        var sorting=RenderSystem.getVertexSorting();
        var modelView=RenderSystem.getModelViewStack();
        int src=GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB),dst=GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
        int alphaSrc=GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA),alphaDst=GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
        // Yarn 1.21.1+build.3 InventoryScreen.drawEntity:105–291 temporarily
        // poses the rendered entity. LivingEntityRenderer.render:42–198 reads
        // both endpoints. Restore them even on an equipment renderer failure.
        float body=p.bodyYaw,body0=p.prevBodyYaw,head=p.headYaw,head0=p.prevHeadYaw;
        float pitch=p.getPitch(),pitch0=p.prevPitch;
        GameplayHandRenderState.begin(camera,delta);
        modelView.pushMatrix();
        try{
            modelView.identity();RenderSystem.applyModelViewMatrix();
            GameplayWorldLayers.clearEmptyDepth();
            RenderSystem.setProjectionMatrix(new Matrix4f().setPerspective((float)shot.fov(),
                    1280f/720f,.05f,512f),VertexSorter.BY_DISTANCE);
            var matrices=GameplayWorldRenderer.rotation(shot.forward().normalize(),shot.up().normalize());
            matrices.translate(at.head().x,at.head().y,at.head().z);
            matrices.scale(at.scale(),at.scale(),at.scale());
            // PlayerEntityRenderer.scale = .9375. LivingEntityRenderer's
            // -1.501 model translation and a four-pixel head half-height.
            matrices.translate(0,-1.751*.9375,0);
            p.prevBodyYaw=p.bodyYaw=at.bodyYaw();
            p.prevHeadYaw=p.headYaw=at.headYaw();
            p.prevPitch=at.pitch();p.setPitch(at.pitch());
            // InventoryScreen.drawEntity, Yarn 1.21.1+build.3, dispatch at 15–18:
            // use its packed light for the portrait. The guest world's time
            // and sky access bear no relation to the KCD2 dialogue shot.
            renderer.render(p,at.bodyYaw(),delta,matrices,vertices,LightmapTextureManager.MAX_LIGHT_COORDINATE);
            vertices.draw();
            return true;
        }finally{
            p.bodyYaw=body;p.prevBodyYaw=body0;p.headYaw=head;p.prevHeadYaw=head0;
            p.setPitch(pitch);p.prevPitch=pitch0;
            modelView.popMatrix();RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(savedProjection,sorting);
            GameplayHandRenderState.end();
            RenderSystem.blendFuncSeparate(src,dst,alphaSrc,alphaDst);
        }
    }
}
