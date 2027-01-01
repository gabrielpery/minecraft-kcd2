package dev.minecome.terrain;

/** Client-thread feedback for sustained refusals. No key changes, control
 * leases, collisions or simulation state depend on this message. */
final class GameplayTravelHint {
    enum Reason {
        GROUND("Waiting for terrain..."),
        FULL("Terrain limit reached. Return to explored ground."),
        HEIGHT("Height limit. Descend or fly level."),
        SPEED("Speed limit. Slow down to continue.");
        final String text;
        Reason(String text){this.text=text;}
    }
    private static final int WAIT_TICKS=9; // 400 ms from first refusal at 20 Hz
    private static final int GROUND_HELP_TICKS=41, GROUND_HIDE_TICKS=81, GROUND_QUIET_TICKS=100;
    private Reason waiting;
    private int ticks,groundQuiet;
    private boolean recovering;
    private long shown;
    void reset(){waiting=null;ticks=groundQuiet=0;recovering=false;}
    void update(Reason reason){
        if(groundQuiet>0)groundQuiet--;
        // A single admitted step can precede another wait on the same seam.
        // Keep an existing cue across that step, never start one during it.
        if(reason==null&&waiting==Reason.GROUND&&ticks>=WAIT_TICKS&&!recovering){
            recovering=true;
            return;
        }
        recovering=false;
        if(waiting!=reason){
            if(waiting==Reason.GROUND&&ticks>=WAIT_TICKS)groundQuiet=GROUND_QUIET_TICKS;
            waiting=reason;
            ticks=0;
        }
        // Suppress nearby tile reminders. A real height, speed or capacity
        // limit still gets its own delay and stays visible until resolved.
        if(reason==null||reason==Reason.GROUND&&groundQuiet>0)return;
        int limit=reason==Reason.GROUND?GROUND_HIDE_TICKS:WAIT_TICKS;
        if(ticks<limit&&++ticks==WAIT_TICKS)shown++;
    }
    String text(){
        if(ticks<WAIT_TICKS)return null;
        if(waiting==Reason.GROUND){
            if(ticks>=GROUND_HIDE_TICKS)return null;
            if(ticks>=GROUND_HELP_TICKS)return "Terrain unavailable. Back up if stuck.";
        }
        return waiting.text;
    }
    long shown(){return shown;}
    static Reason glide(String refusal,boolean full){
        return switch(refusal){
            case "ceiling" -> Reason.HEIGHT;
            case "speed_cap" -> Reason.SPEED;
            case "unknown_terrain" -> full?Reason.FULL:Reason.GROUND;
            default -> null;
        };
    }
    static Reason refusal(GameplayBoundary.Controls requested,GameplayBoundary.Controls allowed,
                          boolean flying,double speed,boolean heightLimit,boolean full){
        if(allowed==requested)return null;
        boolean horizontal=(requested.forward()!=0&&(allowed==null||allowed.forward()==0))||
                (requested.side()!=0&&(allowed==null||allowed.side()==0));
        boolean climb=flying&&requested.vertical()>0&&(allowed==null||allowed.vertical()<=0);
        if(!horizontal&&!climb)return null;
        if(speed>(flying?.050001:.25))return Reason.SPEED;
        if(climb&&heightLimit)return Reason.HEIGHT;
        return full?Reason.FULL:Reason.GROUND;
    }
}
