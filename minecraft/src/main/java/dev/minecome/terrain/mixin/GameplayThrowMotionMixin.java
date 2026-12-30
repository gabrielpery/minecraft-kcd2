package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.minecome.gameplay.GameplayThrows;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.entity.projectile.PersistentProjectileEntity;
import net.minecraft.entity.projectile.thrown.ThrownItemEntity;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Yarn 1.21.1+build.3 ProjectileEntity.setVelocity(Entity,FFFFF)
 * adds the shooter's movement after dispersion at 71..110. Observe
 * exactly what vanilla adds (including zero Y on ground) once. Inspected
 * ProjectileEntity:345-364, BowItem:126 and TridentItem:144 under
 * runtime/evidence/airborne-combat-20261230-1646. CrossbowItem:270
 * uses the overload without inherited movement. */
@Mixin(ProjectileEntity.class)
abstract class GameplayThrowMotionMixin implements GameplayThrows.Motion {
    @Unique private Vec3d minecome$motion;
    @Override public Vec3d minecome$launchMotion(){return minecome$motion;}

    @WrapOperation(method="setVelocity(Lnet/minecraft/entity/Entity;FFFFF)V",at=@At(value="INVOKE",
            target="Lnet/minecraft/util/math/Vec3d;add(DDD)Lnet/minecraft/util/math/Vec3d;"))
    private Vec3d minecome$observeLaunch(Vec3d base,double x,double y,double z,Operation<Vec3d> original){
        var item=(ProjectileEntity)(Object)this;
        if(!item.getWorld().isClient&&(item instanceof ThrownItemEntity||item instanceof PersistentProjectileEntity))
            minecome$motion=new Vec3d(x,y,z);
        return original.call(base,x,y,z);
    }
}
