package dev.minecome.gameplay;

import dev.minecome.terrain.GroundSurface;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.PistonBlock;
import net.minecraft.block.PistonHeadBlock;
import net.minecraft.block.PistonExtensionBlock;
import net.minecraft.block.entity.PistonBlockEntity;
import net.minecraft.block.enums.PistonType;
import net.minecraft.block.piston.PistonHandler;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import dev.minecome.gameplay.GameplayBlocksLedger.Cell;

/** One event on the integrated server. The only positions it can acquire
 * are the piston head and the destinations from vanilla's actual move list.
 * Nothing here writes a block, ticks a piston or synthesizes a drop. */
final class GameplayPistons {
    private GameplayPistons(){}
    private static final BlockState EMPTY=Blocks.AIR.getDefaultState();

    /** Yarn 1.21.1+build.3 PistonBlock.move (381..431, 440..579)
     * and onSyncedBlockEvent (202..285) create MOVING_PISTON cells.
     * Its block entity saves the held state until tick settles it.
     * Never accept a moving cell by position or direction alone. */
    static BlockState payload(ServerWorld world,BlockPos position,BlockState actual){
        if(!actual.isOf(Blocks.MOVING_PISTON))return actual;
        if(!(world.getBlockEntity(position) instanceof PistonBlockEntity piston)||
            piston.getWorld()!=world||piston.isRemoved()||!position.equals(piston.getPos())||
            piston.getCachedState()!=actual||actual.get(PistonExtensionBlock.FACING)!=piston.getFacing())return null;
        var held=piston.getPushedBlock();
        if(held==null||held.isAir()||held.hasBlockEntity())return null;
        boolean head=held.isOf(Blocks.PISTON_HEAD),base=held.getBlock() instanceof PistonBlock;
        if(piston.isSource()!=(head||base))return null;
        if(head&&(!piston.isExtending()||held.get(PistonHeadBlock.SHORT)||
            held.get(PistonHeadBlock.FACING)!=piston.getFacing()||
            held.get(PistonHeadBlock.TYPE)!=actual.get(PistonExtensionBlock.TYPE)))return null;
        if(base&&(piston.isExtending()||held.get(PistonBlock.EXTENDED)||
            held.get(PistonBlock.FACING)!=piston.getFacing()||
            held.isOf(Blocks.STICKY_PISTON)!=(actual.get(PistonExtensionBlock.TYPE)==PistonType.STICKY)))return null;
        return head||base||cargo(held)?held:null;
    }

    // Ship ordinary building materials first. Redstone and neighbor-sensitive
    // components can change state in flight; no containers or paired cells.
    private static boolean cargo(BlockState state){
        // Yarn 1.21.1+build.3 PistonBlockEntity.tick (122..160) clears WATERLOGGED.
        // Do not silently transfer or destroy a separately owned source.
        if(state.hasBlockEntity()||!state.getFluidState().isEmpty())return false;
        String id=net.minecraft.registry.Registries.BLOCK.getId(state.getBlock()).toString();
        return GameplayBlocksPalette.materialIds().contains(id)&&
            GameplayBlocksPalette.supportsState(GameplayBlocks.stateName(state));
    }

    static final class Move {
        final ServerWorld world;
        final BlockPos base;
        final Direction face;
        final boolean extend;
        final Map<Cell,String> owned;
        final GroundSurface terrain;
        final Predicate<BlockPos> reserved;
        final Map<BlockPos,BlockState> after=new HashMap<>();
        int pushed;
        boolean walked;
        Move(ServerWorld world,BlockPos base,BlockState state,boolean extend,Map<Cell,String> owned,
             GroundSurface terrain,Predicate<BlockPos> reserved){
            this.world=world;this.base=base;this.extend=extend;this.owned=owned;this.terrain=terrain;
            this.reserved=reserved;face=state.get(PistonBlock.FACING);
            after.put(base,state.with(PistonBlock.EXTENDED,extend));
            var head=Blocks.PISTON_HEAD.getDefaultState().with(PistonHeadBlock.FACING,face)
                .with(PistonHeadBlock.TYPE,state.isOf(Blocks.STICKY_PISTON)?PistonType.STICKY:PistonType.DEFAULT);
            after.put(base.offset(face),extend?head:EMPTY);
        }
        private boolean matches(BlockPos pos,BlockState actual){
            var expected=owned.get(new Cell(pos));
            return actual!=null&&(actual.isAir()?expected==null:
                expected!=null&&expected.equals(GameplayBlocks.stateName(actual)));
        }
        private boolean available(BlockPos pos){
            return GameplayChunks.loaded(world,pos)&&GameplayBlocksLedger.aboveFloor(terrain,new Cell(pos))&&!reserved.test(pos);
        }
        boolean allowed(BlockState state,int type,int data,boolean room){
            if(type<0||type>2||data!=face.getId()||extend==state.get(PistonBlock.EXTENDED)||
                !matches(base,state)||reserved.test(base))return false;
            var head=base.offset(face);
            if(extend)return room&&available(head);
            if(!GameplayChunks.loaded(world,head)||reserved.test(head))return false;
            var held=payload(world,head,world.getBlockState(head));
            var link=GameplayPistonParts.link(owned.get(new Cell(base)));
            if(link==null||!matches(head,held)||!link.other().equals(owned.get(new Cell(head))))return false;
            // A short sticky pulse can finish another moving cell in front
            // of the head without entering move(). It must be ours too.
            if(state.isOf(Blocks.STICKY_PISTON)){
                var next=head.offset(face);
                if(!GameplayChunks.loaded(world,next))return false;
                var actual=world.getBlockState(next);
                if(actual.isOf(Blocks.MOVING_PISTON)&&!matches(next,payload(world,next,actual)))return false;
            }
            return true;
        }

        /** Called immediately after the original handler succeeds and before
         * vanilla writes its list. A sticky pull has already removed its own
         * head at this point. Validate all sources first for overlapping runs. */
        boolean path(PistonHandler handler){
            if(walked||handler.getMovedBlocks().size()>12||!handler.getBrokenBlocks().isEmpty())return false;
            var sources=new HashSet<BlockPos>();
            var changes=new HashMap<BlockPos,BlockState>();
            for(var from:handler.getMovedBlocks()){
                if(!GameplayChunks.loaded(world,from)||reserved.test(from)||from.equals(base)||!sources.add(from))return false;
                var held=world.getBlockState(from);
                if(!matches(from,held)||!cargo(held))return false;
                changes.put(from,EMPTY);
            }
            var step=extend?face:face.getOpposite();
            var head=base.offset(face);
            for(var from:sources){
                var to=from.offset(step);
                if(!available(to)||to.equals(base)||extend&&to.equals(head))return false;
                if(!sources.contains(to)){
                    var dest=world.getBlockState(to);
                    if(!dest.isAir()||!to.equals(head)&&!matches(to,dest))return false;
                }
                changes.put(to,world.getBlockState(from));
            }
            if(extend&&!sources.contains(head)&&(!world.getBlockState(head).isAir()||owned.containsKey(new Cell(head))))return false;
            // The extending head takes the first cargo cell. On a pull
            // the cargo takes the former head cell, even with a slime chain.
            if(extend)changes.remove(head);
            after.putAll(changes);pushed=sources.size();walked=true;return true;
        }
        void commit(){
            if(extend&&!walked)throw new IllegalStateException("Piston move path not observed");
            for(var change:after.entrySet()){
                var pos=change.getKey();
                var held=payload(world,pos,world.getBlockState(pos));
                if(held!=change.getValue())throw new IllegalStateException("Piston result was not the admitted cargo at "+pos);
            }
            for(var change:after.entrySet()){
                var key=new Cell(change.getKey());
                if(change.getValue().isAir())owned.remove(key);
                else owned.put(key,GameplayBlocks.stateName(change.getValue()));
            }
        }
    }
}
