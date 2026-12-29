package dev.minecome.hud;

import com.google.gson.JsonObject;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.minecome.terrain.GameplayTerrain;
import dev.minecome.terrain.GroundPatch;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;

/** Synthetic eastward or southeast admissions. Only the scenario I/O thread touches the transport. */
final class GameplayTrailAdmission {
    private final GameplayScenarioFixture.Setup setup;
    private Path source,request,temporary,receipt;
    private GameplayTerrain expected;
    private JsonObject expectedAck;
    private byte[] previousAck;
    private boolean published;
    private volatile int acknowledged;

    GameplayTrailAdmission(GameplayScenarioFixture.Setup setup){this.setup=setup;}
    boolean complete(){return acknowledged==(setup.mode().equals("pasture")||setup.mode().equals("bank")?5:4);}
    int acknowledged(){return acknowledged;}

    void pump()throws IOException{
        if(complete())return;
        boolean sandbox=setup.mode().equals("riptide")||setup.mode().equals("riptide-hit")||setup.mode().equals("wolf");
        if(!(sandbox||"trail".equals(setup.mode())||"pasture".equals(setup.mode())||"bank".equals(setup.mode())||"encounters".equals(setup.mode()))||!Boolean.getBoolean("minecome.gameplayStandalone")||
                !setup.mode().equals(System.getProperty("minecome.gameplayFixture"))||!setup.save().newlyCreated())
            throw new IOException("Trail requires its own new standalone world");
        // The scenario writer can start before GameplayWorld.open selects the game mode.
        if(!setup.movement().ready())return;
        // Sandbox scenarios use chat to switch a fresh sandbox to Survival.
        if(setup.save().survivalStart()==sandbox)throw new IOException("Wrong new world profile for terrain check");
        if(expected==null){initialize();return;}
        if(published){checkReceipt();return;}
        if(expectedAck==null)stage();
        // A sharing conflict must not stall camera publication. Retry the same
        // immutable offer next pump, preserving both generation and source UTC.
        try{
            Files.move(temporary,request,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            published=true;
        }catch(AccessDeniedException busy){/* retry on the next view sample */}
    }

    private void initialize()throws IOException{
        var directory=setup.directory();
        var evidence=Path.of(System.getProperty("minecome.root")).toRealPath().resolve("runtime/evidence");
        var stream=Path.of(System.getProperty("minecome.hudStreamDirectory"));
        var id=setup.identity();
        if(!directory.startsWith(evidence)||directory.equals(evidence)||!directory.equals(stream.getParent().toRealPath())||
                !id.run().equals(System.getProperty("minecome.hudStreamRun"))||
                !Integer.toString(id.targetPid()).equals(System.getProperty("minecome.hudStreamTargetPid"))||
                !Long.toUnsignedString(id.targetStart()).equals(System.getProperty("minecome.hudStreamTargetStart")))
            throw new IOException("Trail evidence or session owner differs");
        request=directory.resolve("terrain-admission.json");
        temporary=directory.resolve("terrain-admission-trail.tmp");
        receipt=directory.resolve("terrain-ack.json");
        for(Path path:new Path[]{request,temporary,receipt,directory.resolve("terrain-ack.tmp")})
            if(!Files.notExists(path,LinkOption.NOFOLLOW_LINKS))throw new IOException("Trail transport already exists");
        if(!(setup.movement().surface() instanceof GameplayTerrain terrain)||terrain.generation()!=0||
                !terrain.sourceKind().equals("standalone_fixture"))throw new IOException("Trail needs a fresh synthetic base");
        var base=Path.of(System.getProperty("minecome.gameplayGroundFile"));
        if(!GroundPatch.parse(read(base,GroundPatch.MAX_BYTES),true).sha256().equals(terrain.sha256()))
            throw new IOException("Trail base capture changed");
        source=base.toRealPath().getParent();
        expected=terrain;
    }

    private void stage()throws IOException{
        verifyOwner();
        int seq=acknowledged+1;
        boolean diagonal=setup.mode().equals("bank");
        int tx=diagonal?(seq+1)/2:seq,tz=diagonal?seq/2:0;
        if(setup.mode().equals("pasture")){tx=seq==5?2:1;tz=Math.min(seq-1,3);}
        byte[] bytes=read(source.resolve("trail-"+seq+".json"),GroundPatch.MAX_BYTES);
        var patch=GroundPatch.parse(bytes,true);
        // The immutable preview checks provenance, exact (8*tx,-8*tz,0) offset
        // and shared edge samples. Only the production reader installs tiles.
        try{expected=expected.admit(tx,tz,patch);}
        catch(IllegalArgumentException invalid){throw new IOException("Invalid trail tile "+seq,invalid);}
        var id=setup.identity();
        var j=new JsonObject();
        j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_terrain_admission_v1");
        j.addProperty("run",id.run());j.addProperty("world_id",setup.save().id().toString());
        j.addProperty("patch_run",expected.run());j.addProperty("patch_sha256",expected.sha256());
        j.addProperty("target_pid",id.targetPid());j.addProperty("target_start_filetime",Long.toUnsignedString(id.targetStart()));
        j.addProperty("generation",seq);j.addProperty("tx",tx);j.addProperty("tz",tz);j.addProperty("tile_sha256",patch.sha256());
        expectedAck=j.deepCopy();expectedAck.addProperty("kind","minecome_gameplay_terrain_ack_v1");
        expectedAck.addProperty("status","admitted");expectedAck.addProperty("coverage_digest",expected.digest());
        j.addProperty("tile_json",new String(bytes,StandardCharsets.UTF_8));j.addProperty("utc_ms",System.currentTimeMillis());
        var encoded=j.toString().getBytes(StandardCharsets.UTF_8);
        if(encoded.length>100_000)throw new IOException("Trail admission oversized");
        Files.write(temporary,encoded,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);
    }

    private void checkReceipt()throws IOException{
        byte[] bytes;
        try{bytes=read(receipt,8192);}
        catch(NoSuchFileException|AccessDeniedException pending){return;}
        // The previous receipt remains in place until the next atomic publication.
        if(Arrays.equals(bytes,previousAck))return;
        var text=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        try(var reader=new JsonReader(new StringReader(text))){
            reader.setLenient(false);reader.beginObject();
            var fields=expectedAck.deepCopy();
            while(reader.hasNext()){
                String key=reader.nextName();var value=fields.remove(key);
                if(value==null||reader.peek()!=(value.getAsJsonPrimitive().isString()?JsonToken.STRING:JsonToken.NUMBER)||
                        !reader.nextString().equals(value.getAsString()))throw new IOException("Trail acknowledgement differs: "+key);
            }
            reader.endObject();
            if(reader.peek()!=JsonToken.END_DOCUMENT||fields.size()!=0)throw new IOException("Incomplete trail acknowledgement");
        }catch(IllegalStateException malformed){throw new IOException("Malformed trail acknowledgement",malformed);}
        verifyOwner();
        previousAck=bytes;expectedAck=null;published=false;acknowledged=expected.generation();
    }

    private void verifyOwner()throws IOException{
        setup.save().verifyOwnership();
        if(!setup.directory().equals(setup.directory().toRealPath())||
                !(setup.movement().surface() instanceof GameplayTerrain current)||
                current.generation()!=expected.generation()||!current.digest().equals(expected.digest()))
            throw new IOException("Trail evidence or installed coverage differs");
    }

    private static byte[] read(Path path,int limit)throws IOException{
        var attributes=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!attributes.isRegularFile()||attributes.isSymbolicLink()||attributes.size()>limit)throw new IOException("Invalid trail input");
        try(var in=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)){
            byte[] bytes=in.readNBytes(limit+1);
            if(bytes.length>limit)throw new IOException("Trail input oversized");
            return bytes;
        }
    }
}
