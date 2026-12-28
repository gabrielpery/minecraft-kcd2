package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import net.minecraft.block.entity.BedBlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.DyeColor;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Set;

/** Yarn 1.21.1+build.3 BedBlock.getPlacementState/onPlaced use player facing.
 * BedBlock.onUse (11..57,185..191) routes the foot click to the head.
 * ServerPlayerEntity.trySleep (91..125) saves the unforced spawn before
 * testing daytime. A successful sleep increments Stats.SLEEP_IN_BED. */
final class GameplayBedFixture extends GameplayScenarioFixture<GameplayBedFixture.State> {
    private static final BlockPos FOOT=new BlockPos(1,64,1),HEAD=FOOT.east();
    private static final BlockPos ORIGIN=new BlockPos(0,64,0);
    private static final Set<BlockPos> PAIR=Set.of(FOOT,HEAD);
    private static final String AIR="minecraft:air";
    private static final Vec3d TURNED=new Vec3d(.8,0,.6);
    private static final float NIGHT_YAW=(float)Math.toDegrees(Math.atan2(-TURNED.x,TURNED.z));
    private static final List<String> COMMANDS=List.of("gamemode survival","weather clear","time set noon",
            "item replace entity @s hotbar.0 with minecraft:red_bed");
    private static final Scene SUPPLIED=new Scene(0,1,false,AIR,AIR,0,0);
    private static final Scene PLACED=new Scene(0,0,true,"minecraft:red_bed[facing=east,occupied=false,part=foot]",
            "minecraft:red_bed[facing=east,occupied=false,part=head]",2,0);
    private static final Scene BROKEN=new Scene(0,0,true,AIR,AIR,0,1);
    private final boolean reopen,life;
    private int sent;

    record Scene(int slot,int beds,boolean empty,String foot,String head,int redEntities,int drops){
        static Scene read(PlayerEntity p){
            var world=p.getWorld();var inv=p.getInventory();
            int entities=0,drops=0;
            for(var pos:PAIR)if(world.getBlockEntity(pos) instanceof BedBlockEntity bed&&
                    bed.getColor()==DyeColor.RED&&bed.getCachedState()==world.getBlockState(pos))entities++;
            for(var item:world.getEntitiesByClass(ItemEntity.class,new Box(FOOT).expand(5),
                    e->!e.isRemoved()&&e.getStack().isOf(Items.RED_BED)))drops+=item.getStack().getCount();
            return new Scene(inv.selectedSlot,inv.count(Items.RED_BED),p.getMainHandStack().isEmpty(),
                    GameplayBlocks.stateName(world.getBlockState(FOOT)),GameplayBlocks.stateName(world.getBlockState(HEAD)),entities,drops);
        }
        JsonObject json(){
            var j=new JsonObject();j.addProperty("slot",slot);j.addProperty("beds",beds);j.addProperty("empty_hand",empty);
            j.addProperty("foot",foot);j.addProperty("head",head);j.addProperty("red_bed_entities",redEntities);
            j.addProperty("dropped_beds",drops);return j;
        }
    }
    record State(String mode,Scene scene,long time,boolean day,boolean rain,float yaw,BlockPos spawn,
                 String dimension,float angle,boolean forced,boolean sleeping,int sleeps,
                 int deaths,float health,int food,Vec3d feet,boolean dirt,boolean equipped){
        boolean atHead(float expected){return HEAD.equals(spawn)&&angle==expected;}
    }
    GameplayBedFixture(Setup setup){super(setup);reopen=setup.mode().endsWith("-reopen");life=setup.mode().equals("bed-life");}
    @Override void begin(MinecraftClient c){
        if(!blocks.ownedBlocks().equals(reopen?PAIR:Set.of()))throw new IllegalStateException("Unexpected bed checkpoint");
        for(var pos:PAIR)if(movement.surface().heightAt(pos.getX()+.5,pos.getZ()+.5)!=pos.getY())
            throw new IllegalStateException("Both bed halves require flat captured ground");
    }
    @Override State read(ServerPlayerEntity p){
        var world=p.getServerWorld();
        return new State(p.interactionManager.getGameMode().getName(),Scene.read(p),world.getTimeOfDay()%24000,
                world.isDay(),world.isRaining(),p.getYaw(),p.getSpawnPointPosition(),p.getSpawnPointDimension().getValue().toString(),
                p.getSpawnAngle(),p.isSpawnForced(),p.isSleeping(),p.getStatHandler().getStat(Stats.CUSTOM,Stats.SLEEP_IN_BED),
                p.getStatHandler().getStat(Stats.CUSTOM,Stats.DEATHS),p.getHealth(),p.getHungerManager().getFoodLevel(),p.getPos(),
                world.getBlockState(ORIGIN).isOf(net.minecraft.block.Blocks.DIRT),p.getMainHandStack().isOf(Items.DIRT));
    }
    @Override String detail(MinecraftClient c){return "client="+Scene.read(c.player)+" owned="+blocks.ownedBlocks();}
    @Override Vec3d look(MinecraftClient c){return new Vec3d(2,64.35,1.5).subtract(c.player.getEyePos());}
    @Override void inputTick(MinecraftClient c){
        if(stage.equals("break")||stage.equals("remove"))aim(c,Vec3d.ofCenter(HEAD),false);
        if(stage.equals("clear"))aim(c,Vec3d.ofCenter(ORIGIN),false);
    }
    private void record(String name,State s,Scene local){
        var j=s.scene.json();j.add("client",local.json());j.addProperty("tick",tick);j.addProperty("mode",s.mode);
        j.addProperty("owned",blocks.ownedCount());j.addProperty("time",s.time);j.addProperty("day",s.day);
        j.addProperty("rain",s.rain);j.addProperty("yaw",s.yaw);j.addProperty("sleeping",s.sleeping);j.addProperty("sleeps",s.sleeps);
        j.addProperty("spawn",s.spawn==null?"none":s.spawn.getX()+","+s.spawn.getY()+","+s.spawn.getZ());
        j.addProperty("dimension",s.dimension);j.addProperty("spawn_angle",s.angle);j.addProperty("forced",s.forced);
        j.addProperty("deaths",s.deaths);j.addProperty("health",s.health);j.addProperty("food",s.food);
        j.addProperty("origin_blocked",s.dirt);j.addProperty("x",s.feet.x);j.addProperty("y",s.feet.y);j.addProperty("z",s.feet.z);
        checks.add(name,j);
    }
    @Override void advance(MinecraftClient c,State s){
        if(s.sleeping||c.player.isSleeping()||s.sleeps!=0)throw new IllegalStateException("Bed use entered sleep");
        var local=Scene.read(c.player);
        if(life&&checks.has("used")){lifecycle(c,s,local);return;}
        if(c.currentScreen!=null||!s.scene.equals(local))return;
        if(!reopen&&sent<COMMANDS.size()){command(c,COMMANDS.get(sent++));return;}
        if(!s.mode.equals("survival")||c.player.isCreative()||s.rain||s.forced||
                !s.dimension.equals(World.OVERWORLD.getValue().toString()))return;
        boolean night=reopen&&!stage.equals("start");
        float yaw=night?NIGHT_YAW:-90;
        if(s.day==night||s.yaw!=yaw||c.player.getYaw()!=yaw||
                (night?s.time<18000||s.time>=21000:s.time<6000||s.time>=9000))return;
        var owned=blocks.ownedBlocks();
        boolean paired=owned.equals(PAIR)&&local.equals(PLACED);
        switch(stage){
            case "start" -> {
                if(reopen){
                    if(!paired||!s.atHead(-90)||!movement.evidence(c).get("resume_position_restored").getAsBoolean()||
                            elapsed()<5||!image("reloaded"))return;
                    record("reloaded",s,local);
                    // setSpawnPoint (53..71) writes yaw even for the same head.
                    // Turn via the view lease so the second use is observable.
                    command(c,"time set midnight");heading=TURNED;next("midnight");
                }else{
                    if(!owned.isEmpty()||s.spawn!=null||!local.equals(SUPPLIED)||!c.player.getMainHandStack().isOf(Items.RED_BED))return;
                    record("supplied",s,local);use(c,Vec3d.ofBottomCenter(FOOT),true);next("placed");
                }
            }
            case "placed" -> {
                if(!paired||s.spawn!=null||elapsed()<5||!image(stage))return;
                record(stage,s,local);use(c,Vec3d.ofCenter(FOOT),false);next("used");
            }
            case "used" -> {
                if(!paired||!s.atHead(yaw)||elapsed()<5)return;
                record(stage,s,local);
                if(life){command(c,"kill @s");next("dead");}else pass(c);
            }
            case "midnight" -> {
                if(!paired||!s.atHead(-90))return;
                record(stage,s,local);use(c,Vec3d.ofCenter(FOOT),false);next("night");
            }
            case "night" -> {
                if(!paired||!s.atHead(yaw)||elapsed()<5)return;
                record(stage,s,local);aim(c,Vec3d.ofCenter(HEAD),false);blocks.event(c,event(7,0));next("break");
            }
            case "break" -> {blocks.event(c,event(8,0));next("loot");}
            case "loot" -> {
                if(!owned.isEmpty()||!local.equals(BROKEN)||elapsed()<3)return;
                record(stage,s,local);pass(c);
            }
            default -> throw new IllegalStateException("Unknown bed stage");
        }
    }

    @Override boolean expectsRespawn(){return life&&(stage.equals("reborn")||stage.equals("nearby")||stage.equals("fallback"));}
    private void lifecycle(MinecraftClient c,State s,Scene local){
        int death=switch(stage){case "dead"->1;case "dead_again"->2;case "dead_last"->3;default->0;};
        if(death>0){
            if(s.deaths!=death||s.health>0||c.player.isAlive()||!movement.deathPending())return;
            if(!clickRespawn(c))return;
            record(stage,s,local);next(death==1?"reborn":death==2?"nearby":"fallback");return;
        }
        if(c.currentScreen!=null||!c.player.isAlive()||s.health!=20||s.food!=20||movement.respawnPending()||
                movement.deathPending()||!s.mode.equals("survival")||!c.player.getPos().isInRange(s.feet,.08))return;
        switch(stage){
            case "reborn" -> {
                if(s.deaths!=1||!s.atHead(-90)||!PLACED.equals(local)||!local.equals(s.scene)||
                        elapsed()<8||!blocks.ownedBlocks().equals(PAIR)||!c.player.isOnGround())return;
                if(!s.feet.isInRange(Vec3d.ofCenter(HEAD),3)||s.feet.horizontalLength()<.5)
                    throw new IllegalStateException("Unexpected bed exit "+s.feet);
                record(stage,s,local);aim(c,Vec3d.ofCenter(HEAD),false);blocks.event(c,event(7,0));next("remove");
            }
            case "remove" -> {
                blocks.event(c,event(8,0));
                if(!blocks.ownedBlocks().isEmpty()||!local.foot.equals(AIR)||!local.head.equals(AIR)||
                        !s.scene.foot.equals(AIR)||!s.scene.head.equals(AIR)||!c.player.isOnGround()||elapsed()<8)return;
                record(stage,s,local);command(c,"item replace entity @s hotbar.0 with minecraft:dirt");next("cover");
            }
            case "cover" -> {
                if(!s.equipped||!c.player.getMainHandStack().isOf(Items.DIRT)||elapsed()<4)return;
                use(c,Vec3d.ofBottomCenter(ORIGIN),true);next("covered");
            }
            case "covered" -> {
                if(!s.dirt||!blocks.ownedBlocks().equals(Set.of(ORIGIN))||elapsed()<6||s.equipped)return;
                record(stage,s,local);command(c,"kill @s");next("dead_again");
            }
            case "nearby" -> {
                if(s.deaths!=2||s.spawn!=null||!s.dirt||elapsed()<8||!c.player.isOnGround())return;
                if(Math.abs(s.feet.horizontalLengthSquared()-.5)>.015||Math.abs(s.feet.y-64)>.1||
                        c.player.getBoundingBox().intersects(new Box(ORIGIN)))throw new IllegalStateException("Obstructed exit "+s.feet);
                record(stage,s,local);aim(c,Vec3d.ofCenter(ORIGIN),false);blocks.event(c,event(7,0));next("clear");
            }
            case "clear" -> {
                if(s.dirt||!blocks.ownedBlocks().isEmpty()||!c.world.getBlockState(ORIGIN).isAir())return;
                blocks.event(c,event(8,0));record(stage,s,local);command(c,"kill @s");next("dead_last");
            }
            case "fallback" -> {
                if(s.deaths!=3||s.spawn!=null||!blocks.ownedBlocks().isEmpty()||elapsed()<8||!c.player.isOnGround())return;
                if(s.feet.horizontalLength()>.1||Math.abs(s.feet.y-64)>.1)
                    throw new IllegalStateException("Missing bed did not return to captured ground "+s.feet);
                record(stage,s,local);pass(c);
            }
            default -> throw new IllegalStateException("Unknown bed recovery stage");
        }
    }

    // BedBlockEntityRenderer.render (0..9,90..140) chooses the coloured
    // texture and separate head/foot models. Inspect the world layer alone.
    @Override void measure(String name,HudReadback.Completed frame,JsonObject image){
        var layers=frame.layersBottomUp();var raw=ByteBuffer.wrap(layers).order(ByteOrder.LITTLE_ENDIAN);
        int w=frame.width(),h=frame.height(),plane=HudPixels.byteSize(w,h),visible=0,red=0;
        for(int i=0;i<plane;i+=4){
            float d=raw.getFloat(2*plane+i);
            if(!Float.isFinite(d)||d<0||d>1)throw new IllegalStateException("Invalid bed depth");
            int at=plane+i,a=layers[at+3]&255;
            if(a<=8||d<=0||d>=1)continue;
            visible++;
            if(Math.abs(i/4%w-w/2)>h/3||Math.abs(i/4/w-h/2)>h/3||a<245||d<.97||d>.99)continue;
            int r=layers[at]&255,g=layers[at+1]&255,b=layers[at+2]&255;
            if(r>=24&&r>1.5*g&&r>1.5*b)red++;
        }
        if(image.getAsJsonObject("metadata").get("rendered_world_blocks").getAsInt()!=2||red<500)
            throw new IllegalStateException("Missing bed halves or red blanket at "+name+" red="+red);
        image.addProperty("world_with_depth_pixels",visible);image.addProperty("depth_finite_unit_range",true);
        image.addProperty("red_bed_pixels",red);
    }
}
