package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.minecome.hud.GameplaySession;
import net.minecraft.block.SaplingGenerator;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.StructureWorldAccess;
import net.minecraft.world.gen.chunk.ChunkGenerator;
import net.minecraft.world.gen.feature.ConfiguredFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Yarn 1.21.1+build.3 SaplingGenerator.generate checks the four-sapling
 * variant at 189, then invokes a selected single-tree feature at 381.
 * At the second site the original sapling has been lifted (370). Returning
 * false lets vanilla put it straight back (414). Keep the original RNG. */
@Mixin(SaplingGenerator.class)
public abstract class GroundTreeMixin {
    @WrapOperation(method="generate",at=@At(value="INVOKE",ordinal=1,target=
            "Lnet/minecraft/world/gen/feature/ConfiguredFeature;generate(Lnet/minecraft/world/StructureWorldAccess;Lnet/minecraft/world/gen/chunk/ChunkGenerator;Lnet/minecraft/util/math/random/Random;Lnet/minecraft/util/math/BlockPos;)Z"))
    private boolean minecome$tree(ConfiguredFeature<?,?> feature,StructureWorldAccess level,ChunkGenerator generator,
                                  Random random,BlockPos origin,Operation<Boolean> original){
        if(level instanceof ServerWorld world){
            if(GameplaySession.deferWorldUpdates(world))return false;
            var blocks=GameplaySession.worldController();
            if(blocks!=null)return blocks.growTree(world,origin,feature,()->original.call(feature,level,generator,random,origin));
        }
        return original.call(feature,level,generator,random,origin);
    }
}
