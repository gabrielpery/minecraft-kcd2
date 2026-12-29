package dev.minecome.gameplay;

import net.minecraft.util.math.BlockPos;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

/** Yarn 1.21.1+build.3 ScaffoldingBlock.canPlaceAt requires distance
 * below seven. shouldBeBottom requires a nonzero distance and no
 * scaffold below. A distance of seven is never a stable saved piece. */
final class GameplayScaffolding {
    private GameplayScaffolding(){}
    static final String ID="minecraft:scaffolding";
    private static final Set<String> STATES;
    static {
        var states=new HashSet<String>();
        for(int distance=0;distance<7;distance++)for(boolean bottom:new boolean[]{false,true}){
            if(distance==0&&bottom)continue;
            for(boolean water:new boolean[]{false,true})
                states.add(ID+"[bottom="+bottom+",distance="+distance+",waterlogged="+water+"]");
        }
        STATES=Set.copyOf(states);
    }
    static boolean supported(String name){return name!=null&&STATES.contains(name);}
    static boolean neighbour(String before,String after){
        return supported(before)&&supported(after)&&before.endsWith("=true]")==after.endsWith("=true]");
    }
    /** ScaffoldingItem.getPlacementContext walks just one axis. The
     * horizontal search stops on the seventh candidate. Never bridge
     * a gap, an unowned tower, or an out-of-coverage intermediate cell. */
    static boolean route(BlockPos source,BlockPos target,Predicate<BlockPos> owns){
        long dx=(long)target.getX()-source.getX(),dy=(long)target.getY()-source.getY(),dz=(long)target.getZ()-source.getZ();
        long distance=Math.abs(dx)+Math.abs(dy)+Math.abs(dz);
        if(distance==0)return true;
        if(distance>370||dy!=0&&Math.abs(dy)!=distance||dy==0&&(distance>7||dx!=0&&dz!=0))return false;
        int sx=Long.signum(dx),sy=Long.signum(dy),sz=Long.signum(dz);
        var p=source;
        for(int i=0;i<distance;i++,p=p.add(sx,sy,sz))if(!owns.test(p))return false;
        return true;
    }
}
