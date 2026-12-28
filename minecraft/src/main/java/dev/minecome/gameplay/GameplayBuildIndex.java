package dev.minecome.gameplay;

import dev.minecome.gameplay.GameplayBlocksLedger.Cell;
import java.util.*;

/** One immutable ownership revision for both game threads. Indices contain
 * positions and canonical names only, never a loaded chunk or a world. */
final class GameplayBuildIndex {
    private record Column(int x,int z){}
    record Chunk(int x,int z,List<Map.Entry<Cell,String>> entries) {
        boolean near(double px,double pz,double radius){
            // Nearest and farthest block centres, including negative chunks.
            double dx=px-(x*16+8),dz=pz-(z*16+8);
            return Math.abs(dx)<=radius+7.5&&Math.abs(dz)<=radius+7.5;
        }
    }
    final Map<Cell,String> states;
    final List<Chunk> chunks;
    private final Map<Column,List<Cell>> columns;

    GameplayBuildIndex(Map<Cell,String> source){
        states=Map.copyOf(source);
        if(states.isEmpty()){
            chunks=List.of();columns=Map.of();return;
        }
        var groups=new HashMap<Column,List<Map.Entry<Cell,String>>>();
        var index=new HashMap<Column,List<Cell>>();
        for(var entry:states.entrySet()){
            var c=entry.getKey();
            groups.computeIfAbsent(new Column(c.x()>>4,c.z()>>4),k->new ArrayList<>()).add(entry);
            index.computeIfAbsent(new Column(c.x(),c.z()),k->new ArrayList<>()).add(c);
        }
        var regions=new ArrayList<Chunk>(groups.size());
        groups.forEach((k,v)->regions.add(new Chunk(k.x(),k.z(),List.copyOf(v))));
        chunks=List.copyOf(regions);
        index.replaceAll((k,v)->List.copyOf(v));
        columns=index;
    }
    List<Cell> column(int x,int z){
        return columns.getOrDefault(new Column(x,z),List.of());
    }
}
