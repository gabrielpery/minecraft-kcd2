package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.minecome.gameplay.GameplayActorEntity;
import dev.minecome.gameplay.GameplayCombat;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Inspected mapped Yarn 1.21.1+build.3 PlayerEntity.attack(Entity).
 * The primary damage call at byte 458 and sweep call at 803 have distinct
 * declared owners. Both use the same playerAttack source created at 50.
 * Keep the context local to this invocation, including on nested calls. */
@Mixin(PlayerEntity.class)
abstract class GameplaySwordSweepMixin {
    @WrapOperation(method="attack",at=@At(value="INVOKE",
            target="Lnet/minecraft/entity/Entity;damage(Lnet/minecraft/entity/damage/DamageSource;F)Z"))
    private boolean minecome$primary(Entity target,DamageSource source,float amount,Operation<Boolean> original,
            @Share("sword") LocalRef<GameplayCombat.SwordAttack> swing){
        if(target instanceof GameplayActorEntity actor&&(Object)this instanceof ServerPlayerEntity player){
            var attack=actor.swordAttack(player,source);
            if(attack!=null){
                swing.set(attack);
                return attack.primary(amount,()->original.call(target,source,amount));
            }
        }
        return original.call(target,source,amount);
    }

    // Only vanilla's charged, grounded sweep branch reaches 803. Cooldown
    // is sampled at 71 and reset at 100, so never sample it a second time.
    // Attribute and enchantment adjustments are already included at 762.
    @WrapOperation(method="attack",at=@At(value="INVOKE",
            target="Lnet/minecraft/entity/LivingEntity;damage(Lnet/minecraft/entity/damage/DamageSource;F)Z"))
    private boolean minecome$sweep(LivingEntity target,DamageSource source,float amount,Operation<Boolean> original,
            @Share("sword") LocalRef<GameplayCombat.SwordAttack> swing){
        if(target instanceof GameplayActorEntity actor&&(Object)this instanceof ServerPlayerEntity){
            var attack=swing.get();
            return attack!=null&&attack.secondary(actor,source,amount,()->original.call(target,source,amount));
        }
        return original.call(target,source,amount);
    }

    // Yarn 1.21.1+build.3 PlayerEntity.attack bytes 834 (sweep) and
    // 1120 (primary). Vanilla Fire Aspect is a direct post_attack effect,
    // not part of the earlier damage amount. Keep its actual callback.
    @WrapOperation(method="attack",require=2,allow=2,at=@At(value="INVOKE",
            target="Lnet/minecraft/enchantment/EnchantmentHelper;onTargetDamaged(Lnet/minecraft/server/world/ServerWorld;Lnet/minecraft/entity/Entity;Lnet/minecraft/entity/damage/DamageSource;)V"))
    private void minecome$swordEffects(ServerWorld world,Entity target,DamageSource source,Operation<Void> original,
            @Share("sword") LocalRef<GameplayCombat.SwordAttack> swing){
        var attack=swing.get();
        if(attack!=null&&target instanceof GameplayActorEntity actor)
            attack.postAttack(actor,source,()->original.call(world,target,source));
        else original.call(world,target,source);
    }

    // Publish once after the vanilla loop and weapon post-hit handling.
    @Inject(method="attack",at=@At("RETURN"))
    private void minecome$finishSword(Entity target,CallbackInfo callback,
            @Share("sword") LocalRef<GameplayCombat.SwordAttack> swing){
        var attack=swing.get();
        if(attack!=null)attack.finish();
    }
}
