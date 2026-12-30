package dev.minecome.hud;

/**
 * Client-thread handoff after GameplayRespawn has matched a replacement
 * player to the server. During the handoff Minecraft may keep acknowledging
 * the input ring, but no held or queued action may drive the new player.
 */
final class HudRespawnPublication {
    enum State { ACTIVE, WAITING, EXPIRED }
    record Published(long epoch,long atNanos,long utcMs) {}

    private static final long LIVE=250_000_000L;
    // The native stream withdraws an image at 500 ms. Leave room for the
    // render callback. The client ACK and physical input limits never change.
    private static final long LIMIT=450_000_000L;
    private long epoch,begun,discardThroughUtc,maxWaitNanos;
    private boolean pending;
    private int waits,lateWaits,suppressed;

    void replaced(long next,long now){
        if(next<=epoch||pending)throw new IllegalArgumentException("Unexpected HUD respawn generation");
        epoch=next;begun=now;pending=true;
    }
    boolean pending(){return pending;}
    long epoch(){return epoch;}
    int waits(){return waits;}
    int lateWaits(){return lateWaits;}
    int suppressed(){return suppressed;}
    double maxWaitMs(){return maxWaitNanos/1e6;}

    State observe(Published frame,long lastPublication,long now){
        long age=now-lastPublication;
        if(age<0)return State.EXPIRED;
        if(!pending)return age<=LIVE?State.ACTIVE:State.EXPIRED;
        if(now-begun<0||now-begun>LIMIT||age>LIMIT)return State.EXPIRED;
        if(frame!=null&&frame.epoch()>=epoch){
            if(frame.epoch()!=epoch||frame.atNanos()-begun<0||lastPublication-frame.atNanos()<0||
                    frame.utcMs()<=0||age>LIVE)return State.EXPIRED;
            maxWaitNanos=Math.max(maxWaitNanos,frame.atNanos()-begun);
            discardThroughUtc=frame.utcMs();
            pending=false;
            return State.ACTIVE;
        }
        waits++;
        if(age>LIVE)lateWaits++;
        return State.WAITING;
    }
    boolean suppress(long capturedUtc){
        if(!pending&&capturedUtc>discardThroughUtc)return false;
        suppressed++;
        return true;
    }
}
