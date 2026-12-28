package dev.minecome.gameplay;

import dev.minecome.terrain.GameplayTerrain;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.util.math.Vec3d;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Horizontal guard for an owned TNT entity only. A primed charge is
 * 0.98 m wide. Its centre can still be inside a tile when one edge has
 * already escaped the terrain admitted to both games. */
final class GameplayTntMotion {
    private GameplayTntMotion(){}

    // Every fixed patch is rectangular. Explore can contain holes, and a
    // real collision can shorten either axis of vanilla's requested move.
    // The entire swept rectangle must be supported, not just the endpoint.
    private static boolean swept(GroundSurface surface,double x,double z,double r,double dx,double dz){
        if(surface instanceof GameplayTerrain terrain)
            return terrain.containsRectangle(Math.min(x,x+dx)-r,Math.min(z,z+dz)-r,
                    Math.max(x,x+dx)+r,Math.max(z,z+dz)+r);
        return surface.containsFeet(x+dx,z+dz,r);
    }

    static Vec3d limit(GroundSurface surface,double x,double z,double r,Vec3d velocity){
        double dx=velocity.x,dz=velocity.z;
        if(dx==0&&dz==0||swept(surface,x,z,r,dx,dz))return velocity;
        if(!Double.isFinite(dx)||!Double.isFinite(dz)||!surface.containsFeet(x,z,r))
            return new Vec3d(0,velocity.y,0);
        // Keep the axis that fits, or the longer slide around a corner.
        // Clip the other to the actual edge without changing gravity.
        if(!swept(surface,x,z,r,dx,0))dx=clip(surface,x,z,r,dx,0,true);
        if(!swept(surface,x,z,r,0,dz))dz=clip(surface,x,z,r,0,dz,false);
        if(!swept(surface,x,z,r,dx,dz)){
            if(Math.abs(dx)>=Math.abs(dz))dz=clip(surface,x,z,r,dx,dz,false);
            else dx=clip(surface,x,z,r,dx,dz,true);
        }
        return new Vec3d(dx,velocity.y,dz);
    }

    private static double clip(GroundSurface surface,double x,double z,double r,double dx,double dz,boolean alongX){
        double accepted=0,rejected=alongX?dx:dz;
        for(int i=0;i<16;i++){
            double mid=(accepted+rejected)*.5;
            if(swept(surface,x,z,r,alongX?mid:dx,alongX?dz:mid))accepted=mid;
            else rejected=mid;
        }
        return accepted;
    }

    // Only attempt an inward correction for an old partially stranded
    // charge. A distant or entirely unsupported save must wait for more
    // terrain. The server still checks the real swept volume and owner.
    static List<Vec3d> inward(GroundSurface surface,double x,double y,double z,double r){
        if(!(r>0&&r<=.499999)||!Double.isFinite(y)||!Double.isFinite(x)||!Double.isFinite(z)||
                Math.abs(x)>GameplayTerrain.EXTENT+1||Math.abs(z)>GameplayTerrain.EXTENT+1||
                surface.containsFeet(x,z,r))return List.of();
        var candidates=new ArrayList<Vec3d>();
        for(int i=(int)Math.floor(x-r);i<Math.ceil(x+r);i++)for(int j=(int)Math.floor(z-r);j<Math.ceil(z+r);j++){
            if(!surface.containsFeet(i+.5,j+.5,0))continue;
            double cx=Math.clamp(x,i+r+.000001,i+1-r-.000001),cz=Math.clamp(z,j+r+.000001,j+1-r-.000001);
            add(candidates,surface,r,x,y,z,cx,z);
            add(candidates,surface,r,x,y,z,x,cz);
            add(candidates,surface,r,x,y,z,cx,cz);
        }
        candidates.sort(Comparator.comparingDouble(v->v.squaredDistanceTo(x,y,z)));
        return candidates;
    }
    private static void add(List<Vec3d> list,GroundSurface surface,double r,double x,double y,double z,double cx,double cz){
        if(!surface.containsFeet(cx,cz,r)||(cx-x)*(cx-x)+(cz-z)*(cz-z)>1)return;
        double floor=surface.groundForFeet(cx,cz,r);
        if(!Double.isFinite(floor)||floor-y>.999)return;
        var position=new Vec3d(cx,Math.max(y,floor+.00001),cz);
        if(!list.contains(position))list.add(position);
    }
}
