package dev.minecome.hud;

import com.google.gson.JsonObject;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Read the actual guest world colour and depth, excluding the HUD and hands. */
final class GameplayLavaPixels {
    private GameplayLavaPixels(){}
    static int measure(HudReadback.Completed frame,JsonObject image){
        var bytes=frame.layersBottomUp();var raw=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int w=frame.width(),h=frame.height(),plane=HudPixels.byteSize(w,h),visible=0,orange=0;
        for(int i=0;i<plane;i+=4){
            float depth=raw.getFloat(2*plane+i);
            if(!Float.isFinite(depth)||depth<0||depth>1)throw new IllegalStateException("Invalid basin depth");
            int pixel=plane+i;
            if((bytes[pixel+3]&255)<=8||depth<=0||depth>=1)continue;
            visible++;
            // Only the centre of the world layer. The hotbar and the
            // first-person bucket must never count as the source.
            if(Math.abs(i/4%w-w/2)>w/12||Math.abs(i/4/w-h/2)>h/12)continue;
            int r=bytes[pixel]&255,g=bytes[pixel+1]&255,b=bytes[pixel+2]&255;
            if(r>=64&&g>=16&&r>=g&&g>b+8&&r>=b*2)orange++;
        }
        if(visible<100)throw new IllegalStateException("Insufficient visible geometry in lava capture");
        image.addProperty("world_with_depth_pixels",visible);image.addProperty("depth_finite_unit_range",true);
        image.addProperty("basin_orange_pixels",orange);
        return orange;
    }
}
