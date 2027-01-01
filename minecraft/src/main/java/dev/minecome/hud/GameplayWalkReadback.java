package dev.minecome.hud;

import dev.minecome.gameplay.GameplayAimReader.RenderSample;
import dev.minecome.terrain.GameplayMovement.AcceptedStep;

/** One optional wake while waiting for the first camera after a confirmed step.
 * The worker never applies a sample. Camera admission stays on the render thread. */
final class GameplayWalkReadback {
    private final Runnable post;
    private volatile boolean waiting;
    private boolean posted;
    static final long LATE_LIMIT=120_000_000L;
    private long maxAge;
    private double advance;
    private RenderSample before;
    private AcceptedStep step,spent;

    GameplayWalkReadback(Runnable post){this.post=post;}

    // One actual, new camera may also arrive after the short frame
    // burst on a slow host. At 60 Hz require a pre-step baseline and
    // never accelerate the intervening frames or prolong the burst.
    synchronized void begin(AcceptedStep accepted,RenderSample view,long now,int hz){
        if(waiting)end();
        if(accepted==null||accepted==spent||view==null||view.perspective()!=0||
                view.aim().observedAtNanos()>now||!Double.isFinite(accepted.dx())||!Double.isFinite(accepted.dz())||
                (accepted.dx()==0&&accepted.dz()==0)||now<accepted.at())return;
        if(hz==60){
            if(view.aim().capturedUtcMs()>accepted.utc())return;
            maxAge=LATE_LIMIT;
        }else if(hz==120)maxAge=64_000_000L;
        else return;
        if(now-accepted.at()>=maxAge)return;
        advance=1.0/hz-.001;
        step=accepted;
        before=view;
        waiting=true;
    }

    private boolean advanced(RenderSample sample,long now){
        if(sample==null||sample.perspective()!=0||now<step.at()||now-step.at()>=maxAge||
                sample.aim().observedAtNanos()>now||sample.aim().observedAtNanos()<=before.aim().observedAtNanos()||
                sample.aim().observedAtNanos()<step.at()||sample.aim().capturedUtcMs()<step.utc())return false;
        var from=before.view().origin();
        var to=sample.view().origin();
        double projection=(to.x-from.x)*step.dx()+(to.z-from.z)*step.dz();
        return Double.isFinite(projection)&&projection>.005*Math.hypot(step.dx(),step.dz());
    }

    void arrived(RenderSample sample){
        if(waiting)signal(sample,System.nanoTime());
    }

    synchronized void signal(RenderSample sample,long now){
        if(waiting&&!posted&&advanced(sample,now)){
            posted=true;
            post.run();
        }
    }

    boolean waiting(){return waiting;}
    // Only the render thread sets or reads the deadline reduction.
    double advance(){return advance;}

    // Recheck the latest valid sample even if it arrived between drawing
    // the frame and arming the wait. Do not count an old event as motion.
    synchronized boolean claim(RenderSample latest,long now){
        if(!waiting||!advanced(latest,now))return false;
        spent=step;
        end();
        return true;
    }

    synchronized void end(){
        waiting=posted=false;
        before=null;
        step=null;
    }
}
