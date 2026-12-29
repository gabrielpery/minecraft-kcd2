package dev.minecome.terrain;

import com.google.gson.*;
import dev.minecome.gameplay.GameplayWorld;
import dev.minecome.hud.HudInputProtocol;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Identity/freshness and durable admission handshake; no Minecraft thread or native engine calls. */
public final class GameplayTerrainAdmissionTests {
    private static int checks;
    private interface Action{void run()throws Exception;}
    private static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
    private static void reject(Action action,String message)throws Exception{try{action.run();throw new AssertionError(message);}catch(IOException|IllegalArgumentException|IllegalStateException expected){checks++;}}
    private static void await(BooleanSupplier condition,String failure)throws Exception{long until=System.nanoTime()+3_000_000_000L;while(!condition.getAsBoolean()&&System.nanoTime()<until)Thread.sleep(5);check(condition.getAsBoolean(),failure);}
    public static void main(String[] args)throws Exception{
        long now=System.currentTimeMillis();var id=new HudInputProtocol.Identity("a".repeat(32),11,22,33,44,now+60_000);
        Path root=Files.createTempDirectory("minecome-gameplay-admission-").toRealPath();var save=GameplayWorld.prepare(root.resolve("instance/saves"),root);
        Files.createDirectory(save.directory().resolve("minecome-terrain"));var base=GroundPatch.parse(GameplayTerrainTests.patch(0,0).toString().getBytes(StandardCharsets.UTF_8),true);
        var store=GameplayTerrainStore.open(save,base);var current=store.surface();String world=save.id().toString();var valid=admission(current,id,world,1,0,now);
        scenery(current,id,world,now);
        var parsed=GameplayTerrainAdmission.parse(valid.toString(),current,id,world,now);check(parsed.expected()==current&&parsed.next().generation()==1&&parsed.next().hasTile(1,0),"Fresh matching next tile produces immutable candidate");
        for(String field:List.of("kind","run","world_id","patch_run","patch_sha256","target_start_filetime")){
            var j=valid.deepCopy();j.addProperty(field,"foreign");reject(()->GameplayTerrainAdmission.parse(j.toString(),current,id,world,now),"Foreign identity refused: "+field);
        }
        var otherPid=valid.deepCopy();otherPid.addProperty("target_pid",34);reject(()->GameplayTerrainAdmission.parse(otherPid.toString(),current,id,world,now),"Different native process refused");
        var duplicate=valid.toString().replaceFirst("\\{","{\"generation\":1,");reject(()->GameplayTerrainAdmission.parse(duplicate,current,id,world,now),"Duplicate admission fields refused");
        var missing=valid.deepCopy();missing.remove("tile_sha256");reject(()->GameplayTerrainAdmission.parse(missing.toString(),current,id,world,now),"Incomplete admission refused");
        var unknown=valid.deepCopy();unknown.addProperty("surprise",1);reject(()->GameplayTerrainAdmission.parse(unknown.toString(),current,id,world,now),"Unknown admission fields refused");
        for(long utc:new long[]{now-5001,now+51,0}){var j=valid.deepCopy();j.addProperty("utc_ms",utc);reject(()->GameplayTerrainAdmission.parse(j.toString(),current,id,world,now),"Source time cannot be stale, zero or future");}
        for(double generation:new double[]{0,2,1.5}){var j=valid.deepCopy();j.addProperty("generation",generation);reject(()->GameplayTerrainAdmission.parse(j.toString(),current,id,world,now),"Only exact next generation admitted");}
        var rawChanged=valid.deepCopy();rawChanged.addProperty("tile_json",valid.get("tile_json").getAsString()+" ");reject(()->GameplayTerrainAdmission.parse(rawChanged.toString(),current,id,world,now),"Changed capture bytes refused");
        var far=admission(current,id,world,2,0,now);reject(()->GameplayTerrainAdmission.parse(far.toString(),current,id,world,now),"Disconnected capture refused");
        var fractional=valid.deepCopy();fractional.addProperty("tx",1.25);reject(()->GameplayTerrainAdmission.parse(fractional.toString(),current,id,world,now),"Fractional lattice coordinate refused");
        var malformed=valid.deepCopy();malformed.addProperty("tile_json",valid.get("tile_json").getAsString()+"\ud800");reject(()->GameplayTerrainAdmission.parse(malformed.toString(),current,id,world,now),"Invalid raw Unicode refused");
        reject(()->GameplayTerrainAdmission.parse(valid.toString(),parsed.next(),id,world,now),"Accepted generation cannot be replayed");

        Path directory=Files.createDirectories(root.resolve("runtime/evidence/first"));Path file=directory.resolve("terrain-admission.json");
        var reader=new GameplayTerrainAdmission.TileReader();
        Path sample=directory.resolve("sample.json");
        check(!reader.seen(),"No publication before the first complete read");
        writeAtomic(sample,"abc");
        var original=Files.getLastModifiedTime(sample);
        check("abc".equals(reader.changed(sample))&&reader.seen(),"First file is new");
        check(reader.changed(sample)==null,"Unchanged bytes do not produce another tile");
        if(System.getProperty("os.name").startsWith("Windows")){
            try(var busy=java.nio.channels.FileChannel.open(sample,StandardOpenOption.READ,com.sun.nio.file.ExtendedOpenOption.NOSHARE_READ)){
                reject(()->reader.changed(sample),"A held sharing conflict cannot renew a cached snapshot");
            }
            check(reader.changed(sample)==null,"Releasing the sharing lock does not mint a new publication");
        }
        Files.delete(sample);
        reject(()->reader.changed(sample),"A permanently missing replacement is not an unchanged file");
        writeAtomic(sample,"abc");
        check(reader.changed(sample)==null,"A failed reopen cannot renew an earlier publication");
        writeAtomic(sample,"abd");Files.setLastModifiedTime(sample,original);
        check("abd".equals(reader.changed(sample)),"Same length and timestamp do not hide replacement");
        writeAtomic(sample,"a");
        check("a".equals(reader.changed(sample)),"Shorter publication ignores old buffer tail");
        Files.write(sample,new byte[]{(byte)0xc3,0x28});
        reject(()->reader.changed(sample),"Malformed UTF-8 rejected");
        writeAtomic(sample,"a");
        check(reader.changed(sample)==null,"Malformed data cannot update the comparison bytes");
        writeAtomic(sample,"x".repeat(100_000));
        check(reader.changed(sample).length()==100_000,"Exact admission byte bound accepted");
        Files.write(sample,new byte[100_001]);
        reject(()->reader.changed(sample),"Admission above byte bound rejected");
        var worker=new GameplayTerrainAdmission(directory,store,id,world);
        try{
            writeAtomic(file,admission(store.surface(),id,world,1,0,System.currentTimeMillis()).toString());
            await(()->worker.pending()!=null||worker.failure()!=null,"Reader produces candidate");check(worker.failure()==null,"Candidate read succeeds");var pending=worker.pending();
            Thread.sleep(40);check(!Files.exists(directory.resolve("terrain-ack.json"))&&store.surface().generation()==0,"No persisted coverage or acknowledgement before both-world application");
            worker.applied(pending);await(()->worker.persistedGeneration()==1||worker.failure()!=null,"Applied coverage persists");check(worker.failure()==null&&worker.pending()==null,"Applied candidate completed without failure");
            var ack=JsonParser.parseString(Files.readString(directory.resolve("terrain-ack.json"))).getAsJsonObject();
            check(ack.get("coverage_digest").getAsString().equals(pending.next().digest())&&ack.get("generation").getAsInt()==1&&ack.get("status").getAsString().equals("admitted"),"Ack identifies the durable applied generation");
            check(GameplayTerrainStore.open(save,base).surface().digest().equals(pending.next().digest()),"Acknowledge only reconstructible saved coverage");
            Thread.sleep(40);check(worker.failure()==null&&worker.pending()==null,"Repeated identical file does not become a new generation");
            writeAtomic(file,Files.readString(file)+" ");
            await(()->worker.failure()!=null,"Changed old generation fails closed");
            check(worker.failure().contains("Terrain admission stale or generation differs"),
                    "Expected a replay rejection, got "+worker.failure());
            check(worker.persistedGeneration()==1,"Replay does not mutate admitted coverage");
        }finally{worker.close();await(worker::finished,"First reader closes");}

        Path finalDirectory=Files.createDirectories(root.resolve("runtime/evidence/drain"));var drain=new GameplayTerrainAdmission(finalDirectory,store,id,world);
        try{
            writeAtomic(finalDirectory.resolve("terrain-admission.json"),admission(store.surface(),id,world,2,0,System.currentTimeMillis()).toString());
            await(()->drain.pending()!=null||drain.failure()!=null,"Second-generation candidate read");check(drain.failure()==null,"Second candidate valid");
            drain.applied(drain.pending());drain.close();await(drain::finished,"Accepted candidate drains on close");
            check(drain.failure()==null&&drain.persistedGeneration()==2&&Files.exists(finalDirectory.resolve("terrain-ack.json")),"Close retains acknowledged application and saves before finishing");
        }finally{drain.close();}

        Path cancelledDirectory=Files.createDirectories(root.resolve("runtime/evidence/cancelled"));var cancelled=new GameplayTerrainAdmission(cancelledDirectory,store,id,world);
        try{
            writeAtomic(cancelledDirectory.resolve("terrain-admission.json"),admission(store.surface(),id,world,3,0,System.currentTimeMillis()).toString());
            await(()->cancelled.pending()!=null||cancelled.failure()!=null,"Unapplied candidate reaches shutdown boundary");check(cancelled.failure()==null,"Shutdown candidate valid");
            var candidate=cancelled.pending();cancelled.close();reject(()->cancelled.applied(candidate),"Close must reject a late game-thread apply instead of losing accepted work");
            await(cancelled::finished,"Unapplied reader closes");
            check(cancelled.failure()==null&&store.surface().generation()==2&&!Files.exists(cancelledDirectory.resolve("terrain-ack.json")),"Close before apply does not persist or acknowledge uninstalled collision");
        }finally{cancelled.close();}
        System.out.println("GameplayTerrainAdmissionTests: "+checks+" checks passed; no games");
    }
    private static void scenery(GroundSurface surface,HudInputProtocol.Identity id,String world,long now)throws Exception{
        var packet=new JsonObject();packet.addProperty("schema",1);packet.addProperty("kind","minecome_gameplay_scenery_v1");
        packet.addProperty("run",id.run());packet.addProperty("world_id",world);packet.addProperty("patch_run",surface.run());
        packet.addProperty("patch_sha256",surface.sha256());packet.addProperty("target_pid",id.targetPid());
        packet.addProperty("target_start_filetime",Long.toUnsignedString(id.targetStart()));
        packet.addProperty("sample",7);packet.addProperty("utc_ms",now);
        var center=new JsonObject();center.addProperty("x",surface.centerX()+1.25);center.addProperty("y",surface.centerY()+3.25);
        center.addProperty("z",surface.centerZ()+.25);packet.add("center",center);
        String clear="000".repeat(32);
        packet.addProperty("lower",new StringBuilder(clear).replace(0,3,"032").replace(24,27,"3e8").replace(48,51,"dac").toString());
        packet.addProperty("upper",new StringBuilder(clear).replace(12,15,"3e8").replace(72,75,"7d0").toString());
        String text=packet.toString();
        var sample=GameplayScenerySample.parse(text,surface,id,world,now);
        check(!sample.glide()&&sample.sample()==7&&sample.utcMs()==now&&sample.x()==1.25&&sample.y()==64.25&&sample.z()==-3.25,
                "Scenery feet use the base terrain anchor and native north maps to negative Z");
        var points=sample.points();check(points.size()==5,"Clear rays produce no collision points");
        point(points.get(0),1.30,65.10,-3.25);point(points.get(1),1.25,65.10,-4.25);point(points.get(2),-2.25,65.10,-3.25);
        double diagonal=Math.sqrt(.5);
        point(points.get(3),1.25+diagonal,65.80,-3.25-diagonal);point(points.get(4),1.25,65.80,-1.25);
        try{points.clear();throw new AssertionError("Mutable scenery contacts");}catch(UnsupportedOperationException expected){checks++;}
        var edges=packet.deepCopy();edges.addProperty("lower",clear);edges.addProperty("upper",clear);
        var edge=edges.getAsJsonObject("center");edge.addProperty("x",surface.centerX()-8196);
        edge.addProperty("y",surface.centerY()+8196);edge.addProperty("z",surface.centerZ()-256);
        for(long clock:List.of(now+1500,now-50))
            check(GameplayScenerySample.parse(edges.toString(),surface,id,world,clock).points().isEmpty(),"Inclusive scenery bounds");
        for(long clock:List.of(now+1501,now-51))
            reject(()->GameplayScenerySample.parse(text,surface,id,world,clock),"Stale or future scenery");
        for(String key:packet.keySet()){
            var missing=packet.deepCopy();missing.remove(key);
            reject(()->GameplayScenerySample.parse(missing.toString(),surface,id,world,now),"Missing scenery field "+key);
        }
        for(String key:List.of("kind","run","world_id","patch_run","patch_sha256","target_start_filetime")){
            var changed=packet.deepCopy();changed.addProperty(key,"foreign");
            reject(()->GameplayScenerySample.parse(changed.toString(),surface,id,world,now),"Foreign scenery identity "+key);
        }
        for(String raw:List.of("0","-7","7.0","7e0","\"7\"","null","true","9223372036854775808"))
            reject(()->GameplayScenerySample.parse(text.replace("\"sample\":7","\"sample\":"+raw),surface,id,world,now),"Invalid scenery sample "+raw);
        for(String bad:List.of(text+"{}",text.substring(0,text.length()-1),"{\"schema\":1,"+text.substring(1),
                "{\"unknown\":1,"+text.substring(1),text.replace("\"center\":{","\"center\":{\"z\":1,"),
                text.replace("\"center\":{","\"center\":{\"w\":1,"),text.replace("\"target_pid\":"+id.targetPid(),"\"target_pid\":1"),
                text.replace("\"target_start_filetime\":\""+id.targetStart()+"\"","\"target_start_filetime\":"+id.targetStart())))
            reject(()->GameplayScenerySample.parse(bad,surface,id,world,now),"Malformed scenery packet");
        for(String axis:List.of("x","y","z")){
            var bad=edges.deepCopy();var position=bad.getAsJsonObject("center");
            double value=position.remove(axis).getAsDouble();
            reject(()->GameplayScenerySample.parse(bad.toString(),surface,id,world,now),"Missing scenery coordinate");
            position.addProperty(axis,value+(axis.equals("y")?.01:-.01));
            reject(()->GameplayScenerySample.parse(bad.toString(),surface,id,world,now),"Out-of-range scenery coordinate");
            position.addProperty(axis,Double.toString(value));
            reject(()->GameplayScenerySample.parse(bad.toString(),surface,id,world,now),"Quoted scenery coordinate");
        }
        for(String ring:List.of("lower","upper"))for(String suffix:List.of("00","0000","001","031","dad","fff","DAC","0g0","+50")){
            var bad=packet.deepCopy();bad.addProperty(ring,"000".repeat(31)+suffix);
            reject(()->GameplayScenerySample.parse(bad.toString(),surface,id,world,now),"Invalid scenery "+ring+" ray "+suffix);
        }
        glideScenery(packet,surface,id,world,now);
    }
    private static void glideScenery(JsonObject ground,GroundSurface surface,HudInputProtocol.Identity id,String world,long now)throws Exception{
        String clear="000".repeat(32);
        var packet=ground.deepCopy();
        packet.addProperty("lower",new StringBuilder(clear).replace(0,3,"019").replace(24,27,"3e8").replace(72,75,"dac").toString());
        packet.addProperty("upper",new StringBuilder(clear).replace(0,3,"1f4").replace(24,27,"dac").replace(93,96,"019").toString());
        reject(()->GameplayScenerySample.parse(packet.toString(),surface,id,world,now),"Ground rays cannot use the glide minimum");
        packet.addProperty("glide",true);
        var sample=GameplayScenerySample.parse(packet.toString(),surface,id,world,now);
        var points=sample.points();
        check(sample.glide()&&points.size()==6,"Glide flag following both rings selects two millimetre units");
        point(points.get(0),1.30,64.45,-3.25);
        point(points.get(1),1.25,64.45,-5.25);
        point(points.get(2),1.25,64.45,3.75);
        double c=Math.cos(Math.PI/32),s=Math.sin(Math.PI/32);
        point(points.get(3),1.25+c,64.73,-3.25-s);
        point(points.get(4),1.25-7*s,64.73,-3.25-7*c);
        point(points.get(5),1.25+.05*c,64.73,-3.25+.05*s);
        String prefix="{\"glide\":true,";
        var empty=ground.deepCopy();empty.addProperty("lower",clear);empty.addProperty("upper",clear);
        var open=GameplayScenerySample.parse(prefix+empty.toString().substring(1),surface,id,world,now);
        check(open.glide()&&open.points().isEmpty(),"Clear glide rings and a leading flag are valid");
        for(String raw:List.of("false","1","0","null","\"true\"","[]","{}")){
            String invalid="{\"glide\":"+raw+","+ground.toString().substring(1);
            reject(()->GameplayScenerySample.parse(invalid,surface,id,world,now),"Invalid glide flag "+raw);
        }
        String duplicate=prefix+packet.toString().substring(1);
        reject(()->GameplayScenerySample.parse(duplicate,surface,id,world,now),"Repeated glide flag");
        var unknown=packet.deepCopy();unknown.addProperty("flying",true);
        reject(()->GameplayScenerySample.parse(unknown.toString(),surface,id,world,now),"Unknown glide field");
        for(String key:ground.keySet()){
            var missing=packet.deepCopy();missing.remove(key);
            reject(()->GameplayScenerySample.parse(missing.toString(),surface,id,world,now),"Missing glide field "+key);
        }
        for(String ring:List.of("lower","upper"))for(String suffix:List.of("00","018","dad","DAC","0g0")){
            var bad=packet.deepCopy();bad.addProperty(ring,"000".repeat(31)+suffix);
            reject(()->GameplayScenerySample.parse(bad.toString(),surface,id,world,now),"Invalid glide "+ring+" ray "+suffix);
        }
    }
    private static void point(GameplayScenerySample.Point p,double x,double y,double z){
        check(Math.abs(p.x()-x)<1e-10&&Math.abs(p.y()-y)<1e-10&&Math.abs(p.z()-z)<1e-10,"Scenery ray endpoint differs: "+p);
    }
    private static JsonObject admission(GameplayTerrain surface,HudInputProtocol.Identity id,String world,int tx,int tz,long utc)throws IOException{
        String raw=GameplayTerrainTests.patch(tx,tz).toString();var tile=GroundPatch.parse(raw.getBytes(StandardCharsets.UTF_8),true);var j=new JsonObject();
        j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_terrain_admission_v1");j.addProperty("run",id.run());j.addProperty("world_id",world);
        j.addProperty("patch_run",surface.run());j.addProperty("patch_sha256",surface.sha256());j.addProperty("target_pid",id.targetPid());j.addProperty("target_start_filetime",Long.toUnsignedString(id.targetStart()));
        j.addProperty("generation",surface.generation()+1);j.addProperty("tx",tx);j.addProperty("tz",tz);j.addProperty("tile_sha256",tile.sha256());j.addProperty("tile_json",raw);j.addProperty("utc_ms",utc);return j;
    }
    private static void writeAtomic(Path path,String value)throws IOException,InterruptedException{
        Path tmp=path.resolveSibling(path.getFileName()+".test.tmp");
        Files.writeString(tmp,value,StandardCharsets.UTF_8);
        // Like Publish-GameplayTerrainAdmission, retry only the rename while
        // the Windows reader holds the old file. Keep the original bytes.
        long start=System.nanoTime();
        while(true){
            try{
                Files.move(tmp,path,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
                return;
            }catch(AccessDeniedException busy){
                if(System.nanoTime()-start>=100_000_000L)throw busy;
                Thread.sleep(5);
            }
        }
    }
}
