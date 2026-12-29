package dev.minecome.gameplay;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocksLedger.Cell;
import dev.minecome.terrain.GameplayTerrain;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.mob.ZombieEntity;
import net.minecraft.registry.Registries;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Difficulty;
import net.minecraft.world.GameMode;
import net.minecraft.world.GameRules;

import java.util.Map;
import java.util.UUID;

/** Opt-in encounters on the captured floor of a Survival save. Vanilla
 * cannot choose a spawn block under these feet since KCD ground has no
 * corresponding Minecraft block. Everything after insertion belongs to
 * the integrated server, including AI, despawning, damage and loot. */
final class GameplayEncounters {
    private final GameplaySurvivalSites sites;
    private int wait;
    private volatile int checks;
    private record Spawn(int count,UUID id,String type,Vec3d position){}
    private volatile Spawn last;

    GameplayEncounters(GameplaySurvivalSites sites){this.sites=sites;}

    String configure(Boolean value){
        if(value!=null)sites.encounters(value);
        return sites.encounters()?
                "Night encounters on. Explore in Survival on Normal, Easy or Hard with mob spawning enabled.":
                "Night encounters off. Existing mobs are unchanged.";
    }

    void tick(ServerWorld world,ServerPlayerEntity player,GameplayTerrain terrain,Map<Cell,String> owned){
        if(!sites.encounters())return;
        if(wait>0){wait--;return;}
        wait=19;
        checks++;
        long now=world.getTime();
        if(!sites.encounterDue(now)||!world.isNight()||world.getDifficulty()==Difficulty.PEACEFUL||
                !world.getGameRules().getBoolean(GameRules.DO_MOB_SPAWNING)||!world.getServer().isMonsterSpawningEnabled()||
                player.getWorld()!=world||player.interactionManager.getGameMode()!=GameMode.SURVIVAL||
                !player.isAlive()||player.isSleeping()||!player.isOnGround()||player.getAbilities().flying||
                player.isFallFlying()||player.hasVehicle()||player.currentScreenHandler!=player.playerScreenHandler)return;
        if(world.getEntitiesByClass(HostileEntity.class,player.getBoundingBox().expand(48),
                mob->mob.isAlive()&&!mob.isRemoved()).size()>=4)return;
        var random=world.getRandom();
        EntityType<? extends HostileEntity> type=switch(random.nextInt(4)){
            case 0->EntityType.CREEPER;
            case 1->EntityType.SKELETON;
            case 2->EntityType.SPIDER;
            // Split the existing zombie roll. Adult villagers can be
            // cured in Survival without generating Minecraft villages.
            default->random.nextBoolean()?EntityType.ZOMBIE:EntityType.ZOMBIE_VILLAGER;
        };
        var site=GameplayEncounterLayout.find(terrain,player.getX(),player.getZ(),random.nextInt(32),
                25+random.nextInt(7),type==EntityType.SPIDER,spot->allowed(world,player,spot,owned));
        if(site==null)return;
        // Yarn 1.21.1+build.3 SpawnHelper.isValidSpawn 39..61 and
        // ZombieEntity.initialize 51..254. Avoid creating or mounting a
        // chicken before final clearance. Reject any randomly rolled rider.
        var mob=type.create(world);
        if(mob==null)return;
        mob.refreshPositionAndAngles(site.x(),site.y(),site.z(),random.nextFloat()*360,0);
        if(!mob.canSpawn(world,SpawnReason.NATURAL)||!mob.canSpawn(world))return;
        mob.initialize(world,world.getLocalDifficulty(mob.getBlockPos()),SpawnReason.NATURAL,
                mob instanceof ZombieEntity?new ZombieEntity.ZombieData(false,false):null);
        if(!mob.isAlive()||mob.isBaby()||mob.hasPassengers()||mob.hasVehicle()||
                !world.isSpaceEmpty(mob,mob.getBoundingBox())||!world.spawnEntity(mob))return;
        sites.encountered(now);
        last=new Spawn(last==null?1:last.count()+1,mob.getUuid(),Registries.ENTITY_TYPE.getId(mob.getType()).toString(),mob.getPos());
    }

    // SpawnHelper.isAcceptableSpawnPosition 1..86 rejects proximity to
    // the player and world spawn. HostileEntity.isSpawnDark 1..111 uses
    // the real Overworld sky, dimension light limits and block lighting.
    private static boolean allowed(ServerWorld world,ServerPlayerEntity player,GameplayEncounterLayout.Site site,
                                   Map<Cell,String> owned){
        var feet=new Vec3d(site.x(),site.y(),site.z());
        var p=BlockPos.ofFloored(feet);
        return player.squaredDistanceTo(feet)<=32*32&&!world.getSpawnPos().isWithinDistance(feet,24)&&
                GameplayChunks.loaded(world,p)&&world.shouldTickEntity(p)&&GameplayWildlife.clear(world,p,owned)&&
                HostileEntity.isSpawnDark(world,p,world.getRandom());
    }

    void evidence(JsonObject j){
        var spawned=last;
        j.addProperty("encounters_enabled",sites.encounters());
        j.addProperty("encounter_checks",checks);
        j.addProperty("hostiles_spawned",spawned==null?0:spawned.count());
        if(spawned==null)return;
        j.addProperty("last_hostile_id",spawned.id().toString());
        j.addProperty("last_hostile_type",spawned.type());
        j.addProperty("last_hostile_x",spawned.position().x);
        j.addProperty("last_hostile_y",spawned.position().y);
        j.addProperty("last_hostile_z",spawned.position().z);
    }
}
