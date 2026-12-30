package dev.minecome.gameplay;

import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.Entity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.projectile.ArrowEntity;
import net.minecraft.item.Items;
import net.minecraft.potion.Potions;
import net.minecraft.server.network.ServerPlayerEntity;

/**
 * One server-side hit on one native proxy. Yarn 1.21.1+build.3, inspected
 * in runtime/evidence/harming-20261230-1353. ArrowEntity.onHit (118, 162)
 * offers effects after the physical hit. LivingEntity.damage (229..274)
 * owns the hurt cooldown, so the two damage calls must stay distinct.
 * Only their measured health deltas share the native impact grant.
 */
final class GameplayHarming {
    private final ArrowEntity arrow;
    private final ServerPlayerEntity shooter;
    private final int amplifier;
    private DamageSource physical,magic;
    private boolean accepted,updating,evaluated;
    private float base,bonus;

    static GameplayHarming begin(GameplayActorEntity victim,ArrowEntity arrow){
        if(victim.getWorld().isClient||victim.getWorld()!=arrow.getWorld()||
                !(arrow.getOwner() instanceof ServerPlayerEntity shooter)||
                !shooter.getServerWorld().getServer().isOnThread())return null;
        var stack=arrow.getItemStack();
        if(!stack.isOf(Items.TIPPED_ARROW))return null;
        var contents=stack.get(DataComponentTypes.POTION_CONTENTS);
        // matches also rejects additional custom effects. Never infer the
        // strength of a shot from an arbitrary effect supplied to the proxy.
        if(contents==null)return null;
        if(contents.matches(Potions.HARMING))return new GameplayHarming(arrow,shooter,0);
        if(contents.matches(Potions.STRONG_HARMING))return new GameplayHarming(arrow,shooter,1);
        return null;
    }
    private GameplayHarming(ArrowEntity arrow,ServerPlayerEntity shooter,int amplifier){
        this.arrow=arrow;this.shooter=shooter;this.amplifier=amplifier;
    }
    boolean authorizePhysical(DamageSource source){
        if(physical!=null||source.getSource()!=arrow||source.getAttacker()!=shooter)return false;
        physical=source;
        return true;
    }
    void accepted(boolean result){accepted=result;}
    boolean updating(){return updating;}
    boolean authorizeMagic(DamageSource source){
        // InstantHealthOrDamageStatusEffect.applyUpdateEffect (31..39)
        // uses the unattributed magic source. It has no general authority.
        if(!updating||magic!=null||source.getSource()!=null||source.getAttacker()!=null||
                !source.isOf(DamageTypes.MAGIC))return false;
        magic=source;
        return true;
    }
    void record(DamageSource source,float applied){
        if(source==physical&&!updating)base+=applied;
        else if(source==magic&&updating)bonus+=applied;
        else throw new IllegalStateException("Unexpected Harming damage source");
    }
    boolean effect(GameplayActorEntity victim,StatusEffectInstance effect,Entity cause){
        if(!accepted||base<=0||evaluated||cause!=shooter||arrow.getOwner()!=shooter||
                !effect.getEffectType().equals(StatusEffects.INSTANT_DAMAGE)||
                effect.getAmplifier()!=amplifier||effect.getDuration()!=1)return false;
        // Run the one vanilla victim update now, while identity is still
        // available. Do not install a second update on a future proxy tick.
        evaluated=updating=true;
        try{effect.update(victim,()->{});}
        finally{updating=false;}
        return true;
    }
    void finish(GameplayActorEntity victim,GameplayActorEntity.DamageSink sink){
        if(accepted&&base>0)sink.applied(victim,physical,base+bonus);
    }
    boolean evaluated(){return evaluated;}
    float bonus(){return bonus;}
}
