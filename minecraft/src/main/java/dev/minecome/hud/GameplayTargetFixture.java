package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayProjectiles;
import dev.minecome.gameplay.GameplayTnt;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.TntEntity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Two real snowballs. Observe the first eight-tick target pulse without
 * waiting for image readback. The second pulse must ignite both neighbours. */
final class GameplayTargetFixture extends GameplayScenarioFixture<GameplayTargetFixture.State> {
    private static final BlockPos TARGET=new BlockPos(2,64,0),LAMP=TARGET.up();
    private static final List<BlockPos> CELLS=List.of(TARGET,LAMP,TARGET.north(),TARGET.south());
    private static final Box AREA=new Box(TARGET).expand(32);
    private static final String RESIST="attribute @s minecraft:generic.explosion_knockback_resistance base set ";
    private static final List<String> LOAD=List.of("item replace entity @s hotbar.0 with minecraft:target",
            "item replace entity @s hotbar.1 with minecraft:redstone_lamp",
            "item replace entity @s hotbar.2 with minecraft:snowball 2",
            "item replace entity @s hotbar.3 with minecraft:tnt 2",RESIST+"1");
    private final GameplayThrowPeer peer;
    private int supplied;
    private Set<UUID> primed=Set.of();

    record Scene(int mask,int power,boolean lit,int slot,boolean equipped,Set<UUID> fuses){
        static Scene read(PlayerEntity p){
            var w=p.getWorld();var inv=p.getInventory();int mask=0;
            for(int i=0;i<CELLS.size();i++){
                var b=w.getBlockState(CELLS.get(i));
                if(b.isOf(i==0?Blocks.TARGET:i==1?Blocks.REDSTONE_LAMP:Blocks.TNT))mask|=1<<i;
                else if(!b.isAir())throw new IllegalStateException("Unexpected target cell "+b);
            }
            var ids=new HashSet<UUID>();
            for(var e:w.getEntitiesByClass(TntEntity.class,AREA,t->!t.isRemoved())){
                if(p instanceof ServerPlayerEntity&&!p.getUuid().equals(GameplayTnt.explosionOwner(e)))
                    throw new IllegalStateException("Unowned target charge");
                ids.add(e.getUuid());
            }
            return new Scene(mask,(mask&1)==0?0:w.getBlockState(TARGET).get(Properties.POWER),
                    (mask&2)!=0&&w.getBlockState(LAMP).get(Properties.LIT),inv.selectedSlot,
                    inv.getStack(0).isOf(Items.TARGET)&&inv.getStack(1).isOf(Items.REDSTONE_LAMP)&&
                    inv.getStack(2).isOf(Items.SNOWBALL)&&inv.getStack(3).isOf(Items.TNT),Set.copyOf(ids));
        }
        boolean off(){return !lit&&power==0;}
    }
    record State(Scene scene,int used,int hits,double resistance,Vec3d look){}
    GameplayTargetFixture(Setup setup){
        super(setup);peer=new GameplayThrowPeer(setup,false);
        heading=new Vec3d(2,-1,.5).normalize();
    }
    @Override void publishServices(long sequence)throws Exception{peer.step(sequence);}
    @Override State read(ServerPlayerEntity p){
        if(!p.isCreative())throw new IllegalStateException("Target test left Creative");
        var stats=p.getStatHandler();
        return new State(Scene.read(p),stats.getStat(Stats.USED,Items.SNOWBALL),stats.getStat(Stats.CUSTOM,Stats.TARGET_HIT),
                p.getAttributeInstance(EntityAttributes.GENERIC_EXPLOSION_KNOCKBACK_RESISTANCE).getBaseValue(),p.getRotationVector());
    }
    @Override Vec3d look(MinecraftClient c){return Vec3d.ofBottomCenter(LAMP).subtract(c.player.getEyePos());}
    @Override String detail(MinecraftClient c){return "local="+Scene.read(c.player)+" cells="+blocks.ownedBlocks()+" tnt="+blocks.evidence(c).get("tnt");}
    @Override boolean acceptsImage(String name,JsonObject meta){
        if(meta.get("projectile_render_count").getAsInt()!=0)return false;
        int n=meta.get("tnt_render_count").getAsInt();
        if(!name.equals("primed"))return n==0;
        var ids=new HashSet<UUID>();
        for(var value:meta.getAsJsonArray("tnt"))ids.add(UUID.fromString(value.getAsJsonObject().get("id").getAsString()));
        return n==2&&ids.equals(primed);
    }
    private boolean confirmed(MinecraftClient c){
        var cells=blocks.ownedBlockStates(c);
        if(cells.size()!=blocks.ownedCount())return false;
        for(var pos:CELLS){
            var state=c.world.getBlockState(pos);
            if(state.isAir()?cells.containsKey(pos):cells.get(pos)!=state)return false;
        }
        return true;
    }
    private void mark(State s){
        var v=s.scene;var j=new JsonObject();
        j.addProperty("tick",tick);j.addProperty("used",s.used);j.addProperty("hits",s.hits);j.addProperty("mask",v.mask);
        j.addProperty("power",v.power);j.addProperty("lit",v.lit);j.addProperty("fuses",v.fuses.size());
        j.addProperty("resistance",s.resistance);checks.add(stage,j);
    }
    private boolean aimed(MinecraftClient c,State s){
        return s.scene.slot==2&&GameplayProjectiles.readyForDraw(c)&&s.look.dotProduct(heading)>.999&&
                c.player.getRotationVector().dotProduct(heading)>.999;
    }
    private void toss(MinecraftClient c,String after){use(c,c.player.getEyePos().add(heading.multiply(3)),false);next(after);}
    @Override void advance(MinecraftClient c,State s){
        if(supplied<LOAD.size()){command(c,LOAD.get(supplied++));return;}
        var v=s.scene;
        if(!c.player.isCreative()||c.currentScreen!=null||!v.equipped||!v.equals(Scene.read(c.player))||
                s.resistance!=(stage.equals("finish")?0:1)||!blocks.itemKeyReady(c)||!confirmed(c))return;
        if(!stage.equals("pulse")&&elapsed()<3)return;
        switch(stage){
            case "start"->{
                if(v.mask!=0||v.slot!=0||s.used!=0||s.hits!=0)return;
                use(c,Vec3d.ofBottomCenter(TARGET),true);next("target");
            }
            case "target"->{if(v.mask==1){key(c,'2');next("lamp");}}
            case "lamp"->{
                if(v.slot!=1)return;
                use(c,Vec3d.ofBottomCenter(LAMP),false);next("assembled");
            }
            case "assembled"->{if(v.mask==3&&v.off()){key(c,'3');next("ready");}}
            case "ready"->{
                if(!aimed(c,s)||!v.off()||!image(stage))return;
                mark(s);toss(c,"pulse");
            }
            case "pulse"->{
                if(v.mask!=3||s.used!=1||s.hits!=1||v.power<=0||!v.lit)return;
                mark(s);next("reset");
            }
            case "reset"->{
                if(v.mask!=3||elapsed()<14||!v.off()||!image(stage))return;
                mark(s);key(c,'4');next("north");
            }
            case "north"->{
                if(v.slot!=3)return;
                use(c,Vec3d.ofBottomCenter(TARGET.north()),true);next("south");
            }
            case "south"->{
                if(v.mask!=7)return;
                use(c,Vec3d.ofBottomCenter(TARGET.south()),true);next("loaded");
            }
            case "loaded"->{if(v.mask==15&&v.fuses.isEmpty()){key(c,'3');next("armed");}}
            case "armed"->{
                if(!aimed(c,s)||v.mask!=15||!v.off()||!image(stage))return;
                mark(s);toss(c,"primed");
            }
            case "primed"->{
                if(s.hits!=2||s.used!=2||v.mask!=3||v.fuses.size()!=2||elapsed()<18||!v.off())return;
                primed=v.fuses;
                if(!image(stage))return;
                mark(s);next("blast");
            }
            case "blast"->{
                var t=blocks.evidence(c).getAsJsonObject("tnt");
                if((v.mask&12)!=0||!v.fuses.isEmpty()||t.get("active").getAsInt()!=0||
                        t.get("paused_fuses").getAsInt()!=0||t.get("explosions").getAsInt()!=2)return;
                mark(s);command(c,RESIST+"0");next("finish");
            }
            case "finish"->{
                if(elapsed()<26||(v.mask&12)!=0||!v.fuses.isEmpty()||!v.off())return;
                mark(s);pass(c);
            }
            default->throw new IllegalStateException(stage);
        }
    }
}
