package dev.minecome.gameplay;

import net.minecraft.block.BlockState;
import net.minecraft.block.PistonExtensionBlock;
import net.minecraft.block.entity.PistonBlockEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.WorldChunk;
import java.util.*;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;

/** Client-thread snapshot. Query each owned chunk once per frame and recheck
 * every loaded cell, including predictions that have not matched yet. Neither
 * the world nor a chunk can be retained between frames. */
final class GameplayRenderStates<W,C,S> {
    @FunctionalInterface interface Chunks<W,C> { C loaded(W world,int x,int z); }
    @FunctionalInterface interface Pushed<C,S> { S read(C chunk,BlockPos pos,S state); }
    private record Key(int x,int z){}
    private static final class Group<S> {
        final Key key;
        final ArrayList<Slot<S>> slots=new ArrayList<>();
        boolean loaded;
        Group(Key key){this.key=key;}
    }
    private static final class Slot<S> {
        final BlockPos pos;
        final String expected;
        S observed;
        boolean moving;
        Slot(GameplayBlocksLedger.Cell cell,String expected){
            pos=cell.pos();this.expected=expected;
        }
    }
    private final Chunks<W,C> chunks;
    private final BiFunction<C,BlockPos,S> lookup;
    private final Function<S,String> canonical;
    private final Predicate<S> moving;
    private final Pushed<C,S> pushed;
    private final IdentityHashMap<S,String> names=new IdentityHashMap<>();
    private final ArrayList<Group<S>> groups=new ArrayList<>();
    private long probes,reads,owned;
    private final HashMap<BlockPos,S> matches=new HashMap<>();
    private Map<GameplayBlocksLedger.Cell,String> revision;
    private Map<BlockPos,S> visible=Map.of();
    private boolean dirty;

    GameplayRenderStates(Chunks<W,C> chunks,BiFunction<C,BlockPos,S> lookup,Function<S,String> canonical){
        this(chunks,lookup,canonical,state->false,(chunk,pos,state)->null);
    }
    GameplayRenderStates(Chunks<W,C> chunks,BiFunction<C,BlockPos,S> lookup,Function<S,String> canonical,
                         Predicate<S> moving,Pushed<C,S> pushed){
        this.chunks=chunks;this.lookup=lookup;this.canonical=canonical;
        this.moving=moving;this.pushed=pushed;
    }
    // Yarn 1.21.1+build.3 WorldChunk.getBlockEntity(BlockPos) uses CHECK.
    // PistonBlock.move (381..431) gives the moving block and its entity
    // the same facing on both push and pull. getPushedBlock is the payload
    // used by PistonBlockEntityRenderer.render (13..42).
    static BlockState pushed(WorldChunk chunk,BlockPos pos,BlockState state){
        if(!(chunk.getBlockEntity(pos) instanceof PistonBlockEntity piston)||
           piston.isRemoved()||piston.getCachedState()!=state||!piston.getPos().equals(pos)||
           piston.getFacing()!=state.get(PistonExtensionBlock.FACING))return null;
        return piston.getPushedBlock();
    }
    long chunkProbes(){return probes;}
    long stateReads(){return reads;}
    long ownedSamples(){return owned;}
    String name(S state){
        if(names.size()>=2*GameplayBlocksLedger.EXPLORE_BLOCKS)names.clear();
        return names.computeIfAbsent(state,canonical);
    }
    Map<BlockPos,S> snapshot(Map<GameplayBlocksLedger.Cell,String> confirmed,W world){
        // Each server revision publishes a new immutable map. Client states
        // may change independently, including while a prediction is pending.
        if(confirmed!=revision){
            groups.clear();matches.clear();dirty=true;
            var index=new HashMap<Key,Group<S>>();
            for(var entry:confirmed.entrySet()){
                var cell=entry.getKey();
                var key=new Key(cell.x()>>4,cell.z()>>4);
                index.computeIfAbsent(key,Group::new).slots.add(new Slot<>(cell,entry.getValue()));
            }
            groups.addAll(index.values());
            revision=confirmed;
        }
        owned+=confirmed.size();
        probes+=groups.size();
        for(int i=0;i<groups.size();i++){
            var group=groups.get(i);
            var chunk=chunks.loaded(world,group.key.x(),group.key.z());
            // Clear exactly once on unload, including observed identities. A
            // returning chunk may use the same interned states as the old one.
            if(chunk==null&&!group.loaded)continue;
            group.loaded=chunk!=null;
            if(group.loaded)reads+=group.slots.size();
            for(int j=0;j<group.slots.size();j++){
                var slot=group.slots.get(j);
                var state=chunk==null?null:lookup.apply(chunk,slot.pos);
                if(state!=slot.observed)slot.moving=state!=null&&moving.test(state);
                else if(!slot.moving)continue;
                // A block entity may arrive, disappear or change independently
                // of the interned MOVING_PISTON state. Match its payload every
                // frame, but pass the actual state on to the entity renderer.
                var candidate=slot.moving?pushed.read(chunk,slot.pos,state):state;
                if(candidate!=null&&GameplayCane.agrees(name(candidate),slot.expected)){
                    if(matches.put(slot.pos,state)!=state)dirty=true;
                }else if(matches.remove(slot.pos)!=null)dirty=true;
                slot.observed=state;
            }
        }
        if(dirty){visible=Map.copyOf(matches);dirty=false;}
        return visible;
    }
}
