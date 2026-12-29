package dev.minecome.gameplay;

import com.google.gson.JsonObject;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.block.AbstractRailBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.vehicle.AbstractMinecartEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;

/** Only ordinary passenger and inventory carts. Vanilla owns spawning, contents and damage. */
public final class GameplayCartActions {
    private long placements,attacks,opens,mounts,rejections;
    private String last="none";

    public static boolean supported(Entity cart){
        return cart instanceof AbstractMinecartEntity&&(cart.getType()==EntityType.MINECART||
                cart.getType()==EntityType.CHEST_MINECART||cart.getType()==EntityType.HOPPER_MINECART);
    }
    static EntityType<?> type(ItemStack stack){
        if(stack.isOf(Items.MINECART))return EntityType.MINECART;
        if(stack.isOf(Items.CHEST_MINECART))return EntityType.CHEST_MINECART;
        if(stack.isOf(Items.HOPPER_MINECART))return EntityType.HOPPER_MINECART;
        return null;
    }
    boolean refuse(String reason){rejections++;last=reason;return true;}

    boolean place(MinecraftClient c,GroundSurface ground,BlockHitResult hit){
        var p=c.player;var world=c.world;var stack=p.getMainHandStack();var type=type(stack);
        if(hit==null||type==null||p.isUsingItem()||!p.getAbilities().allowModifyWorld)return refuse("rail_required");
        if(stack.contains(DataComponentTypes.ENTITY_DATA)||stack.contains(DataComponentTypes.CONTAINER_LOOT)||
                stack.contains(DataComponentTypes.BLOCK_ENTITY_DATA)||stack.contains(DataComponentTypes.CONTAINER))
            return refuse("cart_data");
        var pos=hit.getBlockPos();
        if(!GameplayChunks.loaded(world,pos)||!p.canInteractWithBlockAt(pos,0))return refuse("rail_out_of_reach");
        var state=world.getBlockState(pos);
        if(!(state.getBlock() instanceof AbstractRailBlock rail))return refuse("rail_required");
        // Yarn 1.21.1+build.3 MinecartItem.useOnBlock 14..195 checks rails,
        // centres the entity and adds half a block on an ascending segment.
        double x=pos.getX()+.5,z=pos.getZ()+.5,y=pos.getY()+.0625+(state.get(rail.getShapeProperty()).isAscending()?.5:0);
        double radius=type.getWidth()*.5;
        var box=type.getSpawnBox(x,y,z);
        if(!ground.containsFeet(x,z,radius)||!world.getWorldBorder().contains(box)||world.isOutOfHeightLimit(pos.up())||
                box.intersects(p.getBoundingBox())||!world.isSpaceEmpty(box)||
                !world.getEntitiesByClass(AbstractMinecartEntity.class,box,Entity::isAlive).isEmpty())
            return refuse("cart_no_room");
        var result=c.interactionManager.interactBlock(p,Hand.MAIN_HAND,hit);
        if(!result.isAccepted())return refuse("cart_not_accepted");
        if(result.shouldSwingHand())p.swingHand(Hand.MAIN_HAND);
        placements++;last="placed";return true;
    }
    boolean interact(MinecraftClient c,Entity cart,boolean attack){
        var p=c.player;
        if(!supported(cart)||cart.isRemoved()||c.world.getEntityById(cart.getId())!=cart||cart==p.getVehicle()||
                p.isUsingItem()||!p.canInteractWithEntity(cart,0))return refuse("cart_changed");
        if(attack){
            if(!cart.isAttackable()||cart.hasPassenger(p))return refuse("cart_occupied");
            c.interactionManager.attackEntity(p,cart);p.swingHand(Hand.MAIN_HAND);
            attacks++;last="attack";return true;
        }
        // Yarn MinecartEntity.interact 0..53 and StorageMinecartEntity.interact
        // 0..5 use normal player interaction to board or open the container.
        boolean ride=cart.getType()==EntityType.MINECART;
        if(ride&&(p.hasVehicle()||cart.hasPassengers()||p.shouldCancelInteraction()||
                p.getAbilities().flying||p.isFallFlying()||p.isUsingRiptide()))return refuse("cart_cannot_board");
        var result=c.interactionManager.interactEntity(p,cart,Hand.MAIN_HAND);
        if(!result.isAccepted())return refuse("cart_interaction_declined");
        if(result.shouldSwingHand())p.swingHand(Hand.MAIN_HAND);
        if(ride){mounts++;last="board";}else{opens++;last="open";}
        return true;
    }
    void evidence(JsonObject j){
        j.addProperty("cart_placements",placements);j.addProperty("cart_attacks",attacks);
        j.addProperty("cart_mounts",mounts);j.addProperty("cart_opens",opens);
        j.addProperty("cart_rejections",rejections);j.addProperty("cart_last_action",last);
    }
}
