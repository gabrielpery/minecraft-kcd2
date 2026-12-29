package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.minecome.hud.GameplaySession;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.BoatItem;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Yarn 1.21.1+build.3 BoatItem.use 12. Leave hull creation (175),
 * collision (206), spawn (228) and inventory changes to the item. */
@Mixin(BoatItem.class)
public abstract class GameplayBoatItemMixin {
    @WrapOperation(method="use",at=@At(value="INVOKE",target=
            "Lnet/minecraft/item/BoatItem;raycast(Lnet/minecraft/world/World;Lnet/minecraft/entity/player/PlayerEntity;Lnet/minecraft/world/RaycastContext$FluidHandling;)Lnet/minecraft/util/hit/BlockHitResult;"))
    private BlockHitResult minecome$boatAim(World world,PlayerEntity p,RaycastContext.FluidHandling fluid,
            Operation<BlockHitResult> vanilla,World contextWorld,PlayerEntity user,Hand hand){
        var owner=GameplaySession.worldController();
        var hit=owner==null?null:owner.boatAim(world,p,fluid,hand);
        return hit!=null?hit:vanilla.call(world,p,fluid);
    }
}
