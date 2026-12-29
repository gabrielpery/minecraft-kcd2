package dev.minecome.hud;

import com.google.gson.JsonObject;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.decoration.ItemFrameEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import java.util.List;

/** Survival stands and both frame types. Placement, equipment, rotation,
 * removal and item conservation run through ordinary HUD button edges. */
final class GameplayDisplayFixture extends GameplayScenarioFixture<GameplayDisplayFixture.Body> {
    private static final List<String> START=List.of("gamemode survival","clear @s",
            "item replace entity @s hotbar.0 with minecraft:stone 2",
            "item replace entity @s hotbar.1 with minecraft:item_frame",
            "item replace entity @s hotbar.2 with minecraft:glow_item_frame",
            "item replace entity @s hotbar.3 with minecraft:diamond",
            "item replace entity @s hotbar.4 with minecraft:apple",
            "item replace entity @s hotbar.5 with minecraft:armor_stand",
            "item replace entity @s hotbar.6 with minecraft:iron_helmet",
            "item replace entity @s hotbar.7 with minecraft:iron_boots");
    private static final BlockPos LEFT=new BlockPos(2,64,-2),RIGHT=new BlockPos(2,64,1);
    private static final Vec3d BASE=new Vec3d(-2.5,64.375,.5);
    private static Vec3d face(BlockPos p){return Vec3d.ofCenter(p).add(-.5,0,0);}
    record Body(int slot,int stones,boolean left,boolean right,String regular,String glow,
                boolean diamond,boolean apple,int angle,int glowAngle,String stand,boolean helmet,boolean boots,
                int diamonds,int frames,int helmets,int bootsCount,boolean grounded){
        static Body read(PlayerEntity p){
            var w=p.getWorld();var inv=p.getInventory();var box=p.getBoundingBox().expand(10);
            var stands=w.getEntitiesByClass(ArmorStandEntity.class,box,ArmorStandEntity::isAlive);
            var frames=w.getEntitiesByClass(ItemFrameEntity.class,box,e->!e.isRemoved());
            if(stands.size()>1||frames.size()>2)throw new IllegalStateException("Duplicate display");
            var a=stands.isEmpty()?null:stands.getFirst();
            ItemFrameEntity normal=null,glow=null;
            for(var f:frames)if(f.getType()==EntityType.GLOW_ITEM_FRAME)glow=f;else normal=f;
            var drops=w.getEntitiesByClass(ItemEntity.class,box,ItemEntity::isAlive);
            return new Body(inv.selectedSlot,inv.count(Items.STONE),w.getBlockState(LEFT).isOf(Blocks.STONE),
                    w.getBlockState(RIGHT).isOf(Blocks.STONE),normal==null?"":normal.getUuidAsString(),
                    glow==null?"":glow.getUuidAsString(),normal!=null&&normal.getHeldItemStack().isOf(Items.DIAMOND),
                    glow!=null&&glow.getHeldItemStack().isOf(Items.APPLE),normal==null?-1:normal.getRotation(),
                    glow==null?-1:glow.getRotation(),a==null?"":a.getUuidAsString(),
                    a!=null&&a.getEquippedStack(EquipmentSlot.HEAD).isOf(Items.IRON_HELMET),
                    a!=null&&a.getEquippedStack(EquipmentSlot.FEET).isOf(Items.IRON_BOOTS),
                    count(p,drops,Items.DIAMOND),count(p,drops,Items.ITEM_FRAME),inv.count(Items.IRON_HELMET),
                    inv.count(Items.IRON_BOOTS),a!=null&&a.isOnGround()&&a.getPos().distanceTo(BASE)<.025);
        }
        private static int count(PlayerEntity p,List<ItemEntity> drops,Item item){
            int n=p.getInventory().count(item);
            for(var e:drops)if(e.getStack().isOf(item))n+=e.getStack().getCount();
            return n;
        }
        boolean ready(){
            return left&&right&&diamond&&apple&&angle==1&&glowAngle==0&&helmet&&boots&&grounded&&
                    diamonds==0&&frames==0&&helmets==0&&bootsCount==0;
        }
    }
    private final boolean reopen;
    private int sent,requested=-1;
    private boolean faceStand;
    GameplayDisplayFixture(Setup setup){super(setup);reopen=setup.mode().endsWith("-reopen");}
    @Override Body read(ServerPlayerEntity p){return Body.read(p);}
    @Override String detail(MinecraftClient c){return "local="+Body.read(c.player)+" last="+blocks.evidence(c).get("display_last");}
    @Override Vec3d look(MinecraftClient c){
        return faceStand?BASE.add(0,.98,0).subtract(c.player.getEyePos()):new Vec3d(1,-.50,0);
    }
    @Override boolean acceptsImage(String name,JsonObject meta){
        return meta.has("world_decorations")&&meta.get("world_decorations").getAsInt()==(name.equals("outfit")?1:name.equals("removed")?2:3);
    }
    private boolean select(MinecraftClient c,Body b,int slot){
        if(requested!=slot){requested=slot;key(c,'1'+slot);return false;}
        return b.slot==slot&&c.player.getInventory().selectedSlot==slot;
    }
    private void attack(MinecraftClient c,Vec3d at){
        aim(c,at,false);blocks.event(c,event(7,0));blocks.event(c,event(8,0));
    }
    private void record(Body b){
        checks.addProperty("stand",b.stand);checks.addProperty("regular",b.regular);checks.addProperty("glow",b.glow);
        checks.addProperty("angle",b.angle);checks.addProperty("equipped",b.ready());
    }
    @Override void advance(MinecraftClient c,Body b){
        var local=Body.read(c.player);
        if(c.currentScreen!=null||!local.regular.equals(b.regular)||!local.glow.equals(b.glow)||
                !local.stand.equals(b.stand)||b.stones!=local.stones||b.left!=local.left||b.right!=local.right||
                b.diamond!=local.diamond||b.apple!=local.apple||b.helmet!=local.helmet||b.boots!=local.boots||
                b.angle!=local.angle||b.glowAngle!=local.glowAngle)return;
        switch(stage){
            case "start" -> {
                if(reopen){
                    if(!b.ready()||!local.ready()||!image("returned"))return;
                    record(b);next("remove_head");return;
                }
                if(sent<START.size()){command(c,START.get(sent++));return;}
                if(b.stones!=2||b.helmets!=1||b.bootsCount!=1||!select(c,b,1))return;
                use(c,BASE,true);next("no_backing");
            }
            case "no_backing" -> {
                if(b.frames!=1||!b.regular.isEmpty()||!select(c,b,5))return;
                faceStand=true;use(c,BASE,true);next("helmet");
            }
            case "helmet" -> {
                if(!b.grounded||!local.grounded||!select(c,b,6))return;
                use(c,BASE.add(0,1.78,0),false);next("boots");
            }
            case "boots" -> {
                if(!b.helmet||b.helmets!=0||!select(c,b,7))return;
                use(c,BASE.add(0,.24,0),false);next("backing");
            }
            case "backing" -> {
                if(!b.boots||b.bootsCount!=0||!image("outfit")||!select(c,b,0))return;
                faceStand=false;use(c,Vec3d.ofBottomCenter(LEFT),true);next("other");
            }
            case "other" -> {
                if(!b.left||b.stones!=1)return;
                use(c,Vec3d.ofBottomCenter(RIGHT),true);next("frame");
            }
            case "frame" -> {
                if(!b.right||b.stones!=0||!select(c,b,1))return;
                use(c,face(LEFT),false);next("glow");
            }
            case "glow" -> {
                if(b.regular.isEmpty()||!select(c,b,2))return;
                use(c,face(RIGHT),false);next("diamond");
            }
            case "diamond" -> {
                if(b.glow.isEmpty()||!select(c,b,3))return;
                use(c,face(LEFT),false);next("rotate");
            }
            case "rotate" -> {
                if(!b.diamond||b.diamonds!=0||b.angle!=0||!select(c,b,8))return;
                use(c,face(LEFT),false);next("apple");
            }
            case "apple" -> {
                if(b.angle!=1||!select(c,b,4))return;
                use(c,face(RIGHT),false);next("save");
            }
            case "save" -> {
                if(!b.ready()||!local.ready()||!image("frames"))return;
                record(b);pass(c);
            }
            case "remove_head" -> {
                if(!select(c,b,8)||!c.player.getMainHandStack().isEmpty())return;
                use(c,BASE.add(0,1.78,0),false);next("remove_feet");
            }
            case "remove_feet" -> {
                if(b.helmet||b.helmets!=1||!b.boots||!select(c,b,7)||!c.player.getMainHandStack().isEmpty())return;
                use(c,BASE.add(0,.24,0),false);next("pop");
            }
            case "pop" -> {
                if(b.boots||b.bootsCount!=1||!select(c,b,6))return;
                checks.addProperty("unequipped",true);attack(c,face(LEFT));next("detach");
            }
            case "detach" -> {
                if(b.diamond||b.diamonds!=1||b.regular.isEmpty()||b.frames!=0||elapsed()<6)return;
                attack(c,face(LEFT));next("verify");
            }
            case "verify" -> {
                if(elapsed()<10||!b.regular.isEmpty()||b.frames!=1||b.diamonds!=1||!b.apple||
                        !b.left||!b.right||b.helmets!=1||b.bootsCount!=1||!image("removed"))return;
                checks.addProperty("recovered",true);pass(c);
            }
        }
    }
}
