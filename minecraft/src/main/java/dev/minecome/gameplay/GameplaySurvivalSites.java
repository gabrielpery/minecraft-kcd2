package dev.minecome.gameplay;

import dev.minecome.terrain.GameplayTerrain;
import net.minecraft.datafixer.DataFixTypes;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.PersistentState;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Vanilla overworld save data. Remember the site, never recreate a
 * depleted deposit or repopulate a pasture on a later visit. Vanilla
 * entities and the construction ledger own the surviving contents. */
final class GameplaySurvivalSites extends PersistentState {
    // Keep the original file name and accept version 1 mineral-only indices.
    private static final String NAME="minecome_mineral_sites";
    private static final int SIDE=GameplayTerrain.MAX_TILE_OFFSET*2+1;
    private final UUID owner;
    private volatile boolean encounters;
    private long nextEncounter;
    private final Set<Integer> visited=new HashSet<>(),pastures=new HashSet<>(),deposits=new HashSet<>();

    private GameplaySurvivalSites(UUID owner){this.owner=owner;}
    // Yarn 1.21.1+build.3 PersistentStateManager.get caches by name,
    // readNbt 107..130 requires a non-null data-fixer category. Use
    // structure feature indices for our generated site indices.
    static GameplaySurvivalSites open(ServerWorld world,GameplayWorld save){
        var manager=world.getPersistentStateManager();
        var type=new Type<>(()->new GameplaySurvivalSites(save.id()),
                (NbtCompound tag,RegistryWrapper.WrapperLookup registries)->read(tag,save.id()),
                DataFixTypes.SAVED_DATA_STRUCTURE_FEATURE_INDICES);
        if(save.survivalStart()){
            if(!save.newlyCreated()||manager.get(type,NAME)!=null)
                throw new IllegalStateException("Fresh mineral site state already exists");
            var sites=new GameplaySurvivalSites(save.id());
            manager.set(NAME,sites);
            sites.markDirty();
            return sites;
        }
        // A normal Play save, a legacy save and a missing or unreadable
        // index never opt in just because the launcher selected Survival.
        return save.newlyCreated()?null:manager.get(type,NAME);
    }
    static GameplaySurvivalSites read(NbtCompound tag,UUID owner){
        int schema=tag.getInt("schema");
        if(!tag.contains("schema",NbtElement.INT_TYPE)||(schema<1||schema>4)||
                (schema<4?tag.contains("encounters")||tag.contains("next_encounter"):
                        !tag.contains("encounters",NbtElement.BYTE_TYPE)||
                        (tag.getByte("encounters")&~1)!=0||
                        !tag.contains("next_encounter",NbtElement.LONG_TYPE)||tag.getLong("next_encounter")<0)||
                (schema<3?tag.contains("deposits"):!tag.contains("deposits",NbtElement.INT_ARRAY_TYPE))||
                (schema==1?tag.contains("pastures"):!tag.contains("pastures",NbtElement.INT_ARRAY_TYPE))||
                !tag.containsUuid("owner")||!owner.equals(tag.getUuid("owner"))||
                !tag.contains("sites",NbtElement.INT_ARRAY_TYPE))throw new IllegalArgumentException("Unrecognized mineral site data");
        int[] entries=tag.getIntArray("sites");
        if(entries.length>GameplayTerrain.MAX_TILES)throw new IllegalArgumentException("Excess mineral sites");
        var sites=new GameplaySurvivalSites(owner);
        for(int id:entries){
            if(!valid(id)||!sites.visited.add(id))
                throw new IllegalArgumentException("Invalid mineral site index");
        }
        if(schema>=2){
            int[] herds=tag.getIntArray("pastures");
            if(herds.length>GameplayTerrain.MAX_TILES)throw new IllegalArgumentException("Excess pasture sites");
            for(int id:herds)if(!pasture(id)||!sites.pastures.add(id))
                throw new IllegalArgumentException("Invalid pasture index");
        }
        if(schema>=3){
            int[] banks=tag.getIntArray("deposits");
            if(banks.length>GameplayTerrain.MAX_TILES)throw new IllegalArgumentException("Excess deposits");
            for(int id:banks)if(!deposit(id)||!sites.deposits.add(id))
                throw new IllegalArgumentException("Invalid deposit index");
        }
        if(schema>=4){
            sites.encounters=tag.getBoolean("encounters");
            sites.nextEncounter=tag.getLong("next_encounter");
        }
        return sites;
    }

    boolean encounters(){return encounters;}
    void encounters(boolean value){
        if(encounters==value)return;
        encounters=value;
        markDirty();
    }
    boolean encounterDue(long now){return now>=nextEncounter&&now<=Long.MAX_VALUE-600;}
    void encountered(long now){
        if(!encounters||!encounterDue(now))throw new IllegalStateException("Invalid encounter time");
        nextEncounter=now+600;
        markDirty();
    }
    private static boolean deposit(int id){
        return id>=0&&id<SIDE*SIDE&&GameplayDeposits.sand(id/SIDE-GameplayTerrain.MAX_TILE_OFFSET,
                id%SIDE-GameplayTerrain.MAX_TILE_OFFSET)!=null;
    }
    static int depositIndex(int tx,int tz){
        int limit=GameplayTerrain.MAX_TILE_OFFSET;
        if(GameplayDeposits.sand(tx,tz)==null)throw new IllegalArgumentException("Invalid deposit tile");
        return (tx+limit)*SIDE+(tz+limit);
    }
    boolean discovered(int id){return deposits.contains(id);}
    int deposits(){return deposits.size();}
    void discover(int id){
        if(!deposit(id)||deposits.size()>=GameplayTerrain.MAX_TILES||!deposits.add(id))
            throw new IllegalStateException("Invalid deposit repetition");
        markDirty();
    }
    private static boolean pasture(int id){
        return id>=0&&id<SIDE*SIDE&&GameplayPasture.kind(id/SIDE-GameplayTerrain.MAX_TILE_OFFSET,
                id%SIDE-GameplayTerrain.MAX_TILE_OFFSET)!=null;
    }
    static int pastureIndex(int tx,int tz){
        int limit=GameplayTerrain.MAX_TILE_OFFSET;
        if(GameplayPasture.kind(tx,tz)==null)throw new IllegalArgumentException("Invalid pasture tile");
        return (tx+limit)*SIDE+(tz+limit);
    }
    boolean populated(int id){return pastures.contains(id);}
    int pastures(){return pastures.size();}
    void populate(int id){
        if(!pasture(id)||pastures.size()>=GameplayTerrain.MAX_TILES||!pastures.add(id))
            throw new IllegalStateException("Invalid pasture repetition");
        markDirty();
    }
    private static boolean valid(int id){
        return id>=0&&id<SIDE*SIDE&&
                (id/SIDE-GameplayTerrain.MAX_TILE_OFFSET)%3==0&&
                (id%SIDE-GameplayTerrain.MAX_TILE_OFFSET)%3==0;
    }
    static int index(int tx,int tz){
        int limit=GameplayTerrain.MAX_TILE_OFFSET;
        if(tx< -limit||tx>limit||tz< -limit||tz>limit||tx%3!=0||tz%3!=0)
            throw new IllegalArgumentException("Invalid mineral tile");
        return (tx+limit)*SIDE+(tz+limit);
    }
    boolean generated(int id){return visited.contains(id);}
    int size(){return visited.size();}
    void record(int id){
        if(!valid(id)||visited.size()>=GameplayTerrain.MAX_TILES||!visited.add(id))throw new IllegalStateException("Invalid mineral site repetition");
        markDirty();
    }
    @Override public NbtCompound writeNbt(NbtCompound nbt,RegistryWrapper.WrapperLookup registries){
        int schema=encounters||nextEncounter>0?4:!deposits.isEmpty()?3:!pastures.isEmpty()?2:1;
        nbt.putInt("schema",schema);
        if(schema>=4){
            nbt.putBoolean("encounters",encounters);
            nbt.putLong("next_encounter",nextEncounter);
        }
        if(schema>=2)nbt.putIntArray("pastures",pastures.stream().mapToInt(Integer::intValue).sorted().toArray());
        if(schema>=3)nbt.putIntArray("deposits",deposits.stream().mapToInt(Integer::intValue).sorted().toArray());
        nbt.putUuid("owner",owner);
        nbt.putIntArray("sites",visited.stream().mapToInt(Integer::intValue).sorted().toArray());
        return nbt;
    }
}
