package dev.minecome.gameplay;

import dev.minecome.gameplay.GameplayBlocksLedger.Cell;
import dev.minecome.terrain.GameplayTerrain;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.world.GameRules;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/** Sparse passive groups for opt-in Survival worlds. Runs only on the
 * owning integrated server. The animals use normal tracking, AI and saves. */
final class GameplayWildlife {
    private final GameplaySurvivalSites sites;
    private int wait;
    private volatile int pairs,visited,grass;

    GameplayWildlife(GameplaySurvivalSites sites){this.sites=sites;visited=sites.pastures();}
    int pairs(){return pairs;}
    int visited(){return visited;}
    int grassPlaced(){return grass;}

    Map<Cell,String> tick(ServerWorld world,ServerPlayerEntity owner,GameplayTerrain surface,
                          Map<Cell,String> owned,int capacity,int falling){
        if(wait>0){wait--;return Map.of();}
        wait=19;
        if(owner.getWorld()!=world||!owner.isAlive()||owner.isSpectator()||!owner.isOnGround()||
                owner.getAbilities().flying||owner.isFallFlying()||owner.hasVehicle()||
                !world.getGameRules().getBoolean(GameRules.DO_MOB_SPAWNING))return Map.of();
        int px=(int)Math.floor(owner.getX()/GameplayTerrain.TILE_SIZE+.5);
        int pz=(int)Math.floor(owner.getZ()/GameplayTerrain.TILE_SIZE+.5);
        for(int z=pz-1;z<=pz+1;z++)for(int x=px-1;x<=px+1;x++){
            var species=GameplayPasture.kind(x,z);
            if(species==null||!surface.hasTile(x,z))continue;
            int id=GameplaySurvivalSites.pastureIndex(x,z);
            if(sites.populated(id))continue;
            double dx=x*GameplayTerrain.TILE_SIZE-owner.getX(),dz=z*GameplayTerrain.TILE_SIZE-owner.getZ();
            if(dx*dx+dz*dz<16)continue;
            // Share the outcrop budget. A full ledger or sloped site can
            // still support its original animals without adding any blocks.
            var meadow=species==GameplayPasture.Species.SHEEP&&
                    owned.size()+falling+GameplayPasture.GRASS_CELLS<=capacity/4&&
                    GameplayBlocks.hasBuildingRoom(capacity,owned.size(),falling,GameplayPasture.GRASS_CELLS)?
                    GameplayPasture.meadow(surface,x,z,owner.getX(),owner.getZ(),spot->clear(world,spot,owned)):null;
            var pair=meadow==null?GameplayPasture.choose(surface,x,z,owner.getX(),owner.getZ(),spot->clear(world,spot,owned)):
                    meadow.sheep();
            if(pair==null)continue;
            if(world.getOtherEntities(owner,owner.getBoundingBox().expand(48),
                    e->e instanceof AnimalEntity&&e.isAlive()).size()>14)return Map.of();
            EntityType<? extends AnimalEntity> type=switch(species){
                case SHEEP -> EntityType.SHEEP;
                case COW -> EntityType.COW;
                case CHICKEN -> EntityType.CHICKEN;
                case PIG -> EntityType.PIG;
                case HORSE -> EntityType.HORSE;
                case WOLF -> EntityType.WOLF;
                case ARMADILLO -> EntityType.ARMADILLO;
            };
            var first=animal(world,type,pair.first());
            var second=animal(world,type,pair.second());
            if(first==null||second==null||first.getBoundingBox().intersects(second.getBoundingBox()))continue;
            var bed=new LinkedHashMap<Cell,String>();
            if(meadow!=null){
                for(var spot:meadow.supports()){
                    var cell=new Cell(BlockPos.ofFloored(spot.x(),spot.y(),spot.z()));
                    if(!GameplayBlocksLedger.aboveFloor(surface,cell)||owned.containsKey(cell))
                        throw new IllegalStateException("Invalid sheep pasture footprint");
                    bed.put(cell,GameplayCrops.GRASS);
                }
            }
            if(!install(world,id,first,second,bed))continue;
            pairs++;visited=sites.pastures();grass+=bed.size();return bed;
        }
        return Map.of();
    }

    private boolean install(ServerWorld world,int id,AnimalEntity first,AnimalEntity second,Map<Cell,String> bed){
        var installed=new ArrayList<BlockPos>(bed.size());
        var turf=Blocks.GRASS_BLOCK.getDefaultState();boolean complete=false;
        try{
            for(var cell:bed.keySet()){
                var pos=cell.pos();
                if(!world.getBlockState(pos).isOf(Blocks.AIR))return false;
                installed.add(pos);
                if(!world.setBlockState(pos,turf,Block.NOTIFY_ALL))return false;
                if(world.getBlockState(pos)!=turf)throw new IllegalStateException("Pasture changed during generation");
            }
            if(!world.spawnEntity(first)||!world.spawnEntity(second))return false;
            sites.populate(id);complete=true;return true;
        }finally{
            if(!complete){
                if(world.getEntityById(first.getId())==first)first.discard();
                if(world.getEntityById(second.getId())==second)second.discard();
                boolean restored=true;
                for(var pos:installed){
                    var current=world.getBlockState(pos);
                    if(current.isOf(Blocks.AIR))continue;
                    if(current!=turf||!world.setBlockState(pos,Blocks.AIR.getDefaultState(),Block.NOTIFY_ALL)||
                            !world.getBlockState(pos).isOf(Blocks.AIR))restored=false;
                }
                if(!restored)throw new IllegalStateException("Failed to roll back pasture");
            }
        }
    }

    private static boolean clear(ServerWorld world,GameplayPasture.Spot spot,Map<Cell,String> owned){
        return clear(world,BlockPos.ofFloored(spot.x(),spot.y(),spot.z()),owned);
    }
    // Shared clearance for natural mobs. Never generate a chunk, replace
    // someone's construction or admit an entity over an occupied cell.
    static boolean clear(ServerWorld world,BlockPos p,Map<Cell,String> owned){
        for(var candidate:BlockPos.iterate(p.add(-1,-1,-1),p.add(1,2,1))){
            if(!world.isInBuildLimit(candidate)||!world.getWorldBorder().contains(candidate)||
                    !GameplayChunks.loaded(world,candidate)||owned.containsKey(new Cell(candidate))||
                    !world.getBlockState(candidate).isOf(Blocks.AIR)||
                    world.getBlockEntity(candidate)!=null)return false;
        }
        return world.getOtherEntities(null,new Box(p).expand(1,2,1)).isEmpty();
    }

    // Yarn 1.21.1+build.3 EntityType.create(ServerWorld, Consumer, BlockPos,
    // SpawnReason, boolean, boolean), 72..190, initializes the mob before
    // insertion. Use its final consumer for the captured fractional floor.
    // ServerWorld.spawnEntity returns the real insertion result.
    private static AnimalEntity animal(ServerWorld world,EntityType<? extends AnimalEntity> type,GameplayPasture.Spot spot){
        var at=BlockPos.ofFloored(spot.x(),spot.y(),spot.z());
        var mob=type.create(world,a->a.refreshPositionAndAngles(spot.x(),spot.y(),spot.z(),a.getYaw(),0),
                at,SpawnReason.CHUNK_GENERATION,false,false);
        if(mob==null||!mob.isAlive()||mob.isBaby()||mob.hasPassengers()||mob.hasVehicle()||
                mob.getWidth()>(type==EntityType.HORSE?1.4:1)||mob.getHeight()>2||!world.isSpaceEmpty(mob,mob.getBoundingBox()))return null;
        return mob;
    }
}
