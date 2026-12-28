package dev.minecome.gameplay;

import com.mojang.serialization.JsonOps;
import dev.minecome.gameplay.GameplayBlocksLedger.Cell;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.block.Blocks;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.random.Random;
import net.minecraft.world.World;
import net.minecraft.world.gen.feature.ConfiguredFeature;
import net.minecraft.world.gen.feature.Feature;
import net.minecraft.world.gen.feature.TreeConfiguredFeatures;
import net.minecraft.world.gen.feature.TreeFeatureConfig;
import net.minecraft.world.gen.foliage.BlobFoliagePlacer;
import net.minecraft.world.gen.foliage.LargeOakFoliagePlacer;
import net.minecraft.world.gen.stateprovider.SimpleBlockStateProvider;
import net.minecraft.world.gen.trunk.LargeOakTrunkPlacer;
import net.minecraft.world.gen.trunk.StraightTrunkPlacer;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;

/** Account for an entire vanilla growth operation on its owning thread.
 * The bearing dirt stays in place. The new trunk and leaves must come
 * from empty, loaded space and fit the existing build budget. */
final class GameplayTrees {
    private GameplayTrees(){}

    static GameplayTreeRoom selected(ServerWorld world,ConfiguredFeature<?,?> feature,String sapling){
        var room=GameplayTreeRoom.small(sapling);
        if(room==null||feature.feature()!=Feature.TREE||!(feature.config() instanceof TreeFeatureConfig config)||
                config.forceDirt||config.rootPlacer.isPresent()||!config.decorators.isEmpty())return null;
        var key=world.getRegistryManager().get(RegistryKeys.CONFIGURED_FEATURE).getKey(feature).orElse(null);
        if(key==TreeConfiguredFeatures.FANCY_OAK&&room==GameplayTreeRoom.OAK)room=GameplayTreeRoom.FANCY_OAK;
        else if(key!=(room==GameplayTreeRoom.BIRCH?TreeConfiguredFeatures.BIRCH:TreeConfiguredFeatures.OAK))return null;
        return pinned(config,room,sapling)?room:null;
    }

    // TreeFeatureConfig.CODEC and the pinned TrunkPlacer / FoliagePlacer
    // codecs expose the actual height and radius. A key alone does not
    // constrain a feature supplied by a different data pack.
    private static boolean pinned(TreeFeatureConfig config,GameplayTreeRoom room,String sapling){
        boolean fancy=room==GameplayTreeRoom.FANCY_OAK;
        if(config.trunkPlacer.getClass()!=(fancy?LargeOakTrunkPlacer.class:StraightTrunkPlacer.class)||
                config.foliagePlacer.getClass()!=(fancy?LargeOakFoliagePlacer.class:BlobFoliagePlacer.class)||
                !(config.trunkProvider instanceof SimpleBlockStateProvider trunk)||
                !(config.foliageProvider instanceof SimpleBlockStateProvider foliage)||
                !(config.dirtProvider instanceof SimpleBlockStateProvider dirt))return false;
        // SimpleBlockStateProvider.get returns a constant. Never consume a
        // growth random from the world when checking the selected feature.
        var probe=Random.create(0);
        var leaf=GameplayBlocks.stateName(foliage.get(probe,BlockPos.ORIGIN));
        if(!GameplayTreeParts.log(sapling).equals(GameplayBlocks.stateName(trunk.get(probe,BlockPos.ORIGIN)))||
                !GameplayTreeParts.leaves(leaf)||!GameplayTreeParts.generated(sapling,leaf)||
                !dirt.get(probe,BlockPos.ORIGIN).isOf(Blocks.DIRT))return false;
        var encoded=TreeFeatureConfig.CODEC.encodeStart(JsonOps.INSTANCE,config).result().orElse(null);
        if(encoded==null||!encoded.isJsonObject())return false;
        var shape=encoded.getAsJsonObject();
        var stem=shape.getAsJsonObject("trunk_placer");var crown=shape.getAsJsonObject("foliage_placer");
        return stem!=null&&crown!=null&&field(stem,"base_height",fancy?3:room.top-2)&&
                field(stem,"height_rand_a",fancy?11:2)&&field(stem,"height_rand_b",0)&&
                field(crown,"radius",2)&&field(crown,"offset",fancy?4:0)&&field(crown,"height",fancy?4:3);
    }
    private static boolean field(com.google.gson.JsonObject object,String name,int expected){
        var field=object.get(name);
        return field!=null&&field.isJsonPrimitive()&&field.getAsJsonPrimitive().isNumber()&&field.getAsDouble()==expected;
    }

    static boolean soil(World world,BlockPos root,Map<Cell,String> owners){
        var below=root.down();
        return GameplayCrops.DIRT.equals(owners.get(new Cell(below)))&&GameplayChunks.loaded(world,below)&&
                world.getBlockState(below).isOf(Blocks.DIRT);
    }

    static boolean clear(World world,BlockPos root,GroundSurface surface,GameplayTreeRoom room,
                         Map<Cell,String> owners,Predicate<BlockPos> reserved){
        if(!soil(world,root,owners))return false;
        for(int dz=-room.radius;dz<=room.radius;dz++)for(int dx=-room.radius;dx<=room.radius;dx++){
            int first=room.first(dx,dz);
            var base=root.add(dx,first,dz);
            if(!GameplayBlocksLedger.aboveFloor(surface,new Cell(base))||
                    !GameplayBlocksLedger.allowed(surface,new Cell(root.add(dx,room.top,dz)))||
                    !GameplayChunks.loaded(world,base))return false;
            for(int y=first;y<=room.top;y++){
                if(dx==0&&dz==0&&y==0)continue;
                var p=root.add(dx,y,dz);
                if(!world.getBlockState(p).isAir()||owners.containsKey(new Cell(p))||reserved.test(p))return false;
            }
        }
        return true;
    }

    static Map<Cell,String> grown(ServerWorld world,BlockPos root,GameplayTreeRoom room,String sapling){
        var grown=new HashMap<Cell,String>();
        for(int dz=-room.radius;dz<=room.radius;dz++)for(int dx=-room.radius;dx<=room.radius;dx++){
            for(int y=room.first(dx,dz);y<=room.top;y++){
                var p=root.add(dx,y,dz);
                var state=world.getBlockState(p);
                if(state.isAir())continue;
                String name=GameplayBlocks.stateName(state);
                if(!GameplayTreeParts.generated(sapling,name))throw new IllegalStateException("Unexpected generated tree block "+name);
                grown.put(new Cell(p),name);
            }
        }
        if(grown.size()>room.reserve||!GameplayTreeParts.log(sapling).equals(grown.get(new Cell(root))))
            throw new IllegalStateException("Invalid generated trunk or tree size");
        return grown;
    }
}
