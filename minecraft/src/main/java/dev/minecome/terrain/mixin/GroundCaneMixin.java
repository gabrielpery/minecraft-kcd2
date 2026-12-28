package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.minecome.hud.GameplaySession;
import net.minecraft.block.BlockState;
import net.minecraft.block.SugarCaneBlock;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.random.Random;
import org.spongepowered.asm.mixin.Mixin;

/** Yarn 1.21.1+build.3 SugarCaneBlock.randomTick 2..126 tests air and
 * height, places the next block at 74 and resets the old tip at 95. Guard
 * both writes together so a full ledger cannot consume a growth cycle. */
@Mixin(SugarCaneBlock.class)
public abstract class GroundCaneMixin {
    @WrapMethod(method="randomTick")
    private void minecome$cane(BlockState state,ServerWorld world,BlockPos pos,Random random,Operation<Void> original){
        if(GameplaySession.deferWorldUpdates(world))return;
        var blocks=GameplaySession.worldController();
        if(blocks==null){original.call(state,world,pos,random);return;}
        blocks.tickCane(world,pos,state,()->original.call(state,world,pos,random));
    }
}
