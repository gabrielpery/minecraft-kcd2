package dev.minecome.gameplay;

import com.google.gson.JsonObject;
import dev.minecome.terrain.GameplayTerrain;
import dev.minecome.terrain.GroundPatch;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.shape.VoxelShapes;
import java.util.*;

/** Immutable, bounded camera geometry produced on the owning server thread.
 * Pinned Yarn 1.21.1 Camera.clipToSpace uses VISUAL / getCameraCollisionShape,
 * with eight rays offset by 0.1m. Inspected bytecode is recorded under
 * runtime/evidence/camera-collision-source-20261108. These are those actual voxel
 * boxes, not full-cell/player collision approximations. Native code applies the
 * camera clearance and clips its current look ray against the committed set. */
public final class GameplayCameraCollision {
    public static final int MAX_BOXES=512,HEX_CHARS_PER_BOX=24;
    private static final int GRID=16,ORIGIN_STEP=1024;
    // The transport and Lua decoder remain bounded at 16 packets of 32
    // boxes. Larger builds may have adjacent shapes before exact merging.
    private static final int MAX_LOCAL_BOXES=GameplayBlocksLedger.EXPLORE_BLOCKS*8;
    private static final double GRID_EPSILON=1e-7;
    private static final char[] HEX="0123456789abcdef".toCharArray();
    public record Snapshot(long generation,boolean complete,String boxes,int offsetX,int offsetZ) {
        public Snapshot(long generation,boolean complete,String boxes){this(generation,complete,boxes,0,0);}
        public Snapshot {
            if(generation<1||generation>10_000_000||boxes==null||boxes.length()>MAX_BOXES*HEX_CHARS_PER_BOX||
                    boxes.length()%HEX_CHARS_PER_BOX!=0||!boxes.matches("[0-9a-f]*")||(!complete&&!boxes.isEmpty())||
                    offsetX%ORIGIN_STEP!=0||offsetZ%ORIGIN_STEP!=0||Math.abs((long)offsetX)>GameplayTerrain.EXTENT||
                    Math.abs((long)offsetZ)>GameplayTerrain.EXTENT||boxes.isEmpty()&&(offsetX!=0||offsetZ!=0))
                throw new IllegalArgumentException("Invalid camera collision snapshot");
        }
        public JsonObject json(GroundSurface surface){
            var j=new JsonObject();j.addProperty("generation",generation);j.addProperty("complete",complete);j.addProperty("boxes",boxes);
            // MC (x,y,z) becomes native (origin.x+x, origin.y-z, origin.z+y).
            var origin=new JsonObject();origin.addProperty("x",surface.centerX()+offsetX);origin.addProperty("y",surface.centerY()-offsetZ);
            origin.addProperty("z",surface.centerZ()-GroundPatch.ANCHOR_Y);j.add("origin",origin);return j;
        }
    }
    private record QuantizedBox(int x0,int y0,int z0,int x1,int y1,int z1) implements Comparable<QuantizedBox> {
        @Override public int compareTo(QuantizedBox b){
            int value=Integer.compare(x0,b.x0);if(value!=0)return value;value=Integer.compare(y0,b.y0);if(value!=0)return value;
            value=Integer.compare(z0,b.z0);if(value!=0)return value;value=Integer.compare(x1,b.x1);if(value!=0)return value;
            value=Integer.compare(y1,b.y1);return value!=0?value:Integer.compare(z1,b.z1);
        }
        int low(int axis){return axis==0?x0:axis==1?y0:z0;}
        int high(int axis){return axis==0?x1:axis==1?y1:z1;}
        int compareSection(QuantizedBox other,int axis){
            for(int i=0;i<3;i++)if(i!=axis){
                int d=Integer.compare(low(i),other.low(i));if(d!=0)return d;
                d=Integer.compare(high(i),other.high(i));if(d!=0)return d;
            }
            return 0;
        }
        void append(StringBuilder out,int dx,int dz){
            for(int n:new int[]{x0-dx,y0,z0-dz,x1-dx,y1,z1-dz}){
                if(n<Short.MIN_VALUE||n>Short.MAX_VALUE)throw new IllegalArgumentException("Camera box exceeds local grid");
                int bits=n&0xffff;for(int shift=12;shift>=0;shift-=4)out.append(HEX[(bits>>>shift)&15]);
            }
        }
    }
    // Merge only boxes that share an entire face. Their union is exactly
    // one allowed <=2m box, including after KCD expands it for clearance.
    // Partial faces, fence gaps and different stair heights stay separate.
    private static TreeSet<QuantizedBox> compact(TreeSet<QuantizedBox> source){
        var list=new ArrayList<>(source);
        for(int axis=0;axis<3;axis++){
            int along=axis;
            list.sort((a,b)->{
                int section=a.compareSection(b,along);
                return section!=0?section:a.compareTo(b);
            });
            int n=0;
            for(int i=0;i<list.size();i++){
                var b=list.get(i);
                if(n>0){
                    var a=list.get(n-1);
                    if(a.high(axis)==b.low(axis)&&b.high(axis)-a.low(axis)<=2*GRID&&a.compareSection(b,axis)==0){
                        list.set(n-1,new QuantizedBox(a.x0,a.y0,a.z0,b.x1,b.y1,b.z1));
                        continue;
                    }
                }
                list.set(n++,b);
            }
            list.subList(n,list.size()).clear();
        }
        return new TreeSet<>(list);
    }

    private Snapshot latest;
    // A block can change shape with the player or its neighbours without
    // changing its name. Compare the *current* local boxes before reusing a
    // packet. Neither a VoxelShape identity nor the ledger revision suffices.
    // A null box list denotes Minecraft's canonical full cube.
    private record Element(BlockPos pos,List<Box> boxes) {}
    private Element[] previous;
    private boolean latestExplore;
    private final Comparison comparison=new Comparison();
    private static final class Comparison implements VoxelShapes.BoxConsumer {
        private List<Box> expected;
        private int index;
        boolean same(VoxelShape shape,List<Box> boxes){
            if(boxes==null)return shape==VoxelShapes.fullCube();
            if(shape==null)return false;
            if(shape==VoxelShapes.empty())return boxes.isEmpty();
            expected=boxes;
            index=0;
            shape.forEachBox(this);
            expected=null;
            return index==boxes.size();
        }
        @Override public void consume(double x0,double y0,double z0,double x1,double y1,double z1){
            if(index<0||index>=expected.size()){index=-1;return;}
            var b=expected.get(index++);
            if(b.minX!=x0||b.minY!=y0||b.minZ!=z0||b.maxX!=x1||b.maxY!=y1||b.maxZ!=z1)index=-1;
        }
    }
    private boolean unchanged(Map<BlockPos,VoxelShape> shapes){
        if(previous==null||previous.length!=shapes.size())return false;
        for(var entry:previous)if(!comparison.same(shapes.get(entry.pos()),entry.boxes()))return false;
        return true;
    }
    /** The caller must supply only current, server-confirmed owned states.
     * Any incomplete/unsupported set collapses the native orbit, never truncates
     * obstacles. Recomputing shapes also catches context-dependent changes that
     * do not replace the immutable ledger map. Unchanged bytes reuse a snapshot. */
    public Snapshot capture(Map<BlockPos,VoxelShape> shapes){
        return capture(shapes,false);
    }
    /** Explore supplies only the owned neighbourhood around this server player.
     * Validate even cache hits. Moving the player alone must never shift boxes. */
    public Snapshot capture(Map<BlockPos,VoxelShape> shapes,double playerX,double playerZ){
        if(shapes==null||shapes.size()>GameplayBlocksLedger.EXPLORE_BLOCKS||!Double.isFinite(playerX)||!Double.isFinite(playerZ)
                ||Math.abs(playerX)>GameplayTerrain.EXTENT||Math.abs(playerZ)>GameplayTerrain.EXTENT)return unavailable();
        for(var p:shapes.keySet()){
            if(p==null||p.getX()< -GameplayTerrain.EXTENT||p.getX()>=GameplayTerrain.EXTENT
                    ||p.getZ()< -GameplayTerrain.EXTENT||p.getZ()>=GameplayTerrain.EXTENT||p.getY()< -56||p.getY()>314
                    ||Math.abs(p.getX()+.5-playerX)>16||Math.abs(p.getZ()+.5-playerZ)>16)return unavailable();
        }
        return capture(shapes,true);
    }
    private Snapshot capture(Map<BlockPos,VoxelShape> shapes,boolean explore){
        if(shapes==null||shapes.size()>(explore?GameplayBlocksLedger.EXPLORE_BLOCKS:GameplayBlocksLedger.MAX_BLOCKS))return unavailable();
        try{
            if(latestExplore==explore&&unchanged(shapes))return latest;
            var elements=new Element[shapes.size()];
            int count=0,retained=0;
            var boxes=new TreeSet<QuantizedBox>();
            int minX=Integer.MAX_VALUE,minZ=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,maxZ=Integer.MIN_VALUE;
            for(var entry:shapes.entrySet()){
                if(entry.getKey()==null||entry.getValue()==null)return unavailable();
                var local=entry.getValue().getBoundingBoxes();
                retained+=local.size();
                if(retained>MAX_LOCAL_BOXES)return unavailable();
                elements[count++]=new Element(entry.getKey().toImmutable(),
                        entry.getValue()==VoxelShapes.fullCube()?null:List.copyOf(local));
                for(var box:local){
                    var q=quantize(box.offset(entry.getKey()));
                    if(explore){
                        if(q.y0< -56*GRID||q.y1>316*GRID||box.minX< -1||box.maxX>2||box.minZ< -1||box.maxZ>2)return unavailable();
                        minX=Math.min(minX,q.x0);minZ=Math.min(minZ,q.z0);
                        maxX=Math.max(maxX,q.x1);maxZ=Math.max(maxZ,q.z1);
                    }
                    boxes.add(q);
                }
            }
            if(shapes.size()>GameplayBlocksLedger.LEGACY_BLOCKS)boxes=compact(boxes);
            if(boxes.size()>MAX_BOXES){
                // Never clip away an obstacle to meet a wire budget. Keep
                // checking all shapes but avoid sorting the same overflow
                // every tick while the orbit is safely retracted.
                previous=elements;
                latestExplore=explore;
                return publish(false,"",0,0);
            }
            int ox=origin(minX,maxX),oz=origin(minZ,maxZ);
            var encoded=new StringBuilder(boxes.size()*HEX_CHARS_PER_BOX);
            for(var box:boxes)box.append(encoded,ox*GRID,oz*GRID);
            var snapshot=publish(true,encoded.toString(),ox,oz);
            previous=elements;
            latestExplore=explore;
            return snapshot;
        }catch(IllegalArgumentException invalid){return unavailable();}
    }
    // Keep the original origin on each axis as long as all endpoints fit.
    // Otherwise snap the lowest endpoint, never a changing player coordinate.
    private static int origin(int low,int high){
        if(low>=Short.MIN_VALUE&&high<=Short.MAX_VALUE)return 0;
        return Math.floorDiv(low+ORIGIN_STEP*GRID/2,ORIGIN_STEP*GRID)*ORIGIN_STEP;
    }
    public Snapshot unavailable(){previous=null;return publish(false,"",0,0);}
    private Snapshot publish(boolean complete,String boxes,int ox,int oz){
        if(latest!=null&&latest.complete()==complete&&latest.boxes().equals(boxes)&&latest.offsetX()==ox&&latest.offsetZ()==oz)return latest;
        latest=new Snapshot(latest==null?1:latest.generation()+1,complete,boxes,ox,oz);return latest;
    }
    private static QuantizedBox quantize(Box box){
        int x0=coordinate(box.minX),y0=coordinate(box.minY),z0=coordinate(box.minZ),x1=coordinate(box.maxX),y1=coordinate(box.maxY),z1=coordinate(box.maxZ);
        if(x0>=x1||y0>=y1||z0>=z1||x1-x0>32||y1-y0>32||z1-z0>32)throw new IllegalArgumentException("Empty or oversized camera box");return new QuantizedBox(x0,y0,z0,x1,y1,z1);
    }
    private static int coordinate(double value){
        double scaled=value*GRID,rounded=Math.rint(scaled);
        if(!Double.isFinite(scaled)||Math.abs(scaled-rounded)>GRID_EPSILON||Math.abs(rounded)>GameplayTerrain.EXTENT*GRID)
            throw new IllegalArgumentException("Camera shape outside exact terrain grid");
        return (int)rounded;
    }
}
