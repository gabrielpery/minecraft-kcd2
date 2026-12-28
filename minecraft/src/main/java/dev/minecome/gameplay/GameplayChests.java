package dev.minecome.gameplay;

import net.minecraft.util.math.BlockPos;
import java.util.*;

/** Dry chest states, independent of registry initialization. Each inventory
 * remains in its own block entity. Only the attachment changes on join/split. */
final class GameplayChests {
    static final Set<String> ITEMS=Set.of("minecraft:chest","minecraft:trapped_chest");
    private static final Map<String,Part> STATES;
    record Part(String single,String mate,int dx,int dz){
        boolean joined(){return mate!=null;}
        BlockPos neighbor(BlockPos pos){return pos.add(dx,0,dz);}
    }
    record Change(BlockPos pos,String before,String after){
        boolean matches(BlockPos at,String prior,String actual){
            return pos.equals(at)&&before.equals(prior)&&after.equals(actual);
        }
    }
    private GameplayChests(){}
    static {
        var parts=new HashMap<String,Part>();
        // Yarn 1.21.1+build.3 ChestBlock.getFacing (0..35): the mate of
        // LEFT lies clockwise from FACING, RIGHT counterclockwise.
        var names=List.of("north","east","south","west");
        int[] dx={0,1,0,-1},dz={-1,0,1,0};
        for(String id:ITEMS)for(int i=0;i<4;i++){
            String prefix=id+"[facing="+names.get(i)+",type=";
            String single=prefix+"single,waterlogged=false]";
            String left=prefix+"left,waterlogged=false]",right=prefix+"right,waterlogged=false]";
            int x=dx[(i+1)%4],z=dz[(i+1)%4];
            parts.put(single,new Part(single,null,0,0));
            parts.put(left,new Part(single,right,x,z));
            parts.put(right,new Part(single,left,-x,-z));
        }
        STATES=Map.copyOf(parts);
    }
    static Part part(String state){return state==null?null:STATES.get(state);}
    static boolean supported(String state){return part(state)!=null;}
    static boolean joined(String state){var p=part(state);return p!=null&&p.joined();}
    static Change change(BlockPos target,String state,boolean placing){
        var p=part(state);
        if(p==null||!p.joined())return null;
        return placing?new Change(p.neighbor(target),p.single(),p.mate()):
                new Change(p.neighbor(target),p.mate(),p.single());
    }
    /** Normal joins and splits explicitly confirm both cells. The only
     * spontaneous change is loss of a neighbor, e.g. through TNT. */
    static boolean canSplit(String before,String after){
        var p=part(before);
        return p!=null&&p.joined()&&p.single().equals(after);
    }
}
