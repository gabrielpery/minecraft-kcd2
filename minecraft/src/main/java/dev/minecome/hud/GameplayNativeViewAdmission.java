package dev.minecome.hud;

import dev.minecome.gameplay.GameplayAimReader.RenderSample;
import net.minecraft.util.math.Vec3d;
import com.google.gson.JsonObject;
import java.util.function.Consumer;

/** Client-thread admission and one immutable native observation per rendered frame. */
final class GameplayNativeViewAdmission {
    private RenderSample current,frame;
    private boolean frameOpen;
    private final long[] originalAge=new long[251],drawAge=new long[251];
    private long draws,echoes;
    private long directionUtc;
    long directionUtc(){return directionUtc;}

    // This path is downstream of frame() admission. It changes only the
    // world draw axes. Never feed the result back into gameplay or extend
    // the original sample's position, perspective, FOV or targeting lease.
    GameplayWorldRenderer.View drawingView(RenderSample sample,HudInputProtocol.Orientation axes,long utc){
        var view=sample.view();
        long original=sample.aim().capturedUtcMs();
        if(original>utc||utc-original>250)return view;
        directionUtc=original;
        draws++;originalAge[(int)(utc-original)]++;
        if(axes==null||!axes.fresh(utc)||axes.capturedUtcMs()<=original){
            drawAge[(int)(utc-original)]++;
            return view;
        }
        var forward=new Vec3d(axes.fx(),axes.fz(),-axes.fy()).normalize();
        var up=new Vec3d(axes.ux(),axes.uz(),-axes.uy());
        up=up.subtract(forward.multiply(up.dotProduct(forward))).normalize();
        directionUtc=axes.capturedUtcMs();
        echoes++;drawAge[(int)(utc-axes.capturedUtcMs())]++;
        return new GameplayWorldRenderer.View(view.origin(),forward,up,view.verticalFovRadians());
    }
    private int percentile(long[] ages,int p){
        long count=0;
        for(int i=0;i<ages.length;i++)if((count+=ages[i])*100>=draws*p)return i;
        return 0;
    }
    JsonObject drawTiming(){
        var result=new JsonObject();
        result.addProperty("draws",draws);result.addProperty("presentation_axes",echoes);
        result.addProperty("original_p50_ms",percentile(originalAge,50));result.addProperty("original_p95_ms",percentile(originalAge,95));
        result.addProperty("draw_p50_ms",percentile(drawAge,50));result.addProperty("draw_p95_ms",percentile(drawAge,95));
        return result;
    }

    RenderSample admit(RenderSample candidate,long utc,long nanos,Consumer<RenderSample> apply) {
        if(frameOpen)throw new IllegalStateException("Native view changed inside a rendered frame");
        var next=fresh(candidate,utc,nanos);
        // Apply perspective and targeting together before publishing the sample.
        // A failed client-side application must not publish a partially applied view.
        apply.accept(next);current=next;return next;
    }
    void beginFrame(RenderSample candidate,long utc,long nanos,Consumer<RenderSample> apply) {
        frame=admit(candidate,utc,nanos,apply);frameOpen=true;
    }
    RenderSample current(){return current;}
    RenderSample frame(long utc,long nanos){return frameOpen?fresh(frame,utc,nanos):null;}
    void endFrame(){frame=null;frameOpen=false;directionUtc=0;}
    private static RenderSample fresh(RenderSample sample,long utc,long nanos){
        return sample!=null&&sample.aim().fresh(utc,nanos)?sample:null;
    }
}
