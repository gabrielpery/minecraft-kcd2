package dev.minecome.terrain;

import com.google.gson.*;
import com.google.gson.stream.*;
import dev.minecome.gameplay.GameplayWorld;
import java.io.*;
import java.math.BigDecimal;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.charset.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;

/** The manifest is the only commit point. Read or publish on the file worker or during
 * initial load. Both formats retain the original ordered coverage digest and anchor. */
public final class GameplayTerrainStore {
    public static final int MAX_BYTES=8*1024*1024;
    private static final int LEGACY_LIMIT=63, SEGMENT_SIZE=32;
    private static final int MAX_SEGMENTS=(GameplayTerrain.MAX_TILES-1)/SEGMENT_SIZE;
    private static final int MAX_JSON_VALUES=16+MAX_SEGMENTS+5*LEGACY_LIMIT;
    private static final Pattern HASH=Pattern.compile("[a-f0-9]{64}");
    private static final String V1="minecome_gameplay_coverage_v1", V2="minecome_gameplay_coverage_v2";
    private record Stamp(long size,FileTime modified,FileTime created,Object key) {}
    private record Segment(String hash,Path file,Stamp stamp) {}

    private final GameplayWorld save;
    private final Path directory,path;
    private GameplayTerrain surface;
    private byte[] previous;
    private List<Segment> segments=List.of();
    // Only this short tail is serialized again. Legacy saves may have up to 63
    // entries here until the first successful admission migrates them.
    private List<JsonObject> tail=List.of();

    private GameplayTerrainStore(GameplayWorld save,GroundPatch base)throws IOException{
        this.save=save;
        directory=save.directory().resolve("minecome-terrain");
        path=directory.resolve("coverage.json");
        verifyDirectory();
        surface=GameplayTerrain.initial(base);
        if(Files.notExists(path,LinkOption.NOFOLLOW_LINKS)){
            // A first Explore attachment can have an existing base binding.
            // Segments prove an earlier manifest existed. Only that manifest
            // identifies their committed order and any remaining inline tiles.
            try(var files=Files.newDirectoryStream(directory,"segment-*.json")){
                if(files.iterator().hasNext())throw new IOException("Terrain coverage manifest missing, preserving saved segments");
            }catch(DirectoryIteratorException e){throw e.getCause();}
            var bytes=manifest(surface,segments,tail);
            publish(bytes,segments);
            previous=bytes;
            return;
        }
        previous=read(path,stamp(path));
        try{restore(parse(previous));}
        catch(RuntimeException e){throw new IOException("Invalid saved terrain coverage",e);}
    }
    public static GameplayTerrainStore open(GameplayWorld save,GroundPatch base)throws IOException{
        return new GameplayTerrainStore(save,base);
    }
    public synchronized GameplayTerrain surface(){return surface;}
    public Path path(){return path;}

    private void restore(JsonObject root)throws IOException{
        int schema=integer(root,"schema");
        if(schema==1)keys(root,"schema","kind","world_id","patch_run","patch_sha256","generation","digest","tiles");
        else if(schema==2)keys(root,"schema","kind","world_id","patch_run","patch_sha256","generation","digest","segments","tiles");
        else throw new IOException("Unknown coverage schema");
        if(!text(root,"kind").equals(schema==1?V1:V2)||!text(root,"world_id").equals(save.id().toString())||
                !text(root,"patch_run").equals(surface.run())||!text(root,"patch_sha256").equals(surface.sha256()))
            throw new IOException("Coverage identity differs");

        int generation=integer(root,"generation");
        var entries=root.getAsJsonArray("tiles");
        if(generation<0||generation>=GameplayTerrain.MAX_TILES)throw new IOException("Coverage generation outside capacity");
        if(schema==1){
            if(entries.size()!=generation||generation>LEGACY_LIMIT)throw new IOException("Invalid legacy coverage length");
        }else{
            var hashes=root.getAsJsonArray("segments");
            if(hashes.isEmpty()||hashes.size()>MAX_SEGMENTS||entries.size()>=SEGMENT_SIZE||
                    hashes.size()*SEGMENT_SIZE+entries.size()!=generation)throw new IOException("Invalid segmented coverage length");
            var restored=new ArrayList<Segment>(hashes.size());
            var seen=new HashSet<String>();
            for(var value:hashes){
                var hash=value.getAsJsonPrimitive();
                if(!hash.isString()||!HASH.matcher(hash.getAsString()).matches()||!seen.add(hash.getAsString()))
                    throw new IOException("Invalid or repeated coverage segment hash");
                restored.add(restoreSegment(hash.getAsString()));
            }
            segments=List.copyOf(restored);
        }
        var inline=new ArrayList<JsonObject>(entries.size());
        for(var entry:entries){
            var object=entry.getAsJsonObject();
            restoreTile(object);
            inline.add(object);
        }
        if(generation!=surface.generation()||!text(root,"digest").equals(surface.digest()))
            throw new IOException("Coverage digest or generation differs");
        tail=List.copyOf(inline);
    }

    private Segment restoreSegment(String hash)throws IOException{
        var file=segmentPath(hash);
        var stamp=stamp(file);
        var bytes=read(file,stamp);
        if(!sha256(bytes).equals(hash))throw new IOException("Saved terrain segment content changed");
        var object=parse(bytes);
        keys(object,"tiles");
        var entries=object.getAsJsonArray("tiles");
        if(entries.size()!=SEGMENT_SIZE)throw new IOException("Incomplete saved terrain segment");
        for(var entry:entries)restoreTile(entry.getAsJsonObject());
        return new Segment(hash,file,stamp);
    }

    private void restoreTile(JsonObject entry)throws IOException{
        keys(entry,"tx","tz","sha256","json");
        var tile=parseTile(text(entry,"json"));
        if(!text(entry,"sha256").equals(tile.sha256()))throw new IOException("Saved tile bytes changed");
        surface=surface.admit(integer(entry,"tx"),integer(entry,"tz"),tile);
    }
    private static GroundPatch parseTile(String raw)throws IOException{
        if(raw==null||raw.length()>GroundPatch.MAX_BYTES)throw new IOException("Invalid saved tile length");
        return GroundPatch.explorationTile(utf8(raw));
    }

    /** Publish the exact candidate before movement can use its new columns. An interruption
     * may leave a complete, unreferenced segment, which the identical retry can reuse. */
    public synchronized void persist(GameplayTerrain expected,GameplayTerrain next,String rawTileJson)throws IOException{
        if(surface!=expected||next==null||!next.isSuccessorOf(expected))throw new IOException("Coverage predecessor changed");
        var added=next.tiles().getLast();
        if(!parseTile(rawTileJson).sha256().equals(added.patch().sha256()))throw new IOException("Candidate raw tile changed");
        verifyDirectory();
        var entry=new JsonObject();
        entry.addProperty("tx",added.tx());
        entry.addProperty("tz",added.tz());
        entry.addProperty("sha256",added.patch().sha256());
        entry.addProperty("json",rawTileJson);
        var pending=new ArrayList<>(tail);
        pending.add(entry);
        List<Segment> history=segments;
        if(pending.size()>=SEGMENT_SIZE){
            verifyManifest();
            var completed=new ArrayList<>(segments);
            // A v1 save with 63 entries completes two segments at once.
            while(pending.size()>=SEGMENT_SIZE){
                var batch=pending.subList(0,SEGMENT_SIZE);
                var object=new JsonObject();
                object.add("tiles",entries(batch));
                completed.add(publishSegment(encode(object)));
                batch.clear();
            }
            history=List.copyOf(completed);
        }
        var remaining=List.copyOf(pending);
        var bytes=manifest(next,history,remaining);
        publish(bytes,history);
        previous=bytes;
        segments=history;
        tail=remaining;
        surface=next;
    }

    private static JsonArray entries(List<JsonObject> values){
        var result=new JsonArray(values.size());
        for(var value:values)result.add(value);
        return result;
    }
    private byte[] manifest(GameplayTerrain value,List<Segment> history,List<JsonObject> remaining)throws IOException{
        if(history.size()>MAX_SEGMENTS||remaining.size()>=SEGMENT_SIZE||
                history.size()*SEGMENT_SIZE+remaining.size()!=value.generation())
            throw new IOException("Invalid coverage publication length");
        var root=new JsonObject();
        root.addProperty("schema",history.isEmpty()?1:2);
        root.addProperty("kind",history.isEmpty()?V1:V2);
        root.addProperty("world_id",save.id().toString());
        root.addProperty("patch_run",value.run());
        root.addProperty("patch_sha256",value.sha256());
        root.addProperty("generation",value.generation());
        root.addProperty("digest",value.digest());
        if(!history.isEmpty()){
            var hashes=new JsonArray(history.size());
            for(var segment:history)hashes.add(segment.hash());
            root.add("segments",hashes);
        }
        root.add("tiles",entries(remaining));
        return encode(root);
    }

    private void verifyDirectory()throws IOException{
        save.verifyOwnership();
        if(!Files.isDirectory(directory,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(directory)||
                !directory.toRealPath().equals(directory))throw new IOException("Owned terrain directory required");
    }
    private void verifyManifest()throws IOException{
        if(!Arrays.equals(previous,read(path,stamp(path))))
            throw new IOException("Coverage changed outside this session, preserving it");
    }
    private Path segmentPath(String hash){return directory.resolve("segment-"+hash+".json");}
    private Segment publishSegment(byte[] bytes)throws IOException{
        var hash=sha256(bytes);
        var target=segmentPath(hash);
        if(Files.notExists(target,LinkOption.NOFOLLOW_LINKS)){
            // No replace: another writer, or a damaged file with the correct name,
            // must never be overwritten. Verify an already-existing file byte for byte.
            Path temp=stage(bytes);
            try{
                verifyDirectory();
                try{Files.move(temp,target);}
                catch(FileAlreadyExistsException raced){/* Checked below. */}
            }finally{Files.deleteIfExists(temp);}
        }
        var stamp=stamp(target);
        if(!Arrays.equals(bytes,read(target,stamp)))throw new IOException("Existing terrain segment differs, preserving it");
        return new Segment(hash,target,stamp);
    }
    private void publish(byte[] bytes,List<Segment> history)throws IOException{
        Path temp=stage(bytes);
        try{
            long deadline=System.nanoTime()+100_000_000L;
            while(true){
                if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Terrain publication interrupted");
                verifyDirectory();
                // History bytes are validated on creation and reopen. Check the identity,
                // size and timestamps here without reading the entire journey on every step.
                for(var segment:history)if(!stamp(segment.file()).equals(segment.stamp()))
                    throw new IOException("Terrain segment changed outside this session, preserving it");
                if(previous!=null)verifyManifest();
                try{
                    // Same-directory initial creation must not replace a raced-in manifest.
                    if(previous==null)Files.move(temp,path);
                    else Files.move(temp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                    return;
                }catch(FileAlreadyExistsException|AtomicMoveNotSupportedException permanent){
                    throw permanent;
                }catch(FileSystemException busy){
                    if(System.nanoTime()>=deadline)throw busy;
                    try{Thread.sleep(5);}
                    catch(InterruptedException interrupted){
                        Thread.currentThread().interrupt();
                        throw new InterruptedIOException("Terrain publication interrupted");
                    }
                }
            }
        }finally{Files.deleteIfExists(temp);}
    }
    private Path stage(byte[] bytes)throws IOException{
        var temp=Files.createTempFile(directory,"coverage-",".tmp");
        boolean complete=false;
        try{
            try(var channel=FileChannel.open(temp,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)){
                var buffer=ByteBuffer.wrap(bytes);
                while(buffer.hasRemaining())channel.write(buffer);
                channel.force(true);
            }
            complete=true;
            return temp;
        }finally{if(!complete)Files.deleteIfExists(temp);}
    }

    private static Stamp stamp(Path file)throws IOException{
        var a=Files.readAttributes(file,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!a.isRegularFile()||a.isSymbolicLink()||a.size()<2||a.size()>MAX_BYTES)
            throw new IOException("Invalid terrain coverage file or size");
        return new Stamp(a.size(),a.lastModifiedTime(),a.creationTime(),a.fileKey());
    }
    private static byte[] read(Path file,Stamp before)throws IOException{
        byte[] bytes=new byte[(int)before.size()];
        try(var input=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)){
            if(input.readNBytes(bytes,0,bytes.length)!=bytes.length||input.read()!=-1)
                throw new IOException("Terrain coverage changed size during read");
        }
        if(!before.equals(stamp(file)))throw new IOException("Terrain coverage changed during read");
        return bytes;
    }
    private static String sha256(byte[] bytes){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    private static byte[] encode(JsonObject object)throws IOException{
        var bytes=utf8(object.toString());
        if(bytes.length>MAX_BYTES)throw new IOException("Coverage file exceeds bound");
        return bytes;
    }
    private static byte[] utf8(String text)throws IOException{
        var encoded=StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(text));
        byte[] bytes=new byte[encoded.remaining()];
        encoded.get(bytes);
        return bytes;
    }
    private static String text(JsonObject j,String key){
        var p=j.getAsJsonPrimitive(key);
        if(p==null||!p.isString())throw new IllegalArgumentException("Coverage string required: "+key);
        return p.getAsString();
    }
    private static int integer(JsonObject j,String key){
        var p=j.getAsJsonPrimitive(key);
        if(p==null||!p.isNumber())throw new IllegalArgumentException("Coverage integer required: "+key);
        return p.getAsBigDecimal().intValueExact();
    }
    private static void keys(JsonObject j,String... keys){
        if(!j.keySet().equals(Set.of(keys)))throw new IllegalArgumentException("Unknown or missing coverage fields");
    }
    private static JsonObject parse(byte[] bytes)throws IOException{
        var text=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        try(var reader=new JsonReader(new StringReader(text))){
            reader.setLenient(false);
            var j=readJson(reader,0,new int[]{0}).getAsJsonObject();
            if(reader.peek()!=JsonToken.END_DOCUMENT)throw new IOException("Trailing coverage JSON");
            return j;
        }
    }
    private static JsonElement readJson(JsonReader r,int depth,int[] count)throws IOException{
        if(depth>4||++count[0]>MAX_JSON_VALUES)throw new IOException("Coverage JSON exceeds bounds");
        return switch(r.peek()){
            case BEGIN_OBJECT -> {
                r.beginObject();
                var j=new JsonObject();
                while(r.hasNext()){
                    String key=r.nextName();
                    if(j.has(key))throw new IOException("Duplicate coverage field "+key);
                    j.add(key,readJson(r,depth+1,count));
                }
                r.endObject();
                yield j;
            }
            case BEGIN_ARRAY -> {
                r.beginArray();
                var a=new JsonArray();
                while(r.hasNext())a.add(readJson(r,depth+1,count));
                r.endArray();
                yield a;
            }
            case STRING -> new JsonPrimitive(r.nextString());
            case NUMBER -> new JsonPrimitive(new BigDecimal(r.nextString()));
            default -> throw new IOException("Invalid coverage JSON value");
        };
    }
}
