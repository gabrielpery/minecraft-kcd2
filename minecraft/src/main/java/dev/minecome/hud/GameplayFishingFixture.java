package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.terrain.mixin.FishingBiteAccessor;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.FishingBobberEntity;
import net.minecraft.fluid.Fluids;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;

import java.util.List;
import java.util.Set;

/** A short cast released by changing slots, then an ordinary Survival catch.
 * Observe the real server bite window without assigning a timer or loot. */
final class GameplayFishingFixture extends GameplayScenarioFixture<GameplayFishingFixture.State> {
    private static final BlockPos POOL=new BlockPos(2,64,0);
    private static final List<BlockPos> WALLS=List.of(POOL.east(),POOL.south(),POOL.north(),POOL.west());
    private static final Vec3d POUR=new Vec3d(3,64.8,.5),CAST=new Vec3d(2.5,-.72,.5).normalize();
    private static final List<String> SUPPLY=List.of("gamemode survival","weather clear","gamerule doMobSpawning false",
            "item replace entity @s hotbar.0 with minecraft:stone 4",
            "item replace entity @s hotbar.1 with minecraft:water_bucket",
            "item replace entity @s hotbar.2 with minecraft:fishing_rod");
    private int sent,built,attempt;
    private String owner,line,loot;

    record Scene(int walls,boolean water,int slot,int stone,int full,int empty,int damage,int xp,String hook,int bobbers){
        static Scene read(PlayerEntity p){
            var w=p.getWorld();var inv=p.getInventory();var rod=inv.getStack(2);var fluid=w.getFluidState(POOL);
            int walls=0;
            for(var wall:WALLS)if(w.getBlockState(wall).isOf(Blocks.STONE))walls++;
            var bob=p.fishHook;
            return new Scene(walls,fluid.getFluid()==Fluids.WATER&&fluid.isStill(),inv.selectedSlot,inv.count(Items.STONE),
                    inv.count(Items.WATER_BUCKET),inv.count(Items.BUCKET),rod.isOf(Items.FISHING_ROD)?rod.getDamage():-1,
                    p.totalExperience,bob!=null&&!bob.isRemoved()&&bob.getOwner()==p?bob.getUuid().toString():null,
                    w.getEntitiesByClass(FishingBobberEntity.class,p.getBoundingBox().expand(50),e->!e.isRemoved()).size());
        }
        boolean clear(){return hook==null&&bobbers==0;}
    }
    record State(Scene scene,boolean survival,Vec3d look,int casts,int fish,int countdown,Vec3d at,String loot){}
    GameplayFishingFixture(Setup setup){super(setup);}
    @Override void begin(MinecraftClient c){owner=c.player.getUuid().toString();}
    @Override State read(ServerPlayerEntity p){
        var stats=p.getStatHandler();var bob=p.fishHook;
        var drops=p.getServerWorld().getEntitiesByClass(ItemEntity.class,p.getBoundingBox().expand(8),e->!e.isRemoved());
        return new State(Scene.read(p),p.interactionManager.getGameMode()==GameMode.SURVIVAL,p.getRotationVector(),
                stats.getStat(Stats.USED,Items.FISHING_ROD),stats.getStat(Stats.CUSTOM,Stats.FISH_CAUGHT),
                bob==null?0:((FishingBiteAccessor)bob).minecome$hookCountdown(),bob==null?null:bob.getPos(),
                drops.isEmpty()?null:Registries.ITEM.getId(drops.getFirst().getStack().getItem()).toString());
    }
    @Override String detail(MinecraftClient c){return "client="+Scene.read(c.player)+" cast="+attempt+" walls="+built;}
    @Override boolean acceptsImage(String name,JsonObject meta){
        int count=meta.get("projectile_render_count").getAsInt();
        if(!name.equals("floating")&&!name.equals("cast"))return count==0;
        if(count!=1)return false;
        var shot=meta.getAsJsonArray("projectiles").get(0).getAsJsonObject();
        return shot.get("type").getAsString().equals("minecraft:fishing_bobber")&&
                shot.get("owner").getAsString().equals(owner)&&shot.get("id").getAsString().equals(line);
    }
    // Isolate the red float over the basin and the line running to the
    // right hand. The stale control must lose both while the water stays.
    @Override void measure(String name,HudReadback.Completed frame,JsonObject image){
        var bytes=frame.layersBottomUp();
        var raw=java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int w=frame.width(),h=frame.height(),plane=HudPixels.byteSize(w,h);
        int red=0,black=0;
        for(int y=h/3;y<h*2/3;y++)for(int x=w*43/100;x<w*3/4;x++){
            int at=4*((h-1-y)*w+x),rgba=at+plane;
            float d=raw.getFloat(at+2*plane);
            if(!(d>0&&d<1)||(bytes[rgba+3]&255)<180)continue;
            int r=bytes[rgba]&255,g=bytes[rgba+1]&255,b=bytes[rgba+2]&255;
            if(x<w*57/100&&r>=80&&r>g*2&&r>b*2)red++;
            if(x>w*54/100&&r<9&&g<9&&b<9)black++;
        }
        image.addProperty("float_pixels",red);
        image.addProperty("line_pixels",black);
    }
    private void mark(String name,State s){
        var v=s.scene;var j=new JsonObject();
        j.addProperty("tick",tick);j.addProperty("slot",v.slot);j.addProperty("casts",s.casts);
        j.addProperty("damage",v.damage);j.addProperty("xp",v.xp);j.addProperty("fish",s.fish);
        j.addProperty("loot",loot);j.addProperty("bobbers",v.bobbers);j.addProperty("id",v.hook);
        j.addProperty("countdown",s.countdown);
        if(s.at!=null){j.addProperty("x",s.at.x);j.addProperty("y",s.at.y);j.addProperty("z",s.at.z);}
        checks.add(name,j);
    }
    private void rod(MinecraftClient c){use(c,c.player.getEyePos().add(CAST.multiply(3)),false);}
    @Override void advance(MinecraftClient c,State s){
        if(sent<SUPPLY.size()){command(c,SUPPLY.get(sent++));return;}
        if(s.loot!=null)loot=s.loot;
        var v=s.scene;
        if(!s.survival||c.currentScreen!=null||c.interactionManager.getCurrentGameMode()!=GameMode.SURVIVAL||
                !blocks.itemKeyReady(c)||!v.equals(Scene.read(c.player))||v.damage<0||elapsed()<3)return;
        if(!stage.equals("start")&&!stage.equals("walls")&&!stage.equals("pour")&&
                (!v.water||v.walls!=4||v.stone!=0||v.empty!=1||v.full!=0||
                 !blocks.ownedBlocks().equals(Set.of(POOL,POOL.east(),POOL.north(),POOL.west(),POOL.south()))||
                 s.look.dotProduct(CAST)<.999||c.player.getRotationVector().dotProduct(CAST)<.999))return;
        switch(stage){
            case "start"->{
                if(v.stone!=4||v.full!=1||v.damage!=0||v.xp!=0||!v.clear()||s.casts!=0)return;
                key(c,'1');next("walls");
            }
            case "walls"->{
                if(v.slot!=0||v.walls!=built||v.stone!=4-built)return;
                if(built==4){key(c,'2');next("pour");}
                else{use(c,Vec3d.ofBottomCenter(WALLS.get(built++)),true);next("walls");}
            }
            case "pour"->{
                if(v.slot!=1||v.full!=1)return;
                use(c,POUR,false);heading=CAST;next("ready");
            }
            case "ready"->{
                if(v.slot!=1||elapsed()<8)return;
                key(c,'3');next("aim");
            }
            case "aim"->{
                if(v.slot!=2||v.damage!=0||!v.clear()||s.casts!=attempt)return;
                rod(c);attempt++;next("float");
            }
            case "float"->{
                if(elapsed()<10||v.hook==null||v.bobbers!=1||s.casts!=attempt||s.at.x<2||s.at.x>=3||
                        s.at.y<64||s.at.y>65.2||s.at.z<0||s.at.z>=1)return;
                line=v.hook;
                if(attempt==1){
                    if(!image("floating"))return;
                    mark("floating",s);key(c,'1');next("released");
                }else{
                    if(attempt==2&&!image("cast"))return;
                    mark(attempt==2?"cast":"retry",s);next("bite");
                }
            }
            case "released"->{
                if(v.slot!=0||!v.clear()||v.damage!=0||!image(stage))return;
                mark(stage,s);key(c,'3');next("aim");
            }
            case "bite"->{
                // Yarn 1.21.1 FishingBobberEntity.tickFishingLogic 527..556
                // gives 20..40 ticks. Avoid sending a reel on the last few.
                if(!line.equals(v.hook)||s.countdown<6)return;
                mark(stage,s);rod(c);next("caught");
            }
            case "caught"->{
                if(elapsed()<16||!v.clear()||v.slot!=2)return;
                if(v.damage==0&&v.xp==0&&attempt==2){next("aim");return;}
                // Junk is legal in a small pool. Every catch awards XP even
                // when the vanilla fish-caught statistic does not increment.
                if(v.damage!=1||v.xp<1||v.xp>6||!image(stage))return;
                mark(stage,s);pass(c);
            }
            default->throw new IllegalStateException(stage);
        }
    }
}
