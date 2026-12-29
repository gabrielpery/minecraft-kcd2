package dev.minecome.hud;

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

/** Standalone stress fixture only. Fill the wall with a server-side volley,
 * fire one genuine crossbow through the normal input path, then break it.
 * ArrowEntity(World, LivingEntity, ItemStack, ItemStack) and tick inspected
 * in Yarn 1.21.1+build.3 ArrowEntity and PersistentProjectileEntity. */
final class GameplayVolleyFixture extends GameplayScenarioFixture<GameplayVolleyFixture.State> {
    private static final BlockPos FLOOR=new BlockPos(2,64,0),TARGET=FLOOR.up();
    private static final Box AREA=new Box(TARGET).expand(18);
    static final int COUNT=68;
    private static final List<String> LOAD=List.of("item replace entity @s hotbar.0 with minecraft:stone",
            "item replace entity @s hotbar.1 with minecraft:target",
            "item replace entity @s hotbar.2 with minecraft:crossbow[charged_projectiles=[{id:\"minecraft:arrow\",count:1}]]");
    private final GameplayThrowPeer peer;
    private volatile boolean launch;
    private boolean launched;
    private volatile int spawned;
    @Override int injectedEntities(){return spawned;}
    private int supplied;
    GameplayVolleyFixture(Setup setup){
        super(setup);
        if("volley-reopen".equals(setup.mode())){stage="loaded";supplied=LOAD.size();}
        else if(!"volley".equals(setup.mode()))throw new IllegalStateException("Wrong test range");
        peer=new GameplayThrowPeer(setup,false);
        heading=new Vec3d(1,0,.16).normalize();
    }
    record Scene(boolean supplied,int slot,boolean loaded,boolean floor,int power,int arrows,int atWall,int fell,int ground){
        static Scene read(PlayerEntity p){
            var w=p.getWorld();var inv=p.getInventory();var target=w.getBlockState(TARGET);
            var arrows=w.getEntitiesByClass(ArrowEntity.class,AREA,a->!a.isRemoved());
            boolean ready=inv.getStack(0).isOf(Items.STONE)&&inv.getStack(1).isOf(Items.TARGET)&&inv.getStack(2).isOf(Items.CROSSBOW);
            int hits=0,fell=0,ground=0;
            for(var a:arrows){
                // Vanilla backs a shaft 0.05 m off the point of impact.
                // A shaft resting on the lower stone can end up at y=65.05.
                if(Math.abs(a.getX()-1.95)<.09&&a.getY()>65.12&&a.getY()<66)hits++;
                if(!w.isClient&&a.getY()<63.9)throw new IllegalStateException("Arrow fell below the range at "+a.getPos());
                if(a.getY()<=65.12)fell++;
                if(a.getY()<=64.12)ground++;
            }
            return new Scene(ready,inv.selectedSlot,CrossbowItem.isCharged(inv.getStack(2)),
                    w.getBlockState(FLOOR).isOf(Blocks.STONE),target.isOf(Blocks.TARGET)?target.get(Properties.POWER):-1,
                    arrows.size(),hits,fell,ground);
        }
    }
    record State(Scene scene,int hits,int uses,Vec3d look){}
    @Override State read(ServerPlayerEntity p){
        if(!p.isCreative())throw new IllegalStateException("Volley range left Creative");
        if(launch&&!launched){
            var w=p.getServerWorld();
            if(!w.getBlockState(TARGET).isOf(Blocks.TARGET)||Scene.read(p).arrows!=0)
                throw new IllegalStateException("Unprepared target");
            launched=true;
            for(int i=0;i<COUNT;i++){
                var a=new ArrowEntity(w,p,Items.ARROW.getDefaultStack(),Items.BOW.getDefaultStack());
                var point=new Vec3d(2,65.18+(i/9)*.085,.16+(i%9)*.085);
                a.setVelocity(point.subtract(a.getPos()).normalize().multiply(2.8));
                if(!w.spawnEntity(a))throw new IllegalStateException("Range arrow was refused");
                spawned++;
            }
        }
        var stats=p.getStatHandler();
        return new State(Scene.read(p),stats.getStat(Stats.CUSTOM,Stats.TARGET_HIT),
                stats.getStat(Stats.USED,Items.CROSSBOW),p.getRotationVector());
    }
    @Override void publishServices(long seq)throws Exception{peer.step(seq);}
    @Override String detail(MinecraftClient c){return "local="+Scene.read(c.player);}
    @Override boolean acceptsImage(String name,JsonObject meta){
        int expected=switch(name){case "landed"->0;case "released","loaded"->1;default->2;};
        return meta.get("rendered_world_blocks").getAsInt()==expected&&
                (!(name.equals("full")||name.equals("landed"))||meta.get("projectile_render_count").getAsInt()==GameplayProjectileRenderer.MAX_PROJECTILES);
    }
    private void record(State s,Scene local){
        var v=new JsonObject();v.addProperty("tick",tick);v.addProperty("arrows",s.scene.arrows);
        v.addProperty("hits",s.hits);v.addProperty("uses",s.uses);v.addProperty("wall",s.scene.atWall);
        v.addProperty("local",local.arrows);v.addProperty("fell",s.scene.fell);v.addProperty("ground",s.scene.ground);v.addProperty("power",s.scene.power);
        checks.add(stage,v);
    }
    @Override void advance(MinecraftClient c,State s){
        if(supplied<LOAD.size()){command(c,LOAD.get(supplied++));return;}
        var v=s.scene;var local=Scene.read(c.player);
        if(!c.player.isCreative()||c.currentScreen!=null||!v.supplied||!local.supplied||v.slot!=local.slot||
                v.loaded!=local.loaded||!blocks.itemKeyReady(c)||!GameplayProjectiles.readyForDraw(c)||
                s.look.dotProduct(heading)<.999||c.player.getRotationVector().dotProduct(heading)<.999)return;
        if(s.hits>COUNT+1||s.uses>1||v.arrows>COUNT+1)throw new IllegalStateException("Extra shot or duplicate hit");
        switch(stage){
            case "loaded"->{
                if(!v.floor||v.slot!=0||v.loaded||v.power!=-1||v.fell!=COUNT+1||local.fell!=COUNT+1||
                        v.ground>=COUNT+1||elapsed()<5||!image(stage))return;
                record(s,local);aim(c,Vec3d.ofCenter(FLOOR),false);
                blocks.event(c,event(7,0));blocks.event(c,event(8,0));next("landed");
            }
            case "landed"->{
                if(v.floor||local.floor||v.ground!=COUNT+1||local.ground!=COUNT+1||elapsed()<14||!image(stage))return;
                record(s,local);pass(c);
            }
            case "start"->{
                if(v.slot!=0||!v.loaded||blocks.ownedCount()!=0)return;
                use(c,Vec3d.ofBottomCenter(FLOOR),true);next("select");
            }
            case "select"->{if(v.floor&&local.floor){key(c,'2');next("build");}}
            case "build"->{
                if(v.slot!=1||elapsed()<3)return;
                use(c,Vec3d.ofBottomCenter(TARGET),false);next("ready");
            }
            case "ready"->{
                if(v.power!=0||local.power!=0||v.arrows!=0||!image(stage))return;
                record(s,local);launch=true;next("full");
            }
            case "full"->{
                if(v.atWall!=COUNT||s.hits!=COUNT||local.arrows!=COUNT||v.power!=0||!image(stage))return;
                record(s,local);key(c,'3');next("fire");
            }
            case "fire"->{
                if(v.slot!=2||elapsed()<4)return;
                use(c,c.player.getEyePos().add(heading.multiply(3)),false);next("extra");
            }
            case "extra"->{
                if(v.loaded||s.uses!=1||v.atWall!=COUNT+1||local.arrows!=COUNT+1||s.hits!=COUNT+1||v.power!=0)return;
                record(s,local);key(c,'1');next("break");
            }
            case "break"->{
                if(v.slot!=0||elapsed()<4)return;
                aim(c,Vec3d.ofCenter(TARGET),false);blocks.event(c,event(7,0));blocks.event(c,event(8,0));next("released");
            }
            case "released"->{
                if(v.power!=-1||local.power!=-1||v.atWall!=0||v.fell!=COUNT+1||local.fell!=COUNT+1||elapsed()<14||!image(stage))return;
                record(s,local);pass(c);
            }
            default->throw new IllegalStateException(stage);
        }
    }
}
