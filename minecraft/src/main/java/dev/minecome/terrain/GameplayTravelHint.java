package dev.minecome.terrain;

/** Client-thread feedback for sustained refusals. No key changes, control
 * leases, collisions or simulation state depend on this message. */
final class GameplayTravelHint {
    enum Reason {
        GROUND("Terrain edge. Wait or try another direction."),
        FULL("Terrain limit reached. Return to explored ground."),
        HEIGHT("Height limit. Descend or fly level."),
        SPEED("Speed limit. Slow down to continue.");
        final String text;
        Reason(String text){this.text=text;}
    }
    private Reason waiting;
    private int ticks;
    private long shown;
    private static final int WAIT_TICKS=9; // 400 ms from first refusal at 20 Hz
    void reset(){waiting=null;ticks=0;}
    void update(Reason reason){
        if(reason==null){reset();return;}
        if(waiting!=reason){waiting=reason;ticks=0;}
        if(ticks<WAIT_TICKS&&++ticks==WAIT_TICKS)shown++;
    }
    String text(){return ticks==WAIT_TICKS?waiting.text:null;}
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
