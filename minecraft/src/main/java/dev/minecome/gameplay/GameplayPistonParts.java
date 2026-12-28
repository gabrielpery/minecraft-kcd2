package dev.minecome.gameplay;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

/** Yarn 1.21.1+build.3 PistonBlock.EXTENDED / FACING and
 * PistonHeadBlock.TYPE / FACING / SHORT. Short heads occur in the
 * renderer. Neither they nor moving_piston identify a saved cell. */
final class GameplayPistonParts {
    private GameplayPistonParts(){}
    record Link(Direction offset,String other){
        BlockPos at(BlockPos from){return from.offset(offset);}
    }
    private static final Map<String,Link> PAIRS;
    private static final Set<String> REST;
    static {
        var links=new HashMap<String,Link>();
        var idle=new HashSet<String>();
        for(var dir:Direction.values())for(boolean sticky:new boolean[]{false,true}){
            String name=sticky?"minecraft:sticky_piston":"minecraft:piston";
            String face=",facing="+dir.asString()+"]";
            idle.add(name+"[extended=false"+face);
            String base=name+"[extended=true"+face;
            String head="minecraft:piston_head[facing="+dir.asString()+",short=false,type="+(sticky?"sticky":"normal")+"]";
            links.put(base,new Link(dir,head));
            links.put(head,new Link(dir.getOpposite(),base));
        }
        PAIRS=Map.copyOf(links);
        REST=Set.copyOf(idle);
    }
    static Link link(String name){return name==null?null:PAIRS.get(name);}
    static boolean supported(String name){return name!=null&&(REST.contains(name)||PAIRS.containsKey(name));}
}
