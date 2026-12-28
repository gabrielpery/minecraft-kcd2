package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayWorld;
import dev.minecome.terrain.GameplayMovement;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.projectile.ArrowEntity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.mob.PillagerEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameRules;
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

/** Observe a pillager's crossbow or a skeleton's bow against the Survival player.
 * Inspected Yarn 1.21.1+build.3 CrossbowAttackGoal.tick, PillagerEntity.shootAt,
 * BowAttackGoal.tick (402..529), AbstractSkeletonEntity.shootAt (0..156),
 * PersistentProjectileEntity.isShotFromCrossbow and DamageSource.getSource/getAttacker.
 * ENTITY_LOAD records the vanilla launch before a short flight can finish between client ticks. */
public final class GameplayRaidFixture {
    private Vec3d spawn=new Vec3d(3.5,64,1.5);
    private static final Box AREA=new Box(-16,57,-16,16,80,16);
    private final boolean skeleton;
    private final Item egg,weapon;
    private final String mob;
    private final List<String> setupCommands;
    private record State(long time,int tick,boolean survival,int eggs,Vec3d player,float health,UUID id,Vec3d pos,
                         boolean grounded,boolean targeting,boolean charging,int drawTicks,boolean fixedNight,
                         UUID attacker,UUID arrow,String source){}
    private record Shot(UUID id,UUID owner,UUID target,String weapon,int tick,Vec3d origin,Vec3d velocity,double alignment){}
    private record Sample(String name,HudReadback.Completed frame){}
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
    private final Map<UUID,Shot> shots=new ConcurrentHashMap<>();
    private final Map<String,JsonObject> images=new ConcurrentHashMap<>();
    private final Set<String> queued=new HashSet<>();
    private final ArrayBlockingQueue<Sample> samples=new ArrayBlockingQueue<>(4);
    private final List<String> commands=new ArrayList<>();
    private volatile MinecraftServer server;
    private Object world,player;
    private UUID playerId;
    private Vec3d look=spawn.add(0,.9,0);
    private HudVanillaUiAdapter ui;
    private volatile boolean closing,finished;
    private State initial,spawned,charge,hit;
    private boolean identified,clientCharging;
    private long begun,eggAt,events;
    private int survivalTick=-1;
    private double drift;
    private float lastHealth;

    public GameplayRaidFixture(String mode,GameplayBlocks blocks,GameplayMovement movement,GameplayWorld save,
            HudInputProtocol.Identity identity,Path directory,Consumer<JsonObject> completed)throws IOException{
        skeleton=mode.equals("mobs-skeleton");
        if((!skeleton&&!mode.equals("mobs-raid"))||!save.newlyCreated()||!Boolean.getBoolean("minecome.gameplayWorldBlocks")||
                !Boolean.getBoolean("minecome.gameplayStandalone"))throw new IllegalArgumentException("Fresh standalone raid required");
        egg=skeleton?Items.SKELETON_SPAWN_EGG:Items.PILLAGER_SPAWN_EGG;
        weapon=skeleton?Items.BOW:Items.CROSSBOW;
        mob=skeleton?"minecraft:skeleton":"minecraft:pillager";
        String give="item replace entity @s hotbar.0 with "+mob+"_spawn_egg";
        setupCommands=skeleton?List.of("gamerule doDaylightCycle false","time set night","gamemode survival",give):
                List.of("gamemode survival",give);
        this.mode=mode;this.blocks=blocks;this.movement=movement;this.save=save;this.identity=identity;
        this.directory=directory.toRealPath();this.completed=completed;save.verifyOwnership();
        if(Files.exists(this.directory.resolve("host-view.json"))||Files.exists(this.directory.resolve("gameplay-raid-fixture.json")))
            throw new IOException("Raid evidence exists");
        ServerEntityEvents.ENTITY_LOAD.register((entity,w)->{
            var srv=server;
            if(closing||finished||srv==null||!(entity instanceof ArrowEntity arrow)||!srv.isOnThread()||w!=srv.getOverworld())return;
            try{
                var p=srv.getPlayerManager().getPlayer(playerId);
                if(p==null||p.getWorld()!=w||!(arrow.getOwner() instanceof HostileEntity shooter)||!expected(shooter)||
                        !shooter.getMainHandStack().isOf(weapon)||shooter.getTarget()!=p||!expectedArrow(arrow)||
                        !shooter.isAlive()||shooter.isAiDisabled())
                    throw new IllegalStateException("Unexpected arrow source or target");
                var velocity=arrow.getVelocity();
                var direction=p.getBoundingBox().getCenter().subtract(arrow.getPos()).normalize();
                var shot=new Shot(arrow.getUuid(),shooter.getUuid(),p.getUuid(),
                        Registries.ITEM.getId(shooter.getMainHandStack().getItem()).toString(),
                        srv.getTicks(),arrow.getPos(),velocity,direction.dotProduct(velocity.normalize()));
                if(shots.size()>=12||shots.putIfAbsent(shot.id(),shot)!=null)
                    throw new IllegalStateException("Unexpected duplicate or excess raid arrows");
            }catch(Exception e){failure.compareAndSet(null,e.toString());}
        });
        var writer=new Thread(this::writeLoop,"MineComeRaid");writer.setDaemon(true);writer.start();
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
        save.verifyOwnership();world=c.world;player=c.player;playerId=c.player.getUuid();server=c.getServer();
        ui=new HudVanillaUiAdapter(c,true,true);
        if(!movement.surface().containsFeet(spawn.x,spawn.z,.31))throw new IllegalStateException("Raid spawn lacks ground");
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
            if(now-begun>35_000_000_000L||eggAt!=0&&now-eggAt>18_000_000_000L)
                throw new IllegalStateException("Raid timeout charging="+(charge!=null)+" shots="+shots.keySet()+
                        " images="+images.keySet()+" hit="+hit+" state="+s);
            observe();
            if(s==null||now<s.time()||now-s.time()>500_000_000L)return;
            if(eggAt==0){setup(c,s);return;}
            if(s.time()<eggAt)return;
            if(!s.survival()||skeleton&&!s.fixedNight()||!blocks.ownedBlocks().isEmpty())
                throw new IllegalStateException("Raid world changed");
            if(s.id()==null)return;
            if(spawned==null){
                if(s.pos().distanceTo(spawn)>.85)throw new IllegalStateException("Unexpected "+mob+" at "+s.pos());
                spawned=s;
            }
            if(!s.id().equals(spawned.id()))throw new IllegalStateException("Shooter identity changed");
            var actor=shooter(c.world);
            if(actor!=null){
                if(!actor.getUuid().equals(s.id()))throw new IllegalStateException("Wrong client shooter");
                identified=true;look=actor.getBoundingBox().getCenter();
                clientCharging=charging(actor);
            }else clientCharging=false;
            if(charge==null&&s.targeting()&&s.charging()&&s.grounded()&&s.eggs()==0&&
                    movement.surface().containsFeet(s.pos().x,s.pos().z,.301)&&
                    Math.abs(movement.surface().groundForFeet(s.pos().x,s.pos().z,.3)-s.pos().y)<.02)charge=s;
            if(s.health()<lastHealth){
                if(!s.id().equals(s.attacker())||s.arrow()==null||!"arrow".equals(s.source()))
                    throw new IllegalStateException("Damage did not come from the shooter's arrow: "+s);
                var shot=shots.get(s.arrow());
                if(shot==null||!shot.owner().equals(s.id())||!shot.target().equals(playerId)||
                        !(shot.velocity().length()>0&&shot.alignment()>.8)||charge==null||charge.tick()>=shot.tick()||
                        shot.tick()>=s.tick()||drift>.05)
                    throw new IllegalStateException("Hit without a verified charge and launch: "+s+" shot="+shot);
                hit=s;
            }
            lastHealth=s.health();
            if(hit==null){drift=Math.max(drift,s.player().distanceTo(initial.player()));return;}
            // A miss or a dropped frame cannot stand in for the actual damaging arrow.
            if(!images.containsKey("charge")||!images.containsKey(hit.arrow().toString())||
                    c.player.getHealth()>=initial.health()||s.eggs()!=0||eggs(c.player)!=0)return;
            complete(c,true,null);
        }catch(Exception e){complete(c,false,e.toString());}
    }
    private void setup(MinecraftClient c,State s){
        if(s.id()!=null)throw new IllegalStateException("Shooter already present before egg");
        if(commands.size()<setupCommands.size()){command(c,setupCommands.get(commands.size()));return;}
        if(!s.survival()||skeleton&&!s.fixedNight()||s.eggs()!=1||eggs(c.player)!=1||!c.player.getMainHandStack().isOf(egg)||
                !blocks.itemKeyReady(c)||!c.player.isOnGround()||s.health()!=20||c.player.getHealth()!=20)return;
        // Let vanilla's initial player protection expire before spawning the shooter.
        if(survivalTick<0)survivalTick=s.tick();
        if(s.tick()-survivalTick<65)return;
        initial=s;lastHealth=s.health();var eye=c.player.getEyePos();var ray=spawn.subtract(eye);
        blocks.aim(new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,ray.normalize(),4.5,true,ray.length(),true));
        eggAt=System.nanoTime();blocks.event(c,event(7,1));blocks.event(c,event(8,1));
    }
    private int eggs(PlayerEntity p){
        var inventory=p.getInventory();
        for(int i=1;i<inventory.size();i++)if(!inventory.getStack(i).isEmpty())return -1;
        var stack=inventory.getStack(0);
        return stack.isEmpty()?0:stack.isOf(egg)?stack.getCount():-1;
    }
    private boolean expected(HostileEntity actor){
        return actor.getType()==(skeleton?EntityType.SKELETON:EntityType.PILLAGER);
    }
    private boolean expectedArrow(ArrowEntity arrow){
        return arrow.isShotFromCrossbow()==(weapon==Items.CROSSBOW);
    }
    private boolean charging(HostileEntity actor){
        if(!actor.getMainHandStack().isOf(weapon))return false;
        return skeleton?actor.isUsingItem()&&actor.getActiveItem().isOf(Items.BOW)&&actor.getItemUseTime()>0:
                actor instanceof PillagerEntity pillager&&pillager.isCharging();
    }
    private HostileEntity shooter(World w){
        var nearby=w.getEntitiesByClass(HostileEntity.class,AREA,e->expected(e)&&!e.isRemoved());
        if(nearby.size()>1)throw new IllegalStateException("Multiple shooters in raid area");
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
                    throw new IllegalStateException("Raid server owner changed");
                var h=shooter(w);
                if(h!=null&&(!h.isAlive()||h.isAiDisabled()||!h.getMainHandStack().isOf(weapon)||skeleton&&h.isOnFire()))
                    throw new IllegalStateException("Expected a healthy AI "+mob+" with its weapon");
                var damage=p.getRecentDamageSource();
                UUID arrowId=damage!=null&&damage.isOf(DamageTypes.ARROW)&&damage.getSource() instanceof ArrowEntity arrow&&
                        h!=null&&arrow.getOwner()==h&&expectedArrow(arrow)?arrow.getUuid():null;
                observed.set(new State(System.nanoTime(),server.getTicks(),p.interactionManager.getGameMode().getName().equals("survival"),
                        eggs(p),p.getPos(),p.getHealth(),h==null?null:h.getUuid(),h==null?null:h.getPos(),
                        h!=null&&h.isOnGround(),h!=null&&h.getTarget()==p,h!=null&&charging(h),
                        skeleton&&h!=null?h.getItemUseTime():0,
                        skeleton&&!w.getGameRules().getBoolean(GameRules.DO_DAYLIGHT_CYCLE)&&w.getTimeOfDay()%24000==13000,
                        damage==null||damage.getAttacker()==null?null:damage.getAttacker().getUuid(),
                        arrowId,damage==null?null:damage.getName()));
            }catch(Exception e){failure.compareAndSet(null,e.toString());}finally{observing.set(false);}
        });
    }
    private void owner(MinecraftClient c){
        if(!c.isOnThread()||c.world!=world||c.player!=player||c.getServer()!=server||!c.isIntegratedServerRunning())
            throw new IllegalStateException("Raid fixture owner changed");
    }
    private void command(MinecraftClient c,String text){
        movement.suspend(c);key(c,0xbf);
        if(!HudVanillaUiAdapter.chat(c.currentScreen))throw new IllegalStateException("No chat screen");
        text.codePoints().forEach(cp->ui.apply(c,event(9,cp)));
        if(!ui.chatText(c).equals("/"+text))throw new IllegalStateException("Raid setup command differs");
        ui.apply(c,event(10,13));ui.apply(c,event(11,13));
        if(c.currentScreen!=null)throw new IllegalStateException("Raid command did not submit");
        commands.add("/"+text);
    }
    private HudInputProtocol.Event event(int kind,int code){return new HudInputProtocol.Event(++events,System.currentTimeMillis(),kind,code,0,0,0);}
    private void key(MinecraftClient c,int code){ui.apply(c,event(1,code));ui.apply(c,event(2,code));}
    public String captureStage(){
        if(closing||finished||!identified||charge==null)return null;
        if(!queued.contains("charge"))return clientCharging?"charge":null;
        return shots.isEmpty()?null:"flight";
    }
    public void captured(HudReadback.Completed frame){
        if(closing||finished||spawned==null)return;
        var m=JsonParser.parseString(frame.metadata()).getAsJsonObject();
        if(!m.has("raid_fixture_stage")||!m.has("world_mob_details"))return;
        String id=spawned.id().toString();
        boolean rendered=false;
        for(var row:m.getAsJsonArray("world_mob_details")){
            var actor=row.getAsJsonObject();
            if(mob.equals(actor.get("type").getAsString())&&id.equals(actor.get("id").getAsString()))
                rendered=true;
        }
        if(!rendered)return;
        String stage=m.get("raid_fixture_stage").getAsString();
        if(stage.equals("charge"))queue("charge",frame);
        if(stage.equals("flight"))for(var row:m.getAsJsonArray("projectiles")){
            var arrow=row.getAsJsonObject();
            if(!"minecraft:arrow".equals(arrow.get("type").getAsString())||!id.equals(arrow.get("owner").getAsString()))continue;
            var shot=shots.get(UUID.fromString(arrow.get("id").getAsString()));
            if(shot!=null&&shot.owner().equals(spawned.id()))queue(shot.id().toString(),frame);
        }
    }
    private void queue(String name,HudReadback.Completed frame){
        if(queued.add(name)&&!samples.offer(new Sample(name,frame)))failure.compareAndSet(null,"Raid capture queue full");
    }
    private void writeSample(Sample sample)throws Exception{
        var f=sample.frame();
        var layers=f.layersBottomUp();HudLayerPixels.require(layers,f.width(),f.height());
        int plane=HudPixels.byteSize(f.width(),f.height()),hud=0,worldPixels=0,withDepth=0;
        var raw=ByteBuffer.wrap(layers).order(ByteOrder.LITTLE_ENDIAN);boolean valid=true;
        for(int i=0;i<plane;i+=4){
            float d=raw.getFloat(plane*2+i);valid&=Float.isFinite(d)&&d>=0&&d<=1;
            if((layers[i+3]&255)>8)hud++;
            if((layers[plane+i+3]&255)>8){worldPixels++;if(d>0&&d<1)withDepth++;}
        }
        byte[] png=HudPixels.png(HudPixels.straightTopLeft(f.bottomUp(),f.width(),f.height()),f.width(),f.height());
        String file="raid-"+sample.name()+".png";Files.write(directory.resolve(file),png,StandardOpenOption.CREATE_NEW);
        var j=new JsonObject();j.addProperty("file",file);
        j.addProperty("sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(png)));
        j.addProperty("hud_pixels",hud);j.addProperty("world_pixels",worldPixels);
        j.addProperty("world_with_depth_pixels",withDepth);j.addProperty("depth_finite_unit_range",valid);
        if(!valid||withDepth<100)throw new IOException("Missing raid depth");
        j.add("metadata",JsonParser.parseString(f.metadata()));images.put(sample.name(),j);
    }
    private static JsonObject vector(Vec3d v){
        var j=new JsonObject();j.addProperty("x",v.x);j.addProperty("y",v.y);j.addProperty("z",v.z);return j;
    }
    private JsonObject state(State s){
        var j=new JsonObject();j.addProperty("tick",s.tick());j.addProperty("survival",s.survival());
        j.addProperty("health",s.health());j.addProperty("eggs",s.eggs());j.add("player",vector(s.player()));
        if(s.id()!=null){j.addProperty(skeleton?"skeleton_id":"pillager_id",s.id().toString());j.add("position",vector(s.pos()));}
        if(skeleton){j.addProperty("draw_ticks",s.drawTicks());j.addProperty("fixed_night",s.fixedNight());}
        j.addProperty("grounded",s.grounded());j.addProperty("targeting",s.targeting());j.addProperty("charging",s.charging());
        if(s.arrow()!=null)j.addProperty("arrow_id",s.arrow().toString());
        if(s.attacker()!=null)j.addProperty("attacker_id",s.attacker().toString());
        j.addProperty("source",s.source());return j;
    }
    private static JsonObject launch(Shot shot){
        var j=new JsonObject();j.addProperty("tick",shot.tick());j.addProperty("arrow_id",shot.id().toString());
        j.addProperty("owner",shot.owner().toString());j.addProperty("target",shot.target().toString());
        j.addProperty("weapon",shot.weapon());j.add("origin",vector(shot.origin()));
        j.add("velocity",vector(shot.velocity()));j.addProperty("speed",shot.velocity().length());
        j.addProperty("aim_alignment",shot.alignment());return j;
    }
    private void release(MinecraftClient c){
        movement.suspend(c);blocks.suspend(c);if(ui!=null)ui.releaseAndClose(c);
    }
    private void complete(MinecraftClient c,boolean passed,String error){
        if(finished)return;finished=true;
        try{release(c);}catch(Exception e){passed=false;error=e.toString();}
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_raid_fixture_v1");
        j.addProperty("mode",mode);j.addProperty("world_id",save.id().toString());j.addProperty("player_id",String.valueOf(playerId));
        j.addProperty("result",passed?"passed":"failed");j.addProperty("failure",error);j.addProperty("stage",hit!=null?"hit":!shots.isEmpty()?"flight":charge!=null?"charge":spawned!=null?"target":eggAt!=0?"spawn":"setup");
        j.addProperty("actual_minecraft",true);j.addProperty("standalone_scripted",true);
        j.addProperty("native_input_verified",false);j.addProperty("live_kcd_verified",false);
        j.addProperty("direct_command_api_used",false);j.addProperty("position_writes_used",false);
        j.addProperty("direct_world_inventory_entity_writes",false);
        j.addProperty("forced_ai",false);j.addProperty("movement_keys",0);j.addProperty("client_match",identified);
        j.addProperty("shots",shots.size());j.addProperty("spawn_surface_y",spawn.y);j.addProperty("drift_before_hit",drift);
        if(c.player==player&&player!=null)j.addProperty("client_health",c.player.getHealth());
        if(initial!=null)j.add("initial",state(initial));if(spawned!=null)j.add("spawned",state(spawned));
        if(charge!=null)j.add("charge",state(charge));
        if(images.containsKey("charge"))j.add("charge_image",images.get("charge"));
        if(hit!=null){
            j.add("hit",state(hit));j.add("launch",launch(shots.get(hit.arrow())));
            var image=images.get(hit.arrow().toString());if(image!=null)j.add("flight_image",image);
        }
        if(observed.get()!=null)j.add("last",state(observed.get()));
        var inputs=new JsonArray();commands.forEach(inputs::add);j.add("submitted_commands",inputs);
        try{
            save.verifyOwnership();
            Files.writeString(directory.resolve("gameplay-raid-fixture.json"),j.toString(),StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
        }catch(IOException e){j.addProperty("result","failed");j.addProperty("failure",e.toString());}
        completed.accept(j);
    }
    private void writeLoop(){
        long sequence=0;
        try{
            while(!closing){
                var sample=samples.poll();if(sample!=null)writeSample(sample);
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
