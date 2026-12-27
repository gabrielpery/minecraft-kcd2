package dev.minecome.gameplay;

import net.minecraft.util.math.BlockPos;
import java.util.*;
import java.util.function.BiFunction;
import java.util.function.Function;

/** Client-thread snapshot. Observe even hidden cells on every frame so a
 * returning chunk or corrected prediction can appear without a ledger edit.
 * The lookup returns null for an absent chunk. No world or chunk is retained. */
final class GameplayRenderStates<W,S> {
    private static final class Slot<S> {
        final BlockPos pos;
        final String expected;
        S observed;
        Slot(GameplayBlocksLedger.Cell cell,String expected){
            pos=new BlockPos(cell.x(),cell.y(),cell.z());this.expected=expected;
        }
    }
    private final BiFunction<W,BlockPos,S> lookup;
    private final Function<S,String> canonical;
    private final IdentityHashMap<S,String> names=new IdentityHashMap<>();
    private final ArrayList<Slot<S>> slots=new ArrayList<>();
    private final HashMap<BlockPos,S> matches=new HashMap<>();
    private Map<GameplayBlocksLedger.Cell,String> revision;
    private Map<BlockPos,S> visible=Map.of();
    private boolean dirty;

    GameplayRenderStates(BiFunction<W,BlockPos,S> lookup,Function<S,String> canonical){
        this.lookup=lookup;this.canonical=canonical;
    }
    String name(S state){
        if(names.size()>=2*GameplayBlocksLedger.MAX_BLOCKS)names.clear();
        return names.computeIfAbsent(state,canonical);
    }
    Map<BlockPos,S> snapshot(Map<GameplayBlocksLedger.Cell,String> confirmed,W world){
        // Each server revision publishes a new immutable map. Client states
        // may change independently, including while a prediction is pending.
        if(confirmed!=revision){
            slots.clear();matches.clear();dirty=true;
            for(var entry:confirmed.entrySet())slots.add(new Slot<>(entry.getKey(),entry.getValue()));
            revision=confirmed;
        }
        for(int i=0;i<slots.size();i++){
            var slot=slots.get(i);
            var state=lookup.apply(world,slot.pos);
            if(state==slot.observed)continue;
            if(state!=null&&slot.expected.equals(name(state))){
                matches.put(slot.pos,state);dirty=true;
            }else if(matches.remove(slot.pos)!=null)dirty=true;
            slot.observed=state;
        }
        if(dirty){visible=Map.copyOf(matches);dirty=false;}
        return visible;
    }
}
