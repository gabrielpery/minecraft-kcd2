package dev.minecome.hud;

import dev.minecome.gameplay.GameplayChunks;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.minecome.gameplay.GameplayProjectiles;
import dev.minecome.gameplay.GameplayCrossbowRockets;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.mob.PillagerEntity;
import net.minecraft.entity.mob.SkeletonEntity;
import net.minecraft.entity.projectile.ArrowEntity;
import net.minecraft.entity.projectile.FishingBobberEntity;
import net.minecraft.entity.projectile.PersistentProjectileEntity;
import net.minecraft.entity.projectile.ProjectileEntity;
import dev.minecome.gameplay.GameplayThrows;
import net.minecraft.entity.projectile.thrown.ThrownItemEntity;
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

/** Real tracked player projectiles and incoming pillager and skeleton arrows in the existing world colour/depth pass.
 * Inspected Yarn1.21.1+build.3: ProjectileEntity.onSpawnPacket resolves the owner
 * from the packet's entity data; ProjectileEntityRenderer uses the actual yaw,
 * pitch and shake with its registered vanilla texture/model. As for dropped
 * items, interpolate the WorldRenderer base and invoke the registered renderer
 * directly to avoid adding dispatcher ground shadows/debug geometry.
 * Evidence: runtime/evidence/projectile-render-source-20261109/.
 * This renderer neither spawns projectiles nor establishes native collision.
 */
public final class GameplayProjectileRenderer {
    public static final int MAX_PROJECTILES=64;
    public static final double MAX_DISTANCE=64;
    /** Submitted geometry, not proof that depth-tested pixels were visible. */
    public record Projectile(UUID id,String type,UUID owner,double x,double y,double z,boolean burning){}
    private GameplayProjectileRenderer(){}

    static List<Projectile> render(float tickDelta,Vec3d origin,GroundSurface surface,
                                   MatrixStack matrices,VertexConsumerProvider vertices){
        RenderSystem.assertOnRenderThread();
        var client=MinecraftClient.getInstance();var world=client.world;var player=client.player;
        if(world==null||player==null||player.getWorld()!=world||surface==null||!GameplaySession.worldBlocksEnabled()||
                !finite(origin)||!Float.isFinite(tickDelta))return List.of();
        var bounds=new Box(origin.x-MAX_DISTANCE,origin.y-MAX_DISTANCE,origin.z-MAX_DISTANCE,
                           origin.x+MAX_DISTANCE,origin.y+MAX_DISTANCE,origin.z+MAX_DISTANCE);
        var candidates=new ArrayList<ProjectileEntity>();
        // The bounded spatial query includes only actual client-tracked entities.
        // A tracked mob can supply visuals only. The native combat path
        // separately requires the exact player object on both sides.
        TypeFilter<net.minecraft.entity.Entity,ProjectileEntity> type=TypeFilter.instanceOf(ProjectileEntity.class);
        java.util.function.Predicate<ProjectileEntity> visible=projectile->(projectile instanceof PersistentProjectileEntity||GameplayCrossbowRockets.shot(projectile)||GameplayThrows.profile(projectile)!=null||
                        projectile instanceof FishingBobberEntity&&projectile==player.fishHook)&&
                        projectile.getWorld()==world&&!projectile.isRemoved()&&!projectile.isInvisible()&&
                (projectile.getOwner()==player||
                        projectile instanceof ArrowEntity&&projectile.getOwner() instanceof MobEntity mob&&
                        (mob instanceof PillagerEntity||mob instanceof SkeletonEntity)&&mob.getWorld()==world&&
                        !mob.isRemoved()&&world.getEntityById(mob.getId())==mob)&&
                finite(projectile.getPos())&&
                projectile.squaredDistanceTo(origin)<=MAX_DISTANCE*MAX_DISTANCE&&
                GameplayChunks.loaded(world,projectile.getBlockPos())&&
                (surface.containsFeet(projectile.getX(),projectile.getZ(),0)||GameplayProjectiles.nativePath(projectile));
        world.collectEntitiesByType(type,bounds,visible,candidates,MAX_PROJECTILES+1);
        if(candidates.size()>MAX_PROJECTILES){
            // Only a crowded range needs a second bounded pass. Preserve
            // live shots and the fishing line even behind rows of pickups.
            var urgent=new ArrayList<ProjectileEntity>();
            world.collectEntitiesByType(type,bounds,p->(p==player.fishHook||
                    p instanceof PersistentProjectileEntity a&&a.isNoClip()||
                    GameplayProjectiles.inFlight(p))&&visible.test(p),urgent,MAX_PROJECTILES);
            var selected=new java.util.LinkedHashSet<>(urgent);
            for(var old:candidates){
                if(selected.size()>=MAX_PROJECTILES)break;
                selected.add(old);
            }
            candidates.clear();
            candidates.addAll(selected);
        }
        candidates.sort(Comparator.comparingDouble((ProjectileEntity projectile)->projectile.squaredDistanceTo(origin))
            .thenComparingInt(ProjectileEntity::getId));
        var submitted=new ArrayList<Projectile>(candidates.size());var dispatcher=client.getEntityRenderDispatcher();
        for(var projectile:candidates){
            var owner=projectile.getOwner();
            if(owner==null)continue;
            // FishingBobberEntityRenderer.render draws both the bobber and
            // its line to the owner's hand. No native damage trace is needed.
            var presentation=owner==player&&!(projectile instanceof FishingBobberEntity)?
                    GameplayProjectiles.renderPosition(projectile):null;
            if(presentation!=null&&!presentation.visible())continue;
            double x=MathHelper.lerp(tickDelta,projectile.lastRenderX,projectile.getX());
            double y=MathHelper.lerp(tickDelta,projectile.lastRenderY,projectile.getY());
            double z=MathHelper.lerp(tickDelta,projectile.lastRenderZ,projectile.getZ());
            if(presentation!=null){x=presentation.position().x;y=presentation.position().y;z=presentation.position().z;}
            // FlyingItemEntityRenderer checks the live entity and its age.
            // During confirmed playback the sprite can still be at the
            // shooter's eye. Cull using the actual presentation point.
            if(GameplayCrossbowRockets.shot(projectile)&&origin.squaredDistanceTo(x,y,z)<.35*.35)continue;
            if(projectile instanceof ThrownItemEntity){
                if(origin.squaredDistanceTo(x,y,z)<.72*.72)continue;
                // Match FlyingItemEntityRenderer.render 0..29. Don't
                // report a sprite the vanilla renderer would skip.
                if(projectile.age<2&&(dispatcher.camera==null||dispatcher.camera.getFocusedEntity()==null||
                        dispatcher.camera.getFocusedEntity().squaredDistanceTo(projectile)<12.25))continue;
            }
            if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z)||
                    (x-origin.x)*(x-origin.x)+(y-origin.y)*(y-origin.y)+(z-origin.z)*(z-origin.z)>MAX_DISTANCE*MAX_DISTANCE||
                    !Float.isFinite(projectile.prevPitch)||!Float.isFinite(projectile.getPitch()))continue;
            boolean outsideTerrain=!surface.containsFeet(x,z,0);
            // The host can check an outbound shot beyond walking coverage.
            // Loyalty has a separate lifetime after the server begins the
            // return. Both routes still require a loaded presentation cell.
            if(outsideTerrain){
                boolean verified=presentation==null?GameplayProjectiles.confirmedReturn(projectile):presentation.nativePath();
                if(!verified||!GameplayChunks.loaded(world,BlockPos.ofFloored(x,y,z)))continue;
            }
            float yaw=MathHelper.lerp(tickDelta,projectile.prevYaw,projectile.getYaw());if(!Float.isFinite(yaw))continue;
            var renderer=dispatcher.getRenderer(projectile);var offset=renderer.getPositionOffset(projectile,tickDelta);
            if(!finite(offset))continue;
            boolean burning;
            matrices.push();
            try{
                matrices.translate(x-origin.x+offset.x,y-origin.y+offset.y,z-origin.z+offset.z);
                renderer.render(projectile,yaw,tickDelta,matrices,vertices,dispatcher.getLight(projectile,tickDelta));
                burning=GameplayEntityFire.draw(dispatcher,projectile,matrices,vertices);
                if(owner==player)GameplayProjectiles.rendered(projectile,presentation,outsideTerrain);
            }finally{matrices.pop();}
            submitted.add(new Projectile(projectile.getUuid(),Registries.ENTITY_TYPE.getId(projectile.getType()).toString(),
                owner.getUuid(),x,y,z,burning));
        }
        // No world/entity references survive the frame, including disconnect or
        // respawn. Ordinary vanilla entity lifetime and cleanup remain intact.
        return List.copyOf(submitted);
    }
    private static boolean finite(Vec3d v){return v!=null&&Double.isFinite(v.x)&&Double.isFinite(v.y)&&Double.isFinite(v.z);}
}
