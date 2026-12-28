package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayBlocksPalette;
import net.minecraft.block.BlockRenderType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.fluid.Fluids;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.state.property.Properties;
import net.minecraft.util.DyeColor;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Set;

/** Compare the same white concrete face before, through and after a Survival
 * glass placement. Two blue panes then join across a clear part of the view. */
final class GameplayGlazingFixture extends GameplayScenarioFixture<GameplayGlazingFixture.State> {
    private static final BlockPos BACK=new BlockPos(3,64,0),FRONT=BACK.west(),NEIGHBOR=FRONT.north();
    private static final String AIR="minecraft:air",WHITE="minecraft:white_concrete",RED="minecraft:red_stained_glass";
    private static final List<String> COMMANDS=List.of("gamemode survival","weather clear",
            "item replace entity @s hotbar.0 with minecraft:white_concrete",
            "item replace entity @s hotbar.1 with minecraft:red_stained_glass",
            "item replace entity @s hotbar.2 with minecraft:blue_stained_glass_pane 2");
    private static String pane(boolean east,boolean north,boolean south){
        return "minecraft:blue_stained_glass_pane[east="+east+",north="+north+",south="+south+",waterlogged=false,west=false]";
    }
    record Scene(int slot,int concrete,int glass,int panes,String backing,String front,String neighbor){
        static Scene read(PlayerEntity p){
            var inv=p.getInventory();var world=p.getWorld();
            return new Scene(inv.selectedSlot,inv.count(Items.WHITE_CONCRETE),inv.count(Items.RED_STAINED_GLASS),
                    inv.count(Items.BLUE_STAINED_GLASS_PANE),GameplayBlocks.stateName(world.getBlockState(BACK)),
                    GameplayBlocks.stateName(world.getBlockState(FRONT)),GameplayBlocks.stateName(world.getBlockState(NEIGHBOR)));
        }
        JsonObject json(){
            var j=new JsonObject();j.addProperty("slot",slot);j.addProperty("concrete",concrete);
            j.addProperty("glass",glass);j.addProperty("panes",panes);j.addProperty("backing",backing);
            j.addProperty("front",front);j.addProperty("neighbor",neighbor);return j;
        }
    }
    record State(String mode,Scene scene){}
    private int sent;
    GameplayGlazingFixture(Setup setup){super(setup);}
    @Override void begin(MinecraftClient c){
        if(!blocks.ownedBlocks().isEmpty())throw new IllegalStateException("Occupied glazing capture");
        for(var p:List.of(BACK,FRONT,NEIGHBOR))if(movement.surface().heightAt(p.getX()+.5,p.getZ()+.5)!=64)
            throw new IllegalStateException("Flat glazing capture required");
        int colors=0,dry=0,wet=0;
        for(var color:DyeColor.values()){
            String glass="minecraft:"+color.asString()+"_stained_glass";
            verifyMaterial(glass,false);colors++;
            var states=verifyMaterial(glass+"_pane",true);
            wet+=states.wet;dry+=states.dry;
        }
        verifyMaterial("minecraft:tinted_glass",false);
        if(colors!=16||wet!=256||dry!=256)throw new IllegalStateException("Incomplete glazing registry");
        checks.addProperty("glass_colors",colors);checks.addProperty("pane_colors",colors);
        checks.addProperty("dry_pane_states",dry);checks.addProperty("wet_pane_states",wet);checks.addProperty("tinted_glass",true);
    }
    private record Counts(int dry,int wet){}
    // Yarn 1.21.1+build.3 RenderLayers maps these models to the same
    // translucent layer in method_23685 (2442..2835).
    private static Counts verifyMaterial(String id,boolean pane){
        var block=Registries.BLOCK.get(Identifier.of(id));
        if(!Registries.BLOCK.getId(block).toString().equals(id)||!(block.asItem() instanceof BlockItem item)||
                item.getBlock()!=block||!GameplayBlocksPalette.supportsBlock(id))
            throw new IllegalStateException("Missing glazing material "+id);
        int dry=0,wet=0;
        for(var state:block.getStateManager().getStates()){
            String name=GameplayBlocks.stateName(state);
            if(!GameplayBlocksPalette.supportsState(name)||state.getRenderType()!=BlockRenderType.MODEL||
                    RenderLayers.getBlockLayer(state)!=RenderLayer.getTranslucent())
                throw new IllegalStateException("Unsupported translucent model "+name);
            if(pane&&state.get(Properties.WATERLOGGED)){
                if(!state.getFluidState().isOf(Fluids.WATER)||!state.getFluidState().isStill())
                    throw new IllegalStateException("Missing still water in "+name);
                wet++;
            }else{
                if(!state.getFluidState().isEmpty())throw new IllegalStateException("Unexpected fluid in "+name);
                dry++;
            }
        }
        if(dry!=(pane?16:1)||wet!=(pane?16:0))throw new IllegalStateException("Unexpected glazing states "+id);
        return new Counts(dry,wet);
    }
    @Override State read(ServerPlayerEntity p){return new State(p.interactionManager.getGameMode().getName(),Scene.read(p));}
    @Override String detail(MinecraftClient c){return "client="+Scene.read(c.player)+" owned="+blocks.ownedBlocks();}
    @Override Vec3d look(MinecraftClient c){
        // The pane view aims at the south arm of the northern pane, clear of
        // the centre post and concrete. The other views share one camera.
        return (stage.equals("blue")?new Vec3d(2.4375,64.5,-.25):new Vec3d(3,64.36,.5)).subtract(c.player.getEyePos());
    }
    @Override void inputTick(MinecraftClient c){
        if(stage.equals("break"))aim(c,Vec3d.ofCenter(FRONT),false);
    }
    private void record(String name,State s,Scene local){
        var j=s.scene.json();j.add("client",local.json());j.addProperty("mode",s.mode);
        j.addProperty("tick",tick);j.addProperty("owned",blocks.ownedCount());checks.add(name,j);
    }
    @Override void advance(MinecraftClient c,State s){
        var b=s.scene;var local=Scene.read(c.player);
        if(c.currentScreen!=null||!b.equals(local))return;
        if(stage.equals("start")&&sent<COMMANDS.size()){command(c,COMMANDS.get(sent++));return;}
        if(!s.mode.equals("survival")||c.player.isCreative())return;
        var owned=blocks.ownedBlocks();
        switch(stage){
            case "start" -> {
                if(!owned.isEmpty()||!b.equals(new Scene(0,1,1,2,AIR,AIR,AIR))||!c.player.getMainHandStack().isOf(Items.WHITE_CONCRETE))return;
                record("supplied",s,local);use(c,Vec3d.ofBottomCenter(BACK),true);next("backing");
            }
            case "backing" -> {
                if(!owned.equals(Set.of(BACK))||!b.equals(new Scene(0,0,1,2,WHITE,AIR,AIR))||elapsed()<5||!image(stage))return;
                record(stage,s,local);key(c,'2');next("place");
            }
            case "place" -> {
                if(b.slot!=1||!c.player.getMainHandStack().isOf(Items.RED_STAINED_GLASS))return;
                use(c,Vec3d.ofBottomCenter(FRONT),true);next("red");
            }
            case "red" -> {
                if(!owned.equals(Set.of(BACK,FRONT))||!b.equals(new Scene(1,0,0,2,WHITE,RED,AIR))||
                        !c.player.getMainHandStack().isEmpty()||elapsed()<5||!image(stage))return;
                record(stage,s,local);aim(c,Vec3d.ofCenter(FRONT),false);blocks.event(c,event(7,0));next("break");
            }
            case "break" -> {blocks.event(c,event(8,0));next("restored");}
            case "restored" -> {
                if(!owned.equals(Set.of(BACK))||!b.equals(new Scene(1,0,0,2,WHITE,AIR,AIR))||elapsed()<5||!image(stage))return;
                record(stage,s,local);key(c,'3');next("pane");
            }
            case "pane" -> {
                if(b.slot!=2||!c.player.getMainHandStack().isOf(Items.BLUE_STAINED_GLASS_PANE))return;
                use(c,Vec3d.ofBottomCenter(NEIGHBOR),true);next("single");
            }
            case "single" -> {
                if(!owned.equals(Set.of(BACK,NEIGHBOR))||!b.equals(new Scene(2,0,0,1,WHITE,AIR,pane(false,false,false))))return;
                record(stage,s,local);use(c,Vec3d.ofBottomCenter(FRONT),true);next("blue");
            }
            case "blue" -> {
                if(!owned.equals(Set.of(BACK,FRONT,NEIGHBOR))||
                        !b.equals(new Scene(2,0,0,0,WHITE,pane(true,true,false),pane(false,false,true)))||
                        elapsed()<5||!image(stage))return;
                record(stage,s,local);pass(c);
            }
            default -> throw new IllegalStateException("Unknown glazing stage");
        }
    }

    // Worker-only copies of the small centre patch. Readback buffers may be
    // recycled after measurement, so never keep a reference to the frame.
    private record Pixel(int r,int g,int b,float depth){}
    private Pixel[] backing;
    @Override void measure(String name,HudReadback.Completed frame,JsonObject image){
        var layers=frame.layersBottomUp();var raw=ByteBuffer.wrap(layers).order(ByteOrder.LITTLE_ENDIAN);
        int w=frame.width(),h=frame.height(),plane=HudPixels.byteSize(w,h),visible=0;
        int radius=h/36,side=radius*2,area=side*side,matched=0,redAlpha=0;
        boolean baseline=name.equals("backing"),red=name.equals("red"),blue=name.equals("blue");
        if(baseline)backing=new Pixel[area];
        if(backing==null||backing.length!=area||image.getAsJsonObject("metadata").get("rendered_world_blocks").getAsInt()!=(blue?3:red?2:1))
            throw new IllegalStateException("Unexpected glazing frame "+name);
        for(int i=0;i<plane;i+=4){
            float d=raw.getFloat(2*plane+i);
            if(!Float.isFinite(d)||d<0||d>1)throw new IllegalStateException("Invalid glazing depth");
            int at=plane+i,a=layers[at+3]&255;
            if(a<=8||d<=0||d>=1)continue;
            visible++;
            int x=i/4%w-w/2,y=i/4/w-h/2;
            int r=layers[at]&255,g=layers[at+1]&255,b=layers[at+2]&255;
            // At 70 degrees the right patch hits the red face near z=.8
            // and misses the narrower concrete projection behind it.
            // With near=.05 and far=512 the front face projects at .979
            // and the pane at .982. Reject depth from the floor beyond.
            int dx=x-h/7,dy=y+h/16;
            if(red&&dx>=-radius&&dx<radius&&dy>=-radius&&dy<radius&&Math.abs(d-.979)<.002&&
                    a<245&&r>=6&&r>g*1.25&&r>b*1.25)redAlpha++;
            if(x< -radius||x>=radius||y< -radius||y>=radius)continue;
            int index=(y+radius)*side+x+radius;
            if(blue){
                if(Math.abs(d-.982)<.002&&a<245&&b>=6&&b>r*1.25&&b>g*1.25)matched++;
            }else if(baseline){
                if(Math.abs(d-.985)<.002&&a>=245&&g>18&&Math.abs(r-g)<g*.25&&Math.abs(b-g)<g*.25){
                    backing[index]=new Pixel(r,g,b,d);matched++;
                }
            }else{
                var p=backing[index];if(p==null||a<245)continue;
                if(red){
                    // Opaque backing remains visible through a nearer red
                    // surface, with a measurable shift relative to white.
                    if(d<p.depth-.001&&r>g+4&&r>b+4&&p.g-g>4&&g>p.g*.2&&r-g>p.r-p.g+5)matched++;
                }else if(Math.abs(d-p.depth)<.00001&&Math.abs(r-p.r)<=12&&Math.abs(g-p.g)<=12&&Math.abs(b-p.b)<=12)matched++;
            }
        }
        if(visible<100||area<100||matched*2<area||red&&redAlpha*2<area)
            throw new IllegalStateException("Glazing pixels differ at "+name+" matched="+matched+" redAlpha="+redAlpha+" area="+area);
        image.addProperty("world_with_depth_pixels",visible);image.addProperty("depth_finite_unit_range",true);
        image.addProperty("roi_pixels",area);
        image.addProperty(baseline?"white_pixels":red?"red_tint_pixels":blue?"blue_alpha_pixels":"restored_pixels",matched);
        if(red)image.addProperty("red_alpha_pixels",redAlpha);
    }
}
