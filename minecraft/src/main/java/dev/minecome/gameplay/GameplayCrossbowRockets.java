package dev.minecome.gameplay;

import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.FireworkRocketEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;

/** Yarn 1.21.1+build.3 CrossbowItem.createArrowEntity invokes the
 * shot-at-angle constructor. Elytra boosts use the attached shooter path
 * instead. CrossbowItem.getSpeed sets 1.6 for the entire charged volley. */
public final class GameplayCrossbowRockets {
    private GameplayCrossbowRockets(){}
    public static boolean shot(Entity entity){
        return entity instanceof FireworkRocketEntity rocket&&rocket.wasShotAtAngle();
    }
    public static int stars(ItemStack item){
        if(!item.isOf(Items.FIREWORK_ROCKET))return -1;
        var data=item.get(DataComponentTypes.FIREWORKS);
        if(data==null)return 0;
        int stars=data.explosions().size();
        if(stars==0&&data.flightDuration()==0)return 0; // Plain, unconfigured vanilla ammunition.
        return data.flightDuration()>=1&&data.flightDuration()<=3&&stars<=7?stars:-1;
    }
    static boolean compatible(ItemStack item){
        return stars(item)>=0&&GameplayMode.rocketUseEnabled(System.getProperties());
    }
}
