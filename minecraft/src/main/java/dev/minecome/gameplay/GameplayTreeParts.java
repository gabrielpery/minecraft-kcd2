package dev.minecome.gameplay;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Yarn 1.21.1+build.3 SaplingBlock.generate, LeavesBlock.updateDistanceFromLogs
 * and TreeConfiguredFeatures oak, fancy oak and birch. Logs already belong
 * to the axis palette. Only an admitted tree may add them to the ledger. */
final class GameplayTreeParts {
    private GameplayTreeParts(){}
    static final Set<String> IDS;
    private record Sapling(String trunk,int stage){}
    private record Leaf(String species,boolean persistent,boolean waterlogged){}
    private static final Map<String,Sapling> SAPLINGS;
    private static final Map<String,Leaf> LEAVES;
    private static final Map<String,String> GENERATED;
    static {
        var ids=new HashSet<String>();
        var saplings=new HashMap<String,Sapling>();
        var leaves=new HashMap<String,Leaf>();
        var generated=new HashMap<String,String>();
        var bits=List.of(false,true);
        for(String species:List.of("minecraft:oak","minecraft:birch")){
            String sapling=species+"_sapling",leaf=species+"_leaves",trunk=species+"_log[axis=y]";
            ids.add(sapling);ids.add(leaf);
            for(int stage=0;stage<=1;stage++)
                saplings.put(sapling+"[stage="+stage+"]",new Sapling(trunk,stage));
            for(String axis:List.of("x","y","z"))generated.put(species+"_log[axis="+axis+"]",trunk);
            for(boolean persistent:bits)for(boolean wet:bits){
                var identity=new Leaf(species,persistent,wet);
                for(int distance=1;distance<=7;distance++){
                    String state=leaf+"[distance="+distance+",persistent="+persistent+",waterlogged="+wet+"]";
                    leaves.put(state,identity);
                    if(!persistent&&!wet)generated.put(state,trunk);
                }
            }
        }
        IDS=Set.copyOf(ids);
        SAPLINGS=Map.copyOf(saplings);
        LEAVES=Map.copyOf(leaves);
        GENERATED=Map.copyOf(generated);
    }
    static boolean supported(String state){return sapling(state)||leaves(state);}
    static boolean sapling(String state){return state!=null&&SAPLINGS.containsKey(state);}
    static boolean leaves(String state){return state!=null&&LEAVES.containsKey(state);}
    static boolean growable(String state){return sapling(state);}
    static boolean placementMatches(String predicted,String actual){
        return leaves(predicted)&&actual!=null&&LEAVES.get(predicted).equals(LEAVES.get(actual));
    }
    private static boolean saplingProgress(String before,String after){
        if(before==null||after==null)return false;
        var from=SAPLINGS.get(before);var to=SAPLINGS.get(after);
        return from!=null&&to!=null&&from.trunk().equals(to.trunk())&&to.stage()>=from.stage();
    }
    static boolean reconcile(String before,String after,boolean reopening){
        // Either tick can precede the first observation after reopening.
        return placementMatches(before,after)||saplingProgress(before,after);
    }
    static String log(String saplingState){
        var sapling=saplingState==null?null:SAPLINGS.get(saplingState);
        return sapling==null?null:sapling.trunk();
    }
    static boolean useResult(String before,String after){
        // SaplingBlock.canGrow rolls on each admitted application. The caller
        // must confirm bone meal use even when the stage stays the same.
        String trunk=log(before);
        return trunk!=null&&(trunk.equals(after)||saplingProgress(before,after));
    }
    static boolean generated(String saplingState,String result){
        String trunk=log(saplingState);
        return trunk!=null&&result!=null&&trunk.equals(GENERATED.get(result));
    }
}
