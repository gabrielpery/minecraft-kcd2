package dev.minecome.hud;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.minecome.gameplay.GameplayChunks;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.registry.Registries;
import net.minecraft.util.TypeFilter;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Real tracked living models in the primary Minecraft world layer.
 * Yarn 1.21.1+build.3 WorldRenderer.renderEntity interpolates lastRenderX/Y/Z
 * and prevYaw. EntityRenderDispatcher.render (0..75) applies the registered
 * renderer's offset before its draw. LivingEntityRenderer.render (329,534),
 * setupTransforms and getOverlay provide death rotation and hurt tint.
 */
public final class GameplayMobRenderer {
    public static final int MAX_MOBS=64;
    public static final double MAX_DISTANCE=48;
    /** Submission evidence, independent of whether terrain hides the model. */
    public record Mob(UUID id,String type,double x,double y,double z,float health,boolean burning){}
    private GameplayMobRenderer(){}

    // Test the centre of the feet, allowing for interpolation over a ground
    // step. A small positive margin keeps heightAt inside a half-open patch.
    private static boolean admitted(GroundSurface surface,Vec3d origin,double x,double y,double z){
        double dx=x-origin.x,dy=y-origin.y,dz=z-origin.z;
        return dx*dx+dy*dy+dz*dz<=MAX_DISTANCE*MAX_DISTANCE&&
                surface.containsFeet(x,z,.0001)&&y>=surface.heightAt(x,z)-.6;
    }
    private static boolean drawable(MobEntity mob,ClientWorld world,GroundSurface surface,Vec3d origin){
        // A dying mob is still tracked during vanilla's death animation.
        // The dragon has a separate multipart renderer and beam geometry.
        return mob.getWorld()==world&&!mob.isRemoved()&&!mob.isInvisible()&&mob.getType()!=EntityType.ENDER_DRAGON&&
                admitted(surface,origin,mob.getX(),mob.getY(),mob.getZ())&&GameplayChunks.loaded(world,mob.getBlockPos())&&
                Registries.ENTITY_TYPE.getId(mob.getType()).getNamespace().equals("minecraft")&&
                Float.isFinite(mob.getHealth())&&Float.isFinite(mob.getScale())&&
                Float.isFinite(mob.prevHeadYaw)&&Float.isFinite(mob.headYaw)&&
                Float.isFinite(mob.prevBodyYaw)&&Float.isFinite(mob.bodyYaw)&&
                Float.isFinite(mob.prevPitch)&&Float.isFinite(mob.getPitch());
    }

    /** Limit the spatial query and do not retain world/entity references across frames.
     * Filter before selecting terrain depth so mobs underneath the captured surface
     * cannot force a full terrain pass in an otherwise empty scene.
     */
    static List<MobEntity> collect(MinecraftClient client,Vec3d origin,GroundSurface surface){
        RenderSystem.assertOnRenderThread();
        var world=client.world;
        if(world==null||client.player==null||surface==null||!GameplaySession.worldBlocksEnabled())return List.of();
        var candidates=new ArrayList<MobEntity>();
        var bounds=new Box(origin.x-MAX_DISTANCE,origin.y-MAX_DISTANCE,origin.z-MAX_DISTANCE,
                           origin.x+MAX_DISTANCE,origin.y+MAX_DISTANCE,origin.z+MAX_DISTANCE);
        world.collectEntitiesByType(TypeFilter.instanceOf(MobEntity.class),bounds,
                mob->drawable(mob,world,surface,origin),candidates,MAX_MOBS);
        if(candidates.size()>1)candidates.sort(Comparator.comparingDouble((MobEntity m)->m.squaredDistanceTo(origin))
                .thenComparingInt(MobEntity::getId));
        return candidates;
    }

    static List<Mob> render(MinecraftClient client,List<MobEntity> candidates,float delta,Vec3d origin,
                            GroundSurface surface,MatrixStack matrices,VertexConsumerProvider vertices){
        RenderSystem.assertOnRenderThread();
        if(candidates.isEmpty()||!Float.isFinite(delta))return List.of();
        var dispatcher=client.getEntityRenderDispatcher();
        var submitted=new ArrayList<Mob>(candidates.size());
        for(var mob:candidates){
            double x=MathHelper.lerp(delta,mob.lastRenderX,mob.getX());
            double y=MathHelper.lerp(delta,mob.lastRenderY,mob.getY());
            double z=MathHelper.lerp(delta,mob.lastRenderZ,mob.getZ());
            float yaw=MathHelper.lerp(delta,mob.prevYaw,mob.getYaw());
            if(!Float.isFinite(yaw)||!admitted(surface,origin,x,y,z)||
                    !GameplayChunks.loaded(client.world,BlockPos.ofFloored(x,y,z)))continue;
            var renderer=dispatcher.getRenderer(mob);
            var offset=renderer.getPositionOffset(mob,delta);
            if(offset==null||!Double.isFinite(offset.lengthSquared()))continue;
            boolean burning;
            matrices.push();
            try{
                matrices.translate(x-origin.x+offset.x,y-origin.y+offset.y,z-origin.z+offset.z);
                // Keep the registered model, features and animations. The dispatcher's
                // wrapper would also draw shadows on the hidden superflat world.
                renderer.render(mob,yaw,delta,matrices,vertices,dispatcher.getLight(mob,delta));
                burning=GameplayEntityFire.draw(dispatcher,mob,matrices,vertices);
            }finally{matrices.pop();}
            submitted.add(new Mob(mob.getUuid(),Registries.ENTITY_TYPE.getId(mob.getType()).toString(),
                    x,y,z,mob.getHealth(),burning));
        }
        return List.copyOf(submitted);
    }
}
