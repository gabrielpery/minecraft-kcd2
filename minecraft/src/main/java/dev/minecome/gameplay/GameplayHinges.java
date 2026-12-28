package dev.minecome.gameplay;

import java.util.*;

/** Canonical dry gates, trapdoors and paired doors. Minecraft chooses the actual
 * half, hinge direction, neighbour shape, power and collision. */
final class GameplayHinges {
    private GameplayHinges(){}
    private static final Map<String,String> AGING;
    private static final Map<String,String> OPPOSITE=Map.of("north","south","south","north","west","east","east","west");
    private record State(String id,String facing,String half,String hinge,boolean inWall,boolean open,boolean powered){
        boolean gate(){return half==null;}
        boolean door(){return hinge!=null;}
        boolean manual(){return !id.equals("minecraft:iron_trapdoor")&&!id.equals("minecraft:iron_door");}
        boolean sameMount(State b){return Objects.equals(half,b.half)&&Objects.equals(hinge,b.hinge)&&facing.equals(b.facing);}
        boolean reverseOpening(State b){
            return gate()&&b.gate()&&!open&&b.open&&OPPOSITE.get(facing).equals(b.facing);
        }
        String canonical(){
            return id+"[facing="+facing+(gate()?",in_wall="+inWall:",half="+half)+
                (door()?",hinge="+hinge:"")+",open="+open+",powered="+powered+(gate()||door()?"]":",waterlogged=false]");
        }
    }
    static final Set<String> IDS;
    private static final Map<String,State> STATES;
    private static final Map<String,String> PAIRS;
    static {
        var ids=new HashSet<String>();
        var aging=new HashMap<String,String>();
        for(String type:List.of("_door","_trapdoor")){
            ids.add("minecraft:iron"+type);
            String previous=null;
            for(String age:List.of("","exposed_","weathered_","oxidized_")){
                String id="minecraft:"+age+"copper"+type;
                ids.add(id);ids.add(id.replace("minecraft:","minecraft:waxed_"));
                if(previous!=null)aging.put(previous,id);
                previous=id;
            }
        }
        AGING=Map.copyOf(aging);
        for(var wood:List.of("oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry",
                "bamboo","crimson","warped")){
            ids.add("minecraft:"+wood+"_fence_gate");
            ids.add("minecraft:"+wood+"_trapdoor");
            ids.add("minecraft:"+wood+"_door");
        }
        IDS=Set.copyOf(ids);
        var states=new HashMap<String,State>();
        var pairs=new HashMap<String,String>();
        var bits=List.of(false,true);
        for(var id:ids)for(var facing:OPPOSITE.keySet())for(boolean mount:bits)
            for(boolean open:bits)for(boolean powered:bits){
                boolean gate=id.endsWith("_fence_gate");
                if(id.endsWith("_door")){
                    String hinge=mount?"left":"right";
                    var lower=new State(id,facing,"lower",hinge,false,open,powered);
                    var upper=new State(id,facing,"upper",hinge,false,open,powered);
                    String a=lower.canonical(),b=upper.canonical();
                    states.put(a,lower);states.put(b,upper);
                    pairs.put(a,b);pairs.put(b,a);
                    continue;
                }
                var value=new State(id,facing,gate?null:mount?"top":"bottom",null,gate&&mount,open,powered);
                states.put(value.canonical(),value);
            }
        STATES=Map.copyOf(states);
        PAIRS=Map.copyOf(pairs);
    }
    private static State get(String name){return name==null?null:STATES.get(name);}
    static boolean supported(String name){return get(name)!=null;}
    static boolean gate(String name){var s=get(name);return s!=null&&s.gate();}
    static boolean door(String name){return name!=null&&PAIRS.containsKey(name);}
    static boolean lower(String name){var s=get(name);return s!=null&&"lower".equals(s.half);}
    static String mate(String name){return name==null?null:PAIRS.get(name);}
    static int cells(String name){return door(name)?2:1;}
    static boolean manual(String name){var s=get(name);return s!=null&&s.manual();}

    // Inspected Yarn 1.21.1+build.3 FenceGateBlock.onUse (0..195):
    // opening from behind reverses the gate. Closing never changes facing.
    // TrapdoorBlock.onUse (0..30) checks BlockSetType.canOpenByHand.
    static boolean toggled(String before,String after){
        var a=get(before);var b=get(after);
        return a!=null&&b!=null&&a.manual()&&a.id.equals(b.id)&&a.open!=b.open&&
            a.powered==b.powered&&a.inWall==b.inWall&&(a.sameMount(b)||a.reverseOpening(b));
    }
    // The getPlacementState methods initialise OPEN from POWERED. A power
    // edge in flight can change both, but cannot change type or mounting.
    static boolean placement(String before,String after){
        var a=get(before);var b=get(after);
        return a!=null&&b!=null&&a.id.equals(b.id)&&a.sameMount(b)&&a.open==a.powered&&b.open==b.powered;
    }
    static boolean reconcile(String before,String after){
        var a=get(before);var b=get(after);
        if(a==null||b==null)return false;
        // OxidizableDoorBlock and OxidizableTrapdoorBlock can advance one
        // stage on a server tick. Waxed variants do not age.
        if(!a.id.equals(b.id))return b.id.equals(AGING.get(a.id))&&
                a.sameMount(b)&&a.open==b.open&&a.powered==b.powered;
        // FenceGateBlock.getStateForNeighborUpdate can change IN_WALL
        // without a click. Block type and the hinge axis remain fixed.
        if(!a.sameMount(b)&&!a.reverseOpening(b))return false;
        return a.manual()||b.open==b.powered;
    }
}
