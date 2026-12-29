package dev.minecome.terrain;

import java.nio.charset.StandardCharsets;
import net.minecraft.util.math.Vec3d;

/** Real captured geometry admission, including fast swept motion across a coverage hole. */
public final class GameplayGlideSafetyTests {
    private static int checks;
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static GroundPatch patch(int x,int z)throws Exception{
        return GroundPatch.parse(GameplayTerrainTests.patch(x,z).toString().getBytes(StandardCharsets.UTF_8),true);
    }
    private static String refusal(GroundSurface surface,double x,double y,double z,double dx,double dy,double dz){
        return GameplayGlideSafety.refusal(surface,new Vec3d(x,y,z),new Vec3d(dx,dy,dz));
    }
    public static void main(String[] args)throws Exception{
        var base=patch(0,0);var terrain=GameplayTerrain.initial(base);
        check(refusal(terrain,0,68,0,1.5,-.2,0)==null,"ordinary vanilla glide admitted");
        check(refusal(terrain,-1,68,0,4,0,0)==null,"bounded80m/s step admitted inside known terrain");
        check("speed_cap".equals(refusal(terrain,0,68,0,4.00001,0,0)),"step cannot exceed native glide profile");
        check("speed_cap".equals(refusal(terrain,0,68,0,3,3,0)),"speed cap includes all axes");
        check("unknown_terrain".equals(refusal(terrain,3.5,68,0,.3,0,0)),"body footprint cannot cross unknown frontier");
        check(refusal(terrain,3.5,68,0,-.3,0,0)==null,"turning inward after frontier hold can recover");
        check("ceiling".equals(refusal(base,0,81.9,0,0,.2,0)),"fixed diagnostic ceiling is unchanged");
        check(refusal(base,0,82,0,0,-.2,0)==null,"diagnostic ceiling allows descent");
        check(refusal(terrain,0,81.9,0,0,.2,0)==null,"Explore crosses the old flight limit");
        check("ceiling".equals(refusal(terrain,0,315.9,0,0,.2,0)),"Explore respects the absolute flight ceiling");
        check(refusal(terrain,0,316,0,0,-.2,0)==null,"exact Explore ceiling allows descent");
        check(refusal(terrain,0,64.1,0,0,-3,0)==null,"downward ground contact remains vanilla swept collision");
        check("below_terrain".equals(refusal(terrain,0,63,0,0,0,0)),"invalid below-floor start refused");
        check("invalid_motion".equals(refusal(terrain,0,68,0,Double.NaN,0,0)),"nonfinite velocity refused");
        check("invalid_motion".equals(refusal(terrain,Double.POSITIVE_INFINITY,68,0,0,0,0)),"nonfinite position refused");
        var east=terrain.admit(1,0,patch(1,0));
        check(refusal(east,3.5,68,0,2.5,-.1,0)==null,"admitted expansion opens former frontier");
        var corner=east.admit(0,1,patch(0,1));
        check(corner.containsFeet(5,3,.31)&&corner.containsFeet(3,5,.31),"hole test endpoints are both individually covered");
        check("unknown_terrain".equals(refusal(corner,5,68,3,-2,0,2)),"sweep cannot cut missing corner despite covered endpoints");
        var across=new Vec3d(-2,.1,2);
        var safe=GameplayGlideSafety.clip(corner,new Vec3d(5,68,3),across);
        check(safe.x==-2&&safe.y==.1&&safe.z>.68999&&safe.z<=.69,"slide to missing inside corner without cutting across it");
        check(refusal(corner,5,68,3,safe.x,safe.y,safe.z)==null,"clipped step owns the whole swept area");
        for(int sign:new int[]{-1,1}){
            var shore=new Vec3d(0,64,sign*1.1);
            var cast=GameplayGlideSafety.clip(terrain,shore,new Vec3d(.22,.03,sign*2.98));
            check(cast.x==.22&&cast.y==.03&&sign*cast.z>2.58999&&sign*cast.z<=2.59,"fast wet launch reaches exact margin");
            var at=shore.add(cast);
            var next=GameplayGlideSafety.clip(terrain,at,new Vec3d(.1,-.1,sign*2.1));
            check(Math.abs(next.z)<1e-7&&next.x==.1&&next.y==-.1,"later drift cannot advance past the edge");
        }
        var filled=corner.admit(1,1,patch(1,1));
        check(GameplayGlideSafety.clip(filled,new Vec3d(5,68,3),across)==across,"same cast clears after admission");
        check(refusal(filled,5,68,3,-2,0,2)==null,"same sweep works after missing tile is captured");
        check(refusal(base,0,68,0,1,-.1,0)==null,"single-patch gameplay remains supported");
        System.out.println("GameplayGlideSafetyTests: "+checks+" checks passed; no games");
    }
}
