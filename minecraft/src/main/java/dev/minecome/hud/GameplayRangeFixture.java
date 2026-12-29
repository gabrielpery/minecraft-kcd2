package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayProjectiles;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.thrown.SnowballEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.List;

/** Twenty Creative throws into a Minecraft block before the first host
 * trajectory could time out. A clear host segment is not proof of a hit. */
final class GameplayRangeFixture extends GameplayScenarioFixture<GameplayRangeFixture.State> {
    private static final BlockPos TARGET=new BlockPos(2,64,0);
    private static final Box AREA=new Box(TARGET).expand(70);
    private static final int COUNT=20;
    private static final List<String> LOAD=List.of("item replace entity @s hotbar.0 with minecraft:target",
            "item replace entity @s hotbar.1 with minecraft:snowball");
    private final GameplayThrowPeer peer;
    private int supplied,sent,lastShot,peakPower;
    private long started;

    record Scene(int slot,int power,int active,boolean equipped){
        static Scene read(PlayerEntity p){
            var inv=p.getInventory();var w=p.getWorld();var block=w.getBlockState(TARGET);
            return new Scene(inv.selectedSlot,block.isOf(Blocks.TARGET)?block.get(Properties.POWER):-1,
                    w.getEntitiesByClass(SnowballEntity.class,AREA,e->!e.isRemoved()).size(),
                    inv.getStack(0).isOf(Items.TARGET)&&inv.getStack(1).isOf(Items.SNOWBALL));
        }
    }
    record State(Scene scene,int uses,int hits,Vec3d look){}
    GameplayRangeFixture(Setup setup){
        super(setup);peer=new GameplayThrowPeer(setup,false);
        heading=new Vec3d(2,-1,.5).normalize();
    }
    @Override void publishServices(long sequence)throws Exception{peer.step(sequence);}
    @Override State read(ServerPlayerEntity p){
        if(!p.isCreative())throw new IllegalStateException("Range test left Creative");
        var stats=p.getStatHandler();
        return new State(Scene.read(p),stats.getStat(Stats.USED,Items.SNOWBALL),stats.getStat(Stats.CUSTOM,Stats.TARGET_HIT),
                p.getRotationVector());
    }
    @Override String detail(MinecraftClient c){return "throws="+sent+" local="+Scene.read(c.player)+" owned="+blocks.ownedBlocks();}
    @Override boolean acceptsImage(String name,JsonObject meta){
        return meta.get("projectile_render_count").getAsInt()==0&&meta.get("rendered_world_blocks").getAsInt()==1;
    }
    private void mark(State s,Scene local){
        var j=new JsonObject();
        j.addProperty("tick",tick);j.addProperty("sent",sent);j.addProperty("uses",s.uses);j.addProperty("hits",s.hits);
        j.addProperty("active",s.scene.active);j.addProperty("client_active",local.active);
        j.addProperty("peak_power",peakPower);j.addProperty("power",s.scene.power);
        j.addProperty("ms",started==0?0:(System.nanoTime()-started)/1_000_000L);checks.add(stage,j);
    }
    private void shoot(MinecraftClient c){
        use(c,c.player.getEyePos().add(heading.multiply(3)),false);
        lastShot=tick;sent++;
    }
    @Override void advance(MinecraftClient c,State s){
        if(supplied<LOAD.size()){command(c,LOAD.get(supplied++));return;}
        var v=s.scene;var local=Scene.read(c.player);
        if(!c.player.isCreative()||c.currentScreen!=null||!v.equipped||!local.equipped||v.slot!=local.slot||
                !blocks.itemKeyReady(c)||!GameplayProjectiles.readyForDraw(c)||
                s.look.dotProduct(heading)<.999||c.player.getRotationVector().dotProduct(heading)<.999)return;
        peakPower=Math.max(peakPower,v.power);
        if(s.uses>sent||s.hits>s.uses)throw new IllegalStateException("Unexpected extra throw or target hit");
        switch(stage){
            case "start"->{
                if(v.slot!=0||blocks.ownedCount()!=0)return;
                use(c,Vec3d.ofBottomCenter(TARGET),true);next("select");
            }
            case "select"->{if(v.power==0&&local.power==0){key(c,'2');next("ready");}}
            case "ready","reset"->{
                if(v.slot!=1||!v.equals(local)||v.power!=0||v.active!=0||blocks.ownedCount()!=1||
                        blocks.ownedBlockStates(c).get(TARGET)!=c.world.getBlockState(TARGET))return;
                boolean first=stage.equals("ready");
                if(!first&&(elapsed()<16||s.hits!=COUNT)||!image(stage))return;
                mark(s,local);
                if(first){started=System.nanoTime();shoot(c);next("burst");}else pass(c);
            }
            case "burst"->{
                if(v.slot!=1||v.power<0||local.power<0)return;
                if(s.hits==COUNT){
                    mark(s,local);next("reset");return;
                }
                // Wait for each actual server use, not for the preceding
                // projectile to disappear. Limit overlap on a slow client.
                if(sent<COUNT&&tick-lastShot>=3&&s.uses==sent&&sent-s.hits<3)shoot(c);
            }
            default->throw new IllegalStateException(stage);
        }
    }
}
