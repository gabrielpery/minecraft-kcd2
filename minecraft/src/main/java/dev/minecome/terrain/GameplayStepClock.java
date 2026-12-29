package dev.minecome.terrain;

/**
 * Change only the phase of the local client's ordinary 20 Hz tick.
 * One start from rest can take the imminent tick up to 25 ms early.
 * Give the entire lead back over at most four ticks of running time.
 * The sum of ticks plus the fractional remainder, less this lead, is
 * invariant. No second advance while repaying and no catch-up burst.
 */
public final class GameplayStepClock {
    // The hidden client normally draws every 16.7 ms. Shorten just the
    // first input and readback waits. One edge gets at most 64 ms of
    // faster pacing per 300 ms, even on repeated or opposing taps.
    private static final long WINDOW=64_000_000L, COOLDOWN=300_000_000L;
    private long edge,quickFrames;
    private boolean seen,pending;
    void walking(long now){
        if(seen&&now-edge<COOLDOWN)return;
        edge=now;
        pending=seen=true;
    }
    void cancelFrames(){pending=false;}
    int frameLimit(int limit,long now){
        if(!pending||limit!=60)return limit;
        long elapsed=now-edge;
        if(elapsed<0||elapsed>=WINDOW){
            pending=false;
            return limit;
        }
        quickFrames++;
        return 120;
    }
    long quickFrames(){return quickFrames;}

    private float debt;
    private long advances;
    private double totalLead;
    public long advances(){return advances;}
    public double totalLeadMs(){return totalLead*50;}
    public boolean paying(){return debt>0;}
    public boolean eligible(int ticks,float fraction,float frame){
        return debt==0&&ticks==0&&fraction>=.5f&&fraction<1&&frame>0&&frame<1;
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
            return 1;
        }
        return budget;
    }
}
