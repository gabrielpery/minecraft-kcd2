package dev.minecome.terrain;

import java.util.ArrayDeque;

/** Renewable authority, without a diagnostic play-duration limit. */
public final class GameplayMovementKeys {
    public static final long LEASE_NS=150_000_000L;
    private static final int DIRECTIONS=15,JUMP=64;
    private int raw,held;
    // Park only sampled levels, never queued presses or released taps.
    private int parked;
    private long parkedAt,parkedUntil;
    private boolean parkedFlying;
    private final boolean tickJump;
    private final ArrayDeque<Boolean> jumpEdges=new ArrayDeque<>();
    private boolean sampledJump;
    // The HUD producer can deliver both edges before the next 20 Hz input
    // sample. Deliver a short tap once without extending a physical hold.
    private int pending,second,sampled,gap,lastDirections;
    private static int opposite(int keys){return ((keys&5)<<1)|((keys&10)>>1);}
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
            raw&=~b;parked&=~b;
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
        else if(tickJump&&(b&DIRECTIONS)!=0)direction(b);
        else pending|=b;
        return true;
    }
    // Two ordered presses per axis. A tap in each direction between
    // ticks is distinct from actually holding both directions together.
    // If more arrive, retain only the newest pair. Diagonals stay parallel.
    private void direction(int b){
        int other=opposite(b),axis=b|other;
        if((held&other)!=0){pending|=b;second&=~axis;return;}
        int previous=((second&axis)!=0?second:pending)&axis;
        if(previous==0||previous==axis){
            pending=(pending&~axis)|b;second&=~axis;
        }else{
            pending=(pending&~axis)|previous;second=(second&~axis)|b;
        }
    }
    private void queueJump(boolean down){if(jumpEdges.size()>=8){suspend();return;}jumpEdges.addLast(down);}
    /** Vanilla reads one rising jump edge per client tick, including sub-frame native taps. */
    public void tick(long now){
        expire(now);
        // A held opposite key supersedes a released tap on the same axis.
        int cancelled=opposite(held)&~held;
        int promote=opposite(cancelled&pending)&second;
        pending=(pending&~cancelled)|promote;second&=~(cancelled|promote);
        int chords=(held&opposite(held))|(pending&opposite(pending));
        gap=tickJump?pending&lastDirections&~chords:0;
        sampled=pending&~gap&~held;
        // A repeated press needs a released tick first. Keep the next
        // press on that axis separate until the first has been sampled.
        int waiting=gap|opposite(gap);
        pending=gap|(second&~waiting);
        second&=waiting;
        lastDirections=effective()&DIRECTIONS;
        if(tickJump&&!jumpEdges.isEmpty())sampledJump=jumpEdges.removeFirst();
    }
    private int effective(){return (held|sampled)&~gap;}
    private void clearSample(){
        held=pending=second=sampled=gap=lastDirections=0;
        jumpEdges.clear();sampledJump=false;
    }
    /** Input is still connected but this tick lacks a current camera. Clear
     * vanilla output. A renewal cannot extend the original parked deadline. */
    void pauseView(long now,boolean flying){
        expire(now);
        if(parked==0&&tickJump&&!neutral&&!closed&&now<until&&now>=until-LEASE_NS){
            int levels=lastDirections;
            if(flying&&sampledJump&&jumpEdges.isEmpty())levels|=JUMP;
            // Shift and Ctrl can be held with an already sampled direction.
            if((held&levels)!=0||flying)levels|=16|32;
            parked=raw&held&levels&~(pending|second|gap);
            parkedAt=now;parkedUntil=until;parkedFlying=flying;
        }
        clearSample();
    }
    /** Called only on a fresh camera and matching live server observation. */
    int resumeView(long now,boolean ordinary,boolean flying){
        if(parked==0)return 0;
        expire(now);
        int resume=ordinary&&parkedFlying==flying&&!closed&&!neutral&&now<until?parked&raw:0;
        parked=0;held|=resume;
        if((resume&JUMP)!=0)sampledJump=true;
        return resume;
    }
    static boolean resumed(int mask,int key){return (mask&bit(key))!=0;}
    public void suspend(){clearSample();parked=0;neutral=true;until=0;}
    public void expire(long now){
        if(parked!=0&&(now>=parkedUntil||now<parkedAt))parked=0;
        if((heldInput()||lastDirections!=0||!jumpEdges.isEmpty())&&(now>=until||now<until-LEASE_NS))suspend();
    }
    public boolean down(int key,long now){expire(now);return tickJump&&key==0x20?sampledJump:(effective()&bit(key))!=0;}
    public boolean neutral(long now){expire(now);return effective()==0&&!sampledJump;}
    /** Diagnostic only; observing a held edge must not renew or expire its lease. */
    boolean heldInput(){return held!=0||sampledJump||pending!=0||sampled!=0;}
    // Unlike a menu change, a focus boundary consumes the old key-ups
    // in the host. The next generation starts from fresh physical downs.
    void forgetPhysicalState(){suspend();raw=0;}
    public void close(){closed=true;forgetPhysicalState();}
}
