package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.terrain.GroundPatch;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.TntEntity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.mob.CreeperEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Difficulty;
import net.minecraft.world.GameRules;

import java.util.*;

/** A plain egg, ordinary entity interaction, then two independent vanilla fuses. */
final class GameplayCreeperFixture extends GameplayScenarioFixture<GameplayCreeperFixture.State> {
    private static final BlockPos TNT=new BlockPos(2,64,-1),GLASS=new BlockPos(2,64,1);
    private static final Vec3d SPAWN=new Vec3d(2.5,64,.5);
    private static final Box AREA=new Box(TNT).expand(32);
    private static final String RESISTANCE="attribute @s minecraft:generic.explosion_knockback_resistance base set ";
    private static final List<String> LOAD=List.of("item replace entity @s hotbar.0 with minecraft:tnt",
            "item replace entity @s hotbar.1 with minecraft:glass",
            "item replace entity @s hotbar.2 with minecraft:creeper_spawn_egg",
            "item replace entity @s hotbar.3 with minecraft:flint_and_steel",RESISTANCE+"1");
    record Mob(UUID id,Vec3d feet,int age,boolean ignited,int speed,float progress){}
    record Charge(UUID id,int fuse,UUID cause){}
    record Scene(int mask,int slot,boolean equipped,Mob mob,Charge charge){
        static Scene read(PlayerEntity p){
            var world=p.getWorld();var tnt=world.getBlockState(TNT);var glass=world.getBlockState(GLASS);
            if(!tnt.isAir()&&!tnt.isOf(Blocks.TNT)||!glass.isAir()&&!glass.isOf(Blocks.GLASS))
                throw new IllegalStateException("Unexpected creeper test cells");
            Mob mob=null;Charge charge=null;
            for(var e:world.getEntitiesByClass(CreeperEntity.class,AREA,v->!v.isRemoved())){
                if(mob!=null||!e.isAlive()||e.isAiDisabled())throw new IllegalStateException("Expected one living AI creeper");
                mob=new Mob(e.getUuid(),e.getPos(),e.age,e.isIgnited(),e.getFuseSpeed(),e.getClientFuseTime(1));
            }
            for(var e:world.getEntitiesByClass(TntEntity.class,AREA,v->!v.isRemoved())){
                if(charge!=null)throw new IllegalStateException("Duplicate chained TNT");
                var owner=e.getOwner();
                charge=new Charge(e.getUuid(),e.getFuse(),owner==null?null:owner.getUuid());
            }
            var inv=p.getInventory();
            boolean equipped=inv.getStack(0).isOf(Items.TNT)&&inv.getStack(1).isOf(Items.GLASS)&&
                    inv.getStack(2).isOf(Items.CREEPER_SPAWN_EGG)&&inv.getStack(3).isOf(Items.FLINT_AND_STEEL);
            return new Scene((tnt.isAir()?0:1)|(glass.isAir()?0:2),inv.selectedSlot,equipped,mob,charge);
        }
    }
    record State(Scene scene,double resistance,boolean normal,boolean griefing){}
    private int sent,igniteTick=-1,clearTick=-1;
    private UUID creeper;
    private Vec3d look=SPAWN.add(0,.8,0);

    GameplayCreeperFixture(Setup setup){super(setup);}
    @Override void begin(MinecraftClient c){
        if(!setup.save().newlyCreated()||!c.player.isCreative()||!blocks.ownedBlocks().isEmpty()||
                Boolean.getBoolean("minecome.gameplayCombat")||!(movement.surface() instanceof GroundPatch patch)||
                !patch.wide()||!patch.sourceKind().equals("standalone_fixture"))
            throw new IllegalStateException("Expected an isolated Creative save");
        for(var v:List.of(SPAWN,Vec3d.ofBottomCenter(TNT),Vec3d.ofBottomCenter(GLASS)))
            if(!patch.containsFeet(v.x,v.z,.5)||patch.heightAt(v.x,v.z)!=v.y)
                throw new IllegalStateException("Unexpected creeper floor at "+v);
    }
    @Override State read(ServerPlayerEntity p){
        var world=p.getServerWorld();
        boolean normal=world.getDifficulty()==Difficulty.NORMAL,griefing=world.getGameRules().getBoolean(GameRules.DO_MOB_GRIEFING);
        if(!p.isCreative()||!normal||!griefing)throw new IllegalStateException("Expected Creative, Normal and mobGriefing");
        return new State(Scene.read(p),p.getAttributeInstance(EntityAttributes.GENERIC_EXPLOSION_KNOCKBACK_RESISTANCE).getBaseValue(),
                normal,griefing);
    }
    @Override Vec3d look(MinecraftClient c){return look.subtract(c.player.getEyePos());}
    @Override String detail(MinecraftClient c){return "client="+Scene.read(c.player)+" cells="+blocks.ownedBlocks()+" tnt="+blocks.evidence(c).get("tnt");}
    private int ledger(){
        var cells=blocks.ownedBlocks();int mask=(cells.contains(TNT)?1:0)|(cells.contains(GLASS)?2:0);
        if(Integer.bitCount(mask)!=cells.size())throw new IllegalStateException("Unexpected creeper ledger "+cells);
        return mask;
    }
    private static JsonObject snapshot(Scene scene){
        var j=new JsonObject();j.addProperty("mask",scene.mask);j.addProperty("slot",scene.slot);
        if(scene.mob!=null){
            var m=scene.mob;var e=new JsonObject();e.addProperty("id",m.id.toString());e.addProperty("age",m.age);
            e.addProperty("x",m.feet.x);e.addProperty("y",m.feet.y);e.addProperty("z",m.feet.z);
            e.addProperty("ignited",m.ignited);e.addProperty("speed",m.speed);e.addProperty("progress",m.progress);
            j.add("mob",e);
        }else j.add("mob",null);
        if(scene.charge!=null){
            var t=scene.charge;var f=new JsonObject();f.addProperty("id",t.id.toString());f.addProperty("fuse",t.fuse);
            f.addProperty("cause",t.cause==null?null:t.cause.toString());j.add("charge",f);
        }else j.add("charge",null);
        return j;
    }
    private void record(State s,Scene local,JsonObject t){
        var j=new JsonObject();
        j.addProperty("tick",tick);j.addProperty("ignite_tick",igniteTick);j.addProperty("clear_tick",clearTick);
        j.addProperty("resistance",s.resistance);j.addProperty("normal",s.normal);j.addProperty("griefing",s.griefing);
        j.addProperty("ledger_mask",ledger());j.add("server",snapshot(s.scene));j.add("client",snapshot(local));
        j.add("tnt",t.deepCopy());checks.add(stage,j);
    }
    @Override void advance(MinecraftClient c,State s){
        if(c.currentScreen!=null)return;
        var server=s.scene;var local=Scene.read(c.player);
        if(!c.player.isCreative())throw new IllegalStateException("Client left Creative");
        if(sent<LOAD.size()){
            if(sent==0&&(s.resistance!=0||server.mask!=0||local.mask!=0||server.mob!=null||local.mob!=null||
                    server.charge!=null||local.charge!=null))throw new IllegalStateException("Preexisting creeper test state");
            command(c,LOAD.get(sent++));return;
        }
        if(igniteTick>=0&&clearTick<0&&tick-igniteTick>100)throw new IllegalStateException("Creeper chain missed its fuse window");
        if(!server.equipped||!local.equipped||!blocks.itemKeyReady(c)||local.slot!=server.slot||
                s.resistance!=(stage.equals("finish")?0:1))return;
        if(creeper!=null&&(server.mob!=null&&!creeper.equals(server.mob.id)||local.mob!=null&&!creeper.equals(local.mob.id)))
            throw new IllegalStateException("Creeper identity changed");
        if(server.charge!=null&&server.charge.cause!=null&&!server.charge.cause.equals(creeper))
            throw new IllegalStateException("Chained TNT attributed to an unrelated entity");
        int mask=switch(stage){
            case "start","chain","blast","finish"->0;
            case "glass","place"->1;
            default->3;
        };
        if(server.mask!=mask||local.mask!=mask||ledger()!=mask)return;
        if(local.mob!=null)look=local.mob.feet.add(0,.8,0);
        var t=blocks.evidence(c).getAsJsonObject("tnt");
        switch(stage){
            case "start"->{if(server.slot==0){use(c,Vec3d.ofBottomCenter(TNT),true);next("glass");}}
            case "glass"->{key(c,'2');next("place");}
            case "place"->{if(server.slot==1){use(c,Vec3d.ofBottomCenter(GLASS),true);next("before");}}
            case "before"->{
                if(!image("before"))return;
                record(s,local,t);key(c,'3');next("egg");
            }
            case "egg"->{if(server.slot==2){use(c,SPAWN,true);next("spawned");}}
            case "spawned"->{
                if(server.mob==null||local.mob==null||!server.mob.id.equals(local.mob.id))return;
                if(server.mob.ignited||local.mob.ignited||server.mob.feet.squaredDistanceTo(SPAWN)>.25)
                    throw new IllegalStateException("Egg did not yield an unlit creeper at the target");
                creeper=server.mob.id;record(s,local,t);key(c,'4');next("light");
            }
            case "light"->{
                if(server.slot!=3||server.mob==null||local.mob==null)return;
                igniteTick=tick;use(c,look,false);next("lit");
            }
            case "lit","burning"->{
                if(server.mob==null||local.mob==null||!server.mob.ignited||!local.mob.ignited||
                        server.mob.progress<=0||local.mob.progress<=0)return;
                if(stage.equals("lit")){
                    if(!image("lit"))return;
                    record(s,local,t);next("burning");
                }else if(server.mob.progress>=.65&&local.mob.progress>=.5){
                    record(s,local,t);next("chain");
                    // Arm capture ahead of the short 10..29 tick chain fuse.
                    image("chain");
                }
            }
            case "chain"->{
                if(!checks.has("chain")){
                    if(server.mob!=null||local.mob!=null||server.charge==null||local.charge==null||
                            !server.charge.id.equals(local.charge.id)||t.get("active").getAsInt()!=1)return;
                    record(s,local,t);
                }
                if(image("chain"))next("blast");
            }
            case "blast"->{
                if(server.mob!=null||local.mob!=null||server.charge!=null||local.charge!=null||
                        t.get("explosions").getAsInt()!=1||t.get("active").getAsInt()!=0)return;
                clearTick=tick;command(c,RESISTANCE+"0");next("finish");
            }
            case "finish"->{
                if(tick-clearTick<26||!image("clear"))return;
                record(s,local,t);pass(c);
            }
            default->throw new IllegalStateException("Unknown creeper stage "+stage);
        }
    }
    @Override boolean acceptsImage(String name,JsonObject meta){
        int mobs=meta.get("world_mobs").getAsInt(),charges=meta.get("tnt_render_count").getAsInt();
        int cells=meta.get("rendered_world_blocks").getAsInt();
        return switch(name){
            case "before"->cells==2&&mobs==0&&charges==0;
            case "lit"->cells==2&&mobs==1&&charges==0&&meta.getAsJsonArray("world_mob_details").asList().stream()
                    .anyMatch(e->e.getAsJsonObject().get("id").getAsString().equals(creeper.toString()));
            case "chain"->cells==0&&mobs==0&&charges==1;
            case "clear"->cells==0&&mobs==0&&charges==0&&meta.get("blast_particles").getAsInt()==0;
            default->false;
        };
    }
    @Override void measure(String name,HudReadback.Completed frame,JsonObject image){
        int plane=HudPixels.byteSize(frame.width(),frame.height()),visible=0;
        var layers=frame.layersBottomUp();var raw=java.nio.ByteBuffer.wrap(layers).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for(int i=0;i<plane;i+=4){
            if((layers[plane+i+3]&255)<=8)continue;
            float depth=raw.getFloat(2*plane+i);
            if(depth>0&&depth<1)visible++;
        }
        image.addProperty("depth_pixels",visible);
    }
}
