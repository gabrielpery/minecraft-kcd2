package dev.minecome.gameplay;

import dev.minecome.terrain.GroundSurface;
import java.util.Map;
import net.minecraft.block.BedBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.entity.BedBlockEntity;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.enums.BedPart;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.World;

/** Admission for the two physical cells written by one vanilla BedItem. */
final class GameplayBedAccess {
    private GameplayBedAccess(){}
    private static GameplayBlocksLedger.Cell cell(BlockPos p){return new GameplayBlocksLedger.Cell(p);}
    static boolean entity(World world,BlockPos pos,BlockState state,BlockEntity entity){
        return state.getBlock() instanceof BedBlock bed&&entity instanceof BedBlockEntity part&&
                !part.isRemoved()&&part.getWorld()==world&&part.getPos().equals(pos)&&
                part.getCachedState()==state&&part.getColor()==bed.getColor();
    }

    static void checkUse(PlayerEntity player,BlockPos clicked,String state){
        var mate=GameplayBeds.other(clicked,state);
        var p=player.getPos();
        if(!GameplayBeds.inReach(clicked,p.x,p.y,p.z)&&!GameplayBeds.inReach(mate,p.x,p.y,p.z))
            throw new IllegalArgumentException("bed_too_far");
        // ServerPlayerEntity.isBedObstructed (1..25) calls
        // PlayerEntity.doesNotSuffocate (1..16) above each part.
        var world=player.getWorld();
        for(var air:new BlockPos[]{clicked.up(),mate.up()}){
            if(!GameplayChunks.loaded(world,air))throw new IllegalArgumentException("bed_not_loaded");
            if(world.getBlockState(air).shouldSuffocate(world,air))
                throw new IllegalArgumentException("bed_obstructed");
        }
    }

    // Yarn 1.21.1+build.3 BedBlock.getPlacementState (0..66) checks
    // replaceability, not ownership. onPlaced (18..54) writes HEAD
    // directly. Never replace water, decorations or an unrelated block.
    static void checkPlacement(PlayerEntity player,BlockPos foot,BlockState state,
                               GroundSurface surface,Map<GameplayBlocksLedger.Cell,String> owned){
        World world=player.getWorld();
        var stack=player.getMainHandStack();
        if(state.get(BedBlock.PART)!=BedPart.FOOT||state.get(BedBlock.OCCUPIED)||
                stack.get(DataComponentTypes.BLOCK_STATE)!=null||stack.get(DataComponentTypes.BLOCK_ENTITY_DATA)!=null)
            throw new IllegalArgumentException("invalid_bed_override");
        BlockPos head=foot.offset(state.get(BedBlock.FACING));
        for(var pos:new BlockPos[]{foot,head}){
            if(!GameplayBlocksLedger.aboveFloor(surface,cell(pos))||!GameplayChunks.loaded(world,pos))
                throw new IllegalArgumentException("outside_build_coverage_or_reach");
            if(owned.containsKey(cell(pos))||!world.getBlockState(pos).isAir())
                throw new IllegalArgumentException("bed_space_blocked");
            int base=GameplayBlocksLedger.surfaceBaseY(surface.heightAt(pos.getX()+.5,pos.getZ()+.5));
            if(pos.getY()!=base){
                var below=pos.down();
                if(!owned.containsKey(cell(below))||!world.getBlockState(below).isSideSolidFullSquare(world,below,Direction.UP))
                    throw new IllegalArgumentException("bed_needs_support");
            }
        }
        if(!world.canPlace(state.with(BedBlock.PART,BedPart.HEAD),head,ShapeContext.of(player)))
            throw new IllegalArgumentException("bed_space_blocked");
    }
}
