package dev.minecome.gameplay;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.minecraft.block.Blocks;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.World;

/** SugarCaneBlock (Yarn 1.21.1+build.3) stores a growth counter, not a
 * different shape. Keep every actual age in the server ledger. The age
 * writes at randomTick 95/122 use flag 4, so a client's counter can lag. */
final class GameplayCane {
    static final String ID="minecraft:sugar_cane";
    private static final Set<String> STATES=IntStream.range(0,16)
            .mapToObj(n->ID+"[age="+n+"]").collect(Collectors.toUnmodifiableSet());
    private GameplayCane(){}
    static boolean isCane(String state){return state!=null&&STATES.contains(state);}
    static boolean samePlant(String a,String b){return isCane(a)&&isCane(b);}
    static boolean agrees(String actual,String expected){
        return actual!=null&&(actual.equals(expected)||samePlant(actual,expected));
    }

    // SugarCaneBlock.canPlaceAt 2..139 checks the lower stem, or a real
    // soil/sand block with horizontal water. Never read an absent neighbor
    // chunk, infer hydration from the host floor or adopt unowned water.
    static boolean support(World world,BlockPos pos,Map<GameplayBlocksLedger.Cell,String> cells){
        var below=pos.down();
        if(!GameplayChunks.loaded(world,below))return false;
        var base=world.getBlockState(below);
        var expected=cells.get(new GameplayBlocksLedger.Cell(below));
        if(expected==null)return false;
        if(base.isOf(Blocks.SUGAR_CANE))return isCane(expected);
        if(!GameplayBlocks.stateName(base).equals(expected))return false;
        boolean wet=false;
        for(var side:Direction.Type.HORIZONTAL){
            var next=below.offset(side);
            if(!GameplayChunks.loaded(world,next))return false;
            var held=cells.get(new GameplayBlocksLedger.Cell(next));
            if(held==null)continue;
            var state=world.getBlockState(next);
            if((state.getFluidState().isIn(FluidTags.WATER)||state.isOf(Blocks.FROSTED_ICE))&&
                    held.equals(GameplayBlocks.stateName(state)))wet=true;
        }
        return wet&&Blocks.SUGAR_CANE.getDefaultState().canPlaceAt(world,pos);
    }
}
