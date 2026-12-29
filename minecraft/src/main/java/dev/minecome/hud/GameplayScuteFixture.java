package dev.minecome.hud;

import com.google.gson.JsonObject;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.CraftingScreen;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.passive.ArmadilloEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import java.util.List;

/** From an adult's drops to a six-scute recipe with normal screen clicks. */
final class GameplayScuteFixture extends GameplayScenarioFixture<GameplayScuteFixture.Body> {
    private static final Vec3d SPAWN=new Vec3d(1.5,64,.5);
    private static final BlockPos TABLE=new BlockPos(2,64,-2);
    private static final List<String> START=List.of("gamemode survival","clear @s",
            "item replace entity @s hotbar.0 with minecraft:armadillo_spawn_egg",
            "item replace entity @s hotbar.1 with minecraft:brush",
            "item replace entity @s hotbar.2 with minecraft:brush",
            "item replace entity @s hotbar.3 with minecraft:crafting_table");
    // Pinned 1.21.1 data/minecraft/recipe/wolf_armor.json and
    // CraftingScreenHandler, row-major 1..9, output 0.
    private static final int[] PATTERN={1,4,5,6,7,9};
    record Body(int slot,int scutes,int brushes,int wear,int armor,int crafted,boolean egg,boolean table,
                Vec3d pos,String id,Vec3d nearest,int dropped){
        static Body read(PlayerEntity p){
            var world=p.getWorld();
            var box=p.getBoundingBox().expand(14);
            var animals=world.getEntitiesByClass(ArmadilloEntity.class,box,ArmadilloEntity::isAlive);
            if(animals.size()>1||!animals.isEmpty()&&animals.getFirst().isBaby())
                throw new IllegalStateException("Expected one adult");
            var a=animals.isEmpty()?null:animals.getFirst();
            int dropped=0;Vec3d nearest=null;
            for(var e:world.getEntitiesByClass(ItemEntity.class,box,i->i.isAlive()&&i.getStack().isOf(Items.ARMADILLO_SCUTE))){
                dropped+=e.getStack().getCount();
                if(nearest==null||p.squaredDistanceTo(nearest)>p.squaredDistanceTo(e))nearest=e.getPos();
            }
            var inv=p.getInventory();
            int wear=0;
            for(int i=1;i<=2;i++)if(inv.getStack(i).isOf(Items.BRUSH))wear+=inv.getStack(i).getDamage();
            return new Body(inv.selectedSlot,inv.count(Items.ARMADILLO_SCUTE),inv.count(Items.BRUSH),wear,
                    inv.count(Items.WOLF_ARMOR),p instanceof ServerPlayerEntity server?
                    server.getStatHandler().getStat(Stats.CRAFTED,Items.WOLF_ARMOR):-1,
                    inv.getStack(0).isOf(Items.ARMADILLO_SPAWN_EGG),world.getBlockState(TABLE).isOf(Blocks.CRAFTING_TABLE),
                    a==null?Vec3d.ZERO:a.getPos(),a==null?"":a.getUuidAsString(),nearest,dropped);
        }
    }
    private final boolean reopen;
    private String id;
    private int requested=-1,sent,uses,input;
    GameplayScuteFixture(Setup setup){super(setup);reopen=setup.mode().endsWith("-reopen");}
    @Override Body read(ServerPlayerEntity p){return Body.read(p);}
    @Override String detail(MinecraftClient c){return "local="+Body.read(c.player)+" uses="+uses+" input="+input+" screen="+c.currentScreen;}
    @Override Vec3d look(MinecraftClient c){return Vec3d.ofCenter(TABLE).subtract(c.player.getEyePos());}
    @Override boolean acceptsImage(String name,JsonObject meta){
        return (meta.get("screen").getAsInt()!=0)==name.equals("recipe");
    }
    private boolean select(MinecraftClient c,Body b,int slot){
        if(requested!=slot){requested=slot;key(c,'1'+slot);return false;}
        return b.slot==slot&&c.player.getInventory().selectedSlot==slot;
    }
    private void approach(MinecraftClient c,Vec3d point){
        var d=point.subtract(c.player.getPos());
        if(d.horizontalLengthSquared()<.4){hold(c);return;}
        hold(c,Math.abs(d.x)>Math.abs(d.z)?(d.x>0?'W':'S'):(d.z>0?'D':'A'));
    }
    @Override void advance(MinecraftClient c,Body b){
        var local=Body.read(c.player);
        if(!local.id.equals(b.id)||local.egg!=b.egg||local.table!=b.table||b.brushes!=local.brushes||
                local.scutes!=b.scutes||local.armor!=b.armor||local.wear!=b.wear)return;
        if(!b.id.isEmpty()){
            if(id==null){id=b.id;checks.addProperty("id",id);}
            if(!id.equals(b.id)||b.pos.y<63.99)throw new IllegalStateException("Armadillo lost ground or replaced");
        }
        var menu=c.player.currentScreenHandler;
        if(c.currentScreen!=null&&!(c.currentScreen instanceof CraftingScreen))return;
        switch(stage){
            case "start" -> {
                if(reopen){
                    if(!b.table||id==null||b.armor!=1||b.scutes!=0||b.dropped!=0||b.brushes!=1||
                            b.wear!=32||b.crafted!=1||!image("returned"))return;
                    checks.addProperty("saved",true);pass(c);return;
                }
                if(sent<START.size()){command(c,START.get(sent++));return;}
                if(!b.egg||b.brushes!=2||!select(c,b,3)||!c.player.getMainHandStack().isOf(Items.CRAFTING_TABLE))return;
                use(c,Vec3d.ofBottomCenter(TABLE),true);next("spawn");
            }
            case "spawn" -> {
                if(!b.table||!select(c,b,0)||!b.egg)return;
                use(c,SPAWN,true);next("brush");
            }
            case "brush" -> {
                if(id==null||b.egg||b.scutes+b.dropped!=uses||b.wear!=(uses*16)%64||
                        b.brushes!=(uses>=4?1:2)||elapsed()<2)return;
                if(uses==6){checks.addProperty("brush_wear",b.wear);next("collect");return;}
                if(!select(c,b,uses>=4?2:1)||!c.player.getMainHandStack().isOf(Items.BRUSH))return;
                var point=local.pos.add(0,.35,0);
                if(c.player.getEyePos().distanceTo(point)>2.8){approach(c,local.pos);return;}
                hold(c);
                use(c,point,false);uses++;next("brush");
            }
            case "collect" -> {
                if(b.scutes!=6){
                    if(b.nearest!=null)approach(c,b.nearest);
                    return;
                }
                checks.addProperty("collected",b.scutes);next("return");
            }
            case "return" -> {
                if(c.player.getPos().horizontalLengthSquared()>.46){approach(c,Vec3d.ZERO);return;}
                hold(c);
                if(!select(c,b,7)||c.player.getVelocity().horizontalLengthSquared()>.0001)return;
                use(c,Vec3d.ofCenter(TABLE),false);next("open");
            }
            case "open" -> {
                if(!(c.currentScreen instanceof CraftingScreen)||b.scutes!=6)return;
                var source=menu.slots.stream().filter(s->s.inventory==c.player.getInventory()&&
                        s.getStack().isOf(Items.ARMADILLO_SCUTE)&&s.getStack().getCount()==6).findFirst().orElseThrow();
                click(c,source.id,0);next("place");
            }
            case "place" -> {
                if(!(c.currentScreen instanceof CraftingScreen)||menu.getCursorStack().getCount()!=6-input)return;
                if(input<6){click(c,PATTERN[input++],1);return;}
                if(!menu.getSlot(0).getStack().isOf(Items.WOLF_ARMOR)||!image("recipe"))return;
                click(c,0,0);next("take");
            }
            case "take" -> {
                if(!menu.getCursorStack().isOf(Items.WOLF_ARMOR)||menu.getCursorStack().getDamage()!=0)return;
                var dest=menu.slots.stream().filter(s->s.inventory==c.player.getInventory()&&
                        s.getIndex()==8&&s.getStack().isEmpty()).findFirst().orElseThrow();
                click(c,dest.id,0);next("close");
            }
            case "close" -> {
                if(b.armor!=1||!menu.getCursorStack().isEmpty()||b.scutes!=0||b.crafted!=1)return;
                key(c,'E');next("verify");
            }
            case "verify" -> {
                if(c.currentScreen!=null||b.armor!=1||b.scutes!=0||b.dropped!=0||!image("finished"))return;
                checks.addProperty("crafted",b.crafted);pass(c);
            }
        }
    }
}
