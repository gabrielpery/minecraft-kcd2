package dev.minecome.gameplay;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Yarn 1.21.1+build.3 CampfireBlock.appendProperties, getPlacementState,
 * getStateForNeighborUpdate, onProjectileHit, canBeLit and tryFillWithFluid.
 * A hay bale changes only signal smoke. Water always puts the fire out. */
final class GameplayCampfires {
    static final Set<String> IDS=Set.of("minecraft:campfire","minecraft:soul_campfire");
    private record Fire(String oriented,boolean lit,boolean wet){}
    private static final Map<String,Fire> STATES;
    static {
        var states=new HashMap<String,Fire>();
        for(var id:IDS)for(var direction:Set.of("north","east","south","west")){
            var base=id+"[facing="+direction;
            for(boolean signal:new boolean[]{false,true})for(boolean wet:new boolean[]{false,true}){
                var tail=",signal_fire="+signal+",waterlogged="+wet+"]";
                states.put(base+",lit=false"+tail,new Fire(base,false,wet));
                if(!wet)states.put(base+",lit=true"+tail,new Fire(base,true,false));
            }
        }
        STATES=Map.copyOf(states);
    }
    private GameplayCampfires(){}
    static boolean supported(String state){return state!=null&&STATES.containsKey(state);}
    static boolean reconcile(String before,String after,boolean reopening){
        var a=STATES.get(before);
        var b=STATES.get(after);
        // Filling, draining and shovel use require their own admitted transactions.
        // Allow a dry projectile ignition and updates to the supporting block live.
        return a!=null&&b!=null&&a.oriented.equals(b.oriented)&&a.wet==b.wet&&
                (reopening?before.equals(after):!a.lit||b.lit);
    }
    static String toggle(String before,boolean light){
        var state=STATES.get(before);
        if(state==null||state.lit==light||state.wet)return null;
        return before.replace(",lit="+state.lit,",lit="+light);
    }
}
