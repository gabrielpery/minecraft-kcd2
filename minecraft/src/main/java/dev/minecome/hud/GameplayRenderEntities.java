package dev.minecome.hud;

import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ExperienceOrbEntity;
import net.minecraft.entity.FallingBlockEntity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.TntEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.projectile.FireworkRocketEntity;
import net.minecraft.entity.projectile.FishingBobberEntity;
import net.minecraft.entity.projectile.PersistentProjectileEntity;
import net.minecraft.entity.vehicle.VehicleEntity;
import dev.minecome.gameplay.GameplayThrows;
import dev.minecome.gameplay.GameplayActorEntity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

/** Fabric lifecycle-events-v1 2.6.0 ClientEntityEvents load/unload pairs
 * on the owning client thread. Keep no entity, world or spatial snapshot.
 * Pinned Yarn 1.21.1 ClientWorld.getRegularEntityCount reads the live
 * ClientEntityManager index size. If accounting disagrees, use the original
 * bounded spatial queries until the index agrees again. */
final class GameplayRenderEntities {
    static final int ORB=1,ITEM=2,ARROW=4,TNT=8,FALLING=16,MOB=32,VEHICLE=64,DISPLAY=128;
    private static final int SPATIAL=ORB|ITEM|ARROW|TNT|MOB|VEHICLE|DISPLAY;
    static final int ALL=SPATIAL|FALLING;
    private static final WeakHashMap<ClientWorld,Counts> worlds=new WeakHashMap<>();
    private static long frames,fallback,empty,skips,limited;
    private GameplayRenderEntities(){}

    static final class Counts {
        private final int[] counts=new int[Integer.bitCount(ALL)];
        private final ArrayList<Integer> actorIds=new ArrayList<>();
        private int total,mask;
        private boolean broken;
        void change(int bit,int delta){
            total+=delta;
            if(total<0)broken=true;
            if(bit==0)return;
            int i=Integer.numberOfTrailingZeros(bit);
            int value=counts[i]+=delta;
            if(value<0)broken=true;
            if(value==0)mask&=~bit;else mask|=bit;
        }
        boolean reliable(int live){return !broken&&total>0&&total==live;}
        int active(int live){return reliable(live)?mask:ALL;}
    }
    private static int kind(Entity e){
        if(e instanceof ItemEntity)return ITEM;
        // The client load event can precede the tracked shot-at-angle
        // flag. Classify by stable type on both load and unload. The
        // renderer then checks the actual flag and the local owner.
        if(e instanceof PersistentProjectileEntity||e instanceof FishingBobberEntity||e instanceof FireworkRocketEntity||GameplayThrows.profile(e)!=null)return ARROW;
        if(e instanceof ExperienceOrbEntity)return ORB;
        if(e instanceof TntEntity)return TNT;
        if(e instanceof FallingBlockEntity)return FALLING;
        if(e instanceof MobEntity)return MOB;
        if(GameplayDisplayRenderer.supported(e))return DISPLAY;
        if(e instanceof VehicleEntity vehicle&&GameplayVehicleRenderer.supported(vehicle))return VEHICLE;
        return 0;
    }
    private static void track(ClientWorld w,Entity entity,int delta){
        var counts=worlds.computeIfAbsent(w,ignored->new Counts());
        counts.change(kind(entity),delta);
        if(entity instanceof GameplayActorEntity){
            Integer id=entity.getId();
            if(delta>0){
                if(counts.actorIds.contains(id))counts.broken=true;
                else counts.actorIds.add(id);
            }else if(!counts.actorIds.remove(id))counts.broken=true;
        }
    }
    static void register(){
        ClientEntityEvents.ENTITY_LOAD.register((e,w)->track(w,e,1));
        ClientEntityEvents.ENTITY_UNLOAD.register((e,w)->track(w,e,-1));
    }
    // IDs, never strong references to entities or worlds. A stationary NPC
    // can begin or finish burning between load and unload, so read its
    // synchronized approval and vanilla fire flag on the render thread.
    static List<GameplayActorEntity> burning(ClientWorld world,Vec3d origin){
        var counts=worlds.get(world);
        if(counts==null||!counts.reliable(world.getRegularEntityCount())){
            return world.getEntitiesByClass(GameplayActorEntity.class,new Box(origin,origin).expand(48),
                    GameplayActorEntity::renderApprovedFire);
        }
        ArrayList<GameplayActorEntity> visible=null;
        for(int i=0;i<counts.actorIds.size();i++){
            if(world.getEntityById(counts.actorIds.get(i)) instanceof GameplayActorEntity actor&&actor.renderApprovedFire()){
                if(visible==null)visible=new ArrayList<>();
                visible.add(actor);
            }
        }
        return visible==null?List.of():visible;
    }
    static int active(ClientWorld world){
        frames++;
        var counts=worlds.get(world);
        int live=world.getRegularEntityCount();
        if(counts==null||!counts.reliable(live)){fallback++;return ALL;}
        int bits=counts.active(live);
        // Falling blocks already have an ownership list.
        skips+=Integer.bitCount(SPATIAL&~bits);
        return bits;
    }
    static void emptyWorld(){empty++;}
    static void limitedDepth(){limited++;}
    static JsonObject evidence(){
        var j=new JsonObject();
        j.addProperty("world_passes",frames);
        j.addProperty("unverified_entity_counts",fallback);
        j.addProperty("empty_world_skips",empty);
        j.addProperty("spatial_queries_skipped",skips);
        j.addProperty("local_depth_passes",limited);
        return j;
    }
}
