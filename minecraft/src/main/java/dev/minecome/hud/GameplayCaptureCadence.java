package dev.minecome.hud;

/** Play follows the capped render loop. Diagnostic and legacy streams retain their own cadence. */
final class GameplayCaptureCadence {
    static final int RENDER_FPS=60;
    static final int IDLE_POLL_LIMIT=3;
    private final boolean renderPaced;
    private long lastCaptureAt,lastCameraUtc;
    private boolean captured;
    private int idlePolls;

    GameplayCaptureCadence(){this(false);}
    GameplayCaptureCadence(boolean renderPaced){this.renderPaced=renderPaced;}
    boolean renderPaced(){return renderPaced;}
    int idlePolls(){return idlePolls;}

    // Vanilla recomputes the remaining time after every GLFW wake. Spend
    // only an existing wait. Allow two retries for a busy GPU while
    // reserving at least 4 ms for copying a ready buffer.
    double firstWait(double remaining){
        if(!renderPaced||!captured||idlePolls>=IDLE_POLL_LIMIT||!Double.isFinite(remaining)||remaining<.005)return remaining;
        idlePolls++;
        return .001;
    }

    boolean ready(long nanos,long verifiedCameraUtc){
        if(!captured)return true;
        // Each Play render already has one callback. A second timer near
        // 16.67 ms would skip alternate frames on ordinary clock jitter.
        // Items, animation and hands can all change between camera samples.
        if(renderPaced)return nanos>lastCaptureAt;
        if(nanos<lastCaptureAt)return false;
        long interval=verifiedCameraUtc>0&&verifiedCameraUtc>lastCameraUtc?25_000_000L:50_000_000L;
        return nanos-lastCaptureAt>=interval;
    }
    /** Call only when a real GPU readback was enqueued; a busy PBO does not consume the opportunity. */
    void captured(long nanos,long verifiedCameraUtc){
        lastCaptureAt=nanos;lastCameraUtc=Math.max(lastCameraUtc,verifiedCameraUtc);captured=true;
        idlePolls=0;
    }
}
