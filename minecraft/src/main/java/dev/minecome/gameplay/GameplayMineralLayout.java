package dev.minecome.gameplay;

import dev.minecome.gameplay.GameplayBlocksLedger.Cell;
import dev.minecome.terrain.GameplayTerrain;
import dev.minecome.terrain.GroundSurface;
import java.util.*;

/** Candidate outcrops for one admitted tile. Occupancy and ownership belong to the caller. */
final class GameplayMineralLayout {
    private static final String STONE="minecraft:stone",COAL="minecraft:coal_ore";
    // s = stone, c = coal, o = local ore, O = local ore with a stone cap.
    private static final List<String> STARTER=List.of("csssc"," Ooo");
    private static final List<List<String>> SHAPES=List.of(
            List.of("so"," os"),List.of("sos"," O"),List.of("sO","oos"),List.of("soos"," Os"));

    private GameplayMineralLayout(){}

    static List<Map<Cell,String>> choices(GroundSurface surface,int tx,int tz,UUID world){
        int limit=GameplayTerrain.MAX_TILE_OFFSET;
        if(tx%3!=0||tz%3!=0||tx< -limit||tx>limit||tz< -limit||tz>limit)return List.of();
        if(surface instanceof GameplayTerrain terrain&&!terrain.hasTile(tx,tz))return List.of();
        int x=tx*GameplayTerrain.TILE_SIZE,z=tz*GameplayTerrain.TILE_SIZE;
        boolean starter=tx==0&&tz==0;
        long seed=starter?0:mix(world,tx,tz);
        var plan=starter?new Plan(STARTER,-2,2,"minecraft:iron_ore",9):
                new Plan(SHAPES.get((int)(seed&3)),-3+(int)(seed>>>4&3),1+(int)(seed>>>6&1),
                        ore((int)((seed>>>7)%100),x*x+z*z>72*72),7);
        var result=new ArrayList<Map<Cell,String>>(4);
        for(int i=0;i<4;i++){
            var cells=plan.fit(surface,x,z,((int)(seed>>>2)+i)&3);
            if(!cells.isEmpty())result.add(cells);
        }
        // The starting slope can cross a grid half-height on every
        // centered edge. Try shifts along the same edge, keeping the
        // two-cell clearance around spawn and never growing past it.
        if(starter&&result.isEmpty()){
            for(int left:new int[]{-4,-3,-1}){
                var shifted=new Plan(STARTER,left,2,"minecraft:iron_ore",9);
                for(int i=0;i<4;i++){
                    var cells=shifted.fit(surface,x,z,i);
                    if(!cells.isEmpty())result.add(cells);
                }
            }
            // Prefer a partially buried base over one suspended above
            // an uneven surface. Cap cells are supported by the base.
            result.sort(Comparator.comparingDouble(site->exposure(site,surface)));
        }
        return List.copyOf(result);
    }

    private static double exposure(Map<Cell,String> site,GroundSurface surface){
        double worst=0;
        for(var c:site.keySet()){
            double floor=surface.heightAt(c.x()+.5,c.z()+.5);
            if(c.y()==GameplayBlocksLedger.surfaceBaseY(floor))worst=Math.max(worst,c.y()-floor);
        }
        return worst;
    }

    // SplitMix64 finalizer. No generator state or dependence on tile admission order.
    private static long mix(UUID world,int tx,int tz){
        long n=world.getMostSignificantBits()^Long.rotateLeft(world.getLeastSignificantBits(),17)
                ^((long)tx<<32)^Integer.toUnsignedLong(tz);
        n=(n^(n>>>30))*0xbf58476d1ce4e5b9L;
        n=(n^(n>>>27))*0x94d049bb133111ebL;
        return n^(n>>>31);
    }

    private static String ore(int roll,boolean far){
        String kind=roll<31?"iron":roll<61?"coal":roll<84?"copper":roll<93?"gold":"lapis";
        if(far&&roll<5)kind=roll<3?"diamond":"emerald";
        return "minecraft:"+kind+"_ore";
    }

    private record Plan(List<String> rows,int left,int front,String ore,int budget){
        Map<Cell,String> fit(GroundSurface surface,int cx,int cz,int turns){
            var cells=new LinkedHashMap<Cell,String>();
            Cell peak=null;
            for(int row=0;row<rows.size();row++){
                String line=rows.get(row);
                for(int col=0;col<line.length();col++){
                    char mark=line.charAt(col);
                    if(mark==' ')continue;
                    int dx=left+col,dz=front+row;
                    // Rotate the centres of whole cells around the tile centre.
                    for(int n=0;n<turns;n++){int previous=dx;dx=-dz-1;dz=previous;}
                    int x=cx+dx,z=cz+dz;
                    if(!surface.containsFeet(x+.5,z+.5,.5))return Map.of();
                    double floor=surface.heightAt(x+.5,z+.5);
                    if(!Double.isFinite(floor)||floor< -56-.38||floor>314+.45)return Map.of();
                    int y=GameplayBlocksLedger.surfaceBaseY(floor);
                    if(floor<y-.38||floor>y+.45)return Map.of();
                    cells.put(new Cell(x,y,z),mark=='s'?STONE:mark=='c'?COAL:ore);
                    if(mark=='O')peak=new Cell(x,y+1,z);
                }
            }
            // On a one-block step, cap the lower column so its neighbour
            // shares a face. Spend the cap budget on support before decoration.
            var bases=List.copyOf(cells.keySet());
            for(var low:bases)for(var high:bases){
                if(low.y()>=high.y()||Math.abs(low.x()-high.x())+Math.abs(low.z()-high.z())!=1)continue;
                if(low.y()+1!=high.y())return Map.of();
                cells.put(new Cell(low.x(),high.y(),low.z()),STONE);
                if(cells.size()>budget)return Map.of();
            }
            if(peak!=null&&cells.size()<budget){
                if(peak.y()>314)return Map.of();
                cells.put(peak,STONE);
            }
            return Collections.unmodifiableMap(cells);
        }
    }
}
