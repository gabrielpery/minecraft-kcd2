package dev.minecome.terrain;

import com.google.gson.JsonObject;
import java.util.Objects;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.math.Vec3d;

/** A gameplay-owned frontier/authority hold around otherwise vanilla Elytra travel. */
public final class GameplayGlideSafety {
    /** Four blocks per vanilla tick match the native limit of 80 m/s. */
    public static final double MAX_STEP=4;
    private static final double RADIUS=.31;
    private static Ownership owner;
    private static final class Ownership {
        final ClientPlayerEntity player;
        final ClientWorld world;
        GroundSurface surface;
        boolean held=true,joining;
        long joinHolds;
        long travelTicks,heldTicks,stepChecks,acceptedSteps,boundaryHolds,clippedSteps;
        long terrainWaits,speedHolds,ceilingHolds;
        String lastReason="held";
        Ownership(ClientPlayerEntity player,GroundSurface surface){this.player=player;world=(ClientWorld)player.getWorld();this.surface=surface;}
    }
    private GameplayGlideSafety(){}
    public static void install(ClientPlayerEntity player,GroundSurface surface){
        requireLocal(player);Objects.requireNonNull(surface);
        if(owner!=null)throw new IllegalStateException("Existing glide safety owner preserved");
        owner=new Ownership(player,surface);
    }
    /** World data can arrive many ticks before the loading screen clears.
     * Hold only this owned aerial rejoin until the server restores its checkpoint.
     * The first position packet can arrive before equipment and flying flags. */
    static void installJoining(ClientPlayerEntity player,GroundSurface surface){
        install(player,surface);owner.joining=true;
    }
    static void finishJoining(ClientPlayerEntity player){
        requireLocal(player);var own=owned(player);
        if(own==null||!own.joining)throw new IllegalStateException("Aerial join owner changed");
        own.joining=false;
    }
    public static boolean setHeld(ClientPlayerEntity player,boolean held){
        var own=owned(player);if(own==null)return false;
        requireLocal(player);own.held=held;return true;
    }
    public static boolean updateSurface(ClientPlayerEntity player,GroundSurface surface){
        var own=owned(player);if(own==null)return false;
        requireLocal(player);Objects.requireNonNull(surface);
        if(own.surface!=surface&&!(own.surface instanceof GameplayTerrain before&&surface instanceof GameplayTerrain next&&next.isSuccessorOf(before)))
            throw new IllegalArgumentException("Glide terrain requires the exact additive successor");
        own.surface=surface;return true;
    }
    public static boolean clear(ClientPlayerEntity player){
        var own=owner;if(own==null||own.player!=player)return false;
        if(!MinecraftClient.getInstance().isOnThread())throw new IllegalStateException("Glide release requires the client thread");
        owner=null;return true;
    }
    private static void requireLocal(ClientPlayerEntity player){
        var client=MinecraftClient.getInstance();
        if(!client.isOnThread()||player==null||client.player!=player||client.world!=player.getWorld())
            throw new IllegalStateException("Glide safety requires the exact local player and client thread");
    }
    private static Ownership owned(LivingEntity entity){
        var own=owner;
        return own!=null&&own.player==entity&&entity.getWorld()==own.world?own:null;
    }
    /** Riptide still requires expandable coverage and its native travel profile. */
    public static boolean canUseRiptide(ClientPlayerEntity player){
        var own=owned(player);
        return own!=null&&!own.joining&&!own.held&&own.surface instanceof GameplayTerrain;
    }
    static String lastRefusal(ClientPlayerEntity player){
        var own=owned(player);
        return own==null||own.held?"none":own.lastReason;
    }
    /** HEAD cancellation keeps vanilla from regenerating drift during a UI/lease hold. */
    public static boolean holdTravel(LivingEntity entity){
        var own=owned(entity);if(own==null)return false;
        if(own.joining){own.joinHolds++;return true;}
        if(!entity.isFallFlying())return false;
        own.travelTicks++;
        if(own.held){own.heldTicks++;own.lastReason="held";return true;}
        var velocity=entity.getVelocity();
        if(!finite(velocity)||velocity.lengthSquared()>MAX_STEP*MAX_STEP)return refuse(own,"speed_cap");
        return false;
    }
    /** Called after vanilla computes glide lift/turning/drag, immediately before its swept move. */
    public static boolean holdMove(LivingEntity entity){
        var own=owned(entity);if(own==null||!entity.isFallFlying())return false;
        own.stepChecks++;
        String refusal=refusal(own.surface,entity.getPos(),entity.getVelocity());
        if(refusal!=null)return refuse(own,refusal);
        own.acceptedSteps++;own.lastReason="none";return false;
    }
    private static boolean refuse(Ownership own,String reason){
        switch(reason){
            case "unknown_terrain" -> own.terrainWaits++;
            case "speed_cap" -> own.speedHolds++;
            case "ceiling" -> own.ceilingHolds++;
        }
        own.boundaryHolds++;own.lastReason=reason;own.player.setVelocity(Vec3d.ZERO);return true;
    }
    /** Last line of defence after vanilla acceleration, boosts and knockback.
     * Checking input alone misses drift after key-up and the instant Creative
     * flight changes to ordinary falling. Let vanilla resolve all solid hits. */
    public static Vec3d limitStep(ClientPlayerEntity player,Vec3d step){
        var own=owned(player);
        if(own==null)return step;
        Vec3d safe;
        if(own.surface instanceof GameplayTerrain terrain)safe=clip(terrain,player.getPos(),step);
        else if(own.surface instanceof GroundPatch patch)safe=clipFixed(patch,player.getPos(),step);
        else return step;
        if(safe!=step){
            own.clippedSteps++;
            var v=player.getVelocity();
            player.setVelocity(step.x==safe.x?v.x:0,step.y==safe.y?v.y:0,step.z==safe.z?v.z:0);
        }
        return safe;
    }
    static Vec3d clipFixed(GroundPatch patch,Vec3d pos,Vec3d step){
        if(!finite(step)||!finite(pos))return Vec3d.ZERO;
        // A fixed patch is one rectangle. Bound both axes independently,
        // including drift on key-up, without inventing an inward push.
        double edge=patch.halfExtent()-RADIUS;
        double dx=bounded(pos.x,step.x,edge),dz=bounded(pos.z,step.z,edge);
        double dy=Math.min(step.y,Math.max(0,GameplayBoundary.ceiling(patch)-pos.y));
        return dx==step.x&&dy==step.y&&dz==step.z?step:new Vec3d(dx,dy,dz);
    }
    private static double bounded(double position,double delta,double edge){
        if(delta==0)return 0;
        double room=edge-Math.copySign(1,delta)*position;
        if(Math.abs(delta)<=room)return delta;
        return Math.copySign(Math.max(0,room-1e-7),delta);
    }
    static Vec3d clip(GameplayTerrain terrain,Vec3d pos,Vec3d step){
        if(!finite(step)||!finite(pos))return Vec3d.ZERO;
        double dy=Math.min(step.y,Math.max(0,GameplayBoundary.ceiling(terrain)-pos.y));
        if((step.x==0&&step.z==0)||covered(terrain,pos,step.x,step.z))
            return dy==step.y?step:new Vec3d(step.x,dy,step.z);
        // Each remaining axis must be safe together with the other one, even
        // at an inside corner. Never add speed or drop gravity on a refused step.
        double dx=step.x,dz=step.z;
        if(!covered(terrain,pos,dx,0))dx=toEdge(pos.x,dx);
        if(!covered(terrain,pos,dx,0))dx=0;
        if(!covered(terrain,pos,dx,dz))dz=toEdge(pos.z,dz);
        if(!covered(terrain,pos,dx,dz))dz=0;
        return new Vec3d(dx,dy,dz);
    }
    /** A launch may reach an unobserved tile in one tick. Keep the safe part
     * up to the first seam. A normal step is shorter than one tile. Recheck
     * the whole swept footprint including any diagonal hole after clipping. */
    private static double toEdge(double center,double delta){
        if(delta==0||Math.abs(delta)>MAX_STEP)return 0;
        double sign=Math.signum(delta),width=GameplayTerrain.TILE_SIZE;
        double face=sign*center+RADIUS+width*.5;
        double gap=Math.ceil(face/width)*width-face;
        return sign*Math.clamp(gap-1e-7,0,Math.abs(delta));
    }
    private static boolean covered(GameplayTerrain terrain,Vec3d p,double x,double z){
        return terrain.containsRectangle(p.x+Math.min(0,x)-RADIUS,p.z+Math.min(0,z)-RADIUS,
            p.x+Math.max(0,x)+RADIUS,p.z+Math.max(0,z)+RADIUS);
    }
    /** Full one-tick sweep, including interior holes; descending contact is resolved by vanilla collision. */
    static String refusal(GroundSurface surface,Vec3d position,Vec3d step){
        if(surface==null||!finite(position)||!finite(step))return "invalid_motion";
        if(step.lengthSquared()>MAX_STEP*MAX_STEP)return "speed_cap";
        double minX=Math.min(position.x,position.x+step.x)-RADIUS,maxX=Math.max(position.x,position.x+step.x)+RADIUS;
        double minZ=Math.min(position.z,position.z+step.z)-RADIUS,maxZ=Math.max(position.z,position.z+step.z)+RADIUS;
        boolean covered=surface instanceof GameplayTerrain terrain?terrain.containsRectangle(minX,minZ,maxX,maxZ):
                surface.containsFeet(minX,minZ,0)&&surface.containsFeet(maxX,maxZ,0);
        if(!covered)return "unknown_terrain";
        if(position.y>GameplayBoundary.ceiling(surface)||position.y+step.y>GameplayBoundary.ceiling(surface))return "ceiling";
        double floor=surface.groundForFeet(position.x,position.z,.3);
        if(!Double.isFinite(floor)||position.y<floor-.2)return "below_terrain";
        return null;
    }
    private static boolean finite(Vec3d vector){return vector!=null&&Double.isFinite(vector.x)&&Double.isFinite(vector.y)&&Double.isFinite(vector.z);}
    public static JsonObject evidence(){
        var j=new JsonObject();var own=owner;j.addProperty("installed",own!=null);
        if(own!=null){j.addProperty("join_holds",own.joinHolds);j.addProperty("joining",own.joining);
            j.addProperty("clipped_steps",own.clippedSteps);j.addProperty("held",own.held);j.addProperty("travel_ticks",own.travelTicks);j.addProperty("held_ticks",own.heldTicks);
            j.addProperty("terrain_waits",own.terrainWaits);j.addProperty("speed_holds",own.speedHolds);
            j.addProperty("ceiling_holds",own.ceilingHolds);
            j.addProperty("step_checks",own.stepChecks);j.addProperty("accepted_steps",own.acceptedSteps);j.addProperty("boundary_holds",own.boundaryHolds);j.addProperty("last_reason",own.lastReason);}
        return j;
    }
}
