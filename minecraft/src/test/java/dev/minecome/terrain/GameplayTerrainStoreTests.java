package dev.minecome.terrain;

import com.google.gson.*;
import dev.minecome.gameplay.GameplayWorld;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** On-disk coverage, migration and failed publication. No Minecraft client or server is started. */
public final class GameplayTerrainStoreTests {
    private static int checks;
    private interface Action{void run()throws Exception;}
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static void reject(Action action,String message)throws Exception{
        try{action.run();throw new AssertionError(message);}
        catch(IOException expected){checks++;}
    }

    private record Fixture(Path root,GameplayWorld save,GroundPatch base,GameplayTerrainStore store) implements AutoCloseable {
        Path path(){return store.path();}
        Path segment(String hash){return path().resolveSibling("segment-"+hash+".json");}
        JsonObject manifest()throws IOException{return JsonParser.parseString(Files.readString(path())).getAsJsonObject();}
        GameplayTerrainStore reopen()throws IOException{return GameplayTerrainStore.open(save,base);}
        @Override public void close()throws IOException{
            try(var files=Files.walk(root)){
                for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);
            }
        }
    }
    private static Fixture fixture()throws Exception{
        Path root=Files.createTempDirectory("minecome-segment-tests-").toRealPath();
        var save=GameplayWorld.prepare(root.resolve("runtime/instance/saves"),root);
        var directory=Files.createDirectory(save.directory().resolve("minecome-terrain"));
        var original=Files.writeString(directory.resolve("ground-patch.json"),GameplayTerrainTests.patch(0,0).toString());
        var base=GroundPatch.read(original,true);
        return new Fixture(root,save,base,GameplayTerrainStore.open(save,base));
    }

    private static String raw(int tx){
        var tile=GameplayTerrainTests.patch(tx,0);
        // A steeper grade in the third segment rises beyond the old +/-8 m envelope.
        if(tx>=70)for(var item:tile.getAsJsonArray("points")){
            var point=item.getAsJsonObject();
            int col=(point.get("index").getAsInt()-1)%9;
            point.addProperty("z",point.get("z").getAsDouble()+.8*(tx==70?col:8));
        }
        return tile.toString();
    }
    private static void append(GameplayTerrainStore store,int tx)throws IOException{
        var before=store.surface();
        String raw=raw(tx);
        var tile=GroundPatch.explorationTile(raw.getBytes(StandardCharsets.UTF_8));
        store.persist(before,before.admit(tx,0,tile),raw);
    }
    private static void grow(GameplayTerrainStore store,int target)throws IOException{
        for(int i=store.surface().generation()+1;i<=target;i++)append(store,i);
    }
    private static String sha256(byte[] bytes)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
    public static void main(String[] args)throws Exception{
        if(Arrays.equals(args,new String[]{"benchmark"})){
            longRoute();
            return;
        }
        if(Arrays.equals(args,new String[]{"fixture"})){
            // Optional standalone interoperability fixture for the host reader.
            var f=fixture();
            grow(f.store(),65);
            System.out.println(f.path());
            return;
        }
        run();
    }
    /** Optional disk workload. Keep thousands of forced writes out of ordinary regression runs. */
    private static void longRoute()throws Exception{
        try(var f=fixture()){
            long started=System.nanoTime();
            var elapsed=new long[64*80-1];
            for(int z=0;z<80;z++)for(int i=0;i<64;i++){
                if(z==0&&i==0)continue;
                int x=(z&1)==0?i:63-i;
                String raw=GameplayTerrainTests.patch(x,z).toString();
                var tile=GroundPatch.explorationTile(raw.getBytes(StandardCharsets.UTF_8));
                var before=f.store().surface();
                var next=before.admit(x,z,tile);
                long at=System.nanoTime();
                f.store().persist(before,next,raw);
                elapsed[before.generation()]=System.nanoTime()-at;
            }
            long reopening=System.nanoTime();
            var replay=f.reopen().surface();
            long end=System.nanoTime();
            check(replay.generation()==elapsed.length&&replay.digest().equals(f.store().surface().digest()),"Large save exact replay");
            check(replay.containsRectangle(-4,-4,508,636),"Large save has no internal coverage gaps");
            var early=Arrays.copyOfRange(elapsed,0,512);
            var late=Arrays.copyOfRange(elapsed,elapsed.length-512,elapsed.length);
            Arrays.sort(early);
            Arrays.sort(late);
            Arrays.sort(elapsed);
            System.out.printf(Locale.ROOT,"GameplayTerrainStoreTests %d tiles, save %.2fs, reopen %.2fs, first/last 512 median %.2f/%.2fms, p95 %.2fms, max %.2fms%n",
                    replay.tileCount(),(reopening-started)/1e9,(end-reopening)/1e9,early[256]/1e6,late[256]/1e6,
                    elapsed[elapsed.length*95/100]/1e6,elapsed[elapsed.length-1]/1e6);
        }
    }
    static void run()throws Exception{
        checks=0;
        try(var f=fixture()){
            long start=System.nanoTime();
            grow(f.store(),31);
            check(f.manifest().get("schema").getAsInt()==1&&!f.manifest().has("segments"),"Short routes retain the legacy format");
            var stale=f.reopen();
            append(f.store(),32);
            checkLayout(f,1,0);
            reject(()->append(stale,32),"Stale writer must not replace a committed manifest");
            var first=f.manifest().getAsJsonArray("segments").get(0).getAsString();
            var file=f.segment(first);
            var stamp=Files.getLastModifiedTime(file);
            grow(f.store(),63);
            checkLayout(f,1,31);
            append(f.store(),64);
            checkLayout(f,2,0);
            grow(f.store(),99);
            checkLayout(f,3,3);
            check(Files.getLastModifiedTime(file).equals(stamp)&&sha256(Files.readAllBytes(file)).equals(first),"Previous segment remains untouched");
            var restored=f.reopen().surface();
            check(restored.heightAt(792,0)>72&&restored.heightAt(560,0)>72,"Extended terrain elevation and steep grade survive reopen");
            check(restored.digest().equals(f.store().surface().digest())&&restored.cells().equals(f.store().surface().cells()),"All pages replay in their exact original order");
            System.out.println("GameplayTerrainStoreTests persisted 99 additions and reopened, elapsed_ms="+(System.nanoTime()-start)/1_000_000L);
            checkCorruption(f);
        }
        checkLegacyAndRetry();
        System.out.println("GameplayTerrainStoreTests: "+checks+" checks passed");
    }
    private static JsonObject legacy(Fixture f)throws Exception{
        var root=f.manifest();
        var list=new JsonArray();
        for(var hash:root.remove("segments").getAsJsonArray()){
            var segment=f.segment(hash.getAsString());
            list.addAll(JsonParser.parseString(Files.readString(segment)).getAsJsonObject().getAsJsonArray("tiles"));
        }
        list.addAll(root.getAsJsonArray("tiles"));
        root.add("tiles",list);
        root.addProperty("schema",1);
        root.addProperty("kind","minecome_gameplay_coverage_v1");
        return root;
    }
    private static void checkLegacyAndRetry()throws Exception{
        try(var f=fixture()){
            grow(f.store(),32);
            var legacy32=legacy(f).toString();
            Files.writeString(f.path(),legacy32);
            var migrated=f.reopen();
            check(migrated.surface().generation()==32&&Files.readString(f.path()).equals(legacy32),"Opening a legacy 32-entry save does not migrate it");
            append(migrated,33);
            checkLayout(f,1,1);
            grow(migrated,63);
            String legacy63=legacy(f).toString();
            append(migrated,64);
            String committed=Files.readString(f.path());
            var hashes=f.manifest().getAsJsonArray("segments");
            var first=f.segment(hashes.get(0).getAsString());
            var second=f.segment(hashes.get(1).getAsString());
            var firstTime=Files.getLastModifiedTime(first);
            Files.writeString(f.path(),legacy(f).toString());
            reject(f::reopen,"An oversized v1 manifest must not be read as an allowed migration");

            // Simulate a crash after completing one segment but before committing the root.
            // A foreign file occupies the name of the second segment.
            Files.writeString(f.path(),legacy63);
            Files.writeString(second,"{}");
            var old=f.reopen();
            var before=old.surface();
            check(before.generation()==63&&Files.readString(f.path()).equals(legacy63),"Legacy route still opens with orphan segments");
            reject(()->append(old,64),"Conflicting segment must not be replaced");
            check(old.surface()==before&&Files.readString(f.path()).equals(legacy63)&&Files.readString(second).equals("{}"),"Failed publication preserves save, memory and conflict");
            Files.delete(second);
            append(old,64);
            checkLayout(f,2,0);
            check(Files.readString(f.path()).equals(committed)&&Files.getLastModifiedTime(first).equals(firstTime),"Retry reproduces exact manifest without rewriting first segment");
            var saved=old.surface();
            try{
                Thread.currentThread().interrupt();
                reject(()->append(old,65),"Interrupted write must fail");
            }finally{Thread.interrupted();}
            check(old.surface()==saved&&Files.readString(f.path()).equals(committed),"Interrupted staging leaves no newer generation visible");
            try(var files=Files.list(f.path().getParent())){
                check(files.noneMatch(file->file.getFileName().toString().endsWith(".tmp")),"Handled interruptions clean up staging files");
            }
            append(old,65);
            checkLayout(f,2,1);
        }
    }
    private static void checkCorruption(Fixture f)throws Exception{
        var root=f.manifest();
        var previous=Files.readString(f.path());
        String hash=root.getAsJsonArray("segments").get(0).getAsString();
        var first=f.segment(hash);
        var original=Files.readString(first);
        var saved=f.store().surface();
        Files.delete(f.path());
        reject(f::reopen,"Missing manifest must not initialize a new route over saved segments");
        check(Files.notExists(f.path())&&Files.readString(first).equals(original),"Missing manifest leaves saved segments untouched and no replacement root");
        Files.writeString(f.path(),previous,StandardOpenOption.CREATE_NEW);
        check(f.reopen().surface().digest().equals(saved.digest()),"Restoring the original manifest recovers the whole route");
        Files.writeString(first,original+" ");
        reject(()->append(f.store(),100),"Segment edited after open must block publication");
        check(f.store().surface()==saved&&Files.readString(f.path()).equals(previous)&&Files.readString(first).equals(original+" "),"Edited segment and prior manifest preserved");
        reject(f::reopen,"Reopen verifies segment bytes even for a whitespace-only edit");
        Files.delete(first);
        reject(f::reopen,"Missing segment must not allow a partial route");
        Files.createDirectory(first);
        reject(f::reopen,"Directory cannot masquerade as a terrain segment");
        Files.delete(first);
        var target=Files.writeString(first.resolveSibling("external.json"),original);
        try{
            Files.createSymbolicLink(first,target.getFileName());
            reject(f::reopen,"Segment symlink must not be followed, even when the content matches");
        }catch(UnsupportedOperationException|FileSystemException unavailable){
            System.out.println("GameplayTerrainStoreTests symbolic link fixture unavailable: "+unavailable.getMessage());
        }finally{Files.deleteIfExists(first);}
        Files.writeString(first,original);
        for(var edit:List.of("empty","duplicate","name","uppercase","path","non_string","order","length","kind","inline","generation","unknown")){
            var bad=root.deepCopy();
            var segments=bad.getAsJsonArray("segments");
            switch(edit){
                case "empty" -> bad.add("segments",new JsonArray());
                case "duplicate" -> segments.set(1,segments.get(0));
                case "name" -> segments.set(0,new JsonPrimitive("0".repeat(63)));
                case "uppercase" -> segments.set(0,new JsonPrimitive(hash.toUpperCase(Locale.ROOT)));
                case "path" -> segments.set(0,new JsonPrimitive("../"+hash));
                case "non_string" -> segments.set(0,new JsonPrimitive(7));
                case "order" -> {segments.set(0,segments.get(1));segments.set(1,new JsonPrimitive(hash));}
                case "length" -> {while(segments.size()<1024)segments.add(hash);}
                case "kind" -> bad.addProperty("kind","minecome_gameplay_coverage_v1");
                case "inline" -> {
                    var tail=bad.getAsJsonArray("tiles");
                    while(tail.size()<32)tail.add(tail.get(0));
                    bad.addProperty("generation",128);
                }
                case "generation" -> bad.addProperty("generation",100);
                case "unknown" -> bad.addProperty("unknown",42);
            }
            Files.writeString(f.path(),bad.toString());
            reject(f::reopen,"Malformed v2 manifest refused: "+edit);
        }
        var changed=JsonParser.parseString(original).getAsJsonObject();
        changed.getAsJsonArray("tiles").get(4).getAsJsonObject().addProperty("sha256","0".repeat(64));
        rejectSegment(f,root,changed.toString().getBytes(StandardCharsets.UTF_8),"Raw tile hash enforced inside correctly hashed segment");
        changed.getAsJsonArray("tiles").remove(4);
        rejectSegment(f,root,changed.toString().getBytes(StandardCharsets.UTF_8),"Incomplete segment rejected");
        rejectSegment(f,root,("{\"other\":1,"+original.substring(1)).getBytes(StandardCharsets.UTF_8),"Additional fields not allowed in a segment");
        rejectSegment(f,root,("{\"tiles\":[],"+original.substring(1)).getBytes(StandardCharsets.UTF_8),"Duplicate segment keys refused");
        rejectSegment(f,root,new byte[]{(byte)0xc3,0x28},"Malformed segment UTF-8 rejected");
        rejectSegment(f,root,new byte[GameplayTerrainStore.MAX_BYTES+1],"Oversized segment refused");
        Files.writeString(f.path(),previous);
        check(f.reopen().surface().digest().equals(saved.digest()),"Corruption checks do not discard the last intact route");
    }
    private static void rejectSegment(Fixture f,JsonObject root,byte[] bytes,String reason)throws Exception{
        var changed=root.deepCopy();
        var hash=sha256(bytes);
        Files.write(f.segment(hash),bytes,StandardOpenOption.CREATE_NEW);
        changed.getAsJsonArray("segments").set(0,new JsonPrimitive(hash));
        Files.writeString(f.path(),changed.toString());
        reject(f::reopen,reason);
    }
    private static void checkLayout(Fixture f,int segments,int tail)throws Exception{
        var root=f.manifest();
        check(root.get("schema").getAsInt()==2&&root.get("kind").getAsString().equals("minecome_gameplay_coverage_v2"),"Segmented schema and kind");
        var hashes=root.getAsJsonArray("segments");
        check(hashes.size()==segments&&root.getAsJsonArray("tiles").size()==tail&&root.get("generation").getAsInt()==segments*32+tail,"Segment and tail lengths agree with generation");
        int ordinal=1;
        for(var item:hashes){
            String hash=item.getAsString();
            var file=f.segment(hash);
            check(hash.matches("[a-f0-9]{64}")&&sha256(Files.readAllBytes(file)).equals(hash),"Segment name hashes the exact stored bytes");
            var part=JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            var list=part.getAsJsonArray("tiles");
            check(part.size()==1&&list.size()==32,"Segment contains exactly 32 tile records");
            for(var tile:list)check(tile.getAsJsonObject().get("tx").getAsInt()==ordinal++,"Segment entry order");
        }
        for(var tile:root.getAsJsonArray("tiles"))check(tile.getAsJsonObject().get("tx").getAsInt()==ordinal++,"Inline tail follows all segments");
        check(f.reopen().surface().digest().equals(root.get("digest").getAsString()),"Published coverage can be reconstructed immediately");
    }
}
