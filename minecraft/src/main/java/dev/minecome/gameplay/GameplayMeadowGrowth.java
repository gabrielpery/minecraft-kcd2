package dev.minecome.gameplay;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.gen.feature.Feature;
import net.minecraft.world.gen.feature.PlacedFeature;
import net.minecraft.world.gen.placementmodifier.BlockFilterPlacementModifier;

import java.util.Map;
import java.util.function.BooleanSupplier;

import static dev.minecome.gameplay.GameplayBlocks.stateName;

/** Only the integrated server writes these cells. The controller publishes
 * a single immutable snapshot after all the attempts in one growth call. */
final class GameplayMeadowGrowth {
    private final Map<GameplayBlocksLedger.Cell,String> cells;
    private final GameplayBlocksLedger ledger;
    int grown,doubled;
    boolean changed;

    GameplayMeadowGrowth(Map<GameplayBlocksLedger.Cell,String> cells,GameplayBlocksLedger ledger){
        this.cells=cells;
        this.ledger=ledger;
    }
    private static GameplayBlocksLedger.Cell cell(BlockPos p){return new GameplayBlocksLedger.Cell(p);}
    private boolean space(ServerWorld world,BlockPos p){
        return GameplayBlocksLedger.aboveFloor(ledger.surface,cell(p))&&!cells.containsKey(cell(p))&&
                GameplayChunks.loaded(world,p)&&world.getBlockState(p).isOf(Blocks.AIR);
    }
    // SimpleBlockFeature.generate 29..97 places exactly at the given
    // origin, with one upper position only for a TallPlantBlock. In the
    // pinned flat world, grass_bonemeal and the inner plains flower
    // feature use the simple-block provider plus an air predicate.
    boolean seed(ServerWorld world,BlockPos pos,PlacedFeature feature,BooleanSupplier original){
        if(feature.feature().value().feature()!=Feature.SIMPLE_BLOCK||
                feature.placementModifiers().stream().anyMatch(p->!(p instanceof BlockFilterPlacementModifier))||
                !GameplayCrops.GRASS.equals(cells.get(cell(pos.down())))||!space(world,pos)||
                !world.getBlockState(pos.down()).isOf(Blocks.GRASS_BLOCK)||!space(world,pos.up()))return false;
        if(!original.getAsBoolean())return false;
        var state=stateName(world.getBlockState(pos));
        if(!GameplayMeadow.supported(state))throw new IllegalStateException("Unexpected grass feature result "+state);
        if(GameplayMeadow.mate(state)!=null)admitPair(world,pos,state);
        else cells.put(cell(pos),state);
        grown++;
        changed=true;
        return true;
    }
    void raise(ServerWorld world,BlockPos pos,BlockState lower,Runnable original){
        var before=cells.get(cell(pos));
        var expected=GameplayMeadow.upgrade(before);
        if(expected==null||!expected.equals(stateName(lower))||!cells.containsKey(cell(pos.down()))||
                !space(world,pos.up())||!before.equals(stateName(world.getBlockState(pos))))return;
        original.run();
        admitPair(world,pos,expected);
        doubled++;
        changed=true;
    }
    private void admitPair(ServerWorld world,BlockPos pos,String lower){
        var upper=GameplayMeadow.mate(lower);
        if(!GameplayMeadow.lower(lower)||!lower.equals(stateName(world.getBlockState(pos)))||
                !upper.equals(stateName(world.getBlockState(pos.up()))))
            throw new IllegalStateException("Incomplete tall plant after growth");
        cells.put(cell(pos),lower);
        cells.put(cell(pos.up()),upper);
    }
}
