package dev.minecome.terrain;

import net.minecraft.entity.ai.pathing.MobNavigation;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.server.world.ServerWorld;

/** Read-only support for land path searches on the installed Play surface.
 * Yarn 1.21.1+build.3 MobNavigation.getPathfindingY and LandPathNodeMaker.getStart
 * use floor(y + 0.5) for a grounded mob. Keep fractional height for step tests. */
public final class GameplayNavigation {
    private static final boolean PLAY=Boolean.getBoolean("minecome.gameplayWorldBlocks");
    private GameplayNavigation(){}

    public static GroundSurface forMob(MobEntity mob){
        if(!PLAY||mob==null||!(mob.getWorld() instanceof ServerWorld world)
                ||!world.getServer().isOnThread()||!(mob.getNavigation() instanceof MobNavigation))return null;
        GroundSurface surface=GroundCollision.serverSurface(world);
        if(surface==null||!surface.containsFeet(mob.getX(),mob.getZ(),1e-6))return null;
        // Do not bridge ambient mobs down on the underlying superflat floor.
        return mob.getY()>=surface.heightAt(mob.getX(),mob.getZ())-.6?surface:null;
    }

    static double height(GroundSurface surface,int x,int z){
        if(surface instanceof GameplayTerrain terrain){
            var slab=terrain.slabAt(x,z);
            return slab==null?Double.NaN:slab.maxY();
        }
        if(surface==null||!surface.containsFeet(x+.5,z+.5,0))return Double.NaN;
        return surface.heightAt(x+.5,z+.5);
    }

    public static boolean supports(GroundSurface surface,int x,int y,int z){
        return surface!=null&&Math.floor(height(surface,x,z)+.5)-1==y;
    }

    static double feet(double ground,int nodeY,double vanilla){
        return Math.floor(ground+.5)==nodeY?Math.max(ground,vanilla):vanilla;
    }

    public static double feet(GroundSurface surface,int x,int y,int z,double vanilla){
        return surface==null?vanilla:feet(height(surface,x,z),y,vanilla);
    }
}
