package dev.minecome.gameplay;

import net.minecraft.util.math.BlockPos;
import java.util.*;

/** Canonical bed halves, independent of registry initialization. */
final class GameplayBeds {
    private GameplayBeds(){}
    // ServerPlayerEntity.isBedWithinRange (Yarn 1.21.1+build.3) tests
    // bottom centres of both halves, inclusive and axis-aligned.
    static boolean inReach(BlockPos p,double x,double y,double z){
        return Math.abs(x-(p.getX()+.5))<=3&&Math.abs(y-p.getY())<=2&&Math.abs(z-(p.getZ()+.5))<=3;
    }
    private record Part(String id,boolean foot,boolean occupied,String mate,int dx,int dz){}
    private static final Set<String> IDS;
    private static final Map<String,Part> STATES;
    static {
        var ids=new HashSet<String>();
        var parts=new HashMap<String,Part>();
        var names=List.of("north","east","south","west");
        int[] dx={0,1,0,-1},dz={-1,0,1,0};
        // Yarn 1.21.1+build.3 BedBlock.onPlaced (18..54) and
        // getDirectionTowardsOtherPart (0..15): FOOT points toward HEAD.
        // getStateForNeighborUpdate (27..79) copies OCCUPIED from the mate.
        for(String color:List.of("white","orange","magenta","light_blue","yellow","lime","pink","gray",
                "light_gray","cyan","purple","blue","brown","green","red","black")){
            String id="minecraft:"+color+"_bed";
            ids.add(id);
            for(int i=0;i<4;i++)for(boolean occupied:List.of(false,true)){
                String prefix=id+"[facing="+names.get(i)+",occupied="+occupied+",part=";
                String foot=prefix+"foot]",head=prefix+"head]";
                parts.put(foot,new Part(id,true,occupied,head,dx[i],dz[i]));
                parts.put(head,new Part(id,false,occupied,foot,-dx[i],-dz[i]));
            }
        }
        IDS=Set.copyOf(ids);
        STATES=Map.copyOf(parts);
    }
    private static Part part(String state){return state==null?null:STATES.get(state);}
    static Set<String> ids(){return IDS;}
    static boolean supported(String state){return part(state)!=null;}
    static boolean foot(String state){var p=part(state);return p!=null&&p.foot;}
    static boolean occupied(String state){var p=part(state);return p!=null&&p.occupied;}
    static String mate(String state){var p=part(state);return p==null?null:p.mate;}
    static BlockPos other(BlockPos pos,String state){
        var p=part(state);
        return p==null||pos==null?null:pos.add(p.dx,0,p.dz);
    }
    static boolean samePart(String before,String after){
        var a=part(before);var b=part(after);
        return a!=null&&b!=null&&a.id.equals(b.id)&&a.foot==b.foot&&a.dx==b.dx&&a.dz==b.dz;
    }
}
