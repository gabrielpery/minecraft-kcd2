package dev.minecome.gameplay;

import dev.minecome.terrain.GroundSurface;
import java.util.function.Predicate;

/** A bounded search on admitted terrain. Include the cardinal directions
 * so even a one-tile-wide trail can have an encounter. */
final class GameplayEncounterLayout {
    private GameplayEncounterLayout(){}
    record Site(double x,double y,double z){}

    static Site find(GroundSurface surface,double px,double pz,int first,int radius,boolean wide,Predicate<Site> clear){
        if(!Double.isFinite(px)||!Double.isFinite(pz)||radius<25||radius>31)return null;
        // Skip round the ring by a coprime stride to mix the directions
        // after a failed light, occupancy or tracking check.
        for(int n=0;n<32;n++){
            double angle=((first+13*n)&31)*(Math.PI/16);
            double x=Math.floor(px+radius*Math.cos(angle))+.5;
            double z=Math.floor(pz+radius*Math.sin(angle))+.5;
            double dx=x-px,dz=z-pz,d2=dx*dx+dz*dz;
            if(!(d2>24*24&&d2<=32*32)||!surface.containsFeet(x,z,1.5))continue;
            double centre=surface.heightAt(x,z),low=centre,high=centre;
            for(int a=-1;a<=1;a++)for(int b=-1;b<=1;b++){
                if(a==0&&b==0)continue;
                double floor=surface.heightAt(x+a,z+b);
                low=Math.min(low,floor);high=Math.max(high,floor);
            }
            // The spider's hitbox touches all nine neighbouring columns.
            if(!(low>=-56&&high<=314&&high-low<=.5))continue;
            var site=new Site(x,wide?high:centre,z);
            if(clear.test(site))return site;
        }
        return null;
    }
}
