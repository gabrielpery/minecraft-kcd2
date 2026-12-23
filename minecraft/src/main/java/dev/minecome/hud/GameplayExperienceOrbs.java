package dev.minecome.hud;

import dev.minecome.terrain.GroundSurface;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.ExperienceOrbEntity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.WeakHashMap;

/** Vanilla orbs from grindstones, furnaces and other XP sources.
 * Fabric lifecycle-events-v1 2.6.0 ClientEntityEvents is paired per client
 * world. Keep only counts so an empty world costs no spatial query and a
 * disconnect cannot pin the old world or its entities.
 */
final class GameplayExperienceOrbs {
    private static final WeakHashMap<ClientWorld,Integer> counts=new WeakHashMap<>();
    private static final int MAX_ORBS=128,RADIUS=32;

    static void register(){
        ClientEntityEvents.ENTITY_LOAD.register((entity,world)->{
            if(entity instanceof ExperienceOrbEntity)counts.merge(world,1,Integer::sum);
        });
        ClientEntityEvents.ENTITY_UNLOAD.register((entity,world)->{
            if(entity instanceof ExperienceOrbEntity)counts.computeIfPresent(world,(key,n)->n>1?n-1:null);
        });
    }

    static int render(MinecraftClient client,float delta,Vec3d origin,GroundSurface surface,
                      MatrixStack matrices,VertexConsumerProvider vertices){
        var world=client.world;
        if(world==null||surface==null||!Float.isFinite(delta)||!counts.containsKey(world))return 0;
        var orbs=new ArrayList<ExperienceOrbEntity>();
        var bounds=new Box(origin.x-RADIUS,origin.y-RADIUS,origin.z-RADIUS,origin.x+RADIUS,origin.y+RADIUS,origin.z+RADIUS);
        world.collectEntitiesByType(EntityType.EXPERIENCE_ORB,bounds,orb->
                orb.getWorld()==world&&!orb.isRemoved()&&!orb.isInvisible()&&orb.squaredDistanceTo(origin)<=RADIUS*RADIUS&&
                world.isChunkLoaded(orb.getBlockPos())&&surface.containsFeet(orb.getX(),orb.getZ(),0),orbs,MAX_ORBS);
        if(orbs.isEmpty())return 0;
        // Yarn 1.21.1+build.3 ExperienceOrbEntityRenderer.render uses the
        // dispatcher's camera rotation for its sprite. Face the actual world
        // lens, even in third person. EntityRenderDispatcher.setRotation stores
        // a reference, so restore the exact old rotation before drawing items.
        var dispatcher=client.getEntityRenderDispatcher();
        var previous=dispatcher.getRotation();
        int submitted=0;
        try{
            dispatcher.setRotation(new Quaternionf().setFromNormalized(matrices.peek().getPositionMatrix()).conjugate());
            for(var orb:orbs){
                double x=MathHelper.lerp(delta,orb.lastRenderX,orb.getX());
                double y=MathHelper.lerp(delta,orb.lastRenderY,orb.getY());
                double z=MathHelper.lerp(delta,orb.lastRenderZ,orb.getZ());
                if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z)||!surface.containsFeet(x,z,0))continue;
                matrices.push();
                try{
                    matrices.translate(x-origin.x,y-origin.y,z-origin.z);
                    dispatcher.getRenderer(orb).render(orb,0,delta,matrices,vertices,dispatcher.getLight(orb,delta));
                    submitted++;
                }finally{matrices.pop();}
            }
        }finally{dispatcher.setRotation(previous);}
        return submitted;
    }
}
