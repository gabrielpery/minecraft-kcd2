package dev.minecome.hud;

import com.google.gson.JsonObject;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.SignBlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.SignEditScreen;
import net.minecraft.entity.TntEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.List;

/** Destroy an edited sign with adjacent, normally ticking TNT. The player never
 * closes the editor. A late key release must not leave controls in text mode. */
final class GameplaySignBlastFixture extends GameplayScenarioFixture<GameplaySignBlastFixture.State> {
    private static final BlockPos POST=new BlockPos(2,64,0),TNT=POST.south(),ANCHOR=POST.north();
    private static final Box REGION=new Box(POST).expand(12);
    private static final String RESIST="attribute @s minecraft:generic.explosion_knockback_resistance base set ";
    private static final List<String> LOAD=List.of("item replace entity @s hotbar.0 with minecraft:obsidian",
            "item replace entity @s hotbar.1 with minecraft:tnt","item replace entity @s hotbar.2 with minecraft:flint_and_steel",
            "item replace entity @s hotbar.3 with minecraft:oak_sign",RESIST+"1");
    private int sent,opened,tail;
    GameplaySignBlastFixture(Setup setup){super(setup);}

    record Scene(boolean anchor,boolean tnt,boolean post,boolean entity,int active,int slot,boolean equipped){
        static Scene read(PlayerEntity p){
            var w=p.getWorld();var inv=p.getInventory();
            return new Scene(w.getBlockState(ANCHOR).isOf(Blocks.OBSIDIAN),w.getBlockState(TNT).isOf(Blocks.TNT),
                    w.getBlockState(POST).isOf(Blocks.OAK_SIGN),w.getBlockEntity(POST) instanceof SignBlockEntity,
                    w.getEntitiesByClass(TntEntity.class,REGION,t->!t.isRemoved()).size(),inv.selectedSlot,
                    inv.getStack(0).isOf(Items.OBSIDIAN)&&inv.getStack(1).isOf(Items.TNT)&&
                            inv.getStack(2).isOf(Items.FLINT_AND_STEEL)&&inv.getStack(3).isOf(Items.OAK_SIGN));
        }
    }
    record State(Scene scene,boolean editing,Vec3d feet){}
    @Override State read(ServerPlayerEntity p){
        var editor=p.getServerWorld().getBlockEntity(POST) instanceof SignBlockEntity sign&&p.getUuid().equals(sign.getEditor());
        return new State(Scene.read(p),editor,p.getPos());
    }
    @Override Vec3d look(MinecraftClient c){return Vec3d.ofCenter(POST).subtract(c.player.getEyePos());}
    @Override String detail(MinecraftClient c){return "screen="+c.currentScreen+" local="+Scene.read(c.player)+" owned="+blocks.ownedBlocks();}
    @Override void inputTick(MinecraftClient c){ui.synchronizeScreen(c);}
    private int discarded(){return ui.chatDiagnostics().get("closed_screen_tail_events").getAsInt();}
    private void mark(MinecraftClient c,State s){
        var j=new JsonObject();
        j.addProperty("tick",tick);j.addProperty("editor",s.editing);j.addProperty("active",s.scene.active);
        j.addProperty("entity",s.scene.entity);j.addProperty("owned",blocks.ownedCount());j.addProperty("slot",s.scene.slot);
        j.addProperty("input_mode",ui.inputMode(c.currentScreen));j.addProperty("tail",discarded()-tail);
        j.addProperty("held_keys",ui.chatDiagnostics().get("held_edit_keys").getAsInt());
        checks.add(stage,j);
    }
    @Override void advance(MinecraftClient c,State s){
        if(sent<LOAD.size()){command(c,LOAD.get(sent++));return;}
        var v=s.scene;
        if(!c.player.isAlive()||!c.player.isCreative()||!s.feet.isInRange(new Vec3d(0,64,0),.01))
            throw new IllegalStateException("Unexpected blast displacement or mode");
        if(!v.equipped||!v.equals(Scene.read(c.player))||elapsed()<2)return;
        switch(stage){
            case "start"->{if(v.slot==0){use(c,Vec3d.ofBottomCenter(ANCHOR),true);next("anchor");}}
            case "anchor"->{if(v.anchor){key(c,'2');next("tnt");}}
            case "tnt"->{if(v.slot==1){use(c,Vec3d.ofBottomCenter(TNT),true);next("flint");}}
            case "flint"->{if(v.tnt){key(c,'3');next("ignite");}}
            case "ignite"->{if(v.slot==2){use(c,Vec3d.ofCenter(TNT),false);next("lit");}}
            case "lit"->{if(!v.tnt&&v.active==1){key(c,'4');next("sign");}}
            case "sign"->{if(v.slot==3){use(c,Vec3d.ofBottomCenter(POST),true);next("write");}}
            case "write"->{
                if(!s.editing||!v.entity||v.active!=1||!(c.currentScreen instanceof SignEditScreen)||ui.inputMode(c.currentScreen)!=2)return;
                "Blast zone".codePoints().forEach(cp->ui.apply(c,event(9,cp)));
                ui.apply(c,event(10,36)); // Home held across removal.
                opened=tick;tail=discarded();next("editing");
            }
            case "editing"->{
                if(!s.editing||v.active!=1||!image(stage))return;
                mark(c,s);next("blast");
            }
            case "blast"->{
                if(s.editing||v.active!=0||v.post||v.entity||!v.anchor||c.currentScreen!=null||blocks.ownedCount()!=1)return;
                if(tick-opened<12||!c.world.isAir(POST)||!c.world.isAir(TNT))throw new IllegalStateException("Blast timing or block mismatch");
                ui.apply(c,event(9,'T'));ui.apply(c,event(11,36));
                mark(c,s);key(c,'E');next("inventory");
            }
            case "inventory"->{
                if(!HudVanillaUiAdapter.inventory(c.currentScreen)||!image(stage))return;
                mark(c,s);key(c,'E');key(c,'1');next("reset");
            }
            case "reset"->{if(c.currentScreen==null&&v.slot==0){command(c,RESIST+"0");next("clear");}}
            case "clear"->{
                if(elapsed()<22||c.currentScreen!=null||!v.anchor||v.active!=0||v.post||v.entity||v.tnt||!image(stage))return;
                mark(c,s);pass(c);
            }
            default->throw new IllegalStateException(stage);
        }
    }
}
