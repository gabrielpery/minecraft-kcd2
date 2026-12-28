package dev.minecome.gameplay;

import java.util.*;

/** Canonical dry single-cell openings. Minecraft chooses the actual
 * half, hinge direction, neighbour shape, power and collision. */
final class GameplayHinges {
    private GameplayHinges(){}
    private static final String IRON="minecraft:iron_trapdoor";
    private static final List<String> AGING=List.of("minecraft:copper_trapdoor",
            "minecraft:exposed_copper_trapdoor","minecraft:weathered_copper_trapdoor","minecraft:oxidized_copper_trapdoor");
    private static final Map<String,String> OPPOSITE=Map.of("north","south","south","north","west","east","east","west");
    private record State(String id,String facing,String half,boolean inWall,boolean open,boolean powered){
        boolean gate(){return half==null;}
        boolean manual(){return !id.equals(IRON);}
        boolean sameMount(State b){return Objects.equals(half,b.half)&&facing.equals(b.facing);}
        boolean reverseOpening(State b){
            return gate()&&b.gate()&&!open&&b.open&&OPPOSITE.get(facing).equals(b.facing);
        }
        String canonical(){
            return id+"[facing="+facing+(gate()?",in_wall="+inWall:",half="+half)+
                ",open="+open+",powered="+powered+(gate()?"]":",waterlogged=false]");
        }
    }
    static final Set<String> IDS;
    private static final Map<String,State> STATES;
    static {
        var ids=new HashSet<String>();
        ids.add(IRON);
        for(String id:AGING){ids.add(id);ids.add(id.replace("minecraft:","minecraft:waxed_"));}
        for(var wood:List.of("oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry",
                "bamboo","crimson","warped")){
            ids.add("minecraft:"+wood+"_fence_gate");
            ids.add("minecraft:"+wood+"_trapdoor");
        }
        IDS=Set.copyOf(ids);
        var states=new HashMap<String,State>();
        var bits=List.of(false,true);
        for(var id:ids)for(var facing:OPPOSITE.keySet())for(boolean mount:bits)
            for(boolean open:bits)for(boolean powered:bits){
                boolean gate=id.endsWith("_fence_gate");
                var value=new State(id,facing,gate?null:mount?"top":"bottom",gate&&mount,open,powered);
                states.put(value.canonical(),value);
            }
        STATES=Map.copyOf(states);
    }
    private static State get(String name){return name==null?null:STATES.get(name);}
    static boolean supported(String name){return get(name)!=null;}
    static boolean gate(String name){var s=get(name);return s!=null&&s.gate();}
    static boolean manual(String name){var s=get(name);return s!=null&&s.manual();}

    // Inspected Yarn 1.21.1+build.3 FenceGateBlock.onUse (0..195):
    // opening from behind reverses the gate. Closing never changes facing.
    // TrapdoorBlock.onUse (0..30) checks BlockSetType.canOpenByHand.
    static boolean toggled(String before,String after){
        var a=get(before);var b=get(after);
        return a!=null&&b!=null&&a.manual()&&a.id.equals(b.id)&&a.open!=b.open&&
            a.powered==b.powered&&a.inWall==b.inWall&&(a.sameMount(b)||a.reverseOpening(b));
    }
    // Both getPlacementState methods initialise OPEN from POWERED. A power
    // edge in flight can change both, but cannot change type or mounting.
    static boolean placement(String before,String after){
        var a=get(before);var b=get(after);
        return a!=null&&b!=null&&a.id.equals(b.id)&&a.sameMount(b)&&a.open==a.powered&&b.open==b.powered;
    }
    static boolean reconcile(String before,String after){
        var a=get(before);var b=get(after);
        if(a==null||b==null)return false;
        // OxidizableTrapdoorBlock can advance one stage on a server tick.
        // Waxed variants do not age. Preserve both the half and facing.
        int age=AGING.indexOf(a.id);
        if(!a.id.equals(b.id))return age>=0&&age+1<AGING.size()&&AGING.get(age+1).equals(b.id)&&
                a.sameMount(b)&&a.open==b.open&&a.powered==b.powered;
        // FenceGateBlock.getStateForNeighborUpdate can change IN_WALL
        // without a click. Block type and the hinge axis remain fixed.
        if(!a.sameMount(b)&&!a.reverseOpening(b))return false;
        return a.manual()||b.open==b.powered;
    }
}
