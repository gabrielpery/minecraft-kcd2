package dev.minecome.gameplay;

import java.util.HashSet;
import java.util.Set;

/** Only the vanilla Overworld liquids and their exact solid products.
 * Yarn 1.21.1+build.3 FluidBlock.receiveNeighborFluids (73..165),
 * LavaFluid.flow (2..78). An adjacent source hardens to obsidian,
 * flowing lava to cobblestone. Lava descending into water makes stone. */
final class GameplayLava {
    static final String SOURCE="minecraft:lava[level=0]";
    private static final Set<String> STATES;
    static {
        var levels=new HashSet<String>();
        for(int i=0;i<16;i++)levels.add("minecraft:lava[level="+i+"]");
        STATES=Set.copyOf(levels);
    }
    private GameplayLava(){}
    static boolean state(String key){return key!=null&&STATES.contains(key);}
    static boolean solidifies(String before,String after){
        if(GameplayWater.state(before))return "minecraft:stone".equals(after);
        if(!state(before))return false;
        if("minecraft:basalt[axis=y]".equals(after))return true;
        return (SOURCE.equals(before)?"minecraft:obsidian":"minecraft:cobblestone").equals(after);
    }
}
