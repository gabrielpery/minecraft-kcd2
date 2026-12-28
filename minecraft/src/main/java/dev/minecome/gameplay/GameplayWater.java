package dev.minecome.gameplay;

import java.util.HashSet;
import java.util.Set;

/** Yarn 1.21.1+build.3 FluidBlock.LEVEL is 0..15. Keep the source
 * separate from flow and falling levels even on the same column. */
final class GameplayWater {
    static final String SOURCE="minecraft:water[level=0]";
    private static final Set<String> STATES;
    static {
        var levels=new HashSet<String>();
        for(int i=0;i<16;i++)levels.add("minecraft:water[level="+i+"]");
        STATES=Set.copyOf(levels);
    }
    private GameplayWater(){}
    static boolean wet(String name){
        return name!=null&&name.contains("waterlogged=true")&&GameplayBlocksPalette.supportsState(name);
    }
    static boolean carrier(String name){return state(name)||wet(name);}
    // Only validated wet shapes reach this point. Neighbors can change a
    // corner or a connection, never a half, direction or material.
    static boolean neighbor(String before,String after){
        int split=before.indexOf('[');
        if(split<1||split!=after.indexOf('[')||!before.regionMatches(0,after,0,split))return false;
        if(before.startsWith("[east=",split))return true;
        int shape=before.indexOf(",shape=",split);
        return shape>split&&shape==after.indexOf(",shape=",split)&&before.regionMatches(0,after,0,shape);
    }
    static boolean state(String name){return name!=null&&STATES.contains(name);}
}
