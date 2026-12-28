package dev.minecome.gameplay;

import dev.minecome.terrain.GameplayTerrain;
import dev.minecome.terrain.GroundSurface;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** Two separated, supported feet on the interior of a single admitted tile. */
final class GameplayPasture {
    private GameplayPasture(){}
    enum Species { SHEEP, COW, CHICKEN, PIG }
    record Spot(double x,double y,double z){}
    record Pair(Spot first,Spot second){}
    record Meadow(Pair sheep,List<Spot> supports){}
    static final int GRASS_CELLS=8;

    // Stagger the four herds. No spawn site overlaps a mineral site.
    static Species kind(int tx,int tz){
        int limit=GameplayTerrain.MAX_TILE_OFFSET;
        if(tx< -limit||tx>limit||tz< -limit||tz>limit)return null;
        int x=Math.floorMod(tx,6),z=Math.floorMod(tz,6);
        if(z==0)return x==2?Species.SHEEP:x==4?Species.COW:null;
        if(x==0)return z==2?Species.PIG:z==4?Species.CHICKEN:null;
        return null;
    }

    /** One four-by-two shelf on an admitted sheep tile. Leave both centre
     * rows clear for east-west travel. Every support needs clear space,
     * an exposed top and the same rounded base as its neighbours. */
    static Meadow meadow(GroundSurface surface,int tx,int tz,double playerX,double playerZ,Predicate<Spot> clear){
        if(kind(tx,tz)!=Species.SHEEP||!Double.isFinite(playerX)||!Double.isFinite(playerZ)||
                surface instanceof GameplayTerrain terrain&&!terrain.hasTile(tx,tz))return null;
        int cx=tx*GameplayTerrain.TILE_SIZE,cz=tz*GameplayTerrain.TILE_SIZE;
        side:for(int sign=-1;sign<=1;sign+=2){
            var cells=new ArrayList<Spot>(GRASS_CELLS);
            for(int row=0;row<2;row++)for(int col=0;col<4;col++){
                double x=cx+col-1.5,z=cz+sign*(1.5+row);
                double dx=x-playerX,dz=z-playerZ;
                if(dx*dx+dz*dz<36||!surface.containsFeet(x,z,.5))continue side;
                double floor=surface.heightAt(x,z),base=Math.floor(floor+.5);
                if(!(base>=-56&&base<=313&&Math.abs(floor-base)<=.35)||
                        !cells.isEmpty()&&base!=cells.getFirst().y())continue side;
                var spot=new Spot(x,base,z);
                if(!clear.test(spot))continue side;
                cells.add(spot);
            }
            var a=cells.getFirst();var b=cells.get(2);
            var pair=new Pair(new Spot(a.x,a.y+1,a.z),new Spot(b.x,b.y+1,b.z));
            return new Meadow(pair,List.copyOf(cells));
        }
        return null;
    }

    static Pair choose(GroundSurface surface,int tx,int tz,double playerX,double playerZ,Predicate<Spot> clear){
        if(kind(tx,tz)==null||!Double.isFinite(playerX)||!Double.isFinite(playerZ)||
                surface instanceof GameplayTerrain terrain&&!terrain.hasTile(tx,tz))return null;
        int cx=tx*GameplayTerrain.TILE_SIZE,cz=tz*GameplayTerrain.TILE_SIZE;
        Spot[] valid=new Spot[16];
        int count=0;
        for(int iz=-2;iz<=1;iz++)for(int ix=-2;ix<=1;ix++){
            double x=cx+ix+.5,z=cz+iz+.5;
            double dx=x-playerX,dz=z-playerZ;
            if(dx*dx+dz*dz<36||!surface.containsFeet(x,z,1.5))continue;
            double y=surface.heightAt(x,z);
            if(!(y>=-56&&y<=314)||!level(surface,x,y,z))continue;
            var spot=new Spot(x,y,z);
            if(!clear.test(spot))continue;
            for(int i=0;i<count;i++){
                var first=valid[i];
                dx=first.x()-x;dz=first.z()-z;
                if(dx*dx+dz*dz>=4&&Math.abs(first.y()-y)<=.7)return new Pair(first,spot);
            }
            valid[count++]=spot;
        }
        return null;
    }

    private static boolean level(GroundSurface surface,double x,double y,double z){
        // A full cell is wider than every supported animal. Check the
        // neighbouring ring too, so the first step isn't over a cliff.
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++)
            if(!(Math.abs(surface.heightAt(x+dx,z+dz)-y)<=.5))return false;
        return true;
    }
}
