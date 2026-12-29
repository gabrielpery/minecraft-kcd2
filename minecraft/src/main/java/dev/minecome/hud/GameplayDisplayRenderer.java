package dev.minecome.hud;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.minecome.gameplay.GameplayChunks;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.decoration.LeashKnotEntity;
import net.minecraft.util.TypeFilter;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import java.util.ArrayList;
import java.util.List;

/** Stationary vanilla decorations. Yarn 1.21.1+build.3:
 * LeashKnotEntity.updateAttachmentPosition 0..104 sets the exact fence
 * centre. LeashKnotEntityRenderer draws the knot. EntityRenderer.render
 * 1..36 already submits each lead once with its animal. */
final class GameplayDisplayRenderer {
    private static final int LIMIT=128;
    private static final double RANGE=48;
    private GameplayDisplayRenderer(){}

    static boolean supported(Entity entity){
        return entity instanceof LeashKnotEntity;
    }

    static List<Entity> collect(MinecraftClient c,Vec3d eye,GroundSurface ground){
        RenderSystem.assertOnRenderThread();
        var world=c.world;
        if(world==null||c.player==null||ground==null||!GameplaySession.worldBlocksEnabled()||
                eye==null||!Double.isFinite(eye.lengthSquared()))return List.of();
        var rows=new ArrayList<Entity>();
        var bounds=new Box(eye,eye).expand(RANGE);
        world.collectEntitiesByType(TypeFilter.instanceOf(Entity.class),bounds,e->
                supported(e)&&e.getWorld()==world&&!e.isRemoved()&&!e.isInvisible()&&
                e.squaredDistanceTo(eye)<=RANGE*RANGE&&e.shouldRender(e.squaredDistanceTo(eye))&&
                ground.containsFeet(e.getX(),e.getZ(),.0001)&&e.getY()>=ground.heightAt(e.getX(),e.getZ())-.6&&
                GameplayChunks.loaded(world,e.getBlockPos()),rows,LIMIT);
        return rows;
    }

    static int render(MinecraftClient c,List<Entity> rows,float delta,Vec3d eye,
                      MatrixStack matrices,VertexConsumerProvider vertices){
        RenderSystem.assertOnRenderThread();
        if(!Float.isFinite(delta))return 0;
        int count=0;
        var dispatcher=c.getEntityRenderDispatcher();
        for(var e:rows){
            if(!Float.isFinite(e.getYaw()))continue;
            // EntityRenderDispatcher.render 0..75 applies this offset before
            // dispatch. The extra shadow pass would use the hidden world.
            var renderer=dispatcher.getRenderer(e);
            var offset=renderer.getPositionOffset(e,delta);
            if(offset==null||!Double.isFinite(offset.lengthSquared()))continue;
            matrices.push();
            try{
                matrices.translate(e.getX()-eye.x+offset.x,e.getY()-eye.y+offset.y,e.getZ()-eye.z+offset.z);
                renderer.render(e,e.getYaw(),delta,matrices,vertices,dispatcher.getLight(e,delta));count++;
            }finally{matrices.pop();}
        }
        return count;
    }
}
