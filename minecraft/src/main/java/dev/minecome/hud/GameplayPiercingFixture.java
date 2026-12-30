package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayProjectiles;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.ArrowEntity;
import net.minecraft.item.CrossbowItem;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import java.util.List;

/** The guest supplies every arrow, weapon, collision, damage roll and block.
 * Only the remote actor/terrain trace and its acknowledgement are simulated. */
final class GameplayPiercingFixture extends GameplayScenarioFixture<GameplayPiercingFixture.State> {
    private static final BlockPos BASE=new BlockPos(2,64,0),WALL=BASE.up();
    private static final Box AREA=new Box(BASE).expand(32);
    private static final List<String> LOAD=List.of(supply(0,1),supply(1,4),supply(2,2),
            "item replace entity @s hotbar.3 with minecraft:stone",
            "item replace entity @s hotbar.4 with minecraft:target");
    private static String supply(int slot,int level){
        String ammo=switch(slot){
            case 1 -> "{id:\"minecraft:tipped_arrow\",count:1,components:{\"minecraft:potion_contents\":{potion:\"minecraft:strong_harming\"}}}";
            case 2 -> "{id:\"minecraft:tipped_arrow\",count:1,components:{\"minecraft:potion_contents\":{potion:\"minecraft:harming\"}}}";
            default -> "{id:\"minecraft:arrow\",count:1}";
        };
        return "item replace entity @s hotbar."+slot+" with minecraft:crossbow[enchantments={levels:{\"minecraft:piercing\":"+
                level+"}},charged_projectiles=["+ammo+"]]";
    }
    record Scene(int slot,int loaded,boolean supplied,boolean base,int power,List<Double> arrows){
        static Scene read(PlayerEntity p){
            var w=p.getWorld();var inv=p.getInventory();int mask=0;boolean equipped=true;
            for(int i=0;i<3;i++){
                var weapon=inv.getStack(i);equipped&=weapon.isOf(Items.CROSSBOW);
                if(CrossbowItem.isCharged(weapon))mask|=1<<i;
            }
            var block=w.getBlockState(WALL);
            return new Scene(inv.selectedSlot,mask,equipped&&inv.getStack(3).isOf(Items.STONE)&&inv.getStack(4).isOf(Items.TARGET),
                    w.getBlockState(BASE).isOf(Blocks.STONE),block.isOf(Blocks.TARGET)?block.get(Properties.POWER):-1,
                    w.getEntitiesByClass(ArrowEntity.class,AREA,a->!a.isRemoved()).stream().map(a->a.getX()).sorted().toList());
        }
    }
    record State(Scene scene,int uses,int hits,Vec3d direction){}
    private final GameplayPiercingPeer peer;
    private int supplied,peakPower;
    GameplayPiercingFixture(Setup setup){
        super(setup);peer=new GameplayPiercingPeer(setup);
        heading=new Vec3d(1,0,.16).normalize();
    }
    @Override void publishServices(long seq)throws Exception{peer.step(seq);}
    @Override State read(ServerPlayerEntity p){
        if(!p.isCreative())throw new IllegalStateException("Piercing range left Creative");
        var stat=p.getStatHandler();
        return new State(Scene.read(p),stat.getStat(Stats.USED,Items.CROSSBOW),stat.getStat(Stats.CUSTOM,Stats.TARGET_HIT),p.getRotationVector());
    }
    @Override String detail(MinecraftClient c){
        var proof=peer.evidence();proof.remove("segments");
        return "peer="+proof+" local="+Scene.read(c.player)+" ranged="+blocks.evidence(c).get("ranged_use");
    }
    private void record(State s,Scene local){
        var j=new JsonObject();var v=s.scene;
        j.addProperty("tick",tick);j.addProperty("loaded",v.loaded);j.addProperty("slot",v.slot);
        j.addProperty("uses",s.uses);j.addProperty("hits",s.hits);j.addProperty("peak_power",peakPower);
        j.addProperty("power",v.power);j.addProperty("local_arrows",local.arrows.size());
        var arrows=new JsonArray();v.arrows.forEach(arrows::add);j.add("arrow_x",arrows);
        j.add("peer",peer.evidence());checks.add(stage,j);
    }
    private void fire(MinecraftClient c,String next){
        use(c,c.player.getEyePos().add(heading.multiply(3)),false);next(next);
    }
    @Override boolean acceptsImage(String name,JsonObject meta){
        return meta.get("rendered_world_blocks").getAsInt()==(name.equals("wall")?2:1);
    }
    @Override void advance(MinecraftClient c,State s){
        if(supplied<LOAD.size()){command(c,LOAD.get(supplied++));return;}
        var v=s.scene;var local=Scene.read(c.player);
        if(!c.player.isCreative()||c.currentScreen!=null||!v.supplied||!local.supplied||
                v.slot!=local.slot||v.loaded!=local.loaded||v.power!=local.power||
                !blocks.itemKeyReady(c)||!GameplayProjectiles.readyForDraw(c)||
                s.direction.dotProduct(heading)<.999||c.player.getRotationVector().dotProduct(heading)<.999)return;
        peakPower=Math.max(peakPower,v.power);
        int batches=peer.evidence().get("impacts").getAsInt();
        if(s.uses>3||s.hits>1)throw new IllegalStateException("Unexpected crossbow use or target hit");
        switch(stage){
            case "start"->{
                if(v.loaded!=7||blocks.ownedCount()!=0)return;
                key(c,'4');next("base");
            }
            case "base"->{
                if(v.slot!=3||elapsed()<3)return;
                use(c,Vec3d.ofBottomCenter(BASE),true);next("ready");
            }
            case "ready"->{
                if(!v.base||!local.base||v.power!=-1||!v.arrows.isEmpty()||s.uses!=0||!image(stage))return;
                record(s,local);key(c,'1');next("first");
            }
            case "first"->{if(v.slot==0&&elapsed()>=4)fire(c,"limit");}
            case "limit"->{
                if(v.loaded!=6||s.uses!=1||batches!=1||!v.arrows.isEmpty()||!local.arrows.isEmpty()||elapsed()<10)return;
                record(s,local);key(c,'2');next("second");
            }
            case "second"->{if(v.slot==1&&elapsed()>=4)fire(c,"scenery");}
            case "scenery"->{
                if(v.loaded!=4||s.uses!=2||batches!=3||v.arrows.size()!=1||local.arrows.size()!=1||elapsed()<15)return;
                if(Math.abs(v.arrows.getFirst()-5.45)>.25)throw new IllegalStateException("Arrow passed the second-segment wall");
                if(!image(stage))return;
                record(s,local);key(c,'5');next("build");
            }
            case "build"->{
                if(v.slot!=4||elapsed()<3)return;
                use(c,Vec3d.ofBottomCenter(WALL),false);next("third");
            }
            case "third"->{
                if(v.power!=0||blocks.ownedCount()!=2)return;
                if(v.slot!=2){key(c,'3');next("third");return;}
                if(elapsed()>=4)fire(c,"wall");
            }
            case "wall"->{
                if(v.loaded!=0||s.uses!=3||batches!=4||v.arrows.size()!=2||local.arrows.size()!=2||s.hits!=1||
                        peakPower<1||v.power!=0||elapsed()<24)return;
                if(Math.abs(v.arrows.getFirst()-1.95)>.1||Math.abs(v.arrows.getLast()-5.45)>.25)
                    throw new IllegalStateException("Embedded arrow positions differ");
                if(!image(stage))return;
                record(s,local);pass(c);
            }
            default->throw new IllegalStateException(stage);
        }
    }
}
