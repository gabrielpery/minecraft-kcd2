package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Set;
import java.util.UUID;

/** Survival travel through the Play chat field. The second launch only observes the saved world. */
final class GameplayTravelFixture extends GameplayScenarioFixture<GameplayTravelFixture.State> {
    private static final BlockPos STONE=new BlockPos(1,64,1);
    private static final Set<BlockPos> BUILD=Set.of(STONE);
    private static final Vec3d ORIGIN=new Vec3d(0,64,0),ABSOLUTE=new Vec3d(2.5,64,.5),RELATIVE=new Vec3d(1.5,64,-1.5);
    private static final Vec3d COLUMN=new Vec3d(-1.5,64.1175,1.5);
    private final boolean reopen;
    private boolean released;

    record Body(UUID id,Vec3d feet,boolean grounded,float health,int food,int slot,int stones,boolean restEmpty,String block){
        static Body read(PlayerEntity p){
            var inv=p.getInventory();var first=inv.getStack(0);
            boolean empty=true;
            for(int i=1;i<inv.size();i++)if(!inv.getStack(i).isEmpty()){empty=false;break;}
            return new Body(p.getUuid(),p.getPos(),p.isOnGround(),p.getHealth(),p.getHungerManager().getFoodLevel(),
                    inv.selectedSlot,first.isOf(Items.STONE)?first.getCount():0,empty,
                    GameplayBlocks.stateName(p.getWorld().getBlockState(STONE)));
        }
        boolean ready(int count){
            return grounded&&health==20&&food==20&&slot==0&&stones==count&&restEmpty&&
                    block.equals(count==2?"minecraft:air":"minecraft:stone");
        }
        JsonObject json(){
            var j=new JsonObject();j.addProperty("player_id",id.toString());j.addProperty("grounded",grounded);
            j.addProperty("x",feet.x);j.addProperty("y",feet.y);j.addProperty("z",feet.z);
            j.addProperty("health",health);j.addProperty("food",food);j.addProperty("slot",slot);
            j.addProperty("stones",stones);j.addProperty("rest_empty",restEmpty);j.addProperty("block",block);return j;
        }
    }
    record State(String mode,Body body){}
    GameplayTravelFixture(Setup setup){super(setup);reopen=setup.mode().endsWith("-reopen");}
    @Override void begin(MinecraftClient c){
        if(!blocks.ownedBlocks().equals(reopen?BUILD:Set.of()))throw new IllegalStateException("Unexpected travel build");
        for(var pos:new Vec3d[]{ORIGIN,Vec3d.ofBottomCenter(STONE),ABSOLUTE,RELATIVE,RELATIVE.add(1,0,0)})
            if(movement.surface().heightAt(pos.x,pos.z)!=64)throw new IllegalStateException("Expected flat travel capture");
        if(Math.abs(movement.surface().heightAt(COLUMN.x,COLUMN.z)-COLUMN.y)>1e-6)
            throw new IllegalStateException("Missing fractional ground at the command column");
        if(reopen)next("reloaded");
    }
    @Override State read(ServerPlayerEntity p){
        return new State(p.interactionManager.getGameMode().getName(),Body.read(p));
    }
    @Override String detail(MinecraftClient c){
        return "client="+Body.read(c.player)+" pending="+movement.travelPending()+
                " completed="+movement.completedTravels()+" denied="+movement.deniedTravels();
    }
    @Override Vec3d look(MinecraftClient c){return Vec3d.ofCenter(STONE).subtract(c.player.getEyePos());}
    @Override void inputTick(MinecraftClient c){
        // Release against client progress even if the next paired server sample is delayed.
        if(stage.equals("walk")&&!released&&c.player.getX()>RELATIVE.x+.18){hold(c);released=true;}
    }
    private void record(State s,Body local){
        var j=s.body.json();j.add("client",local.json());j.addProperty("mode",s.mode);j.addProperty("tick",tick);
        j.addProperty("command_travels",movement.completedTravels());j.addProperty("command_refusals",movement.deniedTravels());
        checks.add(stage,j);
    }
    private boolean arrived(Body body,Body local,Vec3d target,int completed,int refused){
        return movement.completedTravels()==completed&&movement.deniedTravels()==refused&&
                body.feet.isInRange(target,.01)&&local.feet.isInRange(target,.01)&&elapsed()>=5;
    }
    @Override void advance(MinecraftClient c,State s){
        var b=s.body;var local=Body.read(c.player);
        if(!local.id.equals(b.id))throw new IllegalStateException("Travel changed player");
        if((stage.equals("blocked")||stage.equals("outside"))&&
                (!b.feet.isInRange(ORIGIN,.01)||!local.feet.isInRange(ORIGIN,.01)))
            throw new IllegalStateException("Refused travel displaced player "+s+" client="+local);
        if(c.currentScreen!=null||movement.travelPending())return;
        if(stage.equals("start")){command(c,"gamemode survival");next("supply");return;}
        if(!s.mode.equals("survival")||c.interactionManager==null||
                !c.interactionManager.getCurrentGameMode().getName().equals("survival"))return;
        if(stage.equals("supply")){
            command(c,"item replace entity @s hotbar.0 with minecraft:stone 2");next("supplied");return;
        }
        if(stage.equals("supplied")){
            if(!b.ready(2)||!local.ready(2)||!arrived(b,local,ORIGIN,0,0)||!blocks.itemKeyReady(c))return;
            record(s,local);use(c,Vec3d.ofBottomCenter(STONE),true);next("placed");return;
        }
        if(!b.ready(1)||!local.ready(1)||!blocks.ownedBlocks().equals(BUILD)||!b.feet.isInRange(local.feet,.01))return;
        switch(stage){
            case "placed" -> {
                if(!arrived(b,local,ORIGIN,0,0)||!image(stage))return;
                record(s,local);command(c,"tp @s 1.5 64 1.5");next("blocked");
            }
            case "blocked" -> {
                if(!arrived(b,local,ORIGIN,0,1))return;
                record(s,local);command(c,"tp @s 5000 64 5000");next("outside");
            }
            case "outside" -> {
                if(!arrived(b,local,ORIGIN,0,2))return;
                record(s,local);command(c,"tp @s 2.5 64 0.5");next("absolute");
            }
            case "absolute" -> {
                if(!arrived(b,local,ABSOLUTE,1,2))return;
                record(s,local);command(c,"teleport @s ~-1 ~ ~-2");next("relative");
            }
            case "relative" -> {
                if(!arrived(b,local,RELATIVE,2,2)||c.player.getYaw()!=-90)return;
                record(s,local);command(c,"minecome where");next("where");
            }
            case "where" -> {
                if(!arrived(b,local,RELATIVE,2,2))return;
                record(s,local);command(c,"minecome ground -2 1");next("ground");
            }
            case "ground" -> {
                if(!arrived(b,local,COLUMN,3,2))return;
                record(s,local);command(c,"minecome back");next("back");
            }
            case "back" -> {
                if(!arrived(b,local,RELATIVE,4,2))return;
                record(s,local);hold(c,'W');next("walk");
            }
            case "walk" -> {if(released)next("settled");}
            case "settled","reloaded" -> {
                if(elapsed()<14||c.player.getVelocity().horizontalLengthSquared()>1e-6)return;
                if(b.feet.x<RELATIVE.x+.18||b.feet.x>3||Math.abs(b.feet.z-RELATIVE.z)>.01||
                        Math.abs(b.feet.y-64)>.01||movement.surface().heightAt(b.feet.x,b.feet.z)!=64)
                    throw new IllegalStateException("Unexpected post-travel walk "+s);
                if(reopen&&!image(stage))return; // The runner compares this position with the first launch's checkpoint.
                record(s,local);pass(c);
            }
            default -> throw new IllegalStateException("Unknown travel stage");
        }
    }
    @Override void measure(String name,HudReadback.Completed frame,JsonObject image){
        var layers=frame.layersBottomUp();var raw=ByteBuffer.wrap(layers).order(ByteOrder.LITTLE_ENDIAN);
        int plane=HudPixels.byteSize(frame.width(),frame.height()),visible=0;
        for(int i=0;i<plane;i+=4){
            float depth=raw.getFloat(2*plane+i);
            if(!Float.isFinite(depth)||depth<0||depth>1)throw new IllegalStateException("Invalid travel depth");
            if((layers[plane+i+3]&255)>8&&depth>0&&depth<1)visible++;
        }
        if(image.getAsJsonObject("metadata").get("rendered_world_blocks").getAsInt()!=1||visible<500)
            throw new IllegalStateException("Missing stone at "+name);
        image.addProperty("world_with_depth_pixels",visible);
    }
}
