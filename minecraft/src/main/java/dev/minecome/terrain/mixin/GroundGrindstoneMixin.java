package dev.minecome.terrain.mixin;

import dev.minecome.hud.GameplaySession;
import net.minecraft.block.ButtonBlock;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.Items;
import net.minecraft.util.math.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Yarn 1.21.1+build.3 ItemPlacementContext.getPlacementDirections skips
 * clicked-side priority for replaceable cells. WallMountedBlock tries the
 * resulting directions in order and GrindstoneBlock.canPlaceAt accepts any.
 * See runtime/evidence/grindstone-source-20261222. Keep vanilla's alternatives,
 * horizontal facing, placement checks, item state overrides and stack cost. */
@Mixin(ItemPlacementContext.class)
public abstract class GroundGrindstoneMixin {
    @Inject(method="getPlacementDirections",at=@At("RETURN"),cancellable=true)
    private void minecome$virtualFloor(CallbackInfoReturnable<Direction[]> cir){
        var context=(ItemPlacementContext)(Object)this;
        if(!context.canReplaceExisting()||context.getSide()!=Direction.UP)return;
        // Torches and lanterns also use this order on a replaceable
        // virtual ground cell. Give a direct ground hit floor priority.
        var stack=context.getStack();
        if(stack.isOf(Items.GRINDSTONE)||stack.isOf(Items.TORCH)||stack.isOf(Items.SOUL_TORCH)||
                stack.isOf(Items.REDSTONE_TORCH)||stack.isOf(Items.LANTERN)||stack.isOf(Items.SOUL_LANTERN)){
            if(!GameplaySession.directGroundHit(context))return;
        }else if(!(context.getStack().getItem() instanceof BlockItem item)||
                !(item.getBlock() instanceof ButtonBlock||context.getStack().isOf(Items.LEVER))||
                !GameplaySession.buttonFloor(context.getWorld(),context.getBlockPos()))return;
        var order=cir.getReturnValue();
        if(order.length==0||order[0]==Direction.DOWN)return;
        for(int i=1;i<order.length;i++)if(order[i]==Direction.DOWN){
            var next=order.clone();
            System.arraycopy(order,0,next,1,i);next[0]=Direction.DOWN;
            cir.setReturnValue(next);
            return;
        }
    }
}
