package dev.minecome.hud;

import net.minecraft.util.math.BlockPos;
import java.util.BitSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Scratch owned by one render session. The map is an immutable
 * GameplayRenderStates snapshot. An index identifies a block, not a
 * model type: several positions can use the same baked model. */
final class GameplayBlockPass<S> {
    private Map<BlockPos,S> revision;
    private List<Map.Entry<BlockPos,S>> ordered=List.of();
    private final BitSet submitted=new BitSet();
    final IdentityHashMap<S,Boolean> cubes=new IdentityHashMap<>();
    int draws,culled,books;

    void begin(Map<BlockPos,S> states){
        if(states!=revision){
            ordered=List.copyOf(states.entrySet());
            revision=states;
        }
        // Never retain a light, visibility, model or draw decision. Resource
        // reloads can change the model even when the state map is identical.
        submitted.clear();
        cubes.clear();
        draws=culled=books=0;
    }
    int size(){return ordered.size();}
    Map.Entry<BlockPos,S> entry(int index){return ordered.get(index);}
    boolean first(int index){
        if(submitted.get(index))return false;
        submitted.set(index);
        return true;
    }
    int unique(){return submitted.cardinality();}
}
