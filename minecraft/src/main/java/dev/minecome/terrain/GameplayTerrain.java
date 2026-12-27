package dev.minecome.terrain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.function.Function;

/** Immutable additive terrain. The base capture remains the coordinate and protocol anchor. */
public final class GameplayTerrain implements GroundSurface {
    public static final int TILE_SIZE=8, MAX_TILES=32_768, MAX_TILE_OFFSET=1024;
    private static final int HALF=TILE_SIZE/2, STRIDE=TILE_SIZE+1;
    public static final int EXTENT=MAX_TILE_OFFSET*TILE_SIZE+HALF;

    public record Tile(int tx,int tz,GroundPatch patch) {}

    /** A single immutable page in guest coordinates. The capture itself stays in native coordinates. */
    private record Page(int ordinal,Tile tile,List<GroundPatch.Slab> slabs) {
        List<GroundPatch.Cell> cells(){return ordinal==0?tile.patch().cells():GroundPatch.cellsFor(slabs);}
        static Page create(int ordinal,Tile tile){
            var patch=tile.patch();
            if(patch.slabs().size()!=TILE_SIZE*TILE_SIZE)throw new IllegalArgumentException("Incomplete terrain columns");
            if(ordinal==0)return new Page(0,tile,patch.slabs());
            int dx=TILE_SIZE*tile.tx(),dz=TILE_SIZE*tile.tz();
            var slabs=new ArrayList<GroundPatch.Slab>(patch.slabs().size());
            for(var s:patch.slabs())slabs.add(new GroundPatch.Slab(s.minX()+dx,s.minY(),s.minZ()+dz,
                    s.maxX()+dx,s.maxY(),s.maxZ()+dz));
            var shared=List.copyOf(slabs);
            var relative=GroundPatch.relativeView(patch,dx,dz,shared);
            return new Page(ordinal,new Tile(tile.tx(),tile.tz(),relative),shared);
        }
    }

    /** Persistent radix tree. Both tile keys and admission ordinals fit in 25 bits.
     * Inserting a page copies only five small arrays. No tree links back to an old root. */
    private static final class Index {
        private static final int BITS=5, WIDTH=1<<BITS, MASK=WIDTH-1, SHIFT=20;
        static final Index EMPTY=new Index(null);
        private final Object[] root;
        private Index(Object[] root){this.root=root;}
        Page get(int key){
            var node=root;
            for(int shift=SHIFT;shift>0;shift-=BITS){
                if(node==null)return null;
                node=(Object[])node[(key>>>shift)&MASK];
            }
            return node==null?null:(Page)node[key&MASK];
        }
        Index with(int key,Page page){return new Index(insert(root,SHIFT,key,page));}
        private static Object[] insert(Object[] node,int shift,int key,Page page){
            var copy=node==null?new Object[WIDTH]:node.clone();
            int slot=(key>>>shift)&MASK;
            copy[slot]=shift==0?page:insert((Object[])copy[slot],shift-BITS,key,page);
            return copy;
        }
    }

    private final GroundPatch base;
    private final Index spatial,ordered;
    private final Page latest;
    // Page identity distinguishes branches, even when the tile bytes and generation agree.
    private final Page predecessor;
    private final List<Tile> tiles;
    private final MessageDigest proof;
    private final String digest;

    private GameplayTerrain(GroundPatch base,GameplayTerrain previous,Tile tile){
        this.base=base;
        predecessor=previous==null?null:previous.latest;
        latest=Page.create(previous==null?0:previous.tileCount(),tile);
        spatial=(previous==null?Index.EMPTY:previous.spatial).with(key(tile.tx(),tile.tz()),latest);
        ordered=(previous==null?Index.EMPTY:previous.ordered).with(latest.ordinal(),latest);
        tiles=new AbstractList<>(){
            @Override public int size(){return tileCount();}
            @Override public Tile get(int i){return ordered.get(Objects.checkIndex(i,size())).tile();}
        };

        // Keep the exact v1 byte stream. Forking the unfinalized digest makes a new
        // branch independent of its parent and avoids hashing the entire route again.
        var state=previous==null?null:copy(previous.proof);
        if(state==null){
            state=startProof(base);
            if(previous!=null)for(var old:previous.tiles)appendProof(state,old);
        }
        appendProof(state,tile);
        proof=copy(state); // A provider without cloning falls back to replay on the next admission.
        digest=HexFormat.of().formatHex(state.digest());
    }
    private static MessageDigest startProof(GroundPatch base){
        try{
            var state=MessageDigest.getInstance("SHA-256");
            state.update(("minecome_gameplay_coverage_v1\n"+base.sha256()+"\n").getBytes(StandardCharsets.UTF_8));
            return state;
        }catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    private static MessageDigest copy(MessageDigest state){
        if(state==null)return null;
        try{return (MessageDigest)state.clone();}
        catch(CloneNotSupportedException unsupported){return null;}
    }
    private static void appendProof(MessageDigest state,Tile tile){
        state.update((tile.tx()+","+tile.tz()+":"+tile.patch().sha256()+"\n").getBytes(StandardCharsets.UTF_8));
    }

    public static GameplayTerrain initial(GroundPatch base){
        Objects.requireNonNull(base);
        if(!base.wide())throw new IllegalArgumentException("Gameplay growth requires the wide base capture");
        if(!Set.of("live_kcd_ground_patch","standalone_fixture","standalone_ground_fixture").contains(base.sourceKind()))
            throw new IllegalArgumentException("Unsupported gameplay terrain provenance");
        return new GameplayTerrain(base,null,new Tile(0,0,base));
    }

    public GameplayTerrain admit(int tx,int tz,GroundPatch tile){
        Objects.requireNonNull(tile);
        if(!inBounds(tx,tz)||tileCount()>=MAX_TILES||hasTile(tx,tz))
            throw new IllegalArgumentException("Tile capacity, offset or duplicate");
        if(!tile.wide()||!tile.sourceKind().equals(base.sourceKind())||tile.centerX()!=centerX()+TILE_SIZE*tx||
                tile.centerY()!=centerY()-TILE_SIZE*tz||tile.centerZ()!=centerZ())
            throw new IllegalArgumentException("Tile moved anchor or changed provenance");
        boolean edge=false;
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
            if(dx==0&&dz==0)continue;
            var neighbor=page(tx+dx,tz+dz);
            if(neighbor==null)continue;
            if(dx==0||dz==0)edge=true;
            checkSeam(tile,neighbor.tile().patch(),dx,dz);
        }
        if(!edge)throw new IllegalArgumentException("Tile must share an admitted edge");
        return new GameplayTerrain(base,this,new Tile(tx,tz,tile));
    }
    private static void checkSeam(GroundPatch tile,GroundPatch neighbor,int dx,int dz){
        // GroundPatch already validated X/Y against the exact lattice (including
        // native float rounding). Compare at the shared lattice index, even for
        // a diagonal neighbor that contributes only one corner. Native +Y is -Z.
        for(int row=dz<0?TILE_SIZE:0;row<=(dz>0?0:TILE_SIZE);row++){
            for(int col=dx>0?TILE_SIZE:0;col<=(dx<0?0:TILE_SIZE);col++){
                var a=tile.points().get(row*STRIDE+col);
                var b=neighbor.points().get((row+dz*TILE_SIZE)*STRIDE+col-dx*TILE_SIZE);
                if(!near(a.z(),b.z())||!near(a.nx(),b.nx())||!near(a.ny(),b.ny())||!near(a.nz(),b.nz()))
                    throw new IllegalArgumentException("Captured tile edge disagrees with admitted terrain");
            }
        }
    }
    private static boolean near(double a,double b){return Math.abs(a-b)<=.0001;}
    private static boolean inBounds(int tx,int tz){
        return tx>=-MAX_TILE_OFFSET&&tx<=MAX_TILE_OFFSET&&tz>=-MAX_TILE_OFFSET&&tz<=MAX_TILE_OFFSET;
    }
    private static int key(int tx,int tz){return (tx+MAX_TILE_OFFSET)*(2*MAX_TILE_OFFSET+1)+tz+MAX_TILE_OFFSET;}
    private Page page(int tx,int tz){return inBounds(tx,tz)?spatial.get(key(tx,tz)):null;}

    public GroundPatch base(){return base;}
    public int generation(){return latest.ordinal();}
    public int tileCount(){return generation()+1;}
    public String digest(){return digest;}
    public List<Tile> tiles(){return tiles;}
    public boolean hasTile(int tx,int tz){return page(tx,tz)!=null;}
    public boolean isSuccessorOf(GameplayTerrain expected){return expected!=null&&predecessor==expected.latest&&generation()==expected.generation()+1;}
    public String run(){return base.run();}
    public String sourceKind(){return base.sourceKind();}
    public String sha256(){return base.sha256();}
    public double centerX(){return base.centerX();}
    public double centerY(){return base.centerY();}
    public double centerZ(){return base.centerZ();}
    public boolean wide(){return true;}
    // Server and client both verify the latest page's cells. Older cells
    // need only exist inside the active window, never for an entire route.
    private volatile List<GroundPatch.Cell> addedCells;
    @Override public List<GroundPatch.Cell> addedCells(){
        var result=addedCells;
        if(result==null)addedCells=result=latest.cells();
        return result;
    }

    // Full exports are only for diagnostics. Collision, rendering and admission
    // use the column, window and added-page accessors instead.
    private volatile List<GroundPatch.Point> exportedPoints;
    private volatile List<GroundPatch.Slab> exportedSlabs;
    private volatile List<GroundPatch.Cell> exportedCells;
    @Override public List<GroundPatch.Point> points(){
        var result=exportedPoints;
        if(result!=null)return result;
        var samples=new TreeMap<Integer,GroundPatch.Point>();
        for(var tile:tiles)for(var point:tile.patch().points()){
            int row=(point.index()-1)/STRIDE,col=(point.index()-1)%STRIDE;
            int x=tile.tx()*TILE_SIZE+col-HALF,z=tile.tz()*TILE_SIZE+HALF-row;
            samples.putIfAbsent((x+EXTENT)*(2*EXTENT+1)+z+EXTENT,point);
        }
        var list=new ArrayList<GroundPatch.Point>(samples.size());
        for(var p:samples.values())list.add(new GroundPatch.Point(list.size()+1,p.x(),p.y(),p.z(),p.nx(),p.ny(),p.nz()));
        exportedPoints=result=List.copyOf(list);
        return result;
    }
    @Override public List<GroundPatch.Slab> slabs(){
        var result=exportedSlabs;
        if(result==null)exportedSlabs=result=all(Page::slabs);
        return result;
    }
    @Override public List<GroundPatch.Cell> cells(){
        var result=exportedCells;
        if(result==null)exportedCells=result=all(Page::cells);
        return result;
    }
    private <T> List<T> all(Function<Page,List<T>> values){
        if(tileCount()==1)return values.apply(latest);
        var list=new ArrayList<T>(TILE_SIZE*TILE_SIZE*tileCount());
        for(int i=0;i<tileCount();i++)list.addAll(values.apply(ordered.get(i)));
        return Collections.unmodifiableList(list);
    }

    // Windows include whole intersecting tiles. A moving camera or player can
    // reuse the immutable values until a horizontal tile boundary is crossed.
    private record Window<T>(int x0,int z0,int x1,int z1,List<T> values) {}
    private volatile Window<GroundPatch.Slab> slabWindow;
    private volatile Window<GroundPatch.Cell> cellWindow;
    @Override public List<GroundPatch.Slab> slabsNear(double x,double z,int radius){
        var result=window(x,z,radius,slabWindow,Page::slabs);
        slabWindow=result;
        return result.values();
    }
    @Override public List<GroundPatch.Cell> cellsNear(double x,double z,int radius){
        var result=window(x,z,radius,cellWindow,Page::cells);
        cellWindow=result;
        return result.values();
    }
    private <T> Window<T> window(double x,double z,int radius,Window<T> cached,Function<Page,List<T>> values){
        if(!Double.isFinite(x)||!Double.isFinite(z)||radius<0)throw new IllegalArgumentException("Invalid terrain window");
        double left=Math.max(-EXTENT,x-radius),right=Math.min(EXTENT,x+radius);
        double low=Math.max(-EXTENT,z-radius),high=Math.min(EXTENT,z+radius);
        if(left>right||low>high||radius>0&&(left==right||low==high))
            return new Window<>(0,0,-1,-1,List.of());
        int x0=firstTile(left),x1=lastTile(left,right),z0=firstTile(low),z1=lastTile(low,high);
        if(cached!=null&&cached.x0()==x0&&cached.z0()==z0&&cached.x1()==x1&&cached.z1()==z1)return cached;
        var list=new ArrayList<T>();
        if((x1-x0+1)*(z1-z0+1)>tileCount()){
            // For sparse routes it can be cheaper to visit admitted pages only.
            for(int i=0;i<tileCount();i++){
                var page=ordered.get(i);
                var tile=page.tile();
                if(tile.tx()>=x0&&tile.tx()<=x1&&tile.tz()>=z0&&tile.tz()<=z1)list.addAll(values.apply(page));
            }
        }else{
            var pages=new ArrayList<Page>();
            for(int tx=x0;tx<=x1;tx++)for(int tz=z0;tz<=z1;tz++){
                var page=page(tx,tz);
                if(page!=null)pages.add(page);
            }
            pages.sort(Comparator.comparingInt(Page::ordinal));
            for(var page:pages)list.addAll(values.apply(page));
        }
        return new Window<>(x0,z0,x1,z1,Collections.unmodifiableList(list));
    }

    // Cell bounds are half-open. Round to integer columns before adding HALF
    // so doubles just below a tile seam do not round up into the next tile.
    private static int tileForColumn(int coordinate){return Math.floorDiv(coordinate+HALF,TILE_SIZE);}
    private static int firstTile(double min){return tileForColumn((int)Math.floor(min));}
    private static int lastTile(double min,double max){
        return min==max?firstTile(min):tileForColumn((int)Math.ceil(max)-1);
    }
    GroundPatch.Slab slabAt(int x,int z){
        if(x< -EXTENT||x>=EXTENT||z< -EXTENT||z>=EXTENT)return null;
        int tx=tileForColumn(x),tz=tileForColumn(z);
        var page=page(tx,tz);
        if(page==null)return null;
        int row=tz*TILE_SIZE+HALF-1-z,col=x-tx*TILE_SIZE+HALF;
        return page.slabs().get(row*TILE_SIZE+col);
    }
    public double heightAt(double x,double z){
        if(!Double.isFinite(x)||!Double.isFinite(z))throw new IllegalArgumentException("Invalid height position");
        var slab=slabAt((int)Math.floor(x),(int)Math.floor(z));
        if(slab==null)throw new IllegalArgumentException("Outside admitted terrain");
        return slab.maxY();
    }
    public boolean containsFeet(double x,double z,double margin){
        if(!Double.isFinite(margin)||margin<0||margin>=HALF)return false;
        return containsRectangle(x-margin,z-margin,x+margin,z+margin);
    }
    /** Every admitted tile is complete. Test all touched tiles, including interior holes. */
    public boolean containsRectangle(double minX,double minZ,double maxX,double maxZ){
        if(!Double.isFinite(minX)||!Double.isFinite(minZ)||!Double.isFinite(maxX)||!Double.isFinite(maxZ)||
                minX>maxX||minZ>maxZ||minX< -EXTENT||minZ< -EXTENT||maxX>EXTENT||maxZ>EXTENT)return false;
        int x0=firstTile(minX),x1=lastTile(minX,maxX),z0=firstTile(minZ),z1=lastTile(minZ,maxZ);
        if((x1-x0+1)*(z1-z0+1)>tileCount())return false;
        for(int tx=x0;tx<=x1;tx++)for(int tz=z0;tz<=z1;tz++)if(!hasTile(tx,tz))return false;
        return true;
    }
    public double groundForFeet(double x,double z,double radius){
        if(!containsFeet(x,z,radius))throw new IllegalArgumentException("Feet extend outside admitted terrain");
        if(radius==0)return heightAt(x,z);
        double high=Double.NEGATIVE_INFINITY;
        for(int ix=(int)Math.floor(x-radius);ix<(int)Math.ceil(x+radius);ix++)
            for(int iz=(int)Math.floor(z-radius);iz<(int)Math.ceil(z+radius);iz++)
                high=Math.max(high,slabAt(ix,iz).maxY());
        if(!Double.isFinite(high))throw new IllegalArgumentException("No terrain beneath feet");
        return high;
    }
}
