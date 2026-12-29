package dev.minecome.gameplay;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Canonical Yarn 1.21.1+build.3 RailShape states. Plain rails include
 * turns. PoweredRailBlock (including activators) and DetectorRailBlock
 * expose POWERED and only the six straight or ascending shapes. */
final class GameplayRails {
    static final Set<String> IDS=Set.of("minecraft:rail","minecraft:powered_rail","minecraft:detector_rail","minecraft:activator_rail");
    private record State(String id,String shape,boolean wet){}
    private static final Map<String,State> STATES=states();

    private static Map<String,State> states(){
        var result=new HashMap<String,State>();
        for(String id:IDS)for(boolean wet:new boolean[]{false,true}){
            boolean plain=id.equals("minecraft:rail");
            for(String shape:new String[]{"north_south","east_west","ascending_east","ascending_west","ascending_north","ascending_south",
                    "south_east","south_west","north_west","north_east"}){
                if(!plain&&!shape.equals("north_south")&&!shape.equals("east_west")&&!shape.startsWith("ascending_"))continue;
                var key=new State(id,shape,wet);
                String tail="shape="+shape+",waterlogged="+wet+"]";
                if(plain)result.put(id+"["+tail,key);
                else for(boolean powered:new boolean[]{true,false})result.put(id+"[powered="+powered+","+tail,key);
            }
        }
        return Map.copyOf(result);
    }
    static boolean supported(String state){return state!=null&&STATES.containsKey(state);}
    static boolean update(String before,String after,boolean reopening){
        var a=before==null?null:STATES.get(before);
        if(a==null||after==null)return false;
        var b=STATES.get(after);
        // Neighbours can rotate or lift a connected track live. On disk
        // only a power transition on the same track is interchangeable.
        return b!=null&&a.id.equals(b.id)&&a.wet==b.wet&&(!reopening||a.shape.equals(b.shape));
    }
    private GameplayRails(){}
}
