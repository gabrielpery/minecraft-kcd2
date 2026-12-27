package dev.minecome.terrain;

import java.util.ArrayDeque;

/** Renewable authority, without a diagnostic play-duration limit. */
public final class GameplayMovementKeys {
    public static final long LEASE_NS=150_000_000L;
    private static final int DIRECTIONS=15,JUMP=64;
    private int raw,held;
    private final boolean tickJump;
    private final ArrayDeque<Boolean> jumpEdges=new ArrayDeque<>();
    private boolean sampledJump;
    // The HUD producer can deliver both edges before the next 20 Hz input
    // sample. Deliver a short tap once without extending a physical hold.
    private int pending,repeated,sampled,gap,lastDirections;
    private static int bit(int key){return switch(key){
        case 'W'->1;case 'S'->2;case 'A'->4;case 'D'->8;case 0x10->16;case 0x11->32;case 0x20->JUMP;default->0;
    };}
    private long until;private boolean neutral=true,closed;
    public GameplayMovementKeys(){this(false);}
    public GameplayMovementKeys(boolean tickJump){this.tickJump=tickJump;}
    public static boolean movement(int key){return bit(key)!=0;}
    public void authority(long now,boolean allowed){
        expire(now);
        if(!allowed||closed){suspend();return;}
        // The Play profile also gates physical re-entry per key on the host.
        // A modifier held through inventory cannot disarm unrelated directions.
        if(tickJump||raw==0)neutral=false;
        until=now+LEASE_NS;
    }
    public boolean event(int kind,int key,long now,boolean allowed){
        if(!movement(key)||(kind!=1&&kind!=2))throw new IllegalArgumentException("Not a movement edge");expire(now);
        int b=bit(key);
        if(kind==2){
            raw&=~b;
            if(tickJump&&b==JUMP&&(held&b)!=0)queueJump(false);
            held&=~b;
            if(raw==0&&allowed&&!closed&&now<until)neutral=false;
            return false;
        }
        if((raw&b)!=0)return false; // A repeat never reclaims an expired hold.
        raw|=b;
        if(!allowed||closed||neutral||now>=until)return false;
        held|=b;
        if(b==JUMP){if(tickJump)queueJump(true);}
        else{
            // Preserve one additional distinct press through a 20 Hz sample.
            // The fixed two-edge bound prevents a delayed queue of movement.
            if(tickJump)repeated|=pending&b&DIRECTIONS;
            pending|=b;
        }
        return true;
    }
    private void queueJump(boolean down){if(jumpEdges.size()>=8){suspend();return;}jumpEdges.addLast(down);}
    /** Vanilla reads one rising jump edge per client tick, including sub-frame native taps. */
    public void tick(long now){
        expire(now);
        // A held opposite key supersedes a released tap on the same axis.
        int cancelled=(((held&5)<<1)|((held&10)>>1))&~held;
        pending&=~cancelled;repeated&=~cancelled;
        gap=tickJump?pending&lastDirections:0;
        sampled=pending&~gap&~held;
        pending=(pending&gap)|repeated;
        repeated&=gap;
        lastDirections=effective()&DIRECTIONS;
        if(tickJump&&!jumpEdges.isEmpty())sampledJump=jumpEdges.removeFirst();
    }
    private int effective(){return (held|sampled)&~gap;}
    public void suspend(){held=pending=repeated=sampled=gap=lastDirections=0;jumpEdges.clear();sampledJump=false;neutral=true;until=0;}
    public void expire(long now){if((heldInput()||lastDirections!=0||!jumpEdges.isEmpty())&&(now>=until||now<until-LEASE_NS))suspend();}
    public boolean down(int key,long now){expire(now);return tickJump&&key==0x20?sampledJump:(effective()&bit(key))!=0;}
    public boolean neutral(long now){expire(now);return effective()==0&&!sampledJump;}
    /** Diagnostic only; observing a held edge must not renew or expire its lease. */
    boolean heldInput(){return held!=0||sampledJump||pending!=0||sampled!=0;}
    public void close(){closed=true;suspend();raw=0;}
}
