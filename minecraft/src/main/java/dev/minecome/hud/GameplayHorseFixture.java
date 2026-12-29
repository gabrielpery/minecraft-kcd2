package dev.minecome.hud;

import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HorseScreen;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.passive.HorseEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.Vec3d;
import java.util.List;

/** Survival interaction, temper, normal horse container, riding and a mounted stop. */
final class GameplayHorseFixture extends GameplayScenarioFixture<GameplayHorseFixture.Body> {
    private static final Vec3d SPAWN=new Vec3d(1.5,64,1.5);
    private static final List<String> START=List.of("gamemode survival","clear @s",
            "item replace entity @s hotbar.0 with minecraft:horse_spawn_egg",
            "item replace entity @s hotbar.1 with minecraft:golden_apple 10",
            "item replace entity @s hotbar.2 with minecraft:saddle",
            "item replace entity @s hotbar.3 with minecraft:iron_horse_armor");
    record Body(int slot,int apples,boolean egg,String id,Vec3d pos,Vec3d feet,int temper,
                boolean owned,boolean saddled,boolean armor,boolean riding,boolean grounded){
        static Body read(PlayerEntity p){
            var horses=p.getWorld().getEntitiesByClass(HorseEntity.class,p.getBoundingBox().expand(12),HorseEntity::isAlive);
            if(horses.size()>1)throw new IllegalStateException("Duplicate horses");
            var h=horses.isEmpty()?null:horses.getFirst();
            var inv=p.getInventory();
            var fruit=inv.getStack(1);
            return new Body(inv.selectedSlot,fruit.isOf(Items.GOLDEN_APPLE)?fruit.getCount():0,
                    inv.getStack(0).isOf(Items.HORSE_SPAWN_EGG),h==null?"":h.getUuidAsString(),
                    h==null?Vec3d.ZERO:h.getPos(),p.getPos(),h==null?0:h.getTemper(),
                    // Only the tame flag is tracked to the client. getOwnerUuid
                    // reads a normal field (AbstractHorseEntity 275..286).
                    h!=null&&h.isTame()&&(p.getWorld().isClient||p.getUuid().equals(h.getOwnerUuid())),
                    h!=null&&h.isSaddled(),
                    h!=null&&h.getEquippedStack(EquipmentSlot.BODY).isOf(Items.IRON_HORSE_ARMOR),
                    h!=null&&p.getVehicle()==h,h==null?p.isOnGround():h.isOnGround());
        }
    }
    private int sent,requested=-1,fed;
    private final boolean reopen;
    private Vec3d seat=SPAWN,from;
    private volatile String id;
    private double peak;
    private record Scan(Vec3d seat,double wall){}
    private volatile Scan scan;
    private volatile boolean clear;
    private long lastScan,samples;
    GameplayHorseFixture(Setup setup){super(setup);reopen=setup.mode().endsWith("-reopen");}
    @Override void publishServices(long sequence)throws Exception{
        var data=scan;long now=System.currentTimeMillis();
        if(data==null||now-lastScan<80)return;
        var ring=clear?"0".repeat(96):GameplaySceneryFixture.plane(data.seat,data.wall,false,false);
        if(GameplaySceneryFixture.writeSample(setup,data.seat,sequence,now,false,ring,ring))lastScan=now;
    }
    @Override void inputTick(MinecraftClient c){
        if(from!=null&&c.player.hasVehicle())scan=new Scan(c.player.getPos(),from.x+heading.x*2);
    }
    @Override Body read(ServerPlayerEntity p){return Body.read(p);}
    @Override String detail(MinecraftClient c){return "local="+Body.read(c.player)+" fed="+fed+" screen="+c.currentScreen;}
    @Override Vec3d look(MinecraftClient c){
        return c.player.hasVehicle()?heading.add(0,-.55,0):seat.add(0,.82,0).subtract(c.player.getEyePos());
    }
    @Override boolean acceptsImage(String name,JsonObject meta){
        if(name.equals("equipped"))return meta.get("screen").getAsInt()!=0;
        for(var row:meta.getAsJsonArray("world_mob_details")){
            var mob=row.getAsJsonObject();
            if(mob.get("id").getAsString().equals(id)&&"minecraft:horse".equals(mob.get("type").getAsString()))return true;
        }
        return false;
    }
    private boolean select(MinecraftClient c,Body b,int slot){
        if(requested!=slot){requested=slot;key(c,'1'+slot);return false;}
        return b.slot==slot&&c.player.getInventory().selectedSlot==slot;
    }
    private void interact(MinecraftClient c){
        use(c,seat.add(0,.82,0),false);
    }
    @Override void advance(MinecraftClient c,Body b){
        var local=Body.read(c.player);
        if(local.riding!=b.riding||!local.id.equals(b.id)||local.apples!=b.apples||local.egg!=b.egg)return;
        if(!b.id.isEmpty()){
            seat=local.pos;
            if(id==null){id=b.id;checks.addProperty("id",id);}
            if(!b.id.equals(id)||Math.max(Math.abs(b.pos.x),Math.abs(b.pos.z))>3.31||b.pos.y<63.99)
                throw new IllegalStateException("Horse left captured patch "+b);
        }
        if(c.currentScreen!=null&&!(c.currentScreen instanceof HorseScreen))return;
        var menu=c.player.currentScreenHandler;
        switch(stage){
            case "start" -> {
                if(reopen){
                    if(!b.owned||!b.saddled||!b.armor||!b.grounded||b.riding||!c.player.isOnGround()||
                            local.feet.distanceTo(b.feet)>.1||b.feet.distanceTo(b.pos)>3||!image("returned"))return;
                    checks.addProperty("equipped",true);checks.addProperty("grounded",true);pass(c);return;
                }
                if(sent<START.size()){command(c,START.get(sent++));return;}
                if(!b.egg||b.apples!=10||!c.player.getInventory().getStack(3).isOf(Items.IRON_HORSE_ARMOR)||!select(c,b,0))return;
                use(c,SPAWN,true);next("feed");
            }
            case "feed" -> {
                if(b.egg||id==null||!b.grounded||b.apples!=10-fed||!select(c,b,1)||!image("wild"))return;
                // AbstractHorseEntity.receiveFood (Yarn 1.21.1+build.3) increases
                // temper by 10 per golden apple before HorseBondWithPlayerGoal runs.
                if(fed<10){interact(c);fed++;return;}
                if(b.temper!=100)throw new IllegalStateException("Temper did not reach 100");
                checks.addProperty("fed",fed);next("mount");
            }
            case "mount" -> {
                if(!select(c,b,4)||!c.player.getMainHandStack().isEmpty())return;
                interact(c);next("tame");
            }
            case "tame" -> {
                if(!b.riding||!b.owned||!local.owned)return;
                checks.addProperty("tamed",true);key(c,'E');next("saddle");
            }
            case "saddle" -> {
                if(!(c.currentScreen instanceof HorseScreen)||menu.slots.size()!=38||!menu.getSlot(31).getStack().isOf(Items.SADDLE))return;
                click(c,31,0);next("equip_saddle");
            }
            case "equip_saddle" -> {
                if(!menu.getCursorStack().isOf(Items.SADDLE))return;
                click(c,0,0);next("armor");
            }
            case "armor" -> {
                if(!b.saddled||!local.saddled||!menu.getCursorStack().isEmpty()||!menu.getSlot(32).getStack().isOf(Items.IRON_HORSE_ARMOR))return;
                click(c,32,0);next("equip_armor");
            }
            case "equip_armor" -> {
                if(!menu.getCursorStack().isOf(Items.IRON_HORSE_ARMOR))return;
                click(c,1,0);next("equipped");
            }
            case "equipped" -> {
                if(!b.armor||!local.armor||!menu.getCursorStack().isEmpty()||!image("equipped"))return;
                checks.addProperty("equipped",true);key(c,'E');next("aim");
            }
            case "aim" -> {
                if(c.currentScreen!=null||!b.grounded||elapsed()<5)return;
                heading=new Vec3d(b.pos.x>0?-1:1,0,0);next("ready");
            }
            case "ready" -> {
                if(elapsed()<6||!b.grounded||!b.riding)return;
                from=b.pos;samples=movement.scenerySamples();next("wall");
            }
            case "wall" -> {
                if(movement.scenerySamples()<samples+2)return;
                hold(c,'W');next("ride");
            }
            case "ride" -> {
                if(!b.riding)throw new IllegalStateException("Lost rider while moving");
                double moved=b.pos.subtract(from).dotProduct(heading);
                if(moved>1.31)throw new IllegalStateException("Horse crossed sampled wall "+moved);
                if(movement.sceneryHorseSteps()<5||moved<1.22)return;
                hold(c);checks.addProperty("distance",moved);
                checks.addProperty("contacts",movement.sceneryHorseSteps());clear=true;next("halt");
            }
            case "halt" -> {
                if(!b.grounded||elapsed()<12)return;
                hold(c,0x20);next("charge");
            }
            case "charge" -> {
                if(elapsed()<9)return;
                hold(c);next("jump");
            }
            case "jump" -> {
                if(!b.riding)throw new IllegalStateException("Lost horse while jumping");
                peak=Math.max(peak,b.pos.y-64);
                if(peak<.4||!b.grounded||elapsed()<12)return;
                checks.addProperty("jump",peak);hold(c,0x10);next("exit");
            }
            case "exit" -> {
                if(b.riding)return;
                hold(c);
                if(!c.player.isOnGround()||!b.grounded||local.feet.distanceTo(b.feet)>.1||
                        b.feet.distanceTo(b.pos)>2.85||!image("outside"))return;
                checks.addProperty("shift_exit",true);next("return");
            }
            case "return" -> {
                if(elapsed()<6)return;
                interact(c);next("mounted_stop");
            }
            case "mounted_stop" -> {
                if(!b.riding||elapsed()<8||!b.saddled||!b.armor)return;
                checks.addProperty("stopped_aboard",true);pass(c);
            }
            default -> throw new IllegalStateException(stage);
        }
    }
}
