package dev.minecome.hud;

/** Play follows the render loop. Diagnostic and legacy streams retain their own cadence. */
final class GameplayCaptureCadence {
    static final int RENDER_FPS=60;
    static final int IDLE_POLL_LIMIT=3;
    // Inspected Yarn 1.21.1+build.3 GameOptions.method_42559 (4..14)
    // and MinecraftClient.render(Z)V (570..592): 260 bypasses the limiter.
    static int option(int fps){
        return switch(fps){
            case 0 -> 260;
            case 60,70,80,90,100,120 -> fps;
            default -> throw new IllegalArgumentException("Unsupported gameplay frame rate");
        };
    }
    private final boolean renderPaced;
    private long lastCaptureAt,lastCameraUtc;
    private boolean captured;
    private int idlePolls;

    GameplayCaptureCadence(){this(false);}
    GameplayCaptureCadence(boolean renderPaced){this.renderPaced=renderPaced;}
    boolean renderPaced(){return renderPaced;}
    int idlePolls(){return idlePolls;}

    // Vanilla recomputes the remaining time after every GLFW wake. Spend
    // only an existing wait. Preserve the 4 ms copy reserve for pooled
    // pixels. A mapped claim delegates the copy to the publisher.
    double firstWait(double remaining){
        return firstWait(remaining,false);
    }
    double firstWait(double remaining,boolean mapped){
        if(!renderPaced||!captured||idlePolls>=IDLE_POLL_LIMIT||!Double.isFinite(remaining)||remaining<(mapped ? .003 : .005))return remaining;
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
