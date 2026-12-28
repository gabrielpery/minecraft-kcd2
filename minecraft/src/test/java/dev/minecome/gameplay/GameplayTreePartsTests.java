package dev.minecome.gameplay;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Cross every canonical sapling, leaf and log with every possible result,
 * including malformed input on both sides of each transition. */
final class GameplayTreePartsTests {
    private record Sample(String state,String wood,int stage,String leafFlags,boolean natural){}
    private static List<Sample> samples(){
        var values=new ArrayList<Sample>();
        for(String wood:List.of("oak","birch")){
            String prefix="minecraft:"+wood;
            values.add(new Sample(prefix+"_sapling[stage=0]",wood,0,null,false));
            values.add(new Sample(prefix+"_sapling[stage=1]",wood,1,null,false));
            for(String axis:List.of("x","y","z"))
                values.add(new Sample(prefix+"_log[axis="+axis+"]",wood,-1,null,true));
            for(String flags:List.of("persistent=false,waterlogged=false","persistent=false,waterlogged=true",
                    "persistent=true,waterlogged=false","persistent=true,waterlogged=true"))
                for(int distance=1;distance<=7;distance++)
                    values.add(new Sample(prefix+"_leaves[distance="+distance+","+flags+"]",wood,-1,flags,
                            flags.equals("persistent=false,waterlogged=false")));
        }
        for(String invalid:new String[]{null,"","minecraft:air","minecraft:dirt","minecraft:oak_sapling",
                "minecraft:birch_leaves","oak_sapling[stage=0]","minecraft:oak_sapling[stage=00]",
                "minecraft:birch_sapling[stage=-1]","minecraft:oak_sapling[stage=2]",
                "minecraft:birch_sapling[stage=0,stage=1]","minecraft:dark_oak_sapling[stage=0]",
                "minecraft:oak_leaves[distance=0,persistent=false,waterlogged=false]",
                "minecraft:birch_leaves[distance=8,persistent=false,waterlogged=false]",
                "minecraft:birch_leaves[distance=01,persistent=false,waterlogged=false]",
                "minecraft:oak_leaves[distance=1,persistent=false]",
                "minecraft:oak_leaves[persistent=false,distance=1,waterlogged=false]",
                "minecraft:oak_leaves[distance=1,persistent=False,waterlogged=false]",
                "minecraft:oak_leaves[distance=1,persistent=false,waterlogged=0]",
                "minecraft:oak_leaves[distance=1,persistent=false,waterlogged=false] ",
                "minecraft:dark_oak_leaves[distance=1,persistent=false,waterlogged=false]",
                "minecraft:oak_log","minecraft:oak_log[axis=w]","minecraft:oak_log[axis=y,axis=x]",
                "minecraft:stripped_birch_log[axis=y]","minecraft:oak_wood[axis=y]","minecraft:dark_oak_log[axis=y]"})
            values.add(new Sample(invalid,null,-1,null,false));
        return values;
    }
    private static void check(boolean ok,String rule,String before,String after){
        if(!ok)throw new AssertionError(rule+" for "+before+" -> "+after);
    }
    static int run(){
        check(GameplayTreeParts.IDS.equals(Set.of("minecraft:birch_sapling","minecraft:oak_sapling",
                "minecraft:birch_leaves","minecraft:oak_leaves")),"tree IDs",null,null);
        int checks=1;
        var samples=samples();
        for(var a:samples){
            String before=a.state();
            boolean sapling=a.stage()>=0,leaves=a.leafFlags()!=null;
            String log=sapling?"minecraft:"+a.wood()+"_log[axis=y]":null;
            check(GameplayTreeParts.supported(before)==(sapling||leaves),"supported",before,null);
            check(GameplayTreeParts.sapling(before)==sapling,"sapling",before,null);
            check(GameplayTreeParts.leaves(before)==leaves,"leaves",before,null);
            check(GameplayTreeParts.growable(before)==sapling,"growable",before,null);
            check(Objects.equals(GameplayTreeParts.log(before),log),"trunk",before,null);
            checks+=5;
            for(var b:samples){
                String after=b.state();
                boolean same=a.wood()!=null&&a.wood().equals(b.wood());
                boolean distance=leaves&&same&&a.leafFlags().equals(b.leafFlags());
                boolean progress=sapling&&same&&b.stage()>=a.stage();
                boolean meal=progress||sapling&&log.equals(after);
                check(GameplayTreeParts.placementMatches(before,after)==distance,"placement",before,after);
                check(GameplayTreeParts.reconcile(before,after,false)==(progress||distance),"tick",before,after);
                check(GameplayTreeParts.reconcile(before,after,true)==(progress||distance),"reopen",before,after);
                check(GameplayTreeParts.useResult(before,after)==meal,"bone meal",before,after);
                check(GameplayTreeParts.generated(before,after)==(sapling&&same&&b.natural()),"generation",before,after);
                checks+=5;
            }
        }
        return checks;
    }
}
