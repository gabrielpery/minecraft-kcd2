package dev.minecome.gameplay;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Yarn 1.21.1+build.3 ShortPlantBlock.grow, TallFlowerBlock.grow and
 * TallPlantBlock.HALF. Do not infer state layouts from a flower tag:
 * crops and flower beds can have their own age, count or orientation. */
final class GameplayMeadow {
    private static final Map<String,String> UPGRADE=Map.of(
            "minecraft:short_grass","minecraft:tall_grass[half=lower]",
            "minecraft:fern","minecraft:large_fern[half=lower]");
    private static final Set<String> SINGLE=Set.of(
            "minecraft:short_grass","minecraft:fern","minecraft:dandelion","minecraft:poppy",
            "minecraft:blue_orchid","minecraft:allium","minecraft:azure_bluet","minecraft:red_tulip",
            "minecraft:orange_tulip","minecraft:white_tulip","minecraft:pink_tulip","minecraft:oxeye_daisy",
            "minecraft:cornflower","minecraft:lily_of_the_valley","minecraft:wither_rose","minecraft:torchflower");
    private static final Set<String> FLOWERS=Set.of("minecraft:sunflower","minecraft:lilac",
            "minecraft:rose_bush","minecraft:peony");
    private record Part(String other,boolean lower,boolean flower){}
    private static final Map<String,Part> PARTS;
    static final Set<String> IDS;
    static {
        var ids=new HashSet<>(FLOWERS);
        ids.addAll(Set.of("minecraft:tall_grass","minecraft:large_fern","minecraft:pitcher_plant"));
        var parts=new HashMap<String,Part>();
        for(var id:ids){
            String low=id+"[half=lower]",high=id+"[half=upper]";
            parts.put(low,new Part(high,true,FLOWERS.contains(id)));
            parts.put(high,new Part(low,false,FLOWERS.contains(id)));
        }
        PARTS=Map.copyOf(parts);
        ids.addAll(SINGLE);
        IDS=Set.copyOf(ids);
    }
    private GameplayMeadow(){}
    static boolean supported(String state){return state!=null&&(SINGLE.contains(state)||PARTS.containsKey(state));}
    static boolean lower(String state){return state!=null&&PARTS.containsKey(state)&&PARTS.get(state).lower;}
    static String mate(String state){
        var part=state==null?null:PARTS.get(state);
        return part==null?null:part.other;
    }
    static String upgrade(String state){return state==null?null:UPGRADE.get(state);}
    static boolean fertilizable(String state){
        if(state==null)return false;
        var part=PARTS.get(state);
        return GameplayCrops.GRASS.equals(state)||UPGRADE.containsKey(state)||part!=null&&part.flower;
    }
    static boolean mealResult(String before,String after){
        if(!fertilizable(before))return false;
        var tall=upgrade(before);
        return tall==null?before.equals(after):tall.equals(after);
    }
}
