package dev.minecome.hud;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.minecome.gameplay.GameplayChunks;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.vehicle.VehicleEntity;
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
 * EntityRenderers registers chest, hopper and rideable vehicles at 236, 632 and 808.
 * WorldRenderer.renderEntity 4..58 interpolates the base and yaw. Use the
 * EntityRenderDispatcher.render 2..75 offset and registered renderer directly.
 * MinecartEntityRenderer.render 133..417 aligns to the actual rail, 421..484
 * applies damage wobble and 488..646 draws the contained block and vehicle model.
 * BoatEntityRenderer.render 0..317 draws the hull, paddles and water mask.
 */
public final class GameplayVehicleRenderer {
    private static final int MAX_VEHICLES=32;
    private static final double MAX_DISTANCE=48;
    /** Immutable submission details in Minecraft coordinates before internal rail alignment. */
    public record Vehicle(UUID id,int entityId,String type,double x,double y,double z){
        boolean boat(){return type.equals("minecraft:boat")||type.equals("minecraft:chest_boat");}
    }
    private GameplayVehicleRenderer(){}

    static boolean supported(VehicleEntity vehicle){
        var type=vehicle.getType();
        return type==EntityType.BOAT||type==EntityType.CHEST_BOAT||type==EntityType.MINECART||type==EntityType.CHEST_MINECART||type==EntityType.HOPPER_MINECART;
    }
    private static boolean admitted(GroundSurface surface,Vec3d origin,double x,double y,double z){
        return origin.squaredDistanceTo(x,y,z)<=MAX_DISTANCE*MAX_DISTANCE&&
                surface.containsFeet(x,z,.0001)&&y>=surface.heightAt(x,z)-.6;
    }

    // Resolve candidates before choosing terrain depth. A distant or hidden
    // vehicle must not force a terrain pass when there is nothing else to draw.
    static List<VehicleEntity> collect(MinecraftClient client,Vec3d origin,GroundSurface surface){
        RenderSystem.assertOnRenderThread();
        var world=client.world;
        if(world==null||client.player==null||client.player.getWorld()!=world||surface==null||
                !GameplaySession.worldBlocksEnabled()||origin==null||!Double.isFinite(origin.lengthSquared()))return List.of();
        var vehicles=new ArrayList<VehicleEntity>();
        var bounds=new Box(origin.x-MAX_DISTANCE,origin.y-MAX_DISTANCE,origin.z-MAX_DISTANCE,
                           origin.x+MAX_DISTANCE,origin.y+MAX_DISTANCE,origin.z+MAX_DISTANCE);
        java.util.function.Predicate<VehicleEntity> visible=vehicle->supported(vehicle)&&vehicle.getWorld()==world&&
                world.getEntityById(vehicle.getId())==vehicle&&!vehicle.isRemoved()&&!vehicle.isInvisible()&&
                Float.isFinite(vehicle.getDamageWobbleStrength())&&admitted(surface,origin,vehicle.getX(),vehicle.getY(),vehicle.getZ())&&
                GameplayChunks.loaded(world,vehicle.getBlockPos());
        world.collectEntitiesByType(TypeFilter.instanceOf(VehicleEntity.class),bounds,visible,vehicles,MAX_VEHICLES);
        // Chunk iteration order is unrelated to proximity. A crowded
        // station or marina must never evict the local player's own seat.
        if(vehicles.size()==MAX_VEHICLES&&client.player.getVehicle() instanceof VehicleEntity ridden&&
                !vehicles.contains(ridden)&&visible.test(ridden))vehicles.set(MAX_VEHICLES-1,ridden);
        if(vehicles.size()>1)vehicles.sort(Comparator.comparingDouble((VehicleEntity c)->c.squaredDistanceTo(origin))
                .thenComparingInt(VehicleEntity::getId));
        return vehicles;
    }

    static List<Vehicle> render(MinecraftClient client,List<VehicleEntity> vehicles,float delta,Vec3d origin,
                             GroundSurface surface,MatrixStack matrices,VertexConsumerProvider vertices){
        RenderSystem.assertOnRenderThread();
        if(vehicles.isEmpty()||!Float.isFinite(delta))return List.of();
        var dispatcher=client.getEntityRenderDispatcher();
        var submitted=new ArrayList<Vehicle>(vehicles.size());
        for(var vehicle:vehicles){
            double x=MathHelper.lerp(delta,vehicle.lastRenderX,vehicle.getX());
            double y=MathHelper.lerp(delta,vehicle.lastRenderY,vehicle.getY());
            double z=MathHelper.lerp(delta,vehicle.lastRenderZ,vehicle.getZ());
            float yaw=MathHelper.lerp(delta,vehicle.prevYaw,vehicle.getYaw());
            if(!Float.isFinite(yaw)||!Float.isFinite(MathHelper.lerp(delta,vehicle.prevPitch,vehicle.getPitch()))||
                    !admitted(surface,origin,x,y,z)||!GameplayChunks.loaded(client.world,BlockPos.ofFloored(x,y,z)))continue;
            var renderer=dispatcher.getRenderer(vehicle);
            var offset=renderer.getPositionOffset(vehicle,delta);
            if(offset==null||!Double.isFinite(offset.lengthSquared()))continue;
            matrices.push();
            try{
                matrices.translate(x-origin.x+offset.x,y-origin.y+offset.y,z-origin.z+offset.z);
                renderer.render(vehicle,yaw,delta,matrices,vertices,dispatcher.getLight(vehicle,delta));
            }finally{matrices.pop();}
            submitted.add(new Vehicle(vehicle.getUuid(),vehicle.getId(),Registries.ENTITY_TYPE.getId(vehicle.getType()).toString(),x,y,z));
        }
        return List.copyOf(submitted);
    }
}
