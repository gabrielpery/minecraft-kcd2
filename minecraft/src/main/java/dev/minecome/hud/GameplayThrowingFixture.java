package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayProjectiles;
import net.minecraft.client.MinecraftClient;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.ExperienceOrbEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.thrown.ThrownItemEntity;
import net.minecraft.item.Items;
import net.minecraft.potion.Potions;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

/** Disposable Survival throws through Play's ordinary movement, hotbar and use inputs.
 * The peer supplies only clear scenery traces. Vanilla owns all four impacts. */
final class GameplayThrowingFixture extends GameplayScenarioFixture<GameplayThrowingFixture.State> {
    private static final List<String> SUPPLY=List.of("gamemode survival","gamerule naturalRegeneration false",
            "gamerule doMobSpawning false",
            "item replace entity @s hotbar.0 with minecraft:snowball 2",
            "item replace entity @s hotbar.1 with minecraft:egg 2",
            "item replace entity @s hotbar.2 with minecraft:splash_potion[potion_contents={potion:\"minecraft:healing\"}]",
            "item replace entity @s hotbar.3 with minecraft:experience_bottle 2");
    // The diagonal gives the moving snowball room to fly inside the 9x9 capture.
    private static final Vec3d WALK=new Vec3d(1,-.72,1).normalize();
    private static final Vec3d AWAY=new Vec3d(-1,-.5,0).normalize();
    private static final Vec3d FEET=new Vec3d(.025,-1,0).normalize();
    private static final Vec3d START=new Vec3d(0,64,0);
    private final GameplayThrowPeer peer;
    private int supplied;
    private String owner;

    record Counts(int snowballs,int eggs,int potions,int bottles){}
    record Body(Vec3d at,Vec3d look,double vx,boolean grounded,float health,int xp,int level,int slot,
                Counts inventory,boolean healing){
        static Body read(PlayerEntity p){
            var inv=p.getInventory();
            var contents=inv.getStack(2).get(DataComponentTypes.POTION_CONTENTS);
            return new Body(p.getPos(),p.getRotationVector(),p.getMovement().x,p.isOnGround(),p.getHealth(),
                    p.totalExperience,p.experienceLevel,inv.selectedSlot,
                    new Counts(inv.count(Items.SNOWBALL),inv.count(Items.EGG),inv.count(Items.SPLASH_POTION),
                            inv.count(Items.EXPERIENCE_BOTTLE)),
                    inv.getStack(2).isOf(Items.SPLASH_POTION)&&contents!=null&&contents.matches(Potions.HEALING));
        }
    }
    record State(Body body,Counts used,int inFlight,int orbs,boolean survival){
        boolean after(int throwsDone){
            int snow=throwsDone>=1?1:0,egg=throwsDone>=2?1:0,potion=throwsDone>=3?1:0,bottle=throwsDone>=4?1:0;
            return inFlight==0&&orbs==0&&used.equals(new Counts(snow,egg,potion,bottle))&&
                    body.inventory.equals(new Counts(2-snow,2-egg,1-potion,2-bottle))&&
                    body.healing==(potion==0)&&(bottle==1||body.xp==0&&body.level==0);
        }
    }

    GameplayThrowingFixture(Setup setup){
        super(setup);heading=WALK;peer=new GameplayThrowPeer(setup,false);
    }
    @Override void begin(MinecraftClient c){owner=c.player.getUuid().toString();}
    @Override void publishServices(long sequence)throws Exception{peer.step(sequence);}
    @Override State read(ServerPlayerEntity p){
        var stats=p.getStatHandler();var bounds=p.getBoundingBox().expand(70);
        var used=new Counts(stats.getStat(Stats.USED,Items.SNOWBALL),stats.getStat(Stats.USED,Items.EGG),
                stats.getStat(Stats.USED,Items.SPLASH_POTION),stats.getStat(Stats.USED,Items.EXPERIENCE_BOTTLE));
        return new State(Body.read(p),used,
                p.getWorld().getEntitiesByClass(ThrownItemEntity.class,bounds,e->e.getOwner()==p).size(),
                p.getWorld().getEntitiesByClass(ExperienceOrbEntity.class,bounds,e->true).size(),
                p.interactionManager.getGameMode()==GameMode.SURVIVAL);
    }
    @Override String detail(MinecraftClient c){
        return "local="+Body.read(c.player)+" heading="+heading+" equipped="+blocks.itemKeyReady(c)+
                " projectiles="+GameplayProjectiles.readyForDraw(c);
    }
    @Override void inputTick(MinecraftClient c){
        if(stage.equals("launch")&&c.player.getX()>.8){
            hold(c);throw new IllegalStateException("Missed walking throw window "+detail(c));
        }
    }
    private void mark(State s,Body local){
        var j=new JsonObject();var b=s.body;var p=b.at;
        j.addProperty("tick",tick);j.addProperty("x",p.x);j.addProperty("y",p.y);j.addProperty("z",p.z);
        j.addProperty("server_vx",b.vx);j.addProperty("client_vx",local.vx);j.addProperty("client_x",local.at.x);
        j.addProperty("health",b.health);j.addProperty("xp",b.xp);j.addProperty("level",b.level);j.addProperty("slot",b.slot);
        j.addProperty("in_flight",s.inFlight);j.addProperty("orbs",s.orbs);
        j.addProperty("snowballs",b.inventory.snowballs);j.addProperty("eggs",b.inventory.eggs);
        j.addProperty("potions",b.inventory.potions);j.addProperty("bottles",b.inventory.bottles);
        j.addProperty("snowball_used",s.used.snowballs);j.addProperty("egg_used",s.used.eggs);
        j.addProperty("potion_used",s.used.potions);j.addProperty("bottle_used",s.used.bottles);
        checks.add(stage,j);
    }
    private boolean aligned(MinecraftClient c,Body b,Body local,int slot){
        return b.slot==slot&&b.look.dotProduct(heading)>.999&&local.look.dotProduct(heading)>.999&&
                blocks.itemKeyReady(c)&&GameplayProjectiles.readyForDraw(c);
    }
    private void toss(MinecraftClient c){use(c,c.player.getEyePos().add(heading.multiply(3)),false);}
    @Override void advance(MinecraftClient c,State s){
        if(supplied<SUPPLY.size()){
            command(c,SUPPLY.get(supplied++));
            if(supplied==SUPPLY.size())next("ready");
            return;
        }
        var b=s.body;var local=Body.read(c.player);
        if(s.inFlight>1)throw new IllegalStateException("Overlapping throws "+s);
        if(c.currentScreen!=null||!s.survival||c.interactionManager==null||
                c.interactionManager.getCurrentGameMode()!=GameMode.SURVIVAL||!b.grounded||!local.grounded||
                b.slot!=local.slot||b.health!=local.health||b.xp!=local.xp||b.level!=local.level||
                !b.inventory.equals(local.inventory)||b.healing!=local.healing)return;
        if(!stage.equals("launch")&&(!b.at.isInRange(local.at,.01)||elapsed()<3))return;
        switch(stage){
            case "ready"->{
                // Let the server's first 60 protected login ticks expire before /damage.
                if(elapsed()<65||!s.after(0)||!b.at.isInRange(START,.01)||b.health!=20||!aligned(c,b,local,0))return;
                mark(s,local);hold(c,'W');next("launch");
            }
            case "launch"->{
                // ProjectileEntity.setVelocity reads getMovement() at offset 71. On the server
                // that is the movement packet delta, which can differ from getVelocity().
                if(!s.after(0)||b.at.x<=.04||b.vx<=.02||local.vx<=.02||!aligned(c,b,local,0))return;
                mark(s,local);toss(c);hold(c);next("snowball");image("flight");
            }
            case "snowball"->{
                if(!s.after(1)||b.health!=20||b.at.x<=.1||elapsed()<12||
                        c.player.getVelocity().horizontalLengthSquared()>1e-6||!image("flight"))return;
                // Throw away from the player so any randomly hatched chicks stay clear of both bottles.
                mark(s,local);heading=AWAY;key(c,'2');next("aimEgg");
            }
            case "aimEgg"->{
                if(!s.after(1)||!aligned(c,b,local,1))return;
                toss(c);next("egg");
            }
            case "egg"->{
                if(!s.after(2)||b.health!=20)return;
                mark(s,local);command(c,"damage @s 8 minecraft:generic");heading=FEET;key(c,'3');next("hurt");
            }
            case "hurt"->{
                if(!s.after(2)||b.health!=12||!aligned(c,b,local,2))return;
                mark(s,local);toss(c);next("healed");
            }
            case "healed"->{
                if(!s.after(3)||b.health!=16||elapsed()<10||!image("healed"))return;
                mark(s,local);key(c,'4');next("aimBottle");
            }
            case "aimBottle"->{
                if(!s.after(3)||!aligned(c,b,local,3))return;
                toss(c);next("collected");
            }
            case "collected"->{
                // ExperienceBottleEntity.onCollision awards 3 + nextInt(5) + nextInt(5).
                if(!s.after(4)||b.health!=16||b.xp<3||b.xp>11||b.level!=(b.xp>=7?1:0)||
                        elapsed()<20||!image("collected"))return;
                mark(s,local);pass(c);
            }
            default->throw new IllegalStateException(stage);
        }
    }
    @Override boolean acceptsImage(String name,JsonObject meta){
        int count=meta.get("projectile_render_count").getAsInt();
        if(!name.equals("flight"))return count==0;
        if(count!=1)return false;
        var shot=meta.getAsJsonArray("projectiles").get(0).getAsJsonObject();
        return shot.get("type").getAsString().equals("minecraft:snowball")&&
                shot.get("owner").getAsString().equals(owner);
    }
    @Override void measure(String name,HudReadback.Completed frame,JsonObject image){
        if(!name.equals("flight"))return;
        var bytes=frame.layersBottomUp();var depth=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int plane=HudPixels.byteSize(frame.width(),frame.height()),visible=0;
        for(int i=0;i<plane;i+=4){
            float z=depth.getFloat(2*plane+i);
            if(!Float.isFinite(z)||z<0||z>1)throw new IllegalStateException("Invalid snowball depth");
            if((bytes[plane+i+3]&255)>8&&z>0&&z<1)visible++;
        }
        if(visible==0)throw new IllegalStateException("Missing snowball colour and depth");
        image.addProperty("world_depth_pixels",visible);
    }
}
