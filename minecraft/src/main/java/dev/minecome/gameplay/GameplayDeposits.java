package dev.minecome.gameplay;

import dev.minecome.gameplay.GameplayBlocksLedger.Cell;
import dev.minecome.terrain.GameplayTerrain;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import java.util.LinkedHashMap;
import java.util.Map;

/** Six exposed blocks on a captured shelf. The site index survives mining.
 * The normal block ledger, drops and gravity own the materials thereafter. */
final class GameplayDeposits {
    private static final int SIZE=6;
    private final GameplaySurvivalSites sites;
    private volatile int generated,total;
    private int delay;

    GameplayDeposits(GameplaySurvivalSites sites){this.sites=sites;total=sites.deposits();}
    int generated(){return generated;}
    int visited(){return total;}
    int blocks(){return generated*SIZE;}

    static String sand(int tx,int tz){
        int limit=GameplayTerrain.MAX_TILE_OFFSET;
        if(tx< -limit||tx>limit||tz< -limit||tz>limit)return null;
        int z=Math.floorMod(tz,6);
        if(z!=2&&z!=4)return null;
        return switch(Math.floorMod(tx,6)){
            case 2 -> "minecraft:sand";
            case 4 -> "minecraft:red_sand";
            default -> null;
        };
    }

    // The diagonal tiles do not share a site with a mineral outcrop
    // or a herd. Prefer a bank set back from the edge of the tile.
    static Map<Cell,String> layout(GroundSurface surface,int tx,int tz,int attempt){
        String kind=sand(tx,tz);
        if(kind==null||attempt<0||attempt>=16||
                surface instanceof GameplayTerrain terrain&&!terrain.hasTile(tx,tz))return Map.of();
        int cx=tx*GameplayTerrain.TILE_SIZE,cz=tz*GameplayTerrain.TILE_SIZE;
        int turns=attempt&3,shift=attempt>>2;
        int left=shift==1?-3:shift==2?-1:-2,front=shift==3?-3:-2;
        int low=315,high=-57;
        var cells=new LinkedHashMap<Cell,String>(8);
        for(int row=0;row<2;row++)for(int col=0;col<3;col++){
            int dx=left+col,dz=front+row;
            for(int i=0;i<turns;i++){int old=dx;dx=-dz-1;dz=old;}
            int x=cx+dx,z=cz+dz;
            if(!surface.containsFeet(x+.5,z+.5,.5))return Map.of();
            double floor=surface.heightAt(x+.5,z+.5);
            if(!Double.isFinite(floor)||floor< -56.38||floor>314.45)return Map.of();
            int y=GameplayBlocksLedger.surfaceBaseY(floor);
            if(floor<y-.38||floor>y+.45)return Map.of();
            low=Math.min(low,y);high=Math.max(high,y);
            if(high-low>1)return Map.of();
            cells.put(new Cell(x,y,z),row+col==2?"minecraft:gravel":kind);
        }
        return cells;
    }

    Map<Cell,String> tick(ServerWorld world,ServerPlayerEntity player,GameplayTerrain terrain,
                          Map<Cell,String> owned,int capacity,int falling){
        if(delay>0){delay--;return Map.of();}
        delay=19;
        if(player.getWorld()!=world||!player.isAlive()||player.isSpectator()||!player.isOnGround()||
                player.getAbilities().flying||player.isFallFlying()||player.hasVehicle()||
                !(player.getMovement().horizontalLengthSquared()<=.16)||
                !GameplayBlocks.hasBuildingRoom(capacity/4,owned.size(),falling,SIZE))return Map.of();
        int px=(int)Math.floor(player.getX()/GameplayTerrain.TILE_SIZE+.5);
        int pz=(int)Math.floor(player.getZ()/GameplayTerrain.TILE_SIZE+.5);
        for(int tz=pz-1;tz<=pz+1;tz++)for(int tx=px-1;tx<=px+1;tx++){
            if(sand(tx,tz)==null||!terrain.hasTile(tx,tz))continue;
            int id=GameplaySurvivalSites.depositIndex(tx,tz);
            if(sites.discovered(id))continue;
            double dx=tx*GameplayTerrain.TILE_SIZE-player.getX(),dz=tz*GameplayTerrain.TILE_SIZE-player.getZ();
            if(dx*dx+dz*dz<64)continue;
            for(int n=0;n<16;n++){
                var site=layout(terrain,tx,tz,n);
                if(site.size()!=SIZE||!GameplayMinerals.clear(world,player,site,terrain,owned))continue;
                GameplayMinerals.install(world,site);
                sites.discover(id);
                total=sites.deposits();generated++;
                return site;
            }
        }
        return Map.of();
    }
}
