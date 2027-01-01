package dev.minecome.terrain;

/**
 * Change only the phase of the local client's ordinary 20 Hz tick.
 * One start from rest can take the imminent tick up to 43.75 ms early.
 * Give the entire lead back over at most seven ticks of running time.
 * The sum of ticks plus the fractional remainder, less this lead, is
 * invariant. No second advance while repaying and no catch-up burst.
 */
public final class GameplayStepClock {
    // Keep at least 1/8 tick between the last vanilla tick and the first
    // accepted walk tick. At 1/8 repayment the maximum lead clears in 350 ms.
    public static final float START_FRACTION=.125f;
    // One very short hidden frame on a new edge. If it arrived just
    // after a vanilla tick, cover the rest of the minimum 1/8 tick in
    // two slices. Keep the same eight-frame budget, then return to 60.
    private static final long INITIAL=6_250_000L, WINDOW=64_000_000L, COOLDOWN=300_000_000L;
    /** A single wake hint for a wait that is already in progress. The
     * producer only rings the bell. The render thread rechecks the input.
     * Disarming synchronizes with a concurrent post before GLFW teardown. */
    public static final class FrameWake implements Runnable {
        private final Runnable post;
        private boolean waiting;
        private volatile boolean hinted;
        public FrameWake(Runnable post){this.post=post;}
        public synchronized void begin(){hinted=false;waiting=true;}
        public synchronized void end(){waiting=false;hinted=false;}
        @Override public synchronized void run(){
            if(!waiting||hinted)return;
            hinted=true;
            post.run();
        }
        public boolean claim(){
            if(!hinted)return false;
            synchronized(this){
                if(!hinted)return false;
                waiting=hinted=false;
                return true;
            }
        }
    }
    private long edge,quickFrames;
    private int frames;
    private boolean seen,pending;
    boolean walking(long now){
        if(seen&&now-edge<COOLDOWN)return false;
        edge=now;
        frames=0;
        pending=seen=true;
        return true;
    }
    void cancelFrames(){pending=false;}
    int frameLimit(int limit,long now){
        if(!pending||limit!=60)return limit;
        long elapsed=now-edge;
        if(elapsed<0||elapsed>=WINDOW||frames>=8){
            pending=false;
            return limit;
        }
        quickFrames++;
        frames++;
        if(elapsed<INITIAL&&frames<=3)return frames==1?1000:360;
        return 120;
    }
    long quickFrames(){return quickFrames;}

    private float debt;
    private long advances;
    private double totalLead,maxLead;
    public long advances(){return advances;}
    public double totalLeadMs(){return totalLead*50;}
    public double maxLeadMs(){return maxLead*50;}
    public boolean paying(){return debt>0;}
    public boolean eligible(int ticks,float fraction,float frame){
        return debt==0&&ticks==0&&fraction>=START_FRACTION&&fraction<1&&frame>0&&frame<1;
    }

    /** Return the total tick budget, including the renderer's partial tick. */
    public double adjust(int ticks,float fraction,float frame,boolean start){
        double budget=ticks+(double)fraction;
        if(ticks<0||!(fraction>=0&&fraction<1&&frame>0&&Float.isFinite(frame)))return budget;
        if(debt>0){
            // Never make time run backwards, even with a sub-millisecond frame.
            float pay=(float)Math.min(Math.min(frame*.125f,debt),budget);
            debt-=pay;
            return budget-pay;
        }
        if(start&&eligible(ticks,fraction,frame)){
            debt=1-fraction;
            advances++;totalLead+=debt;
            maxLead=Math.max(maxLead,debt);
            return 1;
        }
        return budget;
    }
}
