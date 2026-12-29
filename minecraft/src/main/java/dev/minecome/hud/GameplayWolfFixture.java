package dev.minecome.hud;

import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.mob.HuskEntity;
import net.minecraft.entity.passive.WolfEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.DyeColor;
import net.minecraft.util.math.Vec3d;
import java.util.List;

/** Real survival taming, care, movement across patches, save and defence.
 * All items arrive through chat. Never seed or change an animal's state. */
final class GameplayWolfFixture extends GameplayScenarioFixture<GameplayWolfFixture.Body> {
    private static final Vec3d SPAWN=new Vec3d(1.5,64,1.5);
    private static final List<String> START=List.of("gamemode survival","clear @s",
            "item replace entity @s hotbar.0 with minecraft:wolf_spawn_egg",
            "item replace entity @s hotbar.1 with minecraft:bone 64",
            "item replace entity @s hotbar.2 with minecraft:lime_dye",
            "item replace entity @s hotbar.3 with minecraft:wolf_armor[damage=16]",
            "item replace entity @s hotbar.4 with minecraft:armadillo_scute 2",
            "item replace entity @s hotbar.5 with minecraft:shears",
            "item replace entity @s hotbar.6 with minecraft:husk_spawn_egg");
    record Body(int slot,int bones,int scutes,int shears,boolean egg,boolean hostile,
                Vec3d feet,boolean grounded,String id,Vec3d pos,boolean owner,boolean sitting,
                boolean lime,int wear,boolean onGround,float health,float enemy,boolean bit){
        static Body read(PlayerEntity p){
            var world=p.getWorld();
            var nearby=p.getBoundingBox().expand(42);
            var dogs=world.getEntitiesByClass(WolfEntity.class,nearby,WolfEntity::isAlive);
            var husks=world.getEntitiesByClass(HuskEntity.class,nearby,e->!e.isRemoved());
            if(dogs.size()>1||husks.size()>1)throw new IllegalStateException("Unexpected fixture animals");
            var w=dogs.isEmpty()?null:dogs.getFirst();
            var h=husks.isEmpty()?null:husks.getFirst();
            var inv=p.getInventory();
            return new Body(inv.selectedSlot,inv.count(Items.BONE),inv.count(Items.ARMADILLO_SCUTE),
                    inv.getStack(5).getDamage(),inv.getStack(0).isOf(Items.WOLF_SPAWN_EGG),
                    inv.getStack(6).isOf(Items.HUSK_SPAWN_EGG),p.getPos(),p.isOnGround(),
                    w==null?"":w.getUuidAsString(),w==null?Vec3d.ZERO:w.getPos(),
                    w!=null&&w.isTamed()&&w.isOwner(p),w!=null&&w.isInSittingPose(),
                    w!=null&&w.getCollarColor()==DyeColor.LIME,
                    w!=null&&w.getEquippedStack(EquipmentSlot.BODY).isOf(Items.WOLF_ARMOR)
                            ?w.getEquippedStack(EquipmentSlot.BODY).getDamage():-1,
                    w!=null&&w.isOnGround(),p.getHealth(),h==null?-1:h.getHealth(),
                    w!=null&&h!=null&&h.getAttacker()==w);
        }
    }
    private final GameplayTrailAdmission tiles;
    private final boolean reopen;
    private int sent,requested=-1,attempts;
    private volatile String id;
    private Vec3d wolf=SPAWN,back;
    private boolean released;
    GameplayWolfFixture(Setup setup){
        super(setup);reopen=setup.mode().endsWith("-reopen");tiles=reopen?null:new GameplayTrailAdmission(setup);
    }
    @Override void publishServices(long sequence)throws Exception{if(tiles!=null)tiles.pump();}
    @Override Body read(ServerPlayerEntity p){return Body.read(p);}
    @Override String detail(MinecraftClient c){return "local="+Body.read(c.player)+" attempts="+attempts+" screen="+c.currentScreen;}
    @Override Vec3d look(MinecraftClient c){return point().subtract(c.player.getEyePos());}
    private Vec3d point(){return wolf.add(0,.42,0);}
    @Override boolean acceptsImage(String name,JsonObject meta){
        for(var row:meta.getAsJsonArray("world_mob_details")){
            var m=row.getAsJsonObject();
            if(m.get("id").getAsString().equals(id)&&m.get("type").getAsString().equals("minecraft:wolf"))return true;
        }
        return false;
    }
    private boolean select(MinecraftClient c,Body b,int slot){
        if(requested!=slot){requested=slot;key(c,'1'+slot);return false;}
        return b.slot==slot&&c.player.getInventory().selectedSlot==slot;
    }
    @Override void inputTick(MinecraftClient c){
        if(stage.equals("walk")&&!released&&c.player.getX()>=12.6){hold(c);released=true;}
    }
    private boolean close(MinecraftClient c,Body b){
        var d=wolf.subtract(c.player.getPos());
        if(d.horizontalLengthSquared()>2.1*2.1){
            hold(c,Math.abs(d.x)>Math.abs(d.z)?(d.x>0?'W':'S'):(d.z>0?'D':'A'));
            return false;
        }
        hold(c);
        return b.feet.distanceTo(b.pos)<2.4&&b.pos.distanceTo(wolf)<.18&&
                c.player.getVelocity().horizontalLengthSquared()<.0001;
    }
    @Override void advance(MinecraftClient c,Body b){
        var local=Body.read(c.player);
        if(c.currentScreen!=null||!local.id.equals(b.id)||local.bones!=b.bones||local.egg!=b.egg||
                local.owner!=b.owner||local.sitting!=b.sitting||local.lime!=b.lime||local.wear!=b.wear||
                local.scutes!=b.scutes||local.hostile!=b.hostile)return;
        if(!b.id.isEmpty()){
            wolf=local.pos;
            if(id==null){id=b.id;checks.addProperty("id",id);}
            if(!b.id.equals(id)||b.pos.y<63.98||Math.abs(b.pos.z)>3.8)
                throw new IllegalStateException("Wolf identity or ground changed "+b);
        }
        switch(stage){
            case "start" -> {
                if(reopen){
                    if(!b.owner||!b.sitting||!b.lime||b.wear!=0||!b.grounded||!b.onGround||!b.hostile||
                            b.feet.x<25||b.feet.distanceTo(local.feet)>.08||!image("returned"))return;
                    checks.addProperty("saved",true);next("shear");return;
                }
                if(sent<START.size()){command(c,START.get(sent++));return;}
                if(!tiles.complete()||!b.egg||!b.hostile||b.bones!=64||b.scutes!=2||!select(c,b,0))return;
                use(c,SPAWN,true);next("bond");
            }
            case "bond" -> {
                if(b.egg||id==null||!b.onGround||b.bones!=64-attempts||!select(c,b,1))return;
                if(b.owner&&b.sitting){
                    checks.addProperty("bones",attempts);next("dye");return;
                }
                if(b.owner||elapsed()<3||!close(c,b))return;
                if(attempts==64)throw new IllegalStateException("Wolf used all bones");
                use(c,point(),false);attempts++;next("bond");
            }
            case "dye" -> {
                if(!b.sitting||!select(c,b,2)||!c.player.getMainHandStack().isOf(Items.LIME_DYE))return;
                use(c,point(),false);next("equip");
            }
            case "equip" -> {
                if(!b.lime||!b.sitting||!select(c,b,3)||!c.player.getMainHandStack().isOf(Items.WOLF_ARMOR))return;
                use(c,point(),false);next("repair");
            }
            case "repair" -> {
                if(!b.sitting||b.wear!=16||!select(c,b,4))return;
                use(c,point(),false);next("again");
            }
            case "again" -> {
                if(b.scutes!=1||b.wear!=8||!b.sitting)return;
                use(c,point(),false);next("stand");
            }
            case "stand" -> {
                if(b.scutes!=0||b.wear!=0||!b.sitting||!b.lime||!select(c,b,7)||!image("repaired"))return;
                checks.addProperty("repaired",true);use(c,point(),false);next("depart");
            }
            case "depart" -> {
                if(b.sitting||!b.owner)return;
                hold(c,'W');next("walk");
            }
            case "walk" -> {
                // WolfEntity.initGoals 123..135 registers vanilla FollowOwnerGoal
                // with a ten block start distance, two block stopping distance.
                if(!released||b.feet.x<12.5||b.pos.x<7||b.feet.distanceTo(b.pos)>5||!b.onGround||
                        c.player.getVelocity().horizontalLengthSquared()>.00001)return;
                checks.addProperty("walked_x",b.pos.x);back=b.pos;
                command(c,"minecome ground 30 0");next("travel");
            }
            case "travel" -> {
                if(b.feet.x<30||b.pos.distanceTo(back)<9||b.feet.distanceTo(b.pos)>5||!b.onGround)return;
                checks.addProperty("caught_up_x",b.pos.x);next("stay");
            }
            case "stay" -> {
                if(!b.owner||b.sitting||!close(c,b)||!select(c,b,7))return;
                use(c,point(),false);next("save");
            }
            case "save" -> {
                if(!b.sitting||!b.grounded||!b.onGround||b.wear!=0||!b.lime||elapsed()<12||!image("seated"))return;
                checks.addProperty("seated",true);pass(c);
            }
            case "shear" -> {
                if(!close(c,b)||!select(c,b,5)||!c.player.getMainHandStack().isOf(Items.SHEARS))return;
                use(c,point(),false);next("release");
            }
            case "release" -> {
                if(b.wear!=-1||!b.sitting||b.shears!=1||!select(c,b,7))return;
                checks.addProperty("sheared",true);use(c,point(),false);next("challenge");
            }
            case "challenge" -> {
                if(b.sitting||!select(c,b,6)||!b.hostile)return;
                var feet=c.player.getPos();
                int side=wolf.x>feet.x?-1:1;
                use(c,new Vec3d(Math.floor(feet.x)+.5+side*3,64,Math.floor(feet.z)+.5),true);
                next("defend");
            }
            case "defend" -> {
                // TrackOwnerAttackerGoal must result in real server damage.
                if(b.hostile||b.health>=20||b.health<=0||!b.bit||b.enemy<0||b.enemy>=20)return;
                checks.addProperty("player_health",b.health);checks.addProperty("husk_health",b.enemy);
                checks.addProperty("defended",true);pass(c);
            }
        }
    }
}
