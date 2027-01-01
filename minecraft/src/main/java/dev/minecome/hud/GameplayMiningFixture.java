package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.terrain.GroundPatch;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;

/** Interrupt a real fist strike, then harvest the same stone with a pickaxe. */
final class GameplayMiningFixture extends GameplayScenarioFixture<GameplayMiningFixture.State> {
    private static final BlockPos STONE=new BlockPos(2,64,0);
    private static final Vec3d TARGET=Vec3d.ofCenter(STONE);
    private static final List<String> SUPPLY=List.of("gamemode survival",
            "item replace entity @s hotbar.0 with minecraft:stone",
            "item replace entity @s hotbar.1 with minecraft:iron_pickaxe",
            "item replace entity @s hotbar.2 with minecraft:diamond_sword");
    private int sent,fistTicks,resetAt=-1,serverHolds,swordPresses;
    private boolean pressing,earlySaved;
    private volatile boolean fist;
    private volatile GameplayWorldRenderer.View lens;
    private record Pixel(int offset,double depth,int light){}
    private final List<Pixel> face=new ArrayList<>();
    private BitSet earlyChanges;

    record Scene(boolean stone,int slot,int stock,int damage,int cobble,boolean empty){
        static Scene read(PlayerEntity p){
            var inv=p.getInventory();var tool=inv.getStack(1);var block=p.getWorld().getBlockState(STONE);
            if(!block.isAir()&&!block.isOf(Blocks.STONE))throw new IllegalStateException("Unexpected mining cell");
            return new Scene(block.isOf(Blocks.STONE),inv.selectedSlot,inv.count(Items.STONE),
                    tool.isOf(Items.IRON_PICKAXE)&&!tool.hasEnchantments()?tool.getDamage():-1,
                    inv.count(Items.COBBLESTONE),p.getMainHandStack().isEmpty());
        }
    }
    record State(Scene scene,boolean survival,int mined,int drops,int pickedUp,int holds,int swordDamage){}
    GameplayMiningFixture(Setup setup){super(setup);}
    @Override void begin(MinecraftClient c){
        if(!setup.save().newlyCreated()||!blocks.ownedBlocks().isEmpty()||
                !(movement.surface() instanceof GroundPatch patch)||!patch.wide()||
                !patch.sourceKind().equals("standalone_fixture")||!patch.containsFeet(TARGET.x,TARGET.z,.5)||
                patch.heightAt(TARGET.x,TARGET.z)!=STONE.getY())throw new IllegalStateException("Expected fresh standalone stone ground");
    }
    @Override State read(ServerPlayerEntity p){
        var v=Scene.read(p);var stats=p.getStatHandler();int drops=0;
        boolean survival=p.interactionManager.getGameMode()==GameMode.SURVIVAL;
        if(fist){
            if(!survival||!v.stone||!v.empty||v.slot!=0||v.damage!=0)throw new IllegalStateException("Fist strike changed server state");
            serverHolds++;
        }
        for(var e:p.getServerWorld().getEntitiesByClass(ItemEntity.class,new Box(STONE).expand(8),
                item->!item.isRemoved()&&item.getStack().isOf(Items.COBBLESTONE)))drops+=e.getStack().getCount();
        var sword=p.getInventory().getStack(2);
        return new State(v,survival,stats.getStat(Stats.MINED,Blocks.STONE),drops,
                stats.getStat(Stats.PICKED_UP,Items.COBBLESTONE),serverHolds,sword.isOf(Items.DIAMOND_SWORD)?sword.getDamage():-1);
    }
    @Override Vec3d look(MinecraftClient c){return TARGET.subtract(c.player.getEyePos());}
    @Override GameplayBlocks.Aim renderAim(){
        var view=view();if(view==null)return null;
        return new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),view.origin(),view.forward(),4.5,true,-1,false);
    }
    private void press(MinecraftClient c,boolean partial){
        blocks.aim(renderAim());fist=partial;pressing=true;
        blocks.event(c,event(7,0));next(partial?"fist":"harvested");
    }
    private void release(MinecraftClient c){
        fist=false;pressing=false;blocks.event(c,event(8,0));
    }
    @Override void inputTick(MinecraftClient c){
        if(!pressing||!blocks.hasPendingAction()||c.world.getBlockState(STONE).isAir())return;
        blocks.aim(renderAim());
        if(!fist||!c.interactionManager.isBreakingBlock())return;
        if(!c.player.getMainHandStack().isEmpty()||++fistTicks>=138){
            release(c);throw new IllegalStateException("Missing staged fist frames before the final strike");
        }
        // advance() is intentionally gated while the production controller
        // owns a pending action. The actual renderer chooses both stages.
        if(!earlySaved)earlySaved=image("early");
        if(earlySaved&&image("late")){release(c);next("reset");}
    }
    private void mark(MinecraftClient c,State s){
        var v=s.scene;var j=new JsonObject();
        j.addProperty("tick",tick);j.addProperty("survival",s.survival);j.addProperty("stone",v.stone);
        j.addProperty("slot",v.slot);j.addProperty("stock",v.stock);j.addProperty("empty_hand",v.empty);
        j.addProperty("owned",blocks.ownedCount());j.addProperty("damage",v.damage);j.addProperty("mined",s.mined);
        j.addProperty("inventory",v.cobble);j.addProperty("drops",s.drops);j.addProperty("picked_up",s.pickedUp);
        j.addProperty("fist_ticks",fistTicks);j.addProperty("server_holds",s.holds);
        j.addProperty("sword_presses",swordPresses);j.addProperty("sword_damage",s.swordDamage);
        j.addProperty("result",blocks.evidence(c).get("last_result").getAsString());checks.add(stage,j);
    }
    @Override void advance(MinecraftClient c,State s){
        if(pressing){
            release(c);
            if(stage.equals("fist"))throw new IllegalStateException("Fist action ended before deliberate release");
        }
        if(sent<SUPPLY.size()){command(c,SUPPLY.get(sent++));return;}
        var v=s.scene;
        if(!s.survival||c.currentScreen!=null||c.interactionManager.getCurrentGameMode()!=GameMode.SURVIVAL||
                !v.equals(Scene.read(c.player))||!blocks.itemKeyReady(c)||elapsed()<3||v.damage<0)return;
        if(v.stone?!blocks.ownedBlocks().equals(Set.of(STONE)):!blocks.ownedBlocks().isEmpty())return;
        switch(stage){
            case "start"->{
                if(v.stone||v.stock!=1||v.damage!=0||v.slot!=0||s.mined!=0||s.drops+v.cobble!=0)return;
                mark(c,s);use(c,Vec3d.ofBottomCenter(STONE),true);next("intact");
            }
            case "intact","reset"->{
                if(!v.stone||v.slot!=0||!v.empty||v.stock!=0||v.damage!=0||s.mined!=0||s.drops+v.cobble!=0||
                        c.interactionManager.isBreakingBlock())return;
                if(stage.equals("reset")){
                    if(resetAt<0)resetAt=tick;
                    if(tick-resetAt<5)return;
                    if(!blocks.evidence(c).get("last_result").getAsString().equals("cancelled_partial_break"))
                        throw new IllegalStateException("Missing real cancelled break");
                }
                if(lens==null)lens=view();
                if(!image(stage))return;
                mark(c,s);
                if(stage.equals("intact"))press(c,true);
                else{key(c,'3');next("sword");}
            }
            case "sword","obstructed","movingEye","swordDone"->{
                if(!v.stone||v.slot!=2||s.mined!=0||v.damage!=0||s.drops+v.cobble!=0||
                        s.swordDamage!=0||!c.player.getMainHandStack().isOf(Items.DIAMOND_SWORD)||
                        c.player.getMainHandStack().getDamage()!=0||c.interactionManager.isBreakingBlock()||
                        c.player.handSwinging||c.attackCooldown>0)return;
                if((stage.equals("movingEye")||stage.equals("swordDone"))&&
                        !blocks.evidence(c).get("last_result").getAsString().equals("air_swing"))
                    throw new IllegalStateException("A blocked or displaced sword swing became a block action");
                if(stage.equals("swordDone")){
                    if(swordPresses!=3)throw new IllegalStateException("Missing sword press");
                    key(c,'2');next("pick");return;
                }
                boolean obstructed=stage.equals("obstructed");
                boolean displaced=stage.equals("movingEye");
                if(obstructed&&!blocks.evidence(c).get("last_result").getAsString().equals("cancelled_before_dispatch"))
                    throw new IllegalStateException("Quick release started a mine");
                var ray=renderAim();
                if(ray==null)return;
                // View samples aim at the same stone. First obstruct the
                // third-person camera, then lag the eye behind a moving player.
                if(obstructed)ray=new GameplayBlocks.Aim(ray.capturedUtcMs(),ray.observedAtNanos(),
                        ray.origin(),ray.direction(),ray.range(),true,-1,false,TARGET);
                if(displaced)ray=new GameplayBlocks.Aim(ray.capturedUtcMs(),ray.observedAtNanos(),
                        ray.origin().subtract(ray.direction().multiply(.40)),ray.direction(),ray.range(),true,-1,false);
                blocks.aim(ray);
                blocks.event(c,event(7,0));
                if(!c.player.handSwinging||c.player.preferredHand!=net.minecraft.util.Hand.MAIN_HAND||
                        blocks.hasPendingAction()==(obstructed||displaced))
                    throw new IllegalStateException("Incorrect sword press at "+stage+": "+blocks.evidence(c).get("last_result"));
                blocks.event(c,event(8,0));swordPresses++;
                if(blocks.hasPendingAction()||c.interactionManager.isBreakingBlock())
                    throw new IllegalStateException("Released sword press survived into the next input edge");
                next(displaced?"swordDone":obstructed?"movingEye":"obstructed");
            }
            case "pick"->{
                if(v.stone&&v.slot==1&&v.damage==0&&c.player.getMainHandStack().isOf(Items.IRON_PICKAXE))press(c,false);
            }
            case "harvested"->{
                if(v.stone||v.slot!=1||v.damage!=1||s.mined!=1||s.drops+v.cobble!=1||s.pickedUp!=v.cobble)return;
                mark(c,s);pass(c);
            }
            default->throw new IllegalStateException("Unexpected mining phase "+stage);
        }
    }
    @Override boolean acceptsImage(String name,JsonObject metadata){
        if(!Objects.equals(view(),lens)||metadata.get("selected_slot").getAsInt()!=0||
                metadata.get("rendered_world_blocks").getAsInt()!=1||!metadata.get("world_block_outline").getAsBoolean())return false;
        int progress=metadata.get("mining_stage").getAsInt();
        int chips=metadata.get("block_particles").getAsInt();
        return switch(name){
            case "intact","reset"->progress==-1&&!pressing&&chips==0;
            case "early"->fist&&chips>0&&progress>=1&&progress<=3;
            case "late"->fist&&chips>0&&progress>=6&&progress<=8;
            default->false;
        };
    }
    @Override boolean acceptsPixels(String name,HudReadback.Completed frame){
        if(!name.equals("early")&&!name.equals("late"))return true;
        // Chip placement is random. Wait for a frame with at most 50
        // foreground samples before judging the outline. The original
        // image verifier still checks every gap on the accepted frame.
        int w=frame.width(),h=frame.height();
        byte[] pixels=frame.layersBottomUp();HudLayerPixels.require(pixels,w,h);
        var raw=ByteBuffer.wrap(pixels).order(ByteOrder.LITTLE_ENDIAN);
        return checkOutline(lens,pixels,raw,w,h,HudPixels.byteSize(w,h),null)<=50;
    }
    @Override String detail(MinecraftClient c){return "client="+Scene.read(c.player)+" held="+fistTicks+" early="+earlySaved;}

    /** Use only the interior of the west face. Ignore the selection lines,
     * moving fist, crosshair and fragments without the stone's actual depth. */
    @Override void measure(String name,HudReadback.Completed frame,JsonObject image){
        int w=frame.width(),h=frame.height(),plane=HudPixels.byteSize(w,h);
        byte[] pixels=frame.layersBottomUp();HudLayerPixels.require(pixels,w,h);
        var raw=ByteBuffer.wrap(pixels).order(ByteOrder.LITTLE_ENDIAN);
        if(name.equals("intact")){
            var camera=lens;var eye=camera.origin();var right=camera.forward().crossProduct(camera.up()).normalize();
            double focal=h/(2*Math.tan(camera.verticalFovRadians()/2));
            for(int y=h/4;y<3*h/4;y++)for(int x=w/3;x<2*w/3;x++){
                int offset=((h-1-y)*w+x)*4;
                if((pixels[offset+3]&255)>8||(pixels[plane+offset+3]&255)<240)continue;
                var ray=camera.forward().add(right.multiply((x+.5-w*.5)/focal)).add(camera.up().multiply((h*.5-y-.5)/focal));
                double depth=(STONE.getX()-eye.x)/ray.x;
                double fy=eye.y+depth*ray.y-STONE.getY(),fz=eye.z+depth*ray.z-STONE.getZ();
                if(fy>.05&&fy<.95&&fz>.05&&fz<.95&&atDepth(raw.getFloat(2*plane+offset),depth))
                    face.add(new Pixel(offset,depth,light(pixels,plane+offset)));
            }
        }
        checkOutline(lens,pixels,raw,w,h,plane,image);
        int samples=0,darkened=0,earlier=0,newPixels=0,fragments=0;
        var changes=new BitSet();
        for(var pixel:face){
            int offset=pixel.offset;
            if(nearer(raw.getFloat(2*plane+offset),pixel.depth)&&(pixels[plane+offset+3]&255)>=192)fragments++;
            if((pixels[offset+3]&255)>8||(pixels[plane+offset+3]&255)<192||
                    !atDepth(raw.getFloat(2*plane+offset),pixel.depth))continue;
            samples++;
            boolean early=earlyChanges!=null&&earlyChanges.get(offset/4);
            if(early)earlier++;
            int difference=pixel.light-light(pixels,plane+offset);
            if(difference>=10)darkened++;
            if(Math.abs(difference)>=10){changes.set(offset/4);if(!early)newPixels++;}
        }
        if(name.equals("early"))earlyChanges=changes;
        image.addProperty("chip_pixels",fragments);
        image.addProperty("face_pixels",face.size());image.addProperty("compared_pixels",samples);
        image.addProperty("changed_pixels",changes.cardinality());image.addProperty("darkened_pixels",darkened);
        image.addProperty("early_pixels_visible",earlier);image.addProperty("new_changed_pixels",newPixels);
    }
    // Project the four edges of the front face. Test the entire raw
    // border, including sloping sides where the dark and light strokes
    // can otherwise fight for depth outside the stone silhouette.
    private static int checkOutline(GameplayWorldRenderer.View view,byte[] pixels,ByteBuffer raw,
                                     int w,int h,int plane,JsonObject image){
        var right=view.forward().crossProduct(view.up()).normalize();
        double focal=h/(2*Math.tan(view.verticalFovRadians()/2));
        int probes=0,missing=0,longest=0,covered=0;
        for(int edge=0;edge<4;edge++){
            int gap=0;
            for(int i=4;i<=196;i++){
                double t=i/200.0;
                var p=Vec3d.of(STONE).add(0,edge<2?t:edge-2,edge<2?edge:t).subtract(view.origin());
                double d=p.dotProduct(view.forward());
                int x=(int)(w*.5+p.dotProduct(right)*focal/d);
                int y=(int)(h*.5-p.dotProduct(view.up())*focal/d);
                boolean found=false,occluded=false;
                for(int j=-2;j<=2&&!found;j++){
                    int px=x+(edge<2?j:0),py=y+(edge<2?0:j);
                    if(px<0||px>=w||py<0||py>=h)continue;
                    int o=4*((h-1-py)*w+px);
                    // A fragment in front of the stroke really obscures that sample.
                    if(j==0&&(pixels[plane+o+3]&255)>=192&&nearer(raw.getFloat(2*plane+o),d))occluded=true;
                found=(pixels[plane+o+3]&255)>=192&&light(pixels,plane+o)>=180&&atDepth(raw.getFloat(2*plane+o),d);
                }
                probes++;
                if(found)gap=0;
                else if(occluded){covered++;gap=0;}
                else{missing++;longest=Math.max(longest,++gap);}
            }
        }
        if(image!=null){
            image.addProperty("outline_samples",probes);image.addProperty("outline_gaps",missing);
            image.addProperty("outline_covered",covered);image.addProperty("longest_gap",longest);
        }
        return covered;
    }
    private static int light(byte[] rgba,int offset){
        return (54*(rgba[offset]&255)+183*(rgba[offset+1]&255)+19*(rgba[offset+2]&255)+128)>>8;
    }
    private static boolean nearer(float d,double expected){
        return d>0&&d<1&&.05*512/(512-d*(512-.05))<expected-.03;
    }
    private static boolean atDepth(float d,double expected){
        return d>0&&d<1&&Math.abs(.05*512/(512-d*(512-.05))-expected)<=.03;
    }
}
