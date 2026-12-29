package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.minecome.hud.GameplaySession;
import net.minecraft.block.GrassBlock;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.StructureWorldAccess;
import net.minecraft.world.gen.chunk.ChunkGenerator;
import net.minecraft.world.gen.feature.PlacedFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Yarn 1.21.1+build.3 GrassBlock.grow 41..148 picks a column, 211..301
 * selects a grass or biome flower feature, 320 attempts the actual plant.
 * Keep that RNG and filter only the final candidate. */
@Mixin(GrassBlock.class)
public abstract class GroundGrassMixin {
    @WrapOperation(method="grow",at=@At(value="INVOKE",target=
            "Lnet/minecraft/world/gen/feature/PlacedFeature;generateUnregistered(Lnet/minecraft/world/StructureWorldAccess;Lnet/minecraft/world/gen/chunk/ChunkGenerator;Lnet/minecraft/util/math/random/Random;Lnet/minecraft/util/math/BlockPos;)Z"))
    private boolean minecome$seed(PlacedFeature feature,StructureWorldAccess level,ChunkGenerator generator,
                                 Random random,BlockPos pos,Operation<Boolean> original){
        if(level instanceof ServerWorld world){
            if(GameplaySession.deferWorldUpdates(world))return false;
            var blocks=GameplaySession.worldController();
            if(blocks!=null)return blocks.seedGrass(world,pos,feature,()->original.call(feature,level,generator,random,pos));
        }
        return original.call(feature,level,generator,random,pos);
    }
}
