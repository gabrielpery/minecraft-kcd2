package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import java.util.List;

/** Real Play middle-button dispatch, inventory packets, hover geometry and server acknowledgement. */
final class GameplayPickFixture extends GameplayScenarioFixture<GameplayPickFixture.Body> {
    private static final BlockPos STONE=new BlockPos(2,64,0), SLAB=new BlockPos(-2,64,-1);
    private static final Vec3d BLOCK=Vec3d.ofCenter(STONE), LOW=Vec3d.ofBottomCenter(SLAB).add(0,.25,0);
    private static final List<String> START=List.of("gamemode survival","clear @s",
            "item replace entity @s hotbar.0 with minecraft:stone 3",
            "item replace entity @s hotbar.1 with minecraft:stone_slab");
    record Body(boolean creative,int slot,int stones,int slabs,int hotbarStones,int storedSlabs,int hand){
        static Body read(PlayerEntity p){
            var inv=p.getInventory();int stones=0,slabs=0,hot=0,stored=0;
            for(int i=0;i<36;i++){
                var stack=inv.getStack(i);
                if(stack.isOf(Items.STONE)){stones+=stack.getCount();if(i<9)hot+=stack.getCount();}
                if(stack.isOf(Items.STONE_SLAB)){slabs+=stack.getCount();if(i>=9)stored+=stack.getCount();}
            }
            return new Body(p.isCreative(),inv.selectedSlot,stones,slabs,hot,stored,p.getMainHandStack().getCount());
        }
    }
    private int sent;
    GameplayPickFixture(Setup setup){super(setup);}
    @Override Body read(ServerPlayerEntity p){return Body.read(p);}
    @Override String detail(MinecraftClient c){return "local="+Body.read(c.player)+" blocks="+blocks.ownedBlocks().size();}
    @Override Vec3d look(MinecraftClient c){return LOW.subtract(c.player.getEyePos());}
    private GameplayBlocks.Aim ray(MinecraftClient c,Vec3d point,double obstruction){
        var eye=c.player.getEyePos();
        return new GameplayBlocks.Aim(System.currentTimeMillis(),System.nanoTime(),eye,
                point.subtract(eye).normalize(),4.5,true,obstruction,false);
    }
    @Override GameplayBlocks.Aim renderAim(){
        return stage.equals("hover")?ray(MinecraftClient.getInstance(),LOW,-1):null;
    }
    @Override boolean acceptsImage(String name,JsonObject meta){
        return meta.get("world_block_outline").getAsBoolean()==name.equals("slab");
    }
    private void pick(MinecraftClient c,GameplayBlocks.Aim target){
        blocks.aim(target);
        GameplaySession.worldButton(c,event(7,2));GameplaySession.worldButton(c,event(8,2));
    }
    @Override void advance(MinecraftClient c,Body b){
        if(c.currentScreen!=null||!b.equals(Body.read(c.player)))return;
        switch(stage){
            case "start" -> {
                if(sent<START.size()){command(c,START.get(sent++));return;}
                if(b.creative||b.stones!=3||b.slabs!=1)return;
                key(c,'1');next("stone");
            }
            case "stone" -> {
                if(b.slot!=0||b.hand!=3)return;
                use(c,Vec3d.ofBottomCenter(STONE),true);next("slab");
            }
            case "slab" -> {
                if(b.stones!=2||blocks.ownedBlocks().size()!=1)return;
                if(b.slot!=1){key(c,'2');return;}
                use(c,Vec3d.ofBottomCenter(SLAB),true);next("hover");
            }
            case "hover" -> {
                if(b.hand!=0||b.slabs!=0||blocks.ownedBlocks().size()!=2||!image("slab"))return;
                pick(c,ray(c,BLOCK,.25));next("occluded");
            }
            case "occluded" -> {
                if(b.slot!=1||b.hand!=0)throw new IllegalStateException("Picked through scenery");
                pick(c,ray(c,BLOCK,-1));next("selected");
            }
            case "selected" -> {
                if(b.slot!=0||b.hand!=2||b.stones!=2)return;
                pick(c,ray(c,LOW,-1));next("missing");
            }
            case "missing" -> {
                if(b.slot!=0||b.hand!=2||b.slabs!=0)throw new IllegalStateException("Survival grant");
                checks.addProperty("survival_missing_unchanged",true);
                command(c,"item replace entity @s inventory.0 with minecraft:stone_slab 7");next("storage");
            }
            case "storage" -> {
                if(b.storedSlabs!=7)return;
                pick(c,ray(c,LOW,-1));GameplaySession.itemAction(c,'Q');next("swapped");
            }
            case "swapped" -> {
                if(b.hand!=7||b.slabs!=7||b.storedSlabs!=0||b.stones!=2)return;
                checks.addProperty("server_slab_count",b.hand);
                command(c,"gamemode creative");next("creative");
            }
            case "creative" -> {
                if(!b.creative)return;
                command(c,"clear @s");next("supply");
            }
            case "supply" -> {
                if(b.slabs!=0||b.stones!=0)return;
                command(c,"give @s minecraft:stone 2304");next("full");
            }
            case "full" -> {
                if(b.stones!=2304||b.hotbarStones!=576)return;
                pick(c,ray(c,LOW,-1));next("no-room");
            }
            case "no-room" -> {
                if(b.stones!=2304||b.hand!=64||b.slabs!=0)throw new IllegalStateException("Full inventory overwritten");
                checks.addProperty("full_stones",b.stones);
                command(c,"item replace entity @s inventory.0 with minecraft:air");next("make-room");
            }
            case "make-room" -> {
                if(b.stones!=2240||b.hotbarStones!=576)return;
                pick(c,ray(c,LOW,-1));next("created");
            }
            case "created" -> {
                if(b.slabs!=1||b.hand!=1||b.stones!=2240||b.hotbarStones!=512||elapsed()<5||!image("created"))return;
                checks.addProperty("preserved_stones",b.stones);
                checks.addProperty("creative_slabs",b.slabs);pass(c);
            }
            default -> throw new IllegalStateException(stage);
        }
    }
}
