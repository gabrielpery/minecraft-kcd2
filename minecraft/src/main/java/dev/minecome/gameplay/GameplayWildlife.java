package dev.minecome.gameplay;

import dev.minecome.terrain.GameplayTerrain;
import net.minecraft.block.Blocks;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.world.GameRules;

/** Sparse passive groups for opt-in Survival worlds. Runs only on the
 * owning integrated server. The animals use normal tracking, AI and saves. */
final class GameplayWildlife {
    private final GameplaySurvivalSites sites;
    private int wait;
    private volatile int pairs,visited;

    GameplayWildlife(GameplaySurvivalSites sites){this.sites=sites;visited=sites.pastures();}
    int pairs(){return pairs;}
    int visited(){return visited;}

    void tick(ServerWorld world,ServerPlayerEntity owner,GameplayTerrain surface){
        if(wait>0){wait--;return;}
        wait=19;
        if(owner.getWorld()!=world||!owner.isAlive()||owner.isSpectator()||!owner.isOnGround()||
                owner.getAbilities().flying||owner.isFallFlying()||owner.hasVehicle()||
                !world.getGameRules().getBoolean(GameRules.DO_MOB_SPAWNING))return;
        int px=(int)Math.floor(owner.getX()/GameplayTerrain.TILE_SIZE+.5);
        int pz=(int)Math.floor(owner.getZ()/GameplayTerrain.TILE_SIZE+.5);
        for(int z=pz-1;z<=pz+1;z++)for(int x=px-1;x<=px+1;x++){
            var species=GameplayPasture.kind(x,z);
            if(species==null||!surface.hasTile(x,z))continue;
            int id=GameplaySurvivalSites.pastureIndex(x,z);
            if(sites.populated(id))continue;
            double dx=x*GameplayTerrain.TILE_SIZE-owner.getX(),dz=z*GameplayTerrain.TILE_SIZE-owner.getZ();
            if(dx*dx+dz*dz<16)continue;
            var pair=GameplayPasture.choose(surface,x,z,owner.getX(),owner.getZ(),spot->clear(world,spot));
            if(pair==null)continue;
            if(world.getOtherEntities(owner,owner.getBoundingBox().expand(48),
                    e->e instanceof AnimalEntity&&e.isAlive()).size()>14)return;
            EntityType<? extends AnimalEntity> type=switch(species){
                case SHEEP -> EntityType.SHEEP;
                case COW -> EntityType.COW;
                case CHICKEN -> EntityType.CHICKEN;
                case PIG -> EntityType.PIG;
            };
            var first=animal(world,type,pair.first());
            var second=animal(world,type,pair.second());
            if(first==null||second==null||first.getBoundingBox().intersects(second.getBoundingBox()))continue;
            if(!world.spawnEntity(first))continue;
            if(!world.spawnEntity(second)){
                first.discard();
                continue;
            }
            sites.populate(id);
            pairs++;visited=sites.pastures();return;
        }
    }

    private static boolean clear(ServerWorld world,GameplayPasture.Spot spot){
        var p=BlockPos.ofFloored(spot.x(),spot.y(),spot.z());
        for(var candidate:BlockPos.iterate(p.add(-1,-1,-1),p.add(1,2,1))){
            if(!world.isInBuildLimit(candidate)||!world.getWorldBorder().contains(candidate)||
                    !GameplayChunks.loaded(world,candidate)||!world.getBlockState(candidate).isOf(Blocks.AIR)||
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
                mob.getWidth()>1||mob.getHeight()>2||!world.isSpaceEmpty(mob,mob.getBoundingBox()))return null;
        return mob;
    }
}
