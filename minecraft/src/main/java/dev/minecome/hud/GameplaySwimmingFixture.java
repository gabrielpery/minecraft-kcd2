package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import net.minecraft.block.Blocks;
import net.minecraft.block.SlabBlock;
import net.minecraft.block.enums.SlabType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.List;

/** Two adjacent waterlogged slabs feed a two-wide waterfall. A low backstop
 * keeps the upstream and downstream portions inside this disposable capture.
 * Input is sent through the same movement keys, bucket hook and HUD as Play. */
final class GameplaySwimmingFixture extends GameplayScenarioFixture<GameplaySwimmingFixture.State> {
    private static final int SHIFT=0x10,SPRINT=0x11,SPACE=0x20;
    private static final List<String> COMMANDS=List.of("gamemode survival","weather clear","gamerule randomTickSpeed 0",
            "item replace entity @s hotbar.0 with minecraft:stone 4",
            "item replace entity @s hotbar.1 with minecraft:stone_slab 2",
            "item replace entity @s hotbar.2 with minecraft:water_bucket",
            "item replace entity @s hotbar.3 with minecraft:water_bucket");
    private static final List<BlockPos> FLOOR=List.of(new BlockPos(-2,64,0),new BlockPos(-2,64,-1),
            new BlockPos(2,64,0),new BlockPos(2,64,-1));
    private static final List<BlockPos> SOURCES=List.of(FLOOR.get(2).up(),FLOOR.get(3).up());

    record Pool(int stones,int slabs,int wet,int falls){
        static Pool read(World world){
            int stones=0,slabs=0,wet=0,falls=0;
            for(var p:FLOOR)if(world.getBlockState(p).isOf(Blocks.STONE))stones++;
            for(var p:SOURCES){
                var b=world.getBlockState(p);
                if(b.isOf(Blocks.STONE_SLAB)&&b.get(SlabBlock.TYPE)==SlabType.BOTTOM){
                    slabs++;if(b.get(SlabBlock.WATERLOGGED)&&b.getFluidState().isStill())wet++;
                }
                if(world.getBlockState(p.west()).isOf(Blocks.WATER)&&world.getBlockState(p.west().down()).isOf(Blocks.WATER))falls++;
            }
            return new Pool(stones,slabs,wet,falls);
        }
    }
    record Body(double x,double y,double z,float eye,int air,int maxAir,boolean water,boolean submerged,
                boolean swimming,float health,int slot,int stones,int slabs,int full,int empty){
        static Body read(PlayerEntity p){
            var inv=p.getInventory();
            return new Body(p.getX(),p.getY(),p.getZ(),(float)(p.getEyeY()-p.getY()),p.getAir(),p.getMaxAir(),
                    p.isTouchingWater(),p.isSubmergedInWater(),p.isSwimming(),p.getHealth(),inv.selectedSlot,
                    inv.count(Items.STONE),inv.count(Items.STONE_SLAB),inv.count(Items.WATER_BUCKET),inv.count(Items.BUCKET));
        }
        JsonObject json(){
            var j=new JsonObject();j.addProperty("x",x);j.addProperty("y",y);j.addProperty("z",z);
            j.addProperty("eye",eye);j.addProperty("air",air);j.addProperty("max_air",maxAir);
            j.addProperty("touching_water",water);j.addProperty("submerged",submerged);
            j.addProperty("swimming",swimming);j.addProperty("health",health);
            j.addProperty("stones",stones);j.addProperty("slabs",slabs);j.addProperty("water_buckets",full);
            j.addProperty("empty_buckets",empty);return j;
        }
        boolean agrees(Body b){
            return slot==b.slot&&stones==b.stones&&slabs==b.slabs&&full==b.full&&empty==b.empty;
        }
    }
    record State(String mode,Body body,Pool pool){}
    private int sent,placed,selected=-1,minAir=Integer.MAX_VALUE;
    private boolean serverSwam,clientSwam;
    private double baseY,peakY;
    GameplaySwimmingFixture(Setup setup){super(setup);}
    @Override void begin(MinecraftClient c){
        for(var p:FLOOR)if(movement.surface().heightAt(p.getX()+.5,p.getZ()+.5)!=64)
            throw new IllegalStateException("Flat swimming capture required");
        if(!blocks.ownedBlocks().isEmpty())throw new IllegalStateException("Occupied pool");
    }
    @Override State read(ServerPlayerEntity p){
        return new State(p.interactionManager.getGameMode().getName(),Body.read(p),Pool.read(p.getWorld()));
    }
    @Override String detail(MinecraftClient c){return "placed="+placed+" client="+Body.read(c.player)+" pool="+Pool.read(c.world);}
    @Override Vec3d look(MinecraftClient c){return new Vec3d(1,-.24,0);}
    @Override void measure(String name,HudReadback.Completed frame,JsonObject image){
        // The standard Survival HUD with ten hearts and no mount has its
        // air row immediately above hunger on the right of the hotbar.
        var raw=frame.layersBottomUp();
        int scale=image.getAsJsonObject("metadata").get("gui_scale").getAsInt();
        int width=frame.width(),blue=0;
        for(int y=40*scale;y<50*scale;y++)for(int x=width/2+10*scale;x<width/2+92*scale;x++){
            int i=(y*width+x)*4,r=raw[i]&255,g=raw[i+1]&255,b=raw[i+2]&255;
            if((raw[i+3]&255)>220&&b>150&&b-g>15&&b-r>75)blue++;
        }
        image.addProperty("bubble_pixels",blue);
    }
    private void record(MinecraftClient c,String name,State state){
        var j=state.body().json();j.add("client",Body.read(c.player).json());
        j.addProperty("tick",tick);j.addProperty("wet_slabs",state.pool().wet);j.addProperty("falls",state.pool().falls);
        j.addProperty("owned",blocks.ownedBlocks().size());checks.add(name,j);
    }
    private boolean select(MinecraftClient c,Body b,int slot){
        if(b.slot==slot&&c.player.getInventory().selectedSlot==slot)return true;
        if(selected!=slot){key(c,'1'+slot);selected=slot;}
        return false;
    }
    private void install(MinecraftClient c,State state){
        var b=state.body;var p=state.pool;
        if(p.stones!=Math.min(placed,4)||p.slabs!=Math.clamp(placed-4,0,2)||p.wet!=Math.max(0,placed-6)||
                b.stones!=4-p.stones||b.slabs!=2-p.slabs||b.full!=2-p.wet||b.empty!=p.wet)return;
        if(placed==8){next("spread");return;}
        int slot=placed<4?0:placed<6?1:placed-4;
        if(!select(c,b,slot))return;
        var point=placed<4?Vec3d.ofBottomCenter(FLOOR.get(placed)):
                Vec3d.ofBottomCenter(SOURCES.get(placed%2)).add(0,placed>=6?.5:0,0);
        use(c,point,placed<4);placed++;next("build");
    }
    @Override void advance(MinecraftClient c,State state){
        var b=state.body;var local=Body.read(c.player);
        if(c.currentScreen!=null||!b.agrees(local)||!state.pool.equals(Pool.read(c.world)))return;
        if(!stage.equals("start")&&!state.mode.equals("survival"))throw new IllegalStateException("Expected Survival");
        if(b.air<80||b.health<19||Math.abs(b.x)>3.6||Math.abs(b.z)>3.6)
            throw new IllegalStateException("Player outside swim check "+b);
        if(b.swimming&&b.submerged&&Math.abs(b.eye-.4)<.001){
            if(!serverSwam)record(c,"swim",state);serverSwam=true;
        }
        if(local.swimming&&local.submerged&&Math.abs(local.eye-.4)<.001)clientSwam=true;
        minAir=Math.min(minAir,b.air);
        switch(stage){
            case "start" -> {
                if(sent<COMMANDS.size()){command(c,COMMANDS.get(sent++));return;}
                if(!state.mode.equals("survival")||b.stones!=4||b.slabs!=2||b.full!=2||b.empty!=0)return;
                record(c,"supplied",state);next("build");
            }
            case "build" -> install(c,state);
            case "spread" -> {
                if(state.pool.falls!=2||elapsed()<22||!image("waterfall"))return;
                record(c,"before",state);hold(c,'W',SPRINT);next("enter");
            }
            case "enter" -> {
                if(!b.submerged||!local.submerged||b.x<1.05)return;
                record(c,"entered",state);hold(c,'W');next("breath");
            }
            case "breath" -> {
                if(b.air>b.maxAir-40||!b.submerged||!local.submerged||!image("submerged"))return;
                record(c,"underwater",state);baseY=b.y;peakY=b.y;
                // Release forward so the stroke surfaces in the falling
                // column instead of climbing out onto the supplying slab.
                hold(c,SPACE);next("up");
            }
            case "up" -> {
                peakY=Math.max(peakY,b.y);
                if(peakY-baseY<.33||b.submerged||local.submerged)return;
                record(c,"raised",state);hold(c,SHIFT);next("down");
            }
            case "down" -> {
                if(peakY-b.y<.28||!b.submerged||!local.submerged)return;
                record(c,"descended",state);hold(c,'S');next("back");
            }
            case "back" -> {
                if(b.x>.62||b.submerged||local.submerged)return;
                hold(c);record(c,"outside",state);next("air");
            }
            case "air" -> {
                if(b.air!=b.maxAir||local.air!=local.maxAir||elapsed()<15||!image("recovered"))return;
                record(c,"recovered",state);
                checks.addProperty("minimum_air",minAir);checks.addProperty("vertical_rise",peakY-baseY);
                checks.addProperty("client_swam",clientSwam);checks.addProperty("server_swam",serverSwam);
                if(!clientSwam||!serverSwam)throw new IllegalStateException("No paired sprint swim");
                pass(c);
            }
            default -> throw new IllegalStateException("Invalid stage");
        }
    }
}
