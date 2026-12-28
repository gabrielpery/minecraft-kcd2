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
        if(!starter&&result.size()<2){
            // Stay on this same admitted tile. Preserve the original seed,
            // shape and orientation order, then try the smaller vein only
            // if no shelf is large enough. Do not expand a terrain query.
            int turns=(int)(seed>>>2)&3;
            fitShelves(result,surface,x,z,plan,turns);
            if(result.isEmpty()&&!plan.rows().equals(SHAPES.get(0)))
                fitShelves(result,surface,x,z,new Plan(SHAPES.get(0),plan.left(),plan.front(),plan.ore(),plan.budget()),turns);
        }
        return List.copyOf(result);
    }

    private static void fitShelves(List<Map<Cell,String>> result,GroundSurface surface,int x,int z,Plan plan,int turns){
        int width=0;
        for(String row:plan.rows())width=Math.max(width,row.length());
        for(int side=0;side<2;side++){
            int front=side==0?plan.front():3-plan.front();
            for(int left=-4;left<=4-width;left++){
                var shifted=new Plan(plan.rows(),left,front,plan.ore(),plan.budget());
                for(int i=0;i<4;i++){
                    var cells=shifted.fit(surface,x,z,(turns+i)&3);
                    if(!cells.isEmpty()&&!result.contains(cells)){
                        result.add(cells);
                        if(result.size()>=4)return;
                    }
                }
            }
        }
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
        String kind=roll<31?"iron":roll<56?"coal":roll<76?"copper":roll<84?"redstone":roll<93?"gold":"lapis";
        if(far&&roll<5)kind=roll<3?"diamond":"emerald";
        if(kind.equals("redstone"))return GameplayBlocksPalette.REDSTONE_ORE+"[lit=false]";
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
