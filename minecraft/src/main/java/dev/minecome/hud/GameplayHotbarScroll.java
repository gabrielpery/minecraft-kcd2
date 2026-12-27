package dev.minecome.hud;

/** Client-thread hotbar wheel accumulator, separate from the inventory pointer. */
final class GameplayHotbarScroll {
    private double remainder;
    private long events,steps,discarded;
    private int lastSlot=-1;
    int consume(int notches,boolean worldReady,boolean discrete,double sensitivity){
        if(!worldReady){reset();discarded++;return 0;}
        double amount=HudPointerState.wheel(notches,discrete,sensitivity);
        if(amount==0){reset();return 0;}
        // Yarn 1.21.1 Mouse.onMouseScroll drops the fractional residue on a
        // reversal. ReShade batches multiple physical detents into one frame.
        if(Math.signum(remainder)!=Math.signum(amount))reset();
        // scrollInHotbar takes the sign alone. Apply one step for each whole
        // detent, retaining the residue at sensitivities less than one.
        events++;remainder+=amount;
        int whole=(int)remainder;
        remainder-=whole;
        int limit=discrete?1:Math.abs(notches);
        int delta=Math.max(-limit,Math.min(limit,whole));
        steps+=Math.abs(delta);
        return delta;
    }
    void reset(){remainder=0;}
    void selected(int slot){lastSlot=slot;}
    com.google.gson.JsonObject evidence(){
        var j=new com.google.gson.JsonObject();
        j.addProperty("events",events);j.addProperty("steps",steps);
        j.addProperty("discarded",discarded);j.addProperty("last_slot",lastSlot);return j;
    }
}
