package dev.minecome.gameplay;

import com.google.gson.*;
import com.google.gson.stream.*;
import dev.minecome.hud.HudInputProtocol;
import dev.minecome.hud.GameplayExchange;
import dev.minecome.hud.GameplayWorldRenderer;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.util.math.Vec3d;
import java.io.*;
import dev.minecome.hud.HudCameraFile;
import java.nio.file.*;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Latest exact native camera/ray sample. File work never runs on a game tick. */
public final class GameplayAimReader implements AutoCloseable {
    private static final Set<String> KEYS=Set.of("schema","kind","run","world_id","patch_run","patch_sha256","target_pid","target_start_filetime","seq","utc_ms","origin","direction","range","known","distance","terrain_hit");
    private static final Set<String> VIEW_KEYS,PERSPECTIVE_KEYS,WALL_KEYS;
    static{var keys=new java.util.HashSet<>(KEYS);keys.add("up");keys.add("vertical_fov");VIEW_KEYS=Set.copyOf(keys);
        keys=new java.util.HashSet<>(KEYS);keys.addAll(Set.of("camera_origin","camera_direction","camera_up","vertical_fov","perspective"));PERSPECTIVE_KEYS=Set.copyOf(keys);
        keys.add("wall_normal");WALL_KEYS=Set.copyOf(keys);}
    private final Path file;private final HudInputProtocol.Identity identity;private final GroundSurface surface;private final String worldId;
    private volatile GameplayBlocks.Aim latest;private volatile String failure;private volatile boolean closing;
    private volatile WatchService changeWatch;
    public record RenderSample(GameplayBlocks.Aim aim,GameplayWorldRenderer.View view,int perspective,int schema){
        public boolean fresh(){return aim.fresh(System.currentTimeMillis(),System.nanoTime());}
    }
    private volatile RenderSample renderSample;private final boolean worldBlocks;
    public GameplayAimReader(Path directory,HudInputProtocol.Identity identity,GroundSurface surface,String worldId){
        this(directory,identity,surface,worldId,false);
    }
    private final java.util.function.Consumer<RenderSample> onCamera;
    public GameplayAimReader(Path directory,HudInputProtocol.Identity identity,GroundSurface surface,String worldId,boolean worldBlocks){
        this(directory,identity,surface,worldId,worldBlocks,null);
    }
    public GameplayAimReader(Path directory,HudInputProtocol.Identity identity,GroundSurface surface,String worldId,
                             boolean worldBlocks,java.util.function.Consumer<RenderSample> onCamera){
        this.onCamera=onCamera;
        this.worldBlocks=worldBlocks;
        this.file=directory.resolve("gameplay-aim.json");this.identity=identity;this.surface=surface;this.worldId=worldId;
        Thread worker=new Thread(this::readLoop,"MineComeGameplayAim");worker.setDaemon(true);worker.start();
    }
    public GameplayBlocks.Aim current(){if(worldBlocks){var sample=worldSample();return sample==null?null:sample.aim();}if(closing||failure!=null)return null;var a=latest;return a!=null&&a.fresh(System.currentTimeMillis(),System.nanoTime())?a:null;}
    public String failure(){return failure;}
    /** One publication supplies both projection and target; never mix adjacent native samples. */
    public RenderSample worldSample(){var sample=renderSample;return !closing&&failure==null&&sample!=null&&sample.fresh()?sample:null;}
    private void readLoop(){
        long sequence=0,utc=0,failedAt=0;
        byte[] previous=null;
        var source=new HudCameraFile();
        try(var channel=worldBlocks?GameplayExchange.connect(identity.run(),GameplayExchange.Lane.AIM):null;
            var changes=channel==null?file.getFileSystem().newWatchService():null){
            changeWatch=changes;
            if(changes!=null)file.getParent().register(changes,StandardWatchEventKinds.ENTRY_CREATE,StandardWatchEventKinds.ENTRY_MODIFY);
            while(!closing){
                byte[] bytes=null;
                try{
                    bytes=channel!=null?channel.readCamera():source.read(file);
                    failedAt=0;
                }catch(FileSystemException e){
                    // Atomic replacement can briefly deny read sharing on Windows.
                    // Keep the original sample deadline; only filesystem errors retry.
                    if(!(e instanceof NoSuchFileException&&previous==null)){
                        long now=System.nanoTime();if(failedAt==0)failedAt=now;
                        if(now-failedAt>=100_000_000L)throw new IOException("Aim filesystem retry deadline",e);
                    }
                }
                if(bytes!=null&&bytes!=previous){
                    var value=parse(HudCameraFile.text(bytes),identity,worldId,surface,System.currentTimeMillis());
                    int schema=value.get("schema").getAsInt();
                    if(worldBlocks&&schema<2)throw new IOException("World block camera requires aim v2 or v3");
                    long seq=value.get("seq").getAsLong(),time=value.get("utc_ms").getAsLong();
                    if(seq<=sequence||time<utc)throw new IOException("Aim snapshot sequence regressed");sequence=seq;utc=time;previous=bytes;
                    var p=vector(value.getAsJsonObject("origin"));var d=vector(value.getAsJsonObject("direction"));
                    var cameraOrigin=schema==3?position(vector(value.getAsJsonObject("camera_origin"))):position(p);
                    var aim=new GameplayBlocks.Aim(time,System.nanoTime(),position(p),direction(d),value.get("range").getAsDouble(),value.get("known").getAsBoolean(),value.get("distance").getAsDouble(),value.get("terrain_hit").getAsBoolean(),cameraOrigin,
                            value.has("wall_normal")?direction(vector(value.getAsJsonObject("wall_normal"))):null);
                    if(worldBlocks){
                        var cameraDirection=schema==3?direction(vector(value.getAsJsonObject("camera_direction"))):aim.direction();
                        var up=direction(vector(value.getAsJsonObject(schema==3?"camera_up":"up")));
                        var sample=new RenderSample(aim,new GameplayWorldRenderer.View(cameraOrigin,cameraDirection,up,number(value,"vertical_fov")),schema==3?value.get("perspective").getAsInt():0,schema);
                        renderSample=sample;
                        if(onCamera!=null&&!closing)onCamera.accept(sample);
                    }else latest=aim;
                }
                if(channel!=null){channel.awaitCamera(10);continue;}
                // Atomic host replacement normally wakes this worker immediately.
                // Notifications only schedule a read: the original bounded parser,
                // identity checks and UTC remain authoritative. Keep the previous
                // 10 ms poll as a fallback for coalesced/lost filesystem events.
                long until=System.nanoTime()+10_000_000L;
                while(!closing){
                    long remaining=until-System.nanoTime();if(remaining<=0)break;
                    var key=changes.poll(remaining,TimeUnit.NANOSECONDS);if(key==null)break;
                    boolean changed=false;
                    for(var event:key.pollEvents())if(event.kind()==StandardWatchEventKinds.OVERFLOW||file.getFileName().equals(event.context()))changed=true;
                    if(!key.reset())throw new IOException("Aim directory notification ownership ended");
                    if(changed)break;
                }
            }
        }catch(Exception e){if(!closing)failure=e.toString();}
        finally{changeWatch=null;}
    }
    public static JsonObject parse(String text,HudInputProtocol.Identity id,String world,GroundSurface surface,long now)throws IOException{
        if(text.length()>4096)throw new IOException("Aim snapshot oversized");
        try(var r=new JsonReader(new StringReader(text))){
            r.setLenient(false);var j=object(r,0);
            long schema=integer(j,"schema");boolean view=schema>=2;
            var fields=schema==3?(j.has("wall_normal")?WALL_KEYS:PERSPECTIVE_KEYS):view?VIEW_KEYS:KEYS;
            if(r.peek()!=JsonToken.END_DOCUMENT||!j.keySet().equals(fields)||(schema!=1&&schema!=2&&schema!=3)||!string(j,"kind").equals("minecome_gameplay_aim_v"+schema)||
                !string(j,"run").equals(id.run())||!string(j,"world_id").equals(world)||!string(j,"patch_run").equals(surface.run())||!string(j,"patch_sha256").equals(surface.sha256())||
                integer(j,"target_pid")!=id.targetPid()||!string(j,"target_start_filetime").equals(Long.toUnsignedString(id.targetStart())))throw new IOException("Aim identity differs");
            long seq=integer(j,"seq"),utc=integer(j,"utc_ms");double range=number(j,"range"),hit=number(j,"distance");
            if(seq<1||seq>1_000_000||utc<1||utc>now+50||range<=0||range>4.5||hit< -1||hit>range||(hit<0&&hit!= -1))throw new IOException("Aim sequence/time/range invalid");
            var origin=vector(j.getAsJsonObject("origin"));var direction=vector(j.getAsJsonObject("direction"));
            if(origin.lengthSquared()>3e14||Math.abs(direction.lengthSquared()-1)>.001)throw new IOException("Aim vectors invalid");
            if(view){
                var cameraDirection=schema==3?vector(j.getAsJsonObject("camera_direction")):direction;
                var up=vector(j.getAsJsonObject(schema==3?"camera_up":"up"));double fov=number(j,"vertical_fov");
                if(Math.abs(cameraDirection.lengthSquared()-1)>.001||Math.abs(up.lengthSquared()-1)>.05||Math.abs(up.dotProduct(cameraDirection))>.05||fov<=.05||fov>=Math.PI-.05)throw new IOException("Render camera basis/FOV invalid");
                if(schema==3){
                    var cameraOrigin=vector(j.getAsJsonObject("camera_origin"));long perspective=integer(j,"perspective");
                    double separation=cameraOrigin.squaredDistanceTo(origin);
                    if(cameraOrigin.lengthSquared()>3e14||separation>16.00000001||perspective<0||perspective>2)throw new IOException("Render camera offset/perspective invalid");
                    if(perspective==0&&(separation>.010000001||cameraDirection.dotProduct(direction)<.999))throw new IOException("First-person camera differs from interaction eye");
                }
            }
            boolean known=bool(j,"known"),terrain=bool(j,"terrain_hit");if(!known&&hit!=-1||terrain&&(!known||hit<0))throw new IOException("Aim terrain classification invalid");
            if(j.has("wall_normal")&&!GameplayWall.valid(known,terrain,hit,direction(direction),
                    direction(vector(j.getAsJsonObject("wall_normal")))))throw new IOException("Invalid static wall evidence");
            return j;
        }catch(RuntimeException e){throw new IOException("Invalid aim JSON",e);}
    }
    private static JsonObject object(JsonReader r,int depth)throws IOException{
        if(depth>1)throw new IOException("Aim nesting");var j=new JsonObject();r.beginObject();int fields=0;
        while(r.hasNext()){String key=r.nextName();if(j.has(key)||++fields>22)throw new IOException("Duplicate/excess aim fields");
            JsonElement v=switch(r.peek()){
                case BEGIN_OBJECT -> object(r,depth+1);
                case STRING -> new JsonPrimitive(r.nextString());
                case NUMBER -> new JsonPrimitive(new java.math.BigDecimal(r.nextString()));
                case BOOLEAN -> new JsonPrimitive(r.nextBoolean());
                default -> throw new IOException("Unsupported aim value");};j.add(key,v);
        }r.endObject();return j;
    }
    private static String string(JsonObject j,String k)throws IOException{var p=j.getAsJsonPrimitive(k);if(p==null||!p.isString())throw new IOException("Aim string "+k);return p.getAsString();}
    private static double number(JsonObject j,String k)throws IOException{var p=j.getAsJsonPrimitive(k);if(p==null||!p.isNumber()||!Double.isFinite(p.getAsDouble()))throw new IOException("Aim number "+k);return p.getAsDouble();}
    private static long integer(JsonObject j,String k)throws IOException{number(j,k);return j.get(k).getAsBigDecimal().longValueExact();}
    private static boolean bool(JsonObject j,String k)throws IOException{var p=j.getAsJsonPrimitive(k);if(p==null||!p.isBoolean())throw new IOException("Aim boolean "+k);return p.getAsBoolean();}
    private static Vec3d vector(JsonObject j)throws IOException{if(!j.keySet().equals(Set.of("x","y","z")))throw new IOException("Aim vector fields");return new Vec3d(number(j,"x"),number(j,"y"),number(j,"z"));}
    private Vec3d position(Vec3d p){return new Vec3d(p.x-surface.centerX(),64+p.z-surface.centerZ(),surface.centerY()-p.y);}
    private static Vec3d direction(Vec3d d){return new Vec3d(d.x,d.z,-d.y);}
    @Override public void close(){closing=true;latest=null;renderSample=null;var changes=changeWatch;if(changes!=null)try{changes.close();}catch(IOException ignored){}}
}
