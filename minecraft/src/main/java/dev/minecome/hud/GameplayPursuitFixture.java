package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayWorld;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.mob.HuskEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** A real Survival player waits for a vanilla husk. Observe only.
 * Yarn 1.21.1+build.3 MobEntity.getTarget, EntityNavigation.getCurrentPath,
 * LivingEntity.getRecentDamageSource and DamageSource.getAttacker. */
public final class GameplayPursuitFixture {
    private Vec3d spawn=new Vec3d(3.5,64,1.5);
    private static final Box AREA=new Box(-16,57,-16,16,80,16);
    private static final List<String> COMMANDS=List.of("gamemode survival",
            "item replace entity @s hotbar.0 with minecraft:husk_spawn_egg");
    private record State(long time,int tick,boolean survival,int eggs,Vec3d player,float health,UUID id,Vec3d pos,
                         boolean grounded,boolean targeting,int pathNodes,UUID attacker,String source){}
    private final String mode;
    private final GameplayBlocks blocks;
    private final GameplayMovement movement;
    private final GameplayWorld save;
    private final HudInputProtocol.Identity identity;
    private final Path directory;
    private final Consumer<JsonObject> completed;
    private final AtomicReference<State> observed=new AtomicReference<>();
    private final AtomicReference<String> failure=new AtomicReference<>();
    private final AtomicBoolean observing=new AtomicBoolean();
    private final AtomicReference<HudReadback.Completed> sample=new AtomicReference<>();
    private final List<String> commands=new ArrayList<>();
    private MinecraftServer server;
    private Object world,player;
    private UUID playerId;
    private Vec3d look=spawn.add(0,.9,0);
    private HudVanillaUiAdapter ui;
    private volatile boolean closing,finished;
    private volatile JsonObject image;
    private State initial,spawned,hit;
    private boolean queued,identified,targeted,grounded;
    private long begun,eggAt,events;
    private int survivalTick=-1,maxPath;
    private double approach,drift;
    private double minFloor=Double.POSITIVE_INFINITY,maxFloor=Double.NEGATIVE_INFINITY;

    public GameplayPursuitFixture(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,
            HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completed)throws IOException{
        if(!mode.equals("mobs-pursuit")||!save.newlyCreated()||!Boolean.getBoolean("minecome.gameplayWorldBlocks")||
                !Boolean.getBoolean("minecome.gameplayStandalone"))throw new IllegalArgumentException("Fresh standalone pursuit required");
        this.mode=mode;this.blocks=blocks;this.movement=movement;this.save=save;this.identity=identity;
        this.directory=directory.toRealPath();this.completed=completed;save.verifyOwnership();
        if(Files.exists(this.directory.resolve("host-view.json"))||Files.exists(this.directory.resolve("gameplay-pursuit-fixture.json")))
            throw new IOException("Pursuit evidence exists");
        var writer=new Thread(this::writeLoop,"MineComePursuit");writer.setDaemon(true);writer.start();
    }
    public void beforeTick(MinecraftClient c){
        if(closing||finished||begun==0)return;
        try{owner(c);movement.authority(c,System.nanoTime(),true);}
        catch(Exception e){complete(c,false,e.toString());}
    }
    public GameplayWorldRenderer.View view(){
        var c=MinecraftClient.getInstance();if(begun==0||closing||finished||c.player!=player)return null;
        var eye=c.player.getEyePos();var f=look.subtract(eye).normalize();
        var right=f.crossProduct(new Vec3d(0,1,0)).normalize();
        if(right.lengthSquared()<.99)return null;
        return new GameplayWorldRenderer.View(eye,f,right.crossProduct(f).normalize(),Math.toRadians(70));
    }
    public GameplayBlocks.Aim renderAim(){return null;}
    private void begin(MinecraftClient c)throws IOException{
        if(!c.isOnThread()||c.world==null||c.player==null||c.getServer()==null||!c.isIntegratedServerRunning())
            throw new IllegalStateException("Owned integrated client required");
        save.verifyOwnership();world=c.world;player=c.player;server=c.getServer();playerId=c.player.getUuid();
        ui=new HudVanillaUiAdapter(c,true,true);
        if(!movement.surface().containsFeet(spawn.x,spawn.z,.31))throw new IllegalStateException("Husk spawn lacks ground");
        spawn=new Vec3d(spawn.x,movement.surface().heightAt(spawn.x,spawn.z),spawn.z);
        look=spawn.add(0,.9,0);
        begun=System.nanoTime();
    }
    public void tick(MinecraftClient c){
        if(closing||finished)return;
        try{
            if(failure.get()!=null)throw new IllegalStateException(failure.get());
            if(!movement.ready()||!blocks.ready())return;
            if(begun==0)begin(c);
            owner(c);long now=System.nanoTime();var s=observed.get();
            if(now-begun>30_000_000_000L||eggAt!=0&&now-eggAt>10_000_000_000L)
                throw new IllegalStateException("Pursuit timeout path_nodes="+maxPath+" targeted="+targeted+" approach="+approach+" state="+s);
            observe();
            if(s==null||now<s.time()||now-s.time()>500_000_000L)return;
            if(eggAt==0){setup(c,s);return;}
            if(s.time()<eggAt)return;
            if(!s.survival()||!blocks.ownedBlocks().isEmpty())throw new IllegalStateException("Pursuit world changed");
            if(s.id()==null)return;
            if(spawned==null){
                if(s.pos().distanceTo(spawn)>.85)throw new IllegalStateException("Unexpected husk at "+s.pos());
                spawned=s;
            }
            if(!s.id().equals(spawned.id()))throw new IllegalStateException("Husk identity changed");
            var actor=husk(c.world);
            if(actor!=null){
                if(!actor.getUuid().equals(s.id()))throw new IllegalStateException("Wrong client husk");
                identified=true;look=actor.getBoundingBox().getCenter();
            }
            targeted|=s.targeting();maxPath=Math.max(maxPath,s.pathNodes());
            if(s.grounded()&&movement.surface().containsFeet(s.pos().x,s.pos().z,.301)){
                double top=movement.surface().groundForFeet(s.pos().x,s.pos().z,.3);
                if(Math.abs(top-s.pos().y)<.02){
                    grounded=true;
                    minFloor=Math.min(minFloor,top);maxFloor=Math.max(maxFloor,top);
                }
            }
            if(hit==null){
                double start=horizontal(spawned.pos(),initial.player());
                approach=Math.max(approach,start-horizontal(s.pos(),initial.player()));
                if(s.health()<initial.health()){
                    if(!s.id().equals(s.attacker()))throw new IllegalStateException("Damage did not come from this husk: "+s);
                    hit=s;
                }else drift=Math.max(drift,horizontal(initial.player(),s.player()));
            }
            if(hit==null||image==null||c.player.getHealth()>=initial.health()||s.eggs()!=0||eggs(c.player)!=0)return;
            if(!identified||!targeted||!grounded||maxPath<2||approach<1||drift>.05)
                throw new IllegalStateException("Hit without verified grounded pursuit of a stationary player");
            complete(c,true,null);
        }catch(Exception e){complete(c,false,e.toString());}
    }
    private static double horizontal(Vec3d a,Vec3d b){return Math.hypot(a.x-b.x,a.z-b.z);}
    private void setup(MinecraftClient c,State s){
        if(s.id()!=null)throw new IllegalStateException("Husk already present before egg");
        if(commands.size()<COMMANDS.size()){command(c,COMMANDS.get(commands.size()));return;}
        if(!s.survival()||s.eggs()!=1||eggs(c.player)!=1||!c.player.getMainHandStack().isOf(Items.HUSK_SPAWN_EGG)||
                !blocks.itemKeyReady(c)||!c.player.isOnGround()||s.health()!=20||c.player.getHealth()!=20)return;
        // Let vanilla's initial player protection expire before admitting a pursuer.
        if(survivalTick<0)survivalTick=s.tick();
        if(s.tick()-survivalTick<65)return;
        initial=s;var eye=c.player.getEyePos();var ray=spawn.subtract(eye);
        blocks.aim(new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,ray.normalize(),4.5,true,ray.length(),true));
        eggAt=System.nanoTime();blocks.event(c,event(7,1));blocks.event(c,event(8,1));
    }
    private static int eggs(PlayerEntity p){
        var inventory=p.getInventory();
        for(int i=1;i<inventory.size();i++)if(!inventory.getStack(i).isEmpty())return -1;
        var stack=inventory.getStack(0);
        return stack.isEmpty()?0:stack.isOf(Items.HUSK_SPAWN_EGG)?stack.getCount():-1;
    }
    private static HuskEntity husk(World w){
        var nearby=w.getEntitiesByClass(HuskEntity.class,AREA,e->e.getType()==EntityType.HUSK&&!e.isRemoved());
        if(nearby.size()>1)throw new IllegalStateException("Multiple husks in pursuit area");
        return nearby.isEmpty()?null:nearby.getFirst();
    }
    private void observe(){
        if(!observing.compareAndSet(false,true))return;
        server.execute(()->{
            try{
                if(closing||finished)return;
                var p=server.getPlayerManager().getPlayer(playerId);var w=server.getOverworld();
                if(!server.isOnThread()||p==null||p.getWorld()!=w||!p.isAlive()||p.currentScreenHandler!=p.playerScreenHandler||
                        !save.saveName().equals(server.getSaveProperties().getLevelName()))
                    throw new IllegalStateException("Pursuit server owner changed");
                var h=husk(w);
                if(h!=null&&(!h.isAlive()||h.isAiDisabled()))throw new IllegalStateException("Expected a living AI husk");
                var path=h==null?null:h.getNavigation().getCurrentPath();
                var damage=p.getRecentDamageSource();
                observed.set(new State(System.nanoTime(),server.getTicks(),p.interactionManager.getGameMode().getName().equals("survival"),
                        eggs(p),p.getPos(),p.getHealth(),h==null?null:h.getUuid(),h==null?null:h.getPos(),
                        h!=null&&h.isOnGround(),h!=null&&h.getTarget()==p,path==null?0:path.getLength(),
                        damage==null||damage.getAttacker()==null?null:damage.getAttacker().getUuid(),damage==null?null:damage.getName()));
            }catch(Exception e){failure.compareAndSet(null,e.toString());}finally{observing.set(false);}
        });
    }
    private void owner(MinecraftClient c){
        if(!c.isOnThread()||c.world!=world||c.player!=player||c.getServer()!=server||!c.isIntegratedServerRunning())
            throw new IllegalStateException("Pursuit fixture owner changed");
    }
    private void command(MinecraftClient c,String text){
        movement.suspend(c);key(c,0xbf);
        if(!HudVanillaUiAdapter.chat(c.currentScreen))throw new IllegalStateException("No chat screen");
        text.codePoints().forEach(cp->ui.apply(c,event(9,cp)));
        if(!ui.chatText(c).equals("/"+text))throw new IllegalStateException("Pursuit setup command differs");
        ui.apply(c,event(10,13));ui.apply(c,event(11,13));
        if(c.currentScreen!=null)throw new IllegalStateException("Pursuit command did not submit");
        commands.add("/"+text);
    }
    private HudInputProtocol.Event event(int kind,int code){return new HudInputProtocol.Event(++events,System.currentTimeMillis(),kind,code,0,0,0);}
    private void key(MinecraftClient c,int code){ui.apply(c,event(1,code));ui.apply(c,event(2,code));}
    public String captureStage(){return !closing&&!finished&&identified&&!queued?"pursuit":null;}
    public void captured(HudReadback.Completed frame){
        if(closing||finished||queued||spawned==null)return;
        var m=JsonParser.parseString(frame.metadata()).getAsJsonObject();
        if(!m.has("pursuit_fixture_stage")||!m.has("world_mob_details"))return;
        for(var row:m.getAsJsonArray("world_mob_details")){
            var actor=row.getAsJsonObject();
            if("minecraft:husk".equals(actor.get("type").getAsString())&&spawned.id().toString().equals(actor.get("id").getAsString())){
                queued=true;sample.set(frame);return;
            }
        }
    }
    private void writeSample(HudReadback.Completed f)throws Exception{
        var layers=f.layersBottomUp();HudLayerPixels.require(layers,f.width(),f.height());
        int plane=HudPixels.byteSize(f.width(),f.height()),hud=0,worldPixels=0,withDepth=0;
        var raw=ByteBuffer.wrap(layers).order(ByteOrder.LITTLE_ENDIAN);boolean valid=true;
        for(int i=0;i<plane;i+=4){
            float d=raw.getFloat(plane*2+i);valid&=Float.isFinite(d)&&d>=0&&d<=1;
            if((layers[i+3]&255)>8)hud++;
            if((layers[plane+i+3]&255)>8){worldPixels++;if(d>0&&d<1)withDepth++;}
        }
        byte[] png=HudPixels.png(HudPixels.straightTopLeft(f.bottomUp(),f.width(),f.height()),f.width(),f.height());
        String file="pursuit.png";Files.write(directory.resolve(file),png,StandardOpenOption.CREATE_NEW);
        var j=new JsonObject();j.addProperty("file",file);
        j.addProperty("sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png)));
        j.addProperty("hud_pixels",hud);j.addProperty("world_pixels",worldPixels);
        j.addProperty("world_with_depth_pixels",withDepth);j.addProperty("depth_finite_unit_range",valid);
        if(!valid||withDepth<100)throw new IOException("Missing pursuit depth");
        j.add("metadata",JsonParser.parseString(f.metadata()));image=j;
    }
    private static JsonObject vector(Vec3d v){
        var j=new JsonObject();j.addProperty("x",v.x);j.addProperty("y",v.y);j.addProperty("z",v.z);return j;
    }
    private static JsonObject state(State s){
        var j=new JsonObject();j.addProperty("tick",s.tick());j.addProperty("survival",s.survival());
        j.addProperty("health",s.health());j.addProperty("eggs",s.eggs());j.add("player",vector(s.player()));
        if(s.id()!=null){j.addProperty("husk_id",s.id().toString());j.add("position",vector(s.pos()));}
        j.addProperty("grounded",s.grounded());j.addProperty("targeting",s.targeting());j.addProperty("path_nodes",s.pathNodes());
        j.addProperty("attacker_id",String.valueOf(s.attacker()));j.addProperty("source",s.source());return j;
    }
    private void release(MinecraftClient c){
        movement.suspend(c);blocks.suspend(c);if(ui!=null)ui.releaseAndClose(c);
    }
    private void complete(MinecraftClient c,boolean passed,String error){
        if(finished)return;finished=true;
        try{release(c);}catch(Exception e){passed=false;error=e.toString();}
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_pursuit_fixture_v1");
        j.addProperty("mode",mode);j.addProperty("world_id",save.id().toString());j.addProperty("player_id",String.valueOf(playerId));
        j.addProperty("result",passed?"passed":"failed");j.addProperty("failure",error);j.addProperty("stage",hit!=null?"hit":spawned!=null?"pursuit":eggAt!=0?"spawn":"setup");
        j.addProperty("actual_minecraft",true);j.addProperty("standalone_scripted",true);
        j.addProperty("native_input_verified",false);j.addProperty("live_kcd_verified",false);
        j.addProperty("direct_command_api_used",false);j.addProperty("position_writes_used",false);
        j.addProperty("direct_world_inventory_entity_writes",false);
        j.addProperty("forced_ai",false);j.addProperty("movement_keys",0);j.addProperty("client_match",identified);
        j.addProperty("target_seen",targeted);j.addProperty("max_path_nodes",maxPath);j.addProperty("grounded_seen",grounded);
        j.addProperty("grounded_descent",grounded?maxFloor-minFloor:0);
        j.addProperty("spawn_surface_y",spawn.y);
        j.addProperty("approach",approach);j.addProperty("drift_before_hit",drift);
        if(c.player==player&&player!=null)j.addProperty("client_health",c.player.getHealth());
        if(initial!=null)j.add("initial",state(initial));if(spawned!=null)j.add("spawned",state(spawned));if(hit!=null)j.add("hit",state(hit));
        if(observed.get()!=null)j.add("last",state(observed.get()));if(image!=null)j.add("image",image);
        var inputs=new JsonArray();commands.forEach(inputs::add);j.add("submitted_commands",inputs);
        try{
            save.verifyOwnership();
            Files.writeString(directory.resolve("gameplay-pursuit-fixture.json"),j.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        }catch(IOException e){j.addProperty("result","failed");j.addProperty("failure",e.toString());}
        completed.accept(j);
    }
    private void writeLoop(){
        long sequence=0;
        try{
            while(!closing){
                var frame=sample.getAndSet(null);if(frame!=null)writeSample(frame);
                var p=new JsonObject();p.addProperty("schema",1);p.addProperty("source_kind","standalone_hud_physical_view_fixture");
                p.addProperty("run",identity.run());p.addProperty("patch_run",movement.surface().run());
                p.addProperty("patch_sha256",movement.surface().sha256());p.addProperty("target_pid",identity.targetPid());
                p.addProperty("target_start_filetime",Long.toUnsignedString(identity.targetStart()));
                p.addProperty("seq",++sequence);p.addProperty("utc_ms",System.currentTimeMillis());
                p.add("forward",vector(new Vec3d(1,0,0)));p.add("up",vector(new Vec3d(0,0,1)));
                Path temp=directory.resolve("host-view-fixture.tmp");
                Files.writeString(temp,p.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING);
                HudFixtureCameraFiles.replace(temp,directory.resolve("host-view.json"));Thread.sleep(25);
            }
        }catch(Exception e){failure.compareAndSet(null,e.toString());}
    }
    public void close(){
        if(closing)return;closing=true;
        var c=MinecraftClient.getInstance();if(c.isOnThread()&&c.player==player&&!finished)release(c);
    }
}
