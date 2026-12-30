package dev.minecome.gameplay;

/** Provenance for one real entity fire counter. This never schedules damage
 * or advances time. Every transition is observed on the server proxy. */
final class GameplayIgnition {
    private final String source;
    private final int initial;
    private int remaining;
    private boolean confirmed;

    private GameplayIgnition(String source,int ticks){
        this.source=source;initial=remaining=ticks;
    }
    static GameplayIgnition sword(long sequence,int level,int previous,int actual){
        if(sequence<1||sequence>10_000_000||level<1||level>2||actual!=80*level||actual<=previous)return null;
        return new GameplayIgnition("s"+sequence,actual);
    }
    static GameplayIgnition arrow(String projectile,int previous,int actual){
        if(projectile==null||!projectile.matches("[0-9a-f]{32}")||actual!=100||actual<=previous)return null;
        return new GameplayIgnition("a"+projectile,actual);
    }
    String source(){return source;}
    boolean pending(String projectile){return !confirmed&&source.equals("a"+projectile);}
    void confirm(String projectile){if(pending(projectile))confirmed=true;}
    boolean pendingSword(long sequence){return !confirmed&&source.equals("s"+sequence);}
    void confirmSword(long sequence){if(pendingSword(sequence))confirmed=true;}
    boolean current(int actual){return actual>0&&actual==remaining;}
    boolean due(int actual){
        // Even when its first immediate damage attempt succeeds, the
        // ignition itself is never a separate grant to the native host.
        return confirmed&&current(actual)&&actual<initial&&actual%20==0;
    }
    boolean observed(int after){
        // Water, expiry, fire immunity and unrelated counter changes all
        // terminate this exact provenance. Never extend a previous source.
        if(after<=0||after!=remaining-1)return false;
        remaining=after;
        return true;
    }
}
