package dev.minecome.gameplay;

import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.thrown.*;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.potion.Potions;
import net.minecraft.util.math.Vec3d;

/** Vanilla 1.21.1+build.3 one-click launches. Profiles describe the
 * speed and initial pitch only. Minecraft still integrates each tick. */
public final class GameplayThrows {
    private GameplayThrows(){}
    public interface Motion {
        Vec3d minecome$launchMotion();
    }
    public static String profile(Entity entity){
        if(entity instanceof EnderPearlEntity||entity instanceof SnowballEntity||entity instanceof EggEntity)return "throw";
        if(entity instanceof ExperienceBottleEntity)return "experience";
        if(entity instanceof PotionEntity potion&&potion.getStack().isOf(Items.SPLASH_POTION))return "potion";
        return null;
    }
    public static boolean usable(ItemStack stack){
        return stack.isOf(Items.ENDER_PEARL)||stack.isOf(Items.SNOWBALL)||stack.isOf(Items.EGG)||
                stack.isOf(Items.EXPERIENCE_BOTTLE)||stack.isOf(Items.SPLASH_POTION);
    }
    public static boolean supportedContents(ItemStack stack){
        if(!stack.isOf(Items.SPLASH_POTION))return true;
        var contents=stack.get(DataComponentTypes.POTION_CONTENTS);
        // Bound splash to ordinary brews. The four trial effects trigger
        // additional explosions, block writes or spawning on death/hit.
        if(contents==null||contents.potion().isEmpty()||!contents.customEffects().isEmpty())return false;
        var p=contents.potion().get();
        return p.getKey().map(k->k.getValue().getNamespace().equals("minecraft")).orElse(false)&&
                !contents.matches(Potions.WIND_CHARGED)&&!contents.matches(Potions.WEAVING)&&
                !contents.matches(Potions.OOZING)&&!contents.matches(Potions.INFESTED);
    }
    public static boolean allowedMotion(Vec3d v){
        return v!=null&&v.horizontalLengthSquared()<=.160000001&&Math.abs(v.y)<=.65;
    }
}
