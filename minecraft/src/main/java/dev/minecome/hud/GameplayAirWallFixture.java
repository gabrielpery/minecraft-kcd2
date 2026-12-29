package dev.minecome.hud;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.Vec3d;

/** A simulated pair of static planes, real Creative takeoff and Survival Elytra travel.
 * Only the ordinary UI and controls can change the player's equipment and motion. */
final class GameplayAirWallFixture extends GameplayScenarioFixture<GameplayAirWallFixture.Body> {
    record Body(Vec3d feet,boolean equipped,boolean flying,boolean gliding,boolean grounded,boolean survival){
        static Body read(PlayerEntity p){
            return new Body(p.getPos(),p.getEquippedStack(EquipmentSlot.CHEST).isOf(Items.ELYTRA),
                    p.getAbilities().flying,p.isFallFlying(),p.isOnGround(),!p.isCreative()&&!p.isSpectator());
        }
    }
    private record Scan(Vec3d feet,double plane,boolean glide){}
    private volatile Scan scan;
    private long sent;
    private int clicks;
    private double previousY=Double.NaN;
    private boolean reverse,low;
    GameplayAirWallFixture(Setup setup){super(setup);}
    @Override Body read(ServerPlayerEntity p){return Body.read(p);}
    @Override String detail(MinecraftClient c){
        return "local="+Body.read(c.player)+" flight="+movement.sceneryFlightSteps()+
                " glide="+movement.sceneryGlideSteps()+" samples="+movement.scenerySamples();
    }
    @Override void publishServices(long sequence)throws Exception{
        var data=scan;long now=System.currentTimeMillis();
        if(data==null||now-sent<100)return;
        var pos=data.feet();
        if(GameplaySceneryFixture.writeSample(setup,pos,sequence,now,data.glide(),
                GameplaySceneryFixture.plane(pos,data.plane(),data.glide(),false),
                GameplaySceneryFixture.plane(pos,data.plane(),data.glide(),true)))sent=now;
    }
    @Override void inputTick(MinecraftClient c){
        var p=c.player;
        var center=p.getPos();
        if(p.isFallFlying()){
            low=true;
            if(Double.isFinite(previousY))center=center.add(0,Math.clamp(3*(p.getY()-previousY),-1.5,1.5),0);
            previousY=p.getY();
        }
        // Intentionally leave low samples active after landing. A standing
        // player must never collide with the stale gliding profile.
        scan=new Scan(center,reverse?-1.5:1.4,low);
        if(!p.isAlive()||p.getX()<-3.45||p.getX()>1.078||Math.abs(p.getZ())>.35)
            throw new IllegalStateException("Escaped air route "+stage+" "+p.getPos());
        if(stage.equals("takeoff")){
            int t=++clicks;
            if(t<=2||t>=5&&t<=6||t>=10&&p.getAbilities().flying&&p.getY()<73)hold(c,0x20);
            else hold(c);
        }
        if(stage.equals("escape")&&p.getX()< -1.95)hold(c);
    }

    @Override void advance(MinecraftClient c,Body b){
        var local=Body.read(c.player);
        if(c.currentScreen!=null)return;
        if(b.feet.x>1.08||b.feet.y<63.98||b.feet.y>81.8||Math.abs(b.feet.z)>.35)
            throw new IllegalStateException("Server left air route "+b);
        if(stage.equals("glide")&&(b.feet.x< -1.18||local.feet.x< -1.18))
            throw new IllegalStateException("Passed through glide wall "+b+" "+detail(c));
        switch(stage){
            case "start" -> {
                command(c,"item replace entity @s armor.chest with minecraft:elytra");next("equip");
            }
            case "equip" -> {
                if(!b.equipped||!local.equipped||movement.scenerySamples()<2)return;
                next("takeoff");
            }
            case "takeoff" -> {
                if(!b.flying||!local.flying||b.feet.y<73||local.feet.y<73)return;
                hold(c);next("hover");
            }
            case "hover" -> {
                if(elapsed()<15||!local.feet.isInRange(b.feet,.05))return;
                checks.addProperty("altitude",b.feet.y-64);
                hold(c,'W');next("fly");
            }
            case "fly" -> {
                if(!b.flying||!local.flying||b.feet.x<1.05||!local.feet.isInRange(b.feet,.02)||
                        movement.sceneryFlightSteps()<3||!image("flight"))return;
                checks.addProperty("creative_x",b.feet.x);
                hold(c);heading=new Vec3d(-1,0,0);reverse=true;next("turn");
            }
            case "turn" -> {
                if(elapsed()<8||c.player.getRotationVector().x>-.999)return;
                command(c,"gamemode survival");next("fall");
            }
            case "fall" -> {
                if(!b.survival||!local.survival||b.flying||local.flying)return;
                if(b.grounded)throw new IllegalStateException("Missed glide launch");
                hold(c,0x20);next("open");
            }
            case "open" -> {
                hold(c);
                if(b.grounded)throw new IllegalStateException("Landed before wings opened");
                if(!local.gliding||!b.gliding)return;
                checks.addProperty("glide_from_x",b.feet.x);next("glide");
            }
            case "glide" -> {
                if(b.grounded)throw new IllegalStateException("Missed glide contact "+detail(c));
                if(!b.gliding||!local.gliding||movement.sceneryGlideSteps()<2||b.feet.x> -1.14||
                        Math.abs(b.feet.x-local.feet.x)>.02||!image("glide"))return;
                checks.addProperty("elytra_x",b.feet.x);checks.addProperty("impact_y",b.feet.y);
                next("land");
            }
            case "land" -> {
                if(b.feet.x< -1.18||local.feet.x< -1.18)throw new IllegalStateException("Lost glide wall");
                if(b.gliding||local.gliding||!b.grounded||!local.grounded||!local.feet.isInRange(b.feet,.02))return;
                checks.addProperty("landed",true);hold(c,'W');next("escape");
            }
            case "escape" -> {
                if(b.feet.x> -1.85||local.feet.x> -1.85||!b.grounded||!local.grounded||!image("clear"))return;
                hold(c);checks.addProperty("clear_x",b.feet.x);pass(c);
            }
            default -> throw new IllegalStateException(stage);
        }
    }
}
