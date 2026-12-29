package dev.minecome.hud;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.minecome.gameplay.GameplayChunks;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.vehicle.AbstractMinecartEntity;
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

/** Inspected with javap -p -c on the local Loom named jar, Yarn 1.21.1+build.3.
 * EntityRenderers registers chest, hopper and rideable carts at 236, 632 and 808.
 * WorldRenderer.renderEntity 4..58 interpolates the base and yaw. Use the
 * EntityRenderDispatcher.render 2..75 offset and registered renderer directly.
 * MinecartEntityRenderer.render 133..417 aligns to the actual rail, 421..484
 * applies damage wobble and 488..646 draws the contained block and cart model.
 */
public final class GameplayCartRenderer {
    private static final int MAX_CARTS=32;
    private static final double MAX_DISTANCE=48;
    /** Immutable submission details in Minecraft coordinates before internal rail alignment. */
    public record Cart(UUID id,int entityId,String type,double x,double y,double z){}
    private GameplayCartRenderer(){}

    static boolean supported(AbstractMinecartEntity cart){
        var type=cart.getType();
        return type==EntityType.MINECART||type==EntityType.CHEST_MINECART||type==EntityType.HOPPER_MINECART;
    }
    private static boolean admitted(GroundSurface surface,Vec3d origin,double x,double y,double z){
        return origin.squaredDistanceTo(x,y,z)<=MAX_DISTANCE*MAX_DISTANCE&&
                surface.containsFeet(x,z,.0001)&&y>=surface.heightAt(x,z)-.6;
    }

    // Resolve candidates before choosing terrain depth. A distant or hidden
    // cart must not force a terrain pass when there is nothing else to draw.
    static List<AbstractMinecartEntity> collect(MinecraftClient client,Vec3d origin,GroundSurface surface){
        RenderSystem.assertOnRenderThread();
        var world=client.world;
        if(world==null||client.player==null||client.player.getWorld()!=world||surface==null||
                !GameplaySession.worldBlocksEnabled()||origin==null||!Double.isFinite(origin.lengthSquared()))return List.of();
        var carts=new ArrayList<AbstractMinecartEntity>();
        var bounds=new Box(origin.x-MAX_DISTANCE,origin.y-MAX_DISTANCE,origin.z-MAX_DISTANCE,
                           origin.x+MAX_DISTANCE,origin.y+MAX_DISTANCE,origin.z+MAX_DISTANCE);
        world.collectEntitiesByType(TypeFilter.instanceOf(AbstractMinecartEntity.class),bounds,
                cart->supported(cart)&&cart.getWorld()==world&&world.getEntityById(cart.getId())==cart&&
                        !cart.isRemoved()&&!cart.isInvisible()&&Float.isFinite(cart.getDamageWobbleStrength())&&
                        admitted(surface,origin,cart.getX(),cart.getY(),cart.getZ())&&GameplayChunks.loaded(world,cart.getBlockPos()),
                carts,MAX_CARTS);
        if(carts.size()>1)carts.sort(Comparator.comparingDouble((AbstractMinecartEntity c)->c.squaredDistanceTo(origin))
                .thenComparingInt(AbstractMinecartEntity::getId));
        return carts;
    }

    static List<Cart> render(MinecraftClient client,List<AbstractMinecartEntity> carts,float delta,Vec3d origin,
                             GroundSurface surface,MatrixStack matrices,VertexConsumerProvider vertices){
        RenderSystem.assertOnRenderThread();
        if(carts.isEmpty()||!Float.isFinite(delta))return List.of();
        var dispatcher=client.getEntityRenderDispatcher();
        var submitted=new ArrayList<Cart>(carts.size());
        for(var cart:carts){
            double x=MathHelper.lerp(delta,cart.lastRenderX,cart.getX());
            double y=MathHelper.lerp(delta,cart.lastRenderY,cart.getY());
            double z=MathHelper.lerp(delta,cart.lastRenderZ,cart.getZ());
            float yaw=MathHelper.lerp(delta,cart.prevYaw,cart.getYaw());
            if(!Float.isFinite(yaw)||!Float.isFinite(MathHelper.lerp(delta,cart.prevPitch,cart.getPitch()))||
                    !admitted(surface,origin,x,y,z)||!GameplayChunks.loaded(client.world,BlockPos.ofFloored(x,y,z)))continue;
            var renderer=dispatcher.getRenderer(cart);
            var offset=renderer.getPositionOffset(cart,delta);
            if(offset==null||!Double.isFinite(offset.lengthSquared()))continue;
            matrices.push();
            try{
                matrices.translate(x-origin.x+offset.x,y-origin.y+offset.y,z-origin.z+offset.z);
                renderer.render(cart,yaw,delta,matrices,vertices,dispatcher.getLight(cart,delta));
            }finally{matrices.pop();}
            submitted.add(new Cart(cart.getUuid(),cart.getId(),Registries.ENTITY_TYPE.getId(cart.getType()).toString(),x,y,z));
        }
        return List.copyOf(submitted);
    }
}
