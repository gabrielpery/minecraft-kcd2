package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayTnt;
import dev.minecome.terrain.GroundPatch;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.TntEntity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.*;

/** Exercise neighbor updates and immediate power through ordinary Creative clicks. */
final class GameplayPoweredTntFixture extends GameplayScenarioFixture<GameplayPoweredTntFixture.State> {
    private static final BlockPos FIRST=new BlockPos(2,64,-1),POWER=new BlockPos(2,64,0),SECOND=new BlockPos(2,64,1);
    private static final List<BlockPos> CELLS=List.of(FIRST,POWER,SECOND);
    private static final Box AREA=new Box(POWER).expand(32);
    private static final String RESISTANCE="attribute @s minecraft:generic.explosion_knockback_resistance base set ";
    private static final List<String> LOAD=List.of("item replace entity @s hotbar.0 with minecraft:tnt 2",
            "item replace entity @s hotbar.1 with minecraft:redstone_block",RESISTANCE+"1");

    record Fuse(int ticks,double x,double z){}
    record Scene(int mask,int slot,boolean equipped,Map<UUID,Fuse> charges,int drops){
        static Scene read(PlayerEntity p){
            var world=p.getWorld();int mask=0;
            for(int i=0;i<CELLS.size();i++){
                var state=world.getBlockState(CELLS.get(i));
                if(state.isOf(i==1?Blocks.REDSTONE_BLOCK:Blocks.TNT))mask|=1<<i;
                else if(!state.isAir())throw new IllegalStateException("Unexpected cell at "+CELLS.get(i));
            }
            var charges=new HashMap<UUID,Fuse>();
            for(var e:world.getEntitiesByClass(TntEntity.class,AREA,t->!t.isRemoved())){
                // Redstone supplies no vanilla igniter. The managed charge must
                // nevertheless belong to this player and this save.
                if(p instanceof ServerPlayerEntity&&(e.getOwner()!=null||!p.getUuid().equals(GameplayTnt.explosionOwner(e))))
                    throw new IllegalStateException("Powered TNT attribution differs");
                charges.put(e.getUuid(),new Fuse(e.getFuse(),e.getX(),e.getZ()));
            }
            var inv=p.getInventory();
            return new Scene(mask,inv.selectedSlot,inv.getStack(0).isOf(Items.TNT)&&inv.getStack(1).isOf(Items.REDSTONE_BLOCK),
                    Map.copyOf(charges),world.getEntitiesByClass(ItemEntity.class,AREA,e->!e.isRemoved()).size());
        }
    }
    record State(Scene scene,double resistance){}
    private int sent,powerTick=-1,instantTick=-1,clearTick=-1;
    private UUID adjacent,instant;
    private volatile GameplayWorldRenderer.View burningView;

    GameplayPoweredTntFixture(Setup setup){super(setup);}
    @Override void begin(MinecraftClient c){
        if(!setup.save().newlyCreated()||!c.player.isCreative()||!blocks.ownedBlocks().isEmpty()||
                Boolean.getBoolean("minecome.gameplayCombat")||!(movement.surface() instanceof GroundPatch patch)||
                !patch.wide()||!patch.sourceKind().equals("standalone_fixture"))
            throw new IllegalStateException("Powered TNT requires an isolated Creative world");
        for(var cell:CELLS){
            var v=Vec3d.ofBottomCenter(cell);
            if(!patch.containsFeet(v.x,v.z,.5)||patch.heightAt(v.x,v.z)!=v.y)
                throw new IllegalStateException("Unsupported TNT floor at "+cell);
        }
    }
    @Override State read(ServerPlayerEntity p){
        if(!p.isCreative())throw new IllegalStateException("Server left Creative");
        return new State(Scene.read(p),p.getAttributeInstance(EntityAttributes.GENERIC_EXPLOSION_KNOCKBACK_RESISTANCE).getBaseValue());
    }
    @Override Vec3d look(MinecraftClient c){return Vec3d.ofCenter(POWER).subtract(c.player.getEyePos());}
    @Override String detail(MinecraftClient c){return "cells="+blocks.ownedBlocks()+" tnt="+blocks.evidence(c).get("tnt");}
    private int ledger(){
        int bits=0;
        for(var pos:blocks.ownedBlocks()){
            int i=CELLS.indexOf(pos);
            if(i<0)throw new IllegalStateException("Unexpected owned cell "+pos);
            bits|=1<<i;
        }
        return bits;
    }
    private static UUID identify(Scene scene,BlockPos target,UUID prior){
        for(var pair:scene.charges.entrySet()){
            if(pair.getKey().equals(prior))continue;
            var f=pair.getValue();
            if(f.ticks<60||f.ticks>80||Math.hypot(f.x-target.getX()-.5,f.z-target.getZ()-.5)>.5)
                throw new IllegalStateException("Unexpected initial fuse or origin for "+target+": "+f);
            return pair.getKey();
        }
        throw new IllegalStateException("Missing new powered fuse at "+target);
    }
    private static JsonArray charges(Scene scene){
        var a=new JsonArray();
        scene.charges.forEach((id,f)->{
            var j=new JsonObject();j.addProperty("id",id.toString());j.addProperty("fuse",f.ticks);
            j.addProperty("x",f.x);j.addProperty("z",f.z);a.add(j);
        });
        return a;
    }
    private void record(State s,Scene local,JsonObject b){
        var j=new JsonObject();
        j.addProperty("tick",tick);j.addProperty("power_tick",powerTick);j.addProperty("instant_tick",instantTick);
        j.addProperty("clear_tick",clearTick);j.addProperty("resistance",s.resistance);
        j.addProperty("server_mask",s.scene.mask);j.addProperty("client_mask",local.mask);j.addProperty("ledger_mask",ledger());
        j.addProperty("slot",s.scene.slot);j.addProperty("client_slot",local.slot);
        j.addProperty("server_drops",s.scene.drops);j.addProperty("client_drops",local.drops);
        j.add("server_charges",charges(s.scene));j.add("client_charges",charges(local));
        j.addProperty("places",b.get("places").getAsInt());j.addProperty("breaks",b.get("breaks").getAsInt());
        j.addProperty("instant_placements",b.get("powered_tnt_placements").getAsInt());
        j.add("tnt",b.getAsJsonObject("tnt").deepCopy());checks.add(stage,j);
    }
    @Override void advance(MinecraftClient c,State s){
        if(c.currentScreen!=null)return;
        var remote=s.scene;var local=Scene.read(c.player);
        if(!c.player.isCreative())throw new IllegalStateException("Client left Creative");
        if(sent<LOAD.size()){
            if(sent==0&&(s.resistance!=0||remote.mask!=0||local.mask!=0||!remote.charges.isEmpty()||!local.charges.isEmpty()))
                throw new IllegalStateException("Unexpected existing TNT or protection");
            command(c,LOAD.get(sent++));return;
        }
        if(powerTick>=0&&clearTick<0&&tick-powerTick>150)throw new IllegalStateException("Powered fuses did not clear in time");
        if(!remote.equipped||!local.equipped||!blocks.itemKeyReady(c)||remote.slot!=local.slot||
                s.resistance!=(stage.equals("finish")?0:1))return;
        var b=blocks.evidence(c);var t=b.getAsJsonObject("tnt");
        int mask=lastMask(),active=switch(stage){case "adjacent","place"->1;case "primed","detached","burning"->2;default->0;};
        if(remote.mask!=mask||local.mask!=mask||ledger()!=mask||remote.drops!=0||local.drops!=0||
                remote.charges.size()!=active||!remote.charges.keySet().equals(local.charges.keySet())||
                t.get("active").getAsInt()!=active||t.get("paused_fuses").getAsInt()!=0)return;
        if(active>0&&adjacent!=null&&!remote.charges.containsKey(adjacent)||
                active==2&&instant!=null&&!remote.charges.containsKey(instant))
            throw new IllegalStateException("Powered TNT changed identity");
        switch(stage){
            case "start"->{
                if(remote.slot!=0)return;
                use(c,Vec3d.ofBottomCenter(FIRST),true);next("before");
            }
            case "before"->{
                if(remote.slot!=0||elapsed()<3||!image("before"))return;
                record(s,local,b);key(c,'2');next("power");
            }
            case "power"->{
                if(remote.slot!=1)return;
                powerTick=tick;use(c,Vec3d.ofBottomCenter(POWER),true);next("adjacent");
            }
            case "adjacent"->{
                if(remote.slot!=1)return;
                adjacent=identify(remote,FIRST,null);record(s,local,b);key(c,'1');next("place");
            }
            case "place"->{
                if(remote.slot!=0)return;
                instantTick=tick;use(c,Vec3d.ofBottomCenter(SECOND),true);next("primed");
            }
            case "primed"->{
                if(instant==null)instant=identify(remote,SECOND,adjacent);
                if(!image("primed"))return;
                record(s,local,b);
                // Remove the source while both fuses are alive. They must
                // continue naturally, and the source cannot drop as loot.
                aim(c,Vec3d.ofCenter(POWER),false);blocks.event(c,event(7,0));blocks.event(c,event(8,0));next("detached");
            }
            case "detached"->{record(s,local,b);next("burning");}
            case "burning"->{
                if(tick-instantTick<23)return;
                if(burningView==null)burningView=view();
                if(image("burning"))next("blast");
            }
            case "blast"->{
                if(t.get("explosions").getAsInt()!=2)return;
                clearTick=tick;command(c,RESISTANCE+"0");next("finish");
            }
            case "finish"->{
                if(tick-clearTick<26||!image("clear"))return;
                record(s,local,b);pass(c);
            }
            default->throw new IllegalStateException("Unexpected powered TNT stage");
        }
    }
    private int lastMask(){
        return switch(stage){case "before","power"->1;case "adjacent","place","primed"->2;default->0;};
    }
    @Override boolean acceptsImage(String name,JsonObject meta){
        if(meta.get("selected_slot").getAsInt()!=0||meta.get("dropped_item_render_count").getAsInt()!=0||
                meta.get("projectile_render_count").getAsInt()!=0||meta.get("blast_particles").getAsInt()!=0)return false;
        int count=meta.get("tnt_render_count").getAsInt(),cells=meta.get("rendered_world_blocks").getAsInt();
        if(name.equals("clear"))return count==0&&cells==0&&meta.get("no_world_pixels").getAsBoolean();
        boolean burning=name.equals("burning");
        if(cells!=(burning?0:1))return false;
        if(name.equals("before"))return count==0;
        if(!burning&&!name.equals("primed")||count!=2||meta.get("smoke_particles").getAsInt()<=0)return false;
        if(burning&&meta.get("effect_particles").getAsInt()!=meta.get("smoke_particles").getAsInt())return false;
        var ids=new HashSet<UUID>();
        for(var elem:meta.getAsJsonArray("tnt")){
            var t=elem.getAsJsonObject();if(t.get("fuse").getAsInt()<=0)return false;
            if(burning&&(t.get("y").getAsDouble()>64.03||t.get("fuse").getAsInt()<=10))return false;
            ids.add(UUID.fromString(t.get("id").getAsString()));
        }
        return ids.equals(Set.of(adjacent,instant));
    }
    // Smoke is initially inside the TNT. Require depth-qualified pixels
    // above both settled, uninflated models, with no other geometry.
    @Override boolean acceptsPixels(String name,HudReadback.Completed frame){
        return !name.equals("burning")||plume(frame,8)>=8;
    }
    private int plume(HudReadback.Completed frame,int limit){
        var lens=burningView;if(lens==null)return 0;
        int w=frame.width(),h=frame.height(),plane=HudPixels.byteSize(w,h),count=0;
        byte[] pixels=frame.layersBottomUp();
        var raw=java.nio.ByteBuffer.wrap(pixels).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        double focal=h/(2*Math.tan(lens.verticalFovRadians()/2));
        for(int y=h-1;y>=0;y--){
            double dy=lens.forward().y+lens.up().y*(y+.5-h*.5)/focal;
            for(int x=0;x<w;x++){
                int offset=4*(y*w+x);
                if((pixels[plane+offset+3]&255)<=8)continue;
                float d=raw.getFloat(2*plane+offset);
                if(d>0&&d<1&&lens.origin().y+dy*.05*512/(512-d*(512-.05))>65.08&&++count>=limit)return count;
            }
        }
        return count;
    }
    @Override void measure(String name,HudReadback.Completed frame,JsonObject image){
        if(name.equals("burning"))image.addProperty("smoke_pixels",plume(frame,Integer.MAX_VALUE));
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
