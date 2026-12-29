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
        var guarded=new GameplayBoundary(terrain,true);
        var turn=new GameplayBoundary.Motion(3.61,79,0,.84,0,0,false);
        check(guarded.allowsFlight(turn,-1,0,0,-90,.05,true),"reverse immediately with residual sprint flight");
        check(!guarded.allowsFlight(turn,1,0,0,-90,.05,true),"outward thrust remains blocked");
        var skim=guarded.filter(turn,new GameplayBoundary.Controls(1,1,false,false),true,-90,.05,true);
        check(skim!=null&&skim.forward()==0&&skim.side()==1,"slide parallel to unloaded tile under outward drift");
        var brake=GameplayGlideSafety.clip(terrain,new Vec3d(3.61,79,0),new Vec3d(.74,-.11,-.09));
        check(brake.x>0&&brake.x<.081&&brake.y==-.11&&brake.z==-.09&&terrain.containsFeet(3.61+brake.x,brake.z,.31),
            "vanilla brake can still have one outgoing displacement, clipped at the seam");
        check(!guarded.allows(new GameplayBoundary.Motion(0,64,0,Double.NaN,0,0,true),-1,0,false,-90,.13),
            "a retreat never grants invalid momentum");
        var samples=new java.util.Random(20371);
        for(int i=0;i<8192;i++){
            var p=new Vec3d(samples.nextDouble(-3.69,3.69),samples.nextDouble(64,82),samples.nextDouble(-3.69,3.69));
            var d=new Vec3d(samples.nextDouble(-4,4),samples.nextDouble(-2,2),samples.nextDouble(-4,4));
            var v=GameplayGlideSafety.clipFixed(base,p,d);
            check(base.containsFeet(p.x+v.x,p.z+v.z,.31)&&p.y+v.y<=82&&
                    v.x*d.x>=0&&v.z*d.z>=0&&Math.abs(v.x)<=Math.abs(d.x)&&Math.abs(v.z)<=Math.abs(d.z)&&
                    (d.y<0?v.y==d.y:v.y>=0&&v.y<=d.y),"bounded sweep keeps direction, speed, gravity and coverage");
        }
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
