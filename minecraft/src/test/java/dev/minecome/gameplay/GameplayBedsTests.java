package dev.minecome.gameplay;

import net.minecraft.util.math.BlockPos;
import java.util.*;

final class GameplayBedsTests {
    private static void check(boolean ok,String rule,String state){
        if(!ok)throw new AssertionError(rule+" for "+state);
    }
    static int run(){
        var ids=Set.of("minecraft:black_bed","minecraft:blue_bed","minecraft:brown_bed","minecraft:cyan_bed",
                "minecraft:gray_bed","minecraft:green_bed","minecraft:light_blue_bed","minecraft:light_gray_bed",
                "minecraft:lime_bed","minecraft:magenta_bed","minecraft:orange_bed","minecraft:pink_bed",
                "minecraft:purple_bed","minecraft:red_bed","minecraft:white_bed","minecraft:yellow_bed");
        check(GameplayBeds.ids().equals(ids),"bed IDs",null);
        int checks=1;
        var pos=new BlockPos(-17,72,31);
        var heads=Map.of("north",pos.north(),"south",pos.south(),"east",pos.east(),"west",pos.west());
        var states=new ArrayList<String>();
        for(String id:ids)for(var facing:heads.entrySet())for(boolean occupied:List.of(false,true)){
            String prefix=id+"[facing="+facing.getKey()+",occupied="+occupied+",part=";
            String foot=prefix+"foot]",head=prefix+"head]";
            states.add(foot);states.add(head);
            check(GameplayBeds.supported(foot)&&GameplayBeds.foot(foot),"foot",foot);
            check(GameplayBeds.supported(head)&&!GameplayBeds.foot(head),"head",head);
            check(GameplayBeds.occupied(foot)==occupied&&GameplayBeds.occupied(head)==occupied,"occupied",foot);
            check(head.equals(GameplayBeds.mate(foot))&&foot.equals(GameplayBeds.mate(head)),"mate",foot);
            check(facing.getValue().equals(GameplayBeds.other(pos,foot))&&
                    pos.equals(GameplayBeds.other(facing.getValue(),head)),"positions",foot);
            checks+=5;
        }
        for(String before:states){
            String flipped=before.contains("=true")?before.replace("=true","=false"):before.replace("=false","=true");
            for(String after:states){
                if(GameplayBeds.samePart(before,after)!=(before.equals(after)||flipped.equals(after)))
                    throw new AssertionError("samePart for "+before+" -> "+after);
                checks++;
            }
        }
        String valid="minecraft:red_bed[facing=north,occupied=false,part=foot]";
        for(String bad:new String[]{null,"","minecraft:air","minecraft:red_bed",valid.substring(10),valid+" ",
                valid.replace("red","silver"),valid.replace("north","up"),valid.replace("foot","lower"),
                valid.replace("false","0"),valid.replace("false","False"),valid.replace("occupied=false,",""),
                valid.replace("part=foot","part=foot,part=head"),"minecraft:red_bed[facing=north,part=foot,occupied=false]"}){
            check(!GameplayBeds.supported(bad)&&!GameplayBeds.foot(bad)&&!GameplayBeds.occupied(bad),"invalid",bad);
            check(GameplayBeds.mate(bad)==null&&GameplayBeds.other(pos,bad)==null,"invalid mate",bad);
            check(!GameplayBeds.samePart(bad,bad)&&!GameplayBeds.samePart(bad,valid)&&
                    !GameplayBeds.samePart(valid,bad),"invalid transition",bad);
            checks+=3;
        }
        var centre=new BlockPos(-2,64,3);
        for(int sign:new int[]{-1,1}){
            double x=-1.5+sign*3,y=64+sign*2,z=3.5+sign*3;
            check(GameplayBeds.inReach(centre,x,y,z),"inclusive bottom centre",null);
            check(!GameplayBeds.inReach(centre,x+.01*sign,y,z),"x reach",null);
            check(!GameplayBeds.inReach(centre,x,y+.01*sign,z),"y reach",null);
            check(!GameplayBeds.inReach(centre,x,y,z+.01*sign),"z reach",null);
            checks+=4;
        }
        return checks;
    }
}
