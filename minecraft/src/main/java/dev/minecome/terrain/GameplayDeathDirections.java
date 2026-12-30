package dev.minecome.terrain;

import java.util.Locale;
import java.util.Optional;

/** Uses the block saved by Minecraft. Loose items may scatter or despawn. */
record GameplayDeathDirections(String dimension,int x,int y,int z) {
    // A space keeps the temporary target distinct from every valid saved name.
    static final String LABEL="Last death";
    private static final String[] BEARINGS={"east","southeast","south","southwest","west","northwest","north","northeast"};
    GameplayWaypoints.Point guide(){
        return new GameplayWaypoints.Point(LABEL,new net.minecraft.util.math.Vec3d(x+.5,y,z+.5));
    }

    static String describe(Optional<GameplayDeathDirections> last,String dimension,double x,double y,double z){
        if(last.isEmpty())return "No death recorded.";
        var spot=last.get();
        String at="Last death at "+spot.x+" "+spot.y+" "+spot.z;
        if(!spot.dimension.equals(dimension))return at+" in "+spot.dimension+".";

        // Report horizontal travel and changes in block level separately.
        int rise=spot.y-(int)Math.floor(y);
        String vertical=rise==0?"":Math.abs(rise)+(rise>0?" m up":" m down");
        if(Math.floor(x)==spot.x&&Math.floor(z)==spot.z)
            return at+". "+(rise==0?"You are here":vertical)+".";
        double dx=spot.x+.5-x,dz=spot.z+.5-z;
        String direction=BEARINGS[Math.floorMod((int)Math.round(Math.atan2(dz,dx)*4/Math.PI),8)];
        return String.format(Locale.ROOT,"%s. %.1f m %s%s.",at,Math.hypot(dx,dz),direction,vertical.isEmpty()?"":", "+vertical);
    }
}
