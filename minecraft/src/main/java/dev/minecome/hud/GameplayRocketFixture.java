package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayProjectiles;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ChargedProjectilesComponent;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.FireworkRocketEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import java.util.List;

/** Actual crossbow input, including two offhand charges, a three-shot
 * volley with the crossbow in the offhand, timer expiry, native contacts and a nearer breakable wall. */
final class GameplayRocketFixture extends GameplayScenarioFixture<GameplayRocketFixture.State> {
    private static final BlockPos MARK=new BlockPos(2,64,-1);
    private static final BlockPos FLOOR=new BlockPos(2,64,0),WALL=FLOOR.up();
    private static final Box AREA=new Box(FLOOR).expand(100);
    private static final List<String> LOAD=List.of(
            "item replace entity @s hotbar.0 with minecraft:crossbow",
            "item replace entity @s hotbar.1 with crossbow[charged_projectiles=[{id:\"firework_rocket\",count:1,components:{fireworks:{flight_duration:1,explosions:[{shape:\"small_ball\",colors:[I;16724016]},{shape:\"small_ball\",colors:[I;3604479]}]}}}]]",
            "item replace entity @s hotbar.2 with minecraft:crossbow[charged_projectiles=[{id:\"minecraft:firework_rocket\",count:1,components:{fireworks:{flight_duration:1,explosions:[{shape:\"small_ball\",colors:[I;16724016],has_trail:true}]}}}]]",
            "item replace entity @s hotbar.3 with minecraft:crossbow[charged_projectiles=[{id:\"minecraft:firework_rocket\",count:1,components:{fireworks:{flight_duration:1}}}]]",
            "item replace entity @s hotbar.4 with minecraft:crossbow[charged_projectiles=[{id:\"minecraft:firework_rocket\",count:1,components:{fireworks:{flight_duration:3,explosions:[{shape:\"small_ball\",colors:[I;16724016],has_trail:true}]}}}]]",
            "item replace entity @s hotbar.5 with minecraft:crossbow[enchantments={levels:{\"minecraft:multishot\":1}}]",
            "item replace entity @s hotbar.6 with minecraft:stone",
            "item replace entity @s hotbar.7 with minecraft:target",
            "item replace entity @s weapon.offhand with minecraft:firework_rocket[fireworks={flight_duration:1,explosions:[{shape:\"small_ball\",colors:[I;16724016],has_trail:true}]}] 8");
    private final GameplayRocketPeer peer;
    private int supplied;
    GameplayRocketFixture(Setup setup){
        super(setup);peer=new GameplayRocketPeer(setup);
        heading=new Vec3d(1,0,.16).normalize();
    }
    record Scene(int slot,int loaded,int count,boolean ready,boolean mark,boolean base,boolean wall,boolean using,boolean reversed,int live){
        static Scene read(PlayerEntity p){
            var inv=p.getInventory();var w=p.getWorld();int mask=0,count=0;
            boolean reversed=inv.selectedSlot==5&&p.getMainHandStack().isOf(Items.FIREWORK_ROCKET)
                    &&p.getOffHandStack().isOf(Items.CROSSBOW);
            boolean ready=(reversed||p.getOffHandStack().isOf(Items.FIREWORK_ROCKET))&&
                    inv.getStack(6).isOf(Items.STONE)&&inv.getStack(7).isOf(Items.TARGET);
            if(p.isUsingItem()&&reversed&&p.getActiveHand()!=net.minecraft.util.Hand.OFF_HAND)
                throw new IllegalStateException("Rocket charge used the wrong hand");
            for(int i=0;i<6;i++){
                var weapon=reversed&&i==5?p.getOffHandStack():inv.getStack(i);ready&=weapon.isOf(Items.CROSSBOW);
                var charge=weapon.getOrDefault(DataComponentTypes.CHARGED_PROJECTILES,ChargedProjectilesComponent.DEFAULT);
                if(charge.isEmpty())continue;
                mask|=1<<i;
                for(var round:charge.getProjectiles())if(!round.isOf(Items.FIREWORK_ROCKET))
                    throw new IllegalStateException("Crossbow charged the wrong item");
                if(i==inv.selectedSlot)count=charge.getProjectiles().size();
            }
            return new Scene(inv.selectedSlot,mask,count,ready,w.getBlockState(MARK).isOf(Blocks.STONE),w.getBlockState(FLOOR).isOf(Blocks.STONE),
                    w.getBlockState(WALL).isOf(Blocks.TARGET),p.isUsingItem(),reversed,
                    w.getEntitiesByClass(FireworkRocketEntity.class,AREA,a->!a.isRemoved()).size());
        }
    }
    record State(Scene scene,int uses,int hits,Vec3d look,boolean creative,int ammo,int wear,float health){}
    @Override void publishServices(long seq)throws Exception{peer.step(seq);}
    @Override State read(ServerPlayerEntity p){
        var stats=p.getStatHandler();
        var scene=Scene.read(p);
        var ammo=scene.reversed?p.getMainHandStack():p.getOffHandStack();
        var weapon=scene.reversed?p.getOffHandStack():p.getInventory().getStack(5);
        return new State(scene,stats.getStat(Stats.USED,Items.CROSSBOW),
            stats.getStat(Stats.CUSTOM,Stats.TARGET_HIT),p.getRotationVector(),p.isCreative(),ammo.getCount(),
            weapon.getDamage(),p.getHealth());
    }
    @Override String detail(MinecraftClient c){
        var proof=peer.evidence();proof.remove("events");
        return "peer="+proof+" local="+Scene.read(c.player)+" ranged="+blocks.evidence(c).get("ranged_use");
    }
    @Override boolean acceptsImage(String name,JsonObject meta){
        return switch(name){
            case "flight"->meta.get("projectile_render_count").getAsInt()==1&&
                    meta.getAsJsonArray("projectiles").get(0).getAsJsonObject().get("type").getAsString().equals("minecraft:firework_rocket");
            case "burst"->meta.has("firework_particles")&&meta.get("firework_particles").getAsInt()>7;
            case "wall"->meta.get("rendered_world_blocks").getAsInt()==3;
            case "completed"->meta.get("rendered_world_blocks").getAsInt()==2;
            default->meta.get("rendered_world_blocks").getAsInt()==1;
        };
    }
    private void mark(State s){
        var j=new JsonObject();var v=s.scene;
        j.addProperty("tick",tick);j.addProperty("slot",v.slot);j.addProperty("loaded",v.loaded);
        j.addProperty("crossbow_offhand",v.reversed);
        j.addProperty("rounds",v.count);j.addProperty("rockets",v.live);j.addProperty("uses",s.uses);
        j.addProperty("creative",s.creative);j.addProperty("ammo",s.ammo);
        j.addProperty("wear",s.wear);j.addProperty("health",s.health);
        j.addProperty("target_hits",s.hits);j.add("peer",peer.evidence());checks.add(stage,j);
    }
    private void load(MinecraftClient c){
        aim(c,c.player.getEyePos().add(heading.multiply(3)),false);
        blocks.event(c,event(7,1));next("charge");
    }
    private void shoot(MinecraftClient c,String next){
        use(c,c.player.getEyePos().add(heading.multiply(3)),false);next(next);
    }
    @Override void advance(MinecraftClient c,State s){
        if(supplied<LOAD.size()){command(c,LOAD.get(supplied++));return;}
        var v=s.scene;var local=Scene.read(c.player);
        if(c.player.isCreative()!=s.creative||c.currentScreen!=null||!v.ready||!local.ready||v.slot!=local.slot||
                v.reversed!=local.reversed||v.loaded!=local.loaded||v.base!=local.base||v.wall!=local.wall||!GameplayProjectiles.readyForDraw(c)||
                s.look.dotProduct(heading)<.999||c.player.getRotationVector().dotProduct(heading)<.999)return;
        if(stage.equals("charge")){
            aim(c,c.player.getEyePos().add(heading.multiply(3)),false);
            if(elapsed()<32||!v.using||!local.using)return;
            blocks.event(c,event(8,1));next(v.slot==0?"loaded":"triple");return;
        }
        if(!blocks.itemKeyReady(c))return;
        if(s.uses>6)throw new IllegalStateException("Extra crossbow action");
        boolean clear=v.live==0&&local.live==0&&!v.using&&!local.using;
        var proof=peer.evidence();
        int prepared=proof.has("prepares")?proof.get("prepares").getAsInt():0;
        int committed=proof.has("commits")?proof.get("commits").getAsInt():0;
        switch(stage){
            case "start"->{if(v.loaded==30&&v.slot==0&&s.uses==0){key(c,'7');next("base");}}
            case "base"->{if(v.slot==6&&elapsed()>=4){use(c,Vec3d.ofBottomCenter(MARK),true);next("ready");}}
            case "ready"->{if(v.mark&&local.mark&&image(stage)){mark(s);key(c,'1');next("select");}}
            case "select"->{if(v.slot==0&&elapsed()>=5)load(c);}
            case "loaded"->{
                if(!clear||v.loaded!=31||v.count!=1||elapsed()<5)return;
                mark(s);shoot(c,"flight");
            }
            case "flight"->{
                if(!image(stage))return;
                peer.seen=true;mark(s);next("burst");
            }
            case "burst"->{
                if(s.uses!=1||!clear||v.loaded!=30||committed!=1||elapsed()<7||!image(stage))return;
                mark(s);key(c,'2');next("selectwall");
            }
            case "selectwall"->{if(v.slot==1&&elapsed()>=5)shoot(c,"scenery");}
            case "scenery"->{
                if(s.uses!=2||!clear||v.loaded!=28||prepared!=2||elapsed()<12)return;
                mark(s);key(c,'7');next("support");
            }
            case "support"->{if(v.slot==6&&elapsed()>=4){use(c,Vec3d.ofBottomCenter(FLOOR),true);next("selectbuild");}}
            case "selectbuild"->{if(v.base){key(c,'8');next("build");}}
            case "build"->{if(v.slot==7&&elapsed()>=4){use(c,Vec3d.ofBottomCenter(WALL),false);next("wall");}}
            case "wall"->{if(v.wall&&image(stage)){mark(s);key(c,'3');next("selecttarget");}}
            case "selecttarget"->{if(v.slot==2&&elapsed()>=5)shoot(c,"covered");}
            case "covered"->{
                if(s.uses!=3||!clear||v.loaded!=24||committed!=2||elapsed()<22)return;
                mark(s);key(c,'4');next("selectplain");
            }
            case "selectplain"->{if(v.slot==3&&elapsed()>=5)shoot(c,"plain");}
            case "plain"->{
                if(s.uses!=4||!clear||v.loaded!=16||prepared!=3||elapsed()<25)return;
                mark(s);key(c,'7');next("break");
            }
            case "break"->{
                if(v.slot!=6||elapsed()<4)return;
                aim(c,Vec3d.ofCenter(WALL),false);blocks.event(c,event(7,0));blocks.event(c,event(8,0));next("open");
            }
            case "open"->{if(!v.wall&&blocks.ownedCount()==2){key(c,'5');next("selecttimer");}}
            case "selecttimer"->{if(v.slot==4&&elapsed()>=5)shoot(c,"timer");}
            case "timer"->{
                if(s.uses!=5||!clear||v.loaded!=0||prepared!=4)return;
                mark(s);command(c,"gamemode survival");next("survival");
            }
            case "survival"->{
                if(s.creative||s.health!=20||s.wear!=0||elapsed()<5)return;
                mark(s);key(c,'6');next("selecttriple");
            }
            case "selecttriple"->{
                // Swap the passive ammunition with the unloaded Multishot weapon.
                // In clear air a non-gliding rocket use must yield to the crossbow.
                if(v.slot!=5||elapsed()<5)return;
                GameplaySession.itemAction(c,'F');next("reversed");
            }
            case "reversed"->{if(v.reversed&&elapsed()>=5)load(c);}
            case "triple"->{
                if(!clear||v.loaded!=32||v.count!=3||elapsed()<5)return;
                mark(s);shoot(c,"completed");
            }
            case "completed"->{
                if(s.uses!=6||!clear||v.loaded!=0||prepared!=7||committed!=2||elapsed()<20||!image(stage))return;
                mark(s);pass(c);
            }
            default->throw new IllegalStateException(stage);
        }
    }
}
