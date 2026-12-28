package dev.minecome.gameplay;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Canonical dry-world garden states, including natural growth between
 * observations. Yarn 1.21.1+build.3 CropBlock.AGE, BeetrootsBlock.AGE,
 * FarmlandBlock.MOISTURE and HoeItem.TILLING_ACTIONS. */
final class GameplayCrops {
    static final String DIRT="minecraft:dirt",COARSE="minecraft:coarse_dirt",SOIL="minecraft:farmland",PATH="minecraft:dirt_path";
    static final String GRASS_ID="minecraft:grass_block",GRASS=GRASS_ID+"[snowy=false]";
    private static final Set<String> PLANTED=Set.of("minecraft:wheat","minecraft:beetroots","minecraft:carrots","minecraft:potatoes");
    static final Set<String> IDS;
    private record Stage(String crop,int age,int limit){}
    private static final Map<String,Stage> STATES;
    private static final Set<String> FIELDS;
    static {
        var stages=new HashMap<String,Stage>();
        var fields=new java.util.HashSet<String>();
        for(int moisture=0;moisture<8;moisture++)fields.add(SOIL+"[moisture="+moisture+"]");
        var ids=new java.util.HashSet<>(PLANTED);
        ids.addAll(Set.of(SOIL,PATH,GRASS_ID,GameplayCane.ID));
        IDS=Set.copyOf(ids);
        for(String id:PLANTED){
            int limit=id.equals("minecraft:beetroots")?3:7;
            for(int age=0;age<=limit;age++)stages.put(id+"[age="+age+"]",new Stage(id,age,limit));
        }
        STATES=Map.copyOf(stages);FIELDS=Set.copyOf(fields);
    }
    private GameplayCrops(){}
    static boolean soil(String state){return state!=null&&FIELDS.contains(state);}
    static boolean crop(String state){return state!=null&&STATES.containsKey(state);}
    static boolean supported(String state){return soil(state)||crop(state)||PATH.equals(state)||GRASS.equals(state)||GameplayCane.isCane(state);}
    static boolean tillable(String state){return DIRT.equals(state)||COARSE.equals(state)||PATH.equals(state)||GRASS.equals(state);}
    // EatGrassGoal.tick 91..168 turns grass into dirt. SpreadableBlock.randomTick
    // 3..17 / 89..144 replaces grass under cover or converts existing dirt.
    // Neither operation adds a cell. Grass is deliberately excluded from
    // canGrow so bone meal cannot grow untracked plants in adjacent air.
    static boolean grassChange(String before,String after){
        return DIRT.equals(before)&&GRASS.equals(after)||GRASS.equals(before)&&DIRT.equals(after);
    }
    static boolean canGrow(String state){
        var stage=state==null?null:STATES.get(state);
        return stage!=null&&stage.age()<stage.limit();
    }
    static boolean grown(String before,String after){
        if(before==null||after==null)return false;
        var from=STATES.get(before);var to=STATES.get(after);
        return from!=null&&to!=null&&from.crop().equals(to.crop())&&to.age()>from.age();
    }
    static boolean tended(String before,String after){
        if(DIRT.equals(before)||PATH.equals(before)||GRASS.equals(before))return soil(after);
        if(COARSE.equals(before))return DIRT.equals(after);
        return grown(before,after);
    }
    static boolean useResult(String before,String after){
        // BeetrootsBlock.getGrowthAmount truncates CropBlock's random
        // 2..5 increment after dividing by three. Only an acknowledged
        // application may succeed with zero growth.
        return tended(before,after)||canGrow(before)&&before.equals(after)&&
                STATES.get(before).crop().equals("minecraft:beetroots");
    }
    static boolean reconcile(String before,String after,boolean reopening){
        // Rain, drying and trampling can happen while loaded, before or
        // after the first ledger observation, independent of player input.
        // Yarn DirtPathBlock.scheduledTick restores dirt under a solid cover.
        if(GameplayCane.samePlant(before,after))return true;
        if(grassChange(before,after)||PATH.equals(before)&&DIRT.equals(after))return true;
        if(soil(before))return soil(after)||DIRT.equals(after);
        return grown(before,after)||!reopening&&tended(before,after);
    }
}
