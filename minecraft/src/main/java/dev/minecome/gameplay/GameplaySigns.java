package dev.minecome.gameplay;

import java.util.HashSet;
import java.util.Set;

/** Yarn 1.21.1+build.3 SignBlock has sixteen rotations and WallSignBlock
 * uses horizontal facing. Both carry WATERLOGGED. The item for either
 * is the standing sign. Text and ink live in the actual block entity. */
final class GameplaySigns {
    private GameplaySigns(){}
    static final Set<String> ITEMS;
    private static final Set<String> STATES;
    static {
        var items=new HashSet<String>();var states=new HashSet<String>();
        for(String wood:new String[]{"oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry",
                "bamboo","crimson","warped"}){
            String prefix="minecraft:"+wood;
            items.add(prefix+"_sign");
            for(boolean water:new boolean[]{false,true}){
                String end=",waterlogged="+water+"]";
                for(int i=0;i<16;i++)states.add(prefix+"_sign[rotation="+i+end);
                for(String face:new String[]{"north","south","east","west"})
                    states.add(prefix+"_wall_sign[facing="+face+end);
            }
        }
        ITEMS=Set.copyOf(items);STATES=Set.copyOf(states);
    }
    static boolean supported(String name){return name!=null&&STATES.contains(name);}
}
