package dev.minecome.hud;

import java.util.*;

/** Client-thread order/edge gate. Controls are never inferred from repeated snapshots. */
public final class HudInputGate {
    private long sequence;
    private boolean suspended;
    public boolean suspended(){return suspended;}
    private final boolean movement,blocks,chat;
    private final Set<Integer> keys=new HashSet<>(),buttons=new HashSet<>(),worldButtons=new HashSet<>(),editKeys=new HashSet<>();
    public HudInputGate(){this(false);}
    public HudInputGate(boolean movement){this(movement,false);}
    public HudInputGate(boolean movement,boolean blocks){this(movement,blocks,false);}
    public HudInputGate(boolean movement,boolean blocks,boolean chat){this.movement=movement;this.blocks=blocks;this.chat=chat;}
    public void apply(HudInputProtocol.Event event,long now) {
        HudInputProtocol.validateEvent(event,now,true,movement,blocks,chat);
        if(sequence==Long.MAX_VALUE || event.sequence()!=sequence+1)throw new IllegalArgumentException("Client input sequence gap/replay");
        if(event.kind()==HudInputProtocol.FOCUS){
            boolean pause=event.code()==0;
            if(pause==suspended)throw new IllegalArgumentException("Out of order focus change");
            // Never synthesize a release into a different screen or world.
            releaseAll();suspended=pause;sequence=event.sequence();return;
        }
        if(suspended)throw new IllegalArgumentException("Control while suspended");
        Set<Integer> down=event.kind()<=2?keys:event.kind()>=10?editKeys:event.kind()>=7?worldButtons:buttons;
        if(event.kind()==1 || event.kind()==4 || event.kind()==7 || event.kind()==10){if(!down.add(event.code())&&!(event.kind()==10&&GameplayChatInput.repeatableEditKey(event.code())))throw new IllegalArgumentException("Duplicate input down");}
        if(event.kind()==2 || event.kind()==5 || event.kind()==8 || event.kind()==11){if(!down.remove(event.code()))throw new IllegalArgumentException("Unmatched input up");}
        sequence=event.sequence();
    }
    public void releaseAll(){keys.clear();buttons.clear();worldButtons.clear();editKeys.clear();}
    public long sequence(){return sequence;}
    public int heldKeyCount(){return keys.size()+editKeys.size();}
    public int heldButtonCount(){return buttons.size()+worldButtons.size();}
    boolean waitingForConfirmRelease(long pressedAtNanos,long nowNanos){
        long elapsed=nowNanos-pressedAtNanos;
        return buttons.contains(0)&&elapsed>=0&&elapsed<250_000_000L;
    }
}
