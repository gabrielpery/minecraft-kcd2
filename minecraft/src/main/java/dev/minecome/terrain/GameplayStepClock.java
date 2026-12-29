package dev.minecome.terrain;

/**
 * Change only the phase of the local client's ordinary 20 Hz tick.
 * One start from rest can take the imminent tick up to 25 ms early.
 * Give the entire lead back over at most four ticks of running time.
 * The sum of ticks plus the fractional remainder, less this lead, is
 * invariant. No second advance while repaying and no catch-up burst.
 */
public final class GameplayStepClock {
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
