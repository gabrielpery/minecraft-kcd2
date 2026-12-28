package dev.minecome.gameplay;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Canonical saved states. Only the lit bit of a redstone torch may change in place. */
final class GameplayLights {
    static final Set<String> ITEMS=Set.of("minecraft:torch","minecraft:soul_torch","minecraft:redstone_torch",
            "minecraft:lantern","minecraft:soul_lantern");
    private static final Set<String> STATES;
    private GameplayLights(){}
    static {
        var states=new HashSet<String>();
        for(String type:List.of("minecraft:","minecraft:soul_")){
            states.add(type+"torch");
            for(boolean hanging:new boolean[]{false,true})
                states.add(type+"lantern[hanging="+hanging+",waterlogged=false]");
            for(String facing:List.of("north","south","east","west"))
                states.add(type+"wall_torch[facing="+facing+"]");
        }
        for(boolean lit:new boolean[]{false,true}){
            states.add("minecraft:redstone_torch[lit="+lit+"]");
            for(String facing:List.of("north","south","east","west"))
                states.add("minecraft:redstone_wall_torch[facing="+facing+",lit="+lit+"]");
        }
        STATES=Set.copyOf(states);
    }
    static boolean supported(String state){return state!=null&&STATES.contains(state);}
    static boolean powerChange(String from,String to){
        if(!supported(from)||!from.startsWith("minecraft:redstone_")||!supported(to))return false;
        int bit=from.indexOf("lit=");
        return to.indexOf("lit=")==bit&&from.regionMatches(0,to,0,bit);
    }
}
