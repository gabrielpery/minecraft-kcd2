package dev.minecome.hud;

/** Play follows the capped render loop. Diagnostic and legacy streams retain their own cadence. */
final class GameplayCaptureCadence {
    static final int RENDER_FPS=60;
    private final boolean renderPaced;
    private long lastCaptureAt,lastCameraUtc;
    private boolean captured,idlePollUsed;

    GameplayCaptureCadence(){this(false);}
    GameplayCaptureCadence(boolean renderPaced){this.renderPaced=renderPaced;}
    boolean renderPaced(){return renderPaced;}

    // Vanilla recomputes the remaining time after every GLFW wake. Spend
    // only an existing long wait, once per enqueued image, leaving at least
    // 4 ms of budget for the nonblocking poll and any ready buffer copy.
    double firstWait(double remaining){
        if(!renderPaced||!captured||idlePollUsed||!Double.isFinite(remaining)||remaining<.006)return remaining;
        idlePollUsed=true;
        return .002;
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
        idlePollUsed=false;
    }
}
