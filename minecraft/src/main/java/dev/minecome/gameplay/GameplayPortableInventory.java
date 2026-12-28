package dev.minecome.gameplay;

import dev.minecome.terrain.mixin.GameplayShulkerInvoker;
import net.minecraft.block.*;
import net.minecraft.block.entity.*;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ContainerComponent;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.*;
import net.minecraft.screen.slot.ShulkerBoxSlot;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.collection.DefaultedList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/** Exact owner checks for two different 27-slot storage models. Never write
 * inventory data. Vanilla owns the handlers and the mined item's component. */
final class GameplayPortableInventory {
    private GameplayPortableInventory(){}
    static boolean block(Block block){
        return block==Blocks.ENDER_CHEST||block instanceof ShulkerBoxBlock;
    }
    static boolean entity(World world,BlockPos pos,BlockState state,BlockEntity entity){
        if(entity==null||entity.isRemoved()||entity.getWorld()!=world||!entity.getPos().equals(pos)||
           entity.getCachedState()!=state)return false;
        if(state.isOf(Blocks.ENDER_CHEST))return entity instanceof EnderChestBlockEntity;
        return state.getBlock() instanceof ShulkerBoxBlock b&&entity instanceof ShulkerBoxBlockEntity box&&
            box.getColor()==b.getColor()&&box.size()==27;
    }
    static boolean lid(World world,BlockPos pos,BlockState state){
        var entity=world.getBlockEntity(pos);
        if(!entity(world,pos,state,entity))return false;
        // Yarn 1.21.1+build.3 EnderChestBlock.onUse 35..64 and
        // ShulkerBoxBlock.onUse -> canOpen. A blocked use can still return SUCCESS.
        if(entity instanceof EnderChestBlockEntity){
            var top=pos.up();
            return !world.getBlockState(top).isSolidBlock(world,top);
        }
        return GameplayShulkerInvoker.minecome$canOpen(state,world,pos,(ShulkerBoxBlockEntity)entity);
    }
    static boolean menu(World world,BlockPos pos,ServerPlayerEntity player,BlockEntity entity,ScreenHandler menu){
        var state=world.getBlockState(pos);
        if(!entity(world,pos,state,entity)||world.getBlockEntity(pos)!=entity||menu.syncId<=0||
           menu.slots.size()!=63||!menu.canUse(player))return false;
        // EnderChestBlock.onUse 76..111 assigns the clicked entity to this
        // player's EnderChestInventory before opening the generic 9 x 3 menu.
        if(entity instanceof EnderChestBlockEntity chest){
            var inventory=player.getEnderChestInventory();
            return menu instanceof GenericContainerScreenHandler grid&&grid.getRows()==3&&
                grid.getInventory()==inventory&&inventory.isActiveBlockEntity(chest);
        }
        // ShulkerBoxScreenHandler.<init> checks the inventory size and creates
        // 27 ShulkerBoxSlots before adding any player slots.
        if(!(menu instanceof ShulkerBoxScreenHandler))return false;
        for(int i=0;i<27;i++){
            var slot=menu.getSlot(i);
            if(!(slot instanceof ShulkerBoxSlot)||slot.inventory!=entity||slot.getIndex()!=i)return false;
        }
        return true;
    }
    static boolean regularBoxContents(ItemStack stack){
        var component=stack.getOrDefault(DataComponentTypes.CONTAINER,ContainerComponent.DEFAULT);
        if(component.equals(ContainerComponent.DEFAULT))return true;
        // ContainerComponent supports larger inventories than a shulker box.
        // A truncated copy must not silently lose filled high slots. Apply
        // the same Item.canBeNested check as ShulkerBoxSlot.canInsert.
        var slots=DefaultedList.ofSize(27,ItemStack.EMPTY);
        component.copyTo(slots);
        if(!component.equals(ContainerComponent.fromStacks(slots)))return false;
        for(var item:slots)if(!item.isEmpty()&&
            (!item.getItem().canBeNested()||item.getCount()>item.getMaxCount()))return false;
        return true;
    }
}
