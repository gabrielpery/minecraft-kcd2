package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayBlocks;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.CampfireBlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameMode;

import java.util.List;

/** A real bucket must change the log and flame together, preserve the
 * live cooking inventory, and return in Survival before a charge can light it. */
final class GameplaySignalFireFixture extends GameplayScenarioFixture<GameplaySignalFireFixture.Scene> {
    private static final BlockPos FIRE=new BlockPos(2,65,0);
    private static final Vec3d BASE=Vec3d.ofBottomCenter(FIRE),AIM=BASE.add(0,.22,0);
    private static final List<String> SUPPLY=List.of("gamemode survival",
            "item replace entity @s hotbar.0 with minecraft:hay_block",
            "item replace entity @s hotbar.1 with minecraft:soul_campfire",
            "item replace entity @s hotbar.2 with minecraft:cod",
            "item replace entity @s hotbar.3 with minecraft:water_bucket",
            "item replace entity @s hotbar.4 with minecraft:fire_charge");
    private int sent;
    record Scene(boolean survival,boolean hay,String fire,int portions,int carried,boolean water,boolean empty,int charges,int slot){
        static Scene of(PlayerEntity p,boolean survival){
            var w=p.getWorld();var inv=p.getInventory();
            int n=-1;
            if(w.getBlockEntity(FIRE) instanceof CampfireBlockEntity f&&!f.isRemoved()){
                n=0;
                for(var stack:f.getItemsBeingCooked())if(!stack.isEmpty()){
                    if(!stack.isOf(Items.COD)||stack.getCount()!=1)throw new IllegalStateException("Unexpected item in fire");
                    n++;
                }
            }
            return new Scene(survival,w.getBlockState(FIRE.down()).isOf(Blocks.HAY_BLOCK),
                    GameplayBlocks.stateName(w.getBlockState(FIRE)),n,inv.count(Items.COD),
                    inv.getStack(3).isOf(Items.WATER_BUCKET),inv.getStack(3).isOf(Items.BUCKET),
                    inv.count(Items.FIRE_CHARGE),inv.selectedSlot);
        }
    }
    GameplaySignalFireFixture(Setup setup){super(setup);}
    @Override Scene read(ServerPlayerEntity p){return Scene.of(p,p.interactionManager.getGameMode()==GameMode.SURVIVAL);}
    @Override Vec3d look(MinecraftClient c){return AIM.subtract(c.player.getEyePos());}
    @Override String detail(MinecraftClient c){return Scene.of(c.player,true).toString();}
    private boolean check(MinecraftClient c,Scene v,boolean lit,boolean wet,int n,int charges){
        var expected="minecraft:soul_campfire[facing=east,lit="+lit+",signal_fire=true,waterlogged="+wet+"]";
        var state=blocks.ownedBlockStates(c).get(FIRE);
        if(!v.hay||!expected.equals(v.fire)||state==null||!GameplayBlocks.stateName(state).equals(expected)||
                v.portions!=n||v.carried!=1-n||v.water==wet||v.empty!=wet||v.charges!=charges||!image(stage))return false;
        var j=new JsonObject();j.addProperty("state",v.fire);j.addProperty("cod",v.portions);
        j.addProperty("water_bucket",v.water);j.addProperty("charges",v.charges);checks.add(stage,j);
        return true;
    }
    @Override void advance(MinecraftClient c,Scene v){
        if(sent<SUPPLY.size()){command(c,SUPPLY.get(sent++));return;}
        if(!v.survival||!v.equals(Scene.of(c.player,c.interactionManager.getCurrentGameMode()==GameMode.SURVIVAL))||
                c.currentScreen!=null||!blocks.itemKeyReady(c))return;
        switch(stage){
            case "start"->{if(v.water&&v.charges==1&&v.carried==1){key(c,'1');next("base");}}
            case "base"->{if(v.slot==0){use(c,BASE.subtract(0,1,0),true);next("stack");}}
            case "stack"->{if(v.hay){key(c,'2');next("place");}}
            case "place"->{if(v.slot==1){use(c,BASE.subtract(0,.001,0),false);next("signal");}}
            case "signal"->{if(check(c,v,true,false,0,1)){key(c,'3');next("cook");}}
            case "cook"->{if(v.slot==2){use(c,AIM,false);next("load");}}
            case "load"->{if(v.portions==1){key(c,'4');next("bucket");}}
            case "bucket"->{if(v.slot==3){use(c,AIM,false);next("wet");}}
            case "wet"->{if(check(c,v,false,true,1,1)){use(c,AIM,false);next("dry");}}
            case "dry"->{if(check(c,v,false,false,1,1)){key(c,'5');next("charge");}}
            case "charge"->{if(v.slot==4){use(c,AIM,false);next("relit");}}
            case "relit"->{if(check(c,v,true,false,1,0))pass(c);}
            default->throw new IllegalStateException(stage);
        }
    }
}
