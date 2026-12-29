package dev.minecome.gameplay;

import com.google.gson.JsonObject;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.vehicle.BoatEntity;
import net.minecraft.entity.vehicle.ChestBoatEntity;
import net.minecraft.item.BoatItem;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;

import java.util.concurrent.atomic.AtomicReference;

/** The two sides of BoatItem.use must agree on the same visible water surface.
 * Only the integrated server spawns a hull or consumes the stack. */
final class GameplayBoatActions {
    private record Placement(GameplayBlocks.Aim ray,BlockHitResult hit,ItemStack stack){}
    private final AtomicReference<Placement> pending=new AtomicReference<>();
    private long placements,boards,opens,attacks,rejections;
    private volatile long serverHits;
    private String last="none";

    void reset(){pending.set(null);}
    boolean refuse(String reason){last=reason;rejections++;return true;}

    private static boolean allowed(ItemStack stack){
        return stack.getItem() instanceof BoatItem&&!stack.isEmpty()&&
                !stack.contains(DataComponentTypes.ENTITY_DATA)&&!stack.contains(DataComponentTypes.CONTAINER_LOOT)&&
                !stack.contains(DataComponentTypes.BLOCK_ENTITY_DATA)&&!stack.contains(DataComponentTypes.CONTAINER);
    }
    private static BlockHitResult select(GameplayBlocks blocks,GroundSurface surface,World world,PlayerEntity p,GameplayBlocks.Aim ray){
        if(ray==null||!ray.obstructionKnown()||!ray.fresh(System.currentTimeMillis(),System.nanoTime())||
                p.getWorld()!=world||!p.isAlive()||p.hasVehicle()||p.isSpectator()||!p.getAbilities().allowModifyWorld||
                p.isUsingItem()||p.currentScreenHandler!=p.playerScreenHandler||!allowed(p.getMainHandStack())||
                ray.origin().squaredDistanceTo(p.getEyePos())>.35*.35)return null;
        var eye=ray.origin();
        var end=eye.add(ray.direction().multiply(Math.min(p.getBlockInteractionRange(),ray.range())));
        // Yarn 1.21.1+build.3 BoatItem.use 9..19 and createEntity 0..71
        // use the exact ANY hit position, including the fluid's height.
        var hit=world.raycast(new RaycastContext(eye,end,RaycastContext.ShapeType.OUTLINE,RaycastContext.FluidHandling.ANY,p));
        var at=hit.getPos();var pos=hit.getBlockPos();
        if(hit.getType()!=HitResult.Type.BLOCK||hit.getSide()!=Direction.UP||hit.isInsideBlock()||
                ray.obstructionDistance()>=0&&ray.obstructionDistance()+.05<eye.distanceTo(at)||
                !p.canInteractWithBlockAt(pos,0)||!GameplayChunks.loaded(world,pos)||
                !world.getBlockState(pos).isOf(Blocks.WATER)||!blocks.ownedWater(world,pos))return null;
        if(!ray.cameraOrigin().equals(eye)){
            var obscured=world.raycast(new RaycastContext(ray.cameraOrigin(),at,RaycastContext.ShapeType.OUTLINE,
                    RaycastContext.FluidHandling.NONE,p));
            if(obscured.getType()==HitResult.Type.BLOCK&&obscured.getPos().squaredDistanceTo(at)>1e-6)return null;
        }
        var hull=EntityType.BOAT.getSpawnBox(at.x,at.y,at.z);
        if(!surface.containsFeet(at.x,at.z,EntityType.BOAT.getWidth()*.5)||!world.getWorldBorder().contains(hull)||
                hull.maxY>world.getTopY()||at.y<surface.heightAt(at.x,at.z)||hull.intersects(p.getBoundingBox()))return null;
        for(var cell:BlockPos.iterate(BlockPos.ofFloored(hull.minX,hull.minY,hull.minZ),BlockPos.ofFloored(hull.maxX,hull.maxY,hull.maxZ)))
            if(!GameplayChunks.loaded(world,cell))return null;
        if(!world.isSpaceEmpty(hull)||!world.getOtherEntities(p,hull,e->e.isAlive()&&e.canHit()).isEmpty())return null;
        return hit;
    }
    boolean place(MinecraftClient c,GameplayBlocks blocks,GroundSurface surface,GameplayBlocks.Aim ray){
        var old=pending.get();
        if(old!=null&&old.ray.fresh(System.currentTimeMillis(),System.nanoTime()))return refuse("boat_pending");
        var hit=select(blocks,surface,c.world,c.player,ray);
        if(hit==null)return refuse("boat_requires_open_water");
        var approved=new Placement(ray,hit,c.player.getMainHandStack().copy());
        pending.set(approved);
        var result=c.interactionManager.interactItem(c.player,Hand.MAIN_HAND);
        if(!result.isAccepted()){pending.compareAndSet(approved,null);return refuse("boat_declined");}
        if(result.shouldSwingHand())c.player.swingHand(Hand.MAIN_HAND);
        placements++;last="placed";return true;
    }
    BlockHitResult verify(GameplayBlocks blocks,GroundSurface surface,World world,PlayerEntity p){
        var plan=world.isClient?pending.get():pending.getAndSet(null);
        if(plan==null||!ItemStack.areItemsAndComponentsEqual(p.getMainHandStack(),plan.stack))return null;
        var hit=select(blocks,surface,world,p,plan.ray);
        if(hit==null||!hit.getBlockPos().equals(plan.hit.getBlockPos())||
                hit.getPos().squaredDistanceTo(plan.hit.getPos())>1e-8)return null;
        if(!world.isClient)serverHits++;
        return hit;
    }
    boolean interact(MinecraftClient c,BoatEntity boat,boolean attack){
        var p=c.player;
        if(boat.isRemoved()||c.world.getEntityById(boat.getId())!=boat||boat==p.getVehicle()||
                p.isUsingItem()||!p.canInteractWithEntity(boat,0))return refuse("boat_changed");
        if(attack){
            if(!boat.isAttackable()||boat.hasPassengers())return refuse("boat_occupied");
            c.interactionManager.attackEntity(p,boat);p.swingHand(Hand.MAIN_HAND);
            attacks++;last="attack";return true;
        }
        // BoatEntity.interact and ChestBoatEntity.interact 25..40 keep
        // ordinary boarding distinct from Shift-use on a chest boat.
        boolean storage=boat instanceof ChestBoatEntity&&(p.shouldCancelInteraction()||boat.hasPassengers());
        if(!storage&&(p.hasVehicle()||boat.hasPassengers()||p.shouldCancelInteraction()||
                p.getAbilities().flying||p.isFallFlying()||p.isUsingRiptide()))return refuse("boat_cannot_board");
        var result=c.interactionManager.interactEntity(p,boat,Hand.MAIN_HAND);
        if(!result.isAccepted())return refuse("boat_interaction_declined");
        if(result.shouldSwingHand())p.swingHand(Hand.MAIN_HAND);
        if(storage){opens++;last="open";}else{boards++;last="board";}
        return true;
    }
    void evidence(JsonObject j){
        j.addProperty("boat_placements",placements);j.addProperty("boat_server_hits",serverHits);
        j.addProperty("boat_mounts",boards);j.addProperty("boat_opens",opens);j.addProperty("boat_attacks",attacks);
        j.addProperty("boat_rejections",rejections);j.addProperty("boat_last_action",last);
    }
}
