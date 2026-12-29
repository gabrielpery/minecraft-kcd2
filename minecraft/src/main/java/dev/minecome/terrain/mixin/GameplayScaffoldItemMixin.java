package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.minecome.hud.GameplaySession;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.ScaffoldingItem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Yarn 1.21.1+build.3 BlockItem.place calls getPlacementContext at
 * 34 and fails on null. ScaffoldingItem may return a remote position.
 * Only check this final game call, leaving read-only planning untouched. */
@Mixin(BlockItem.class)
public abstract class GameplayScaffoldItemMixin {
    @WrapOperation(method="place(Lnet/minecraft/item/ItemPlacementContext;)Lnet/minecraft/util/ActionResult;",
        at=@At(value="INVOKE",target="Lnet/minecraft/item/BlockItem;getPlacementContext(Lnet/minecraft/item/ItemPlacementContext;)Lnet/minecraft/item/ItemPlacementContext;"))
    private ItemPlacementContext minecome$checkedExtension(BlockItem item,ItemPlacementContext click,
            Operation<ItemPlacementContext> original){
        var actual=original.call(item,click);
        if(actual==null||!(item instanceof ScaffoldingItem))return actual;
        var owner=GameplaySession.worldController();
        return owner==null||owner.admittedScaffold(actual)?actual:null;
    }
}
