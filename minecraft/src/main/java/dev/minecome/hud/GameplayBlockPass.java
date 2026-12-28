package dev.minecome.hud;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import java.util.function.Predicate;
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
    private static final Direction[] FACES=Direction.values();
    private final BitSet submitted=new BitSet(),hidden=new BitSet();
    private final IdentityHashMap<S,BitSet> interior=new IdentityHashMap<>();
    private Predicate<S> solidRule;
    final IdentityHashMap<S,Boolean> cubes=new IdentityHashMap<>();
    int draws,culled,books;

    void begin(Map<BlockPos,S> states){begin(states,null,null);}
    void begin(Map<BlockPos,S> states,Predicate<S> solid,Predicate<S> faceOnly){
        if(states!=revision||solid!=solidRule){
            ordered=List.copyOf(states.entrySet());
            revision=states;solidRule=solid;
            interior.clear();
            if(solid!=null&&states.size()>=7)findInterior(states,solid);
        }
        // Never retain a light, visibility, model or draw decision. Resource
        // reloads can change the model even when the state map is identical.
        hidden.clear();
        for(var group:interior.entrySet())
            if(faceOnly.test(group.getKey()))hidden.or(group.getValue());
        submitted.clear();
        cubes.clear();
        draws=culled=books=0;
    }
    // Only immutable, matched state identities are indexed. An unload, a
    // broken neighbour or a speculative state mismatch rebuilds the set.
    private void findInterior(Map<BlockPos,S> states,Predicate<S> solid){
        var full=new IdentityHashMap<S,Boolean>();
        for(var state:states.values())full.computeIfAbsent(state,solid::test);
        var cursor=new BlockPos.Mutable();
        outer:for(int i=0;i<ordered.size();i++){
            var cell=ordered.get(i);
            if(!full.get(cell.getValue()))continue;
            for(var face:FACES){
                var side=states.get(cursor.set(cell.getKey()).move(face));
                if(side==null||!full.get(side))continue outer;
            }
            interior.computeIfAbsent(cell.getValue(),k->new BitSet()).set(i);
        }
    }
    int next(int from){return hidden.nextClearBit(from);}
    int enclosed(){return hidden.cardinality();}
    int size(){return ordered.size();}
    Map.Entry<BlockPos,S> entry(int index){return ordered.get(index);}
    boolean first(int index){
        if(submitted.get(index))return false;
        submitted.set(index);
        return true;
    }
    int unique(){return submitted.cardinality();}
}
