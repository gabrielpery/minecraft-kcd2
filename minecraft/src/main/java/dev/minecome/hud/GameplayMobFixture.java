package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayWorld;
import dev.minecome.terrain.GameplayMovement;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.passive.CowEntity;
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
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** Standalone Survival livestock check. Pinned Yarn 1.21.1+build.3
 * CowEntity.interactMob exchanges a bucket on an adult cow. PlayerEntity.attack
 * uses the equipped weapon and cooldown. Observe both on the integrated
 * server thread. All commands and actions enter through gameplay inputs. */
public final class GameplayMobFixture {
    private static final String WITNESS="minecome-mobs-fixture.json";
    private static final Vec3d SPAWN=new Vec3d(1.5,64,1.5);
    private static final Box AREA=new Box(-24,56,-24,24,80,24);
    private static final List<String> COMMANDS=List.of(
            "gamemode survival",
            "item replace entity @s hotbar.0 with minecraft:cow_spawn_egg",
            "item replace entity @s hotbar.1 with minecraft:bucket",
            "item replace entity @s hotbar.2 with minecraft:diamond_sword[minecraft:enchantments={levels:{\"minecraft:fire_aspect\":1}}]");
    private static final List<String> CAPTURES=List.of("milked","resumed","impact");
    private static final Vec3d EAST=new Vec3d(1,0,0);
    private enum Stage {START, SETUP, SPAWN, BUCKET, MILK, SWORD, ATTACK}
    private record Sample(String stage,HudReadback.Completed frame){}
    private enum Stock {EMPTY, KIT, HATCHED, MILK, USED, OTHER}
    private record Cow(UUID id,Vec3d pos,float health,boolean grounded,boolean hitByPlayer){}
    private record State(long at,int tick,UUID player,String mode,Vec3d pos,int selected,Stock held,
                         float cooldown,Vec3d facing,Cow cow){}
    private final String mode;
    private final GameplayBlocks blocks;
    private final GameplayMovement movement;
    private final GameplayWorld save;
    private final HudInputProtocol.Identity identity;
    private final Path directory,witness;
    private final Consumer<JsonObject> completed;
    private final JsonObject expected;
    private final AtomicReference<State> observed=new AtomicReference<>();
    private final AtomicReference<String> failure=new AtomicReference<>();
    private final AtomicBoolean observing=new AtomicBoolean();
    private final ArrayBlockingQueue<Sample> samples=new ArrayBlockingQueue<>(2);
    private final Map<String,JsonObject> images=new ConcurrentHashMap<>();
    private final Set<String> queued=new HashSet<>();
    private final List<String> commands=new ArrayList<>();
    private MinecraftServer server;
    private Object world,player;
    private UUID playerId;
    private UUID cowId;
    private Vec3d look=SPAWN.add(0,.7,0);
    private volatile Vec3d heading=EAST;
    private HudVanillaUiAdapter ui;
    private volatile boolean closing,finished;
    private long begun,stageAt,events;
    private int ticks,walking,approaches;
    private Stage stage=Stage.START;
    private State spawned,milked,reopened,damaged;
    private String requestedImage;

    public GameplayMobFixture(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,
            HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completed)throws IOException{
        if(!Set.of("mobs","mobs-resume").contains(mode)||!Boolean.getBoolean("minecome.gameplayWorldBlocks")||
                !Boolean.getBoolean("minecome.gameplayStandalone"))throw new IllegalArgumentException("Standalone mobs fixture required");
        this.mode=mode;this.blocks=blocks;this.movement=movement;this.save=save;this.identity=identity;
        this.directory=directory.toRealPath();this.completed=completed;
        save.verifyOwnership();witness=save.directory().resolve(WITNESS);
        if(Files.exists(this.directory.resolve("host-view.json"))||Files.exists(this.directory.resolve("gameplay-mobs-fixture.json")))
            throw new IOException("Mob fixture output exists");
        if(mode.equals("mobs")){
            if(!save.newlyCreated()||Files.exists(witness,LinkOption.NOFOLLOW_LINKS))throw new IOException("New owned mobs save required");
            expected=null;
        }else{
            if(save.newlyCreated()||!Files.isRegularFile(witness,LinkOption.NOFOLLOW_LINKS)||Files.size(witness)>8192)
                throw new IOException("Missing mobs witness");
            expected=JsonParser.parseString(Files.readString(witness)).getAsJsonObject();
            if(!expected.get("kind").getAsString().equals("minecome_mobs_witness_v1")||
                    !expected.get("world_id").getAsString().equals(save.id().toString())||
                    !expected.has("player_id")||!expected.has("cow_id")||expected.get("health").getAsFloat()!=10)
                throw new IOException("Saved mobs identity differs");
            cowId=UUID.fromString(expected.get("cow_id").getAsString());
        }
        var worker=new Thread(this::writeLoop,"MineComeMobFixture");worker.setDaemon(true);worker.start();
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
        if(expected!=null&&!playerId.toString().equals(expected.get("player_id").getAsString()))
            throw new IllegalStateException("Wrong returning player");
        ui=new HudVanillaUiAdapter(c,true,true);
        if(!movement.surface().containsFeet(SPAWN.x,SPAWN.z,.5)||movement.surface().heightAt(SPAWN.x,SPAWN.z)!=SPAWN.y)
            throw new IllegalStateException("Cow target lacks expected terrain");
        begun=stageAt=System.nanoTime();
    }
    public void tick(MinecraftClient c){
        if(closing||finished)return;
        try{
            if(failure.get()!=null)throw new IllegalStateException(failure.get());
            if(!movement.ready()||!blocks.ready())return;
            if(begun==0)begin(c);
            owner(c);long now=System.nanoTime();var s=observed.get();
            if(now-begun>55_000_000_000L||now-stageAt>12_000_000_000L)
                throw new IllegalStateException("Cow timeout at "+stage+" last="+blocks.evidence(c).get("last_result")+" state="+s);
            observe();
            if(s==null||s.at()<stageAt||now<s.at()||now-s.at()>500_000_000L)return;
            if(!s.player().equals(playerId)||!blocks.ownedBlocks().isEmpty())throw new IllegalStateException("Mob check owner or blocks changed");
            if(s.cow()!=null&&cowId!=null&&!s.cow().id().equals(cowId))throw new IllegalStateException("Cow identity changed");
            if(stage!=Stage.START&&stage!=Stage.SETUP&&!s.mode().equals("survival"))
                throw new IllegalStateException("Left Survival during cow check");
            ticks++;
            advance(c,s);
        }catch(Exception e){complete(c,false,e.toString());}
    }
    private void next(Stage value){stage=value;stageAt=System.nanoTime();ticks=0;}
    private void advance(MinecraftClient c,State s)throws IOException{
        switch(stage){
            case START->{
                if(expected==null){
                    if(s.held()!=Stock.EMPTY||s.cow()!=null)throw new IllegalStateException("Initial livestock area or stock occupied");
                    next(Stage.SETUP);
                }else{
                    if(!movement.evidence(c).get("resume_position_restored").getAsBoolean()||s.cow()==null)return;
                    if(!s.mode().equals("survival")||s.held()!=Stock.MILK||s.cow().health()!=10)
                        throw new IllegalStateException("Saved livestock or milk changed: "+s);
                    if(!ready(c,s,Stock.MILK)||!onTerrain(s.cow()))return;
                    reopened=s;key(c,'3');next(Stage.SWORD);
                }
            }
            case SETUP->{
                if(commands.size()<COMMANDS.size()){command(c,COMMANDS.get(commands.size()));return;}
                if(!s.mode().equals("survival")||!ready(c,s,Stock.KIT)||s.selected()!=0||!c.player.isOnGround())return;
                if(s.cow()!=null||cow(c.world)!=null)throw new IllegalStateException("Cow present before egg use");
                press(c,SPAWN,true,1);next(Stage.SPAWN);
            }
            case SPAWN->{
                if(!ready(c,s,Stock.HATCHED)||s.cow()==null||!onTerrain(s.cow()))return;
                if(s.cow().health()!=10||s.cow().pos().distanceTo(SPAWN)>.8)
                    throw new IllegalStateException("Egg did not spawn a healthy cow at the target: "+s);
                cowId=s.cow().id();spawned=s;key(c,'2');next(Stage.BUCKET);
            }
            case BUCKET->{
                if(!ready(c,s,Stock.HATCHED)||s.selected()!=1||!target(c,s))return;
                press(c,look,false,1);next(Stage.MILK);
            }
            case MILK->{
                if(!ready(c,s,Stock.MILK)||s.cow()==null||s.cow().health()!=10||!onTerrain(s.cow())||
                        !target(c,s)||!image("milked"))return;
                milked=s;
                var data=new JsonObject();data.addProperty("kind","minecome_mobs_witness_v1");
                data.addProperty("world_id",save.id().toString());data.addProperty("player_id",playerId.toString());
                data.addProperty("cow_id",cowId.toString());data.addProperty("health",s.cow().health());
                save.verifyOwnership();Files.writeString(witness,data.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
                complete(c,true,null);
            }
            case SWORD->{
                if(!ready(c,s,Stock.MILK)||s.selected()!=2||!target(c,s)||!image("resumed")||
                        s.cooldown()<1||c.player.getAttackCooldownProgress(.5f)<1||!c.player.isOnGround())return;
                // Yarn 1.21.1+build.3 PlayerEntity.spawnSweepAttackParticles
                // uses player yaw, independent of the hit ray. Turn through
                // the normal pose input before sending the one sword click.
                var facing=look.subtract(c.player.getEyePos()).normalize();
                if(facing.horizontalLength()<.01)return;
                heading=facing;
                if(s.facing().dotProduct(facing)<.98||c.player.getRotationVector().dotProduct(facing)<.98)return;
                requestedImage="impact";
                press(c,look,false,0);next(Stage.ATTACK);
            }
            case ATTACK->{
                if(!ready(c,s,Stock.USED)||s.cow()==null||!s.cow().hitByPlayer()||
                        !(s.cow().health()>0&&s.cow().health()<reopened.cow().health()))return;
                var animal=cow(c.world);
                if(animal==null||!animal.getUuid().equals(cowId)||animal.getHealth()!=s.cow().health())return;
                if(damaged==null)damaged=s;
                if(image("impact"))complete(c,true,null);
            }
        }
    }
    private boolean onTerrain(Cow animal){
        var pos=animal.pos();
        return animal.grounded()&&movement.surface().containsFeet(pos.x,pos.z,.45)&&
                Math.abs(pos.y-movement.surface().heightAt(pos.x,pos.z))<.02;
    }
    private boolean ready(MinecraftClient c,State s,Stock required){
        return c.currentScreen==null&&blocks.itemKeyReady(c)&&s.held()==required&&held(c.player)==required&&
                c.player.getInventory().selectedSlot==s.selected();
    }
    private static CowEntity cow(World world){
        var herd=world.getEntitiesByClass(CowEntity.class,AREA,e->e.getType()==EntityType.COW&&!e.isRemoved());
        if(herd.isEmpty())return null;
        if(herd.size()!=1)throw new IllegalStateException("More than one cow appeared in the test area");
        return herd.getFirst();
    }
    private boolean target(MinecraftClient c,State s){
        var animal=cow(c.world);
        if(animal==null||s.cow()==null||!animal.getUuid().equals(cowId)||!animal.isAlive()){
            walk(c,0);return false;
        }
        look=animal.getBoundingBox().getCenter();
        var delta=look.subtract(c.player.getEyePos());
        // The animal can wander between observations. Approach only by
        // ordinary movement keys. The fixture's walking view faces +X.
        if(delta.length()>(walking==0?2.8:2.45)){
            heading=EAST;
            if(s.facing().dotProduct(EAST)<.98||c.player.getRotationVector().dotProduct(EAST)<.98)return false;
            walk(c,Math.abs(delta.x)>=Math.abs(delta.z)?(delta.x>0?'W':'S'):(delta.z>0?'D':'A'));
            return false;
        }
        walk(c,0);
        return c.player.getVelocity().horizontalLengthSquared()<.0004&&c.player.getPos().distanceTo(s.pos())<.08&&
                animal.getPos().distanceTo(s.cow().pos())<.2&&animal.getHealth()==s.cow().health();
    }
    private void walk(MinecraftClient c,int code){
        if(walking==code)return;
        if(walking!=0)movement.event(c,event(2,walking),System.nanoTime());
        walking=code;
        if(code!=0){approaches++;movement.event(c,event(1,code),System.nanoTime());}
    }
    private void press(MinecraftClient c,Vec3d target,boolean terrain,int button){
        var eye=c.player.getEyePos();var delta=target.subtract(eye);double distance=delta.length();
        if(!(distance>0&&distance<=(terrain?4.5:c.player.getEntityInteractionRange())))
            throw new IllegalStateException("Target outside vanilla reach");
        blocks.aim(new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,delta.normalize(),
                4.5,true,terrain?distance:-1,terrain));
        blocks.event(c,event(7,button));blocks.event(c,event(8,button));
    }
    private static Stock held(PlayerEntity p){
        var inv=p.getInventory();
        if(!p.currentScreenHandler.getCursorStack().isEmpty())return Stock.OTHER;
        for(int i=3;i<inv.size();i++)if(!inv.getStack(i).isEmpty())return Stock.OTHER;
        var egg=inv.getStack(0);var bucket=inv.getStack(1);var sword=inv.getStack(2);
        if(egg.isEmpty()&&bucket.isEmpty()&&sword.isEmpty())return Stock.EMPTY;
        if(!sword.isOf(Items.DIAMOND_SWORD)||sword.getCount()!=1||bucket.getCount()!=1)return Stock.OTHER;
        if(!egg.isEmpty())return egg.isOf(Items.COW_SPAWN_EGG)&&egg.getCount()==1&&bucket.isOf(Items.BUCKET)&&
                sword.getDamage()==0?Stock.KIT:Stock.OTHER;
        if(bucket.isOf(Items.BUCKET)&&sword.getDamage()==0)return Stock.HATCHED;
        if(!bucket.isOf(Items.MILK_BUCKET))return Stock.OTHER;
        return switch(sword.getDamage()){case 0->Stock.MILK;case 1->Stock.USED;default->Stock.OTHER;};
    }
    private void observe(){
        if(!observing.compareAndSet(false,true))return;
        server.execute(()->{
            try{
                if(closing||finished)return;
                var p=server.getPlayerManager().getPlayer(playerId);var w=server.getOverworld();
                if(!server.isOnThread()||p==null||p.getWorld()!=w||!p.isAlive()||p.currentScreenHandler!=p.playerScreenHandler||
                        !save.saveName().equals(server.getSaveProperties().getLevelName()))
                    throw new IllegalStateException("Mob server owner changed");
                int tick=server.getTicks();var previous=observed.get();if(previous!=null&&previous.tick()==tick)return;
                var animal=cow(w);Cow state=null;
                if(animal!=null){
                    if(animal.getWorld()!=w||!animal.isAlive()||animal.isBaby()||animal.isAiDisabled()||animal.getMaxHealth()!=10)
                        throw new IllegalStateException("Expected one ordinary live adult cow");
                    state=new Cow(animal.getUuid(),animal.getPos(),animal.getHealth(),animal.isOnGround(),animal.getAttacker()==p);
                }
                observed.set(new State(System.nanoTime(),tick,p.getUuid(),p.interactionManager.getGameMode().getName(),
                        p.getPos(),p.getInventory().selectedSlot,held(p),p.getAttackCooldownProgress(.5f),p.getRotationVector(),state));
            }catch(Exception e){failure.compareAndSet(null,e.toString());}finally{observing.set(false);}
        });
    }
    private void owner(MinecraftClient c){
        if(!c.isOnThread()||c.world!=world||c.player!=player||c.getServer()!=server||!c.isIntegratedServerRunning())
            throw new IllegalStateException("Mob fixture owner changed");
    }
    private void command(MinecraftClient c,String text){
        movement.suspend(c);key(c,0xbf);
        if(!HudVanillaUiAdapter.chat(c.currentScreen))throw new IllegalStateException("No chat screen");
        text.codePoints().forEach(cp->ui.apply(c,event(9,cp)));
        if(!ui.chatText(c).equals("/"+text))throw new IllegalStateException("Mob setup command differs");
        ui.apply(c,event(10,13));ui.apply(c,event(11,13));
        if(c.currentScreen!=null)throw new IllegalStateException("Mob command did not submit");
        commands.add("/"+text);
    }
    private HudInputProtocol.Event event(int kind,int code){return new HudInputProtocol.Event(++events,System.currentTimeMillis(),kind,code,0,0,0);}
    private void key(MinecraftClient c,int code){ui.apply(c,event(1,code));ui.apply(c,event(2,code));}
    private boolean image(String name){
        var j=images.get(name);
        if(j==null){
            if(requestedImage==null){requestedImage=name;ticks=0;}
            return false;
        }
        requestedImage=null;
        var m=j.getAsJsonObject("metadata");
        if(!m.get("screen_kind").getAsString().equals("none")||m.get("frame_format").getAsInt()!=2||
                m.get("screen").getAsInt()!=0||j.get("hud_pixels").getAsLong()<1000||
                m.get("rendered_world_blocks").getAsInt()!=0||m.get("world_mobs").getAsInt()<1||
                j.get("world_with_depth_pixels").getAsLong()<100||!j.get("depth_finite_unit_range").getAsBoolean())
            throw new IllegalStateException("Missing cow render or depth: "+name);
        for(var row:m.getAsJsonArray("world_mob_details")){
            var mob=row.getAsJsonObject();
            if(cowId.toString().equals(mob.get("id").getAsString())&&"minecraft:cow".equals(mob.get("type").getAsString())&&
                    mob.get("burning").getAsBoolean()==name.equals("impact")&&
                    mob.get("health").getAsFloat()==(name.equals("impact")?damaged.cow().health():10))return true;
        }
        throw new IllegalStateException("The rendered cow differs from the server cow");
    }
    public String captureStage(){
        var name=requestedImage;
        if(closing||finished||name==null||ticks<3&&!name.equals("impact")||queued.contains(name)||
                MinecraftClient.getInstance().currentScreen!=null)return null;
        return name;
    }
    public void captured(HudReadback.Completed frame){
        if(closing||finished)return;
        var meta=JsonParser.parseString(frame.metadata()).getAsJsonObject();
        if(!meta.has("mob_fixture_stage"))return;
        var name=meta.get("mob_fixture_stage").getAsString();
        // Request frames immediately. Only retain the real sweep and
        // damage indicators together with this cow's tracked health loss.
        if(name.equals("impact")){
            if(meta.get("sweep_particles").getAsInt()<1||meta.get("hit_particles").getAsInt()<1)return;
            boolean seen=false;
            for(var row:meta.getAsJsonArray("world_mob_details")){
                var mob=row.getAsJsonObject();
                if(cowId.toString().equals(mob.get("id").getAsString())&&mob.get("health").getAsFloat()<10&&
                        mob.get("burning").getAsBoolean())seen=true;
            }
            if(!seen)return;
        }
        if(CAPTURES.contains(name)&&queued.add(name)&&!samples.offer(new Sample(name,frame)))
            failure.compareAndSet(null,"Mob capture queue full");
    }
    private void writeSample(Sample sample)throws Exception{
        var f=sample.frame();var layers=f.layersBottomUp();HudLayerPixels.require(layers,f.width(),f.height());
        int plane=HudPixels.byteSize(f.width(),f.height()),hud=0,worldPixels=0,withDepth=0;
        var raw=ByteBuffer.wrap(layers).order(ByteOrder.LITTLE_ENDIAN);boolean valid=true;
        for(int i=0;i<plane;i+=4){
            float d=raw.getFloat(plane*2+i);valid&=Float.isFinite(d)&&d>=0&&d<=1;
            if((layers[i+3]&255)>8)hud++;
            if((layers[plane+i+3]&255)>8){worldPixels++;if(d>0&&d<1)withDepth++;}
        }
        byte[] png=HudPixels.png(HudPixels.straightTopLeft(f.bottomUp(),f.width(),f.height()),f.width(),f.height());
        String file="mobs-"+sample.stage()+".png";Files.write(directory.resolve(file),png,StandardOpenOption.CREATE_NEW);
        var j=new JsonObject();j.addProperty("stage",sample.stage());j.addProperty("file",file);
        j.addProperty("sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png)));
        j.addProperty("hud_pixels",hud);j.addProperty("world_pixels",worldPixels);
        j.addProperty("world_with_depth_pixels",withDepth);j.addProperty("depth_finite_unit_range",valid);
        j.add("metadata",JsonParser.parseString(f.metadata()));images.put(sample.stage(),j);
    }
    private static JsonObject vector(Vec3d v){
        var j=new JsonObject();j.addProperty("x",v.x);j.addProperty("y",v.y);j.addProperty("z",v.z);return j;
    }
    private static JsonObject state(State s){
        var j=new JsonObject();j.addProperty("tick",s.tick());j.addProperty("mode",s.mode());
        j.addProperty("slot",s.selected());j.addProperty("stock",s.held().name());j.add("player_position",vector(s.pos()));
        j.addProperty("sword_wear",s.held()==Stock.USED?1:0);
        if(s.cow()!=null){
            j.addProperty("cow_id",s.cow().id().toString());j.addProperty("health",s.cow().health());
            j.addProperty("grounded",s.cow().grounded());j.add("cow_position",vector(s.cow().pos()));
            j.addProperty("hit_by_player",s.cow().hitByPlayer());
        }
        return j;
    }
    private void release(MinecraftClient c){
        walk(c,0);movement.suspend(c);blocks.suspend(c);if(ui!=null)ui.releaseAndClose(c);
    }
    private void complete(MinecraftClient c,boolean passed,String error){
        if(finished)return;finished=true;
        try{release(c);}catch(Exception e){passed=false;error=e.toString();}
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_mobs_fixture_v1");
        j.addProperty("mode",mode);j.addProperty("world_id",save.id().toString());j.addProperty("player_id",String.valueOf(playerId));
        j.addProperty("result",passed?"passed":"failed");j.addProperty("failure",error);j.addProperty("stage",stage.name());
        j.addProperty("actual_minecraft",true);j.addProperty("standalone_scripted",true);
        j.addProperty("native_input_verified",false);j.addProperty("live_kcd_verified",false);
        j.addProperty("direct_command_api_used",false);j.addProperty("position_writes_used",false);
        j.addProperty("direct_world_inventory_entity_writes",false);
        j.addProperty("resume_verified",passed&&expected!=null);j.addProperty("render_pixels_verified",passed);
        j.addProperty("cow_id",String.valueOf(cowId));j.addProperty("approaches",approaches);
        if(spawned!=null)j.add("spawned",state(spawned));
        if(milked!=null)j.add("milked",state(milked));
        if(reopened!=null)j.add("reopened",state(reopened));
        if(damaged!=null)j.add("damaged",state(damaged));
        var s=observed.get();if(s!=null)j.add("final_state",state(s));
        if(ui!=null)j.add("pointer",ui.pointerDiagnostics());
        var inputs=new JsonArray();commands.forEach(inputs::add);j.add("submitted_commands",inputs);
        var frames=new JsonArray();for(String key:CAPTURES)if(images.containsKey(key))frames.add(images.get(key).deepCopy());
        j.add("images",frames);
        try{
            save.verifyOwnership();
            Files.writeString(directory.resolve("gameplay-mobs-fixture.json"),j.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        }catch(IOException e){j.addProperty("result","failed");j.addProperty("failure",e.toString());}
        completed.accept(j);
    }
    private void writeLoop(){
        long sequence=0;
        try{
            while(!closing){
                var sample=samples.poll();if(sample!=null)writeSample(sample);
                GameplayWorkstationFiles.publishView(directory,identity,movement,++sequence,heading);
                Thread.sleep(25);
            }
        }catch(Exception e){failure.compareAndSet(null,e.toString());}
    }
    public void close(){
        if(closing)return;closing=true;
        var c=MinecraftClient.getInstance();if(c.isOnThread()&&c.player==player&&!finished)release(c);
    }
}
