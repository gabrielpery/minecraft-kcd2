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
    static boolean state(String name){return name!=null&&STATES.contains(name);}
}
