package dev.minecome.hud;

import dev.minecome.gameplay.GameplayAimReader.RenderSample;
import dev.minecome.terrain.GameplayMovement.AcceptedStep;

/** One optional wake while waiting for the first camera after a confirmed step.
 * The worker never applies a sample. Camera admission stays on the render thread. */
final class GameplayWalkReadback {
    private final Runnable post;
    private volatile boolean waiting;
    private boolean posted;
    private RenderSample before;
    private AcceptedStep step,spent;

    GameplayWalkReadback(Runnable post){this.post=post;}

    synchronized void begin(AcceptedStep accepted,RenderSample view,long now){
        if(waiting)end();
        if(accepted==null||accepted==spent||view==null||view.perspective()!=0||
                view.aim().observedAtNanos()>now||!Double.isFinite(accepted.dx())||!Double.isFinite(accepted.dz())||
                (accepted.dx()==0&&accepted.dz()==0)||now<accepted.at()||now-accepted.at()>=64_000_000L)return;
        step=accepted;
        before=view;
        waiting=true;
    }

    private boolean advanced(RenderSample sample,long now){
        if(sample==null||sample.perspective()!=0||now<step.at()||now-step.at()>=64_000_000L||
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
