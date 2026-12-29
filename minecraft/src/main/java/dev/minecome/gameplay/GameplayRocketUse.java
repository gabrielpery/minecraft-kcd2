package dev.minecome.gameplay;

import com.google.gson.JsonObject;
import dev.minecome.hud.HudInputProtocol;
import net.minecraft.client.MinecraftClient;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.*;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.Hand;
import java.util.UUID;

/** Immediate vanilla Elytra rocket use; no velocity, rocket entity or stack writes. */
public final class GameplayRocketUse {
    private record Snapshot(long at,Object server,UUID player,int slot,Hand hand,Item primary,int count,com.google.gson.JsonElement components,boolean gliding,int uses){}
    private volatile Snapshot observed;
    private boolean held;
    private long attempts,accepted,rejected,lastSnapshot,offhandUses;
    // Minecraft 1.21.1 Yarn build 3 MinecraftClient.doItemUse 45..420 walks
    // main then off hand. Item.use returns PASS for a plain non-food item.
    // Do not steal the click from held blocks, shields, bows or throwables.
    private static Hand rockets(PlayerEntity player){
        var main=player.getMainHandStack();
        if(main.isOf(Items.FIREWORK_ROCKET))return Hand.MAIN_HAND;
        if(!player.getOffHandStack().isOf(Items.FIREWORK_ROCKET)||main.contains(DataComponentTypes.FOOD))return null;
        var item=main.getItem();
        return main.isEmpty()||item.getClass()==Item.class||item instanceof SwordItem||
                item instanceof MiningToolItem||item instanceof MaceItem?Hand.OFF_HAND:null;
    }
    private String result="idle";
    public boolean event(MinecraftClient c,HudInputProtocol.Event event,boolean allowed){
        if(event.code()!=1||(event.kind()!=7&&event.kind()!=8))return false;
        if(event.kind()==8){boolean consumed=held;held=false;return consumed;}
        if(c.player==null)return false;
        var hand=rockets(c.player);
        if(hand==null||hand==Hand.OFF_HAND&&!c.player.isFallFlying())return false;
        var stack=c.player.getStackInHand(hand);
        if(held)return true;held=true;attempts++;
        var s=observed;long now=System.nanoTime();
        if(!allowed||!Boolean.getBoolean("minecome.gameplayFlight")||!c.isOnThread()||c.world==null||c.getServer()==null||!c.isIntegratedServerRunning()||c.interactionManager==null||
                c.currentScreen!=null||c.getOverlay()!=null||c.isPaused()||!c.player.isAlive()||c.player.isSpectator()||!c.player.isFallFlying()||c.player.isUsingItem()||
                s==null||s.server()!=c.getServer()||!s.player().equals(c.player.getUuid())||!s.gliding()||now<s.at()||now-s.at()>250_000_000L||
                s.at()==lastSnapshot||s.slot()!=c.player.getInventory().selectedSlot||s.hand()!=hand||s.count()!=stack.getCount()||
                s.primary()!=c.player.getMainHandStack().getItem()||
                !s.components().equals(GameplayRangedUse.componentIdentity(stack,c.world.getRegistryManager()))){
            rejected++;result="authority_or_glide_changed";return true;
        }
        lastSnapshot=s.at();
        // Yarn 1.21.1+build.3 ClientPlayerInteractionManager.interactItem
        // 15..43 sends the selected hand. FireworkRocketItem.use 1..71
        // checks fallFlying, spawns the attached rocket and decrements
        // the stack outside Creative mode.
        var action=c.interactionManager.interactItem(c.player,hand);
        if(action.isAccepted()){accepted++;if(hand==Hand.OFF_HAND)offhandUses++;result="vanilla_rocket_used";}else{rejected++;result="vanilla_rejected";}
        return true;
    }
    public void suspend(){held=false;}
    public void observe(ServerPlayerEntity player){
        if(!player.getServer().isOnThread())throw new IllegalStateException("Rocket observation requires server thread");
        var hand=rockets(player);
        if(hand==null){observed=null;return;}
        var stack=player.getStackInHand(hand);boolean gliding=player.isFallFlying();
        observed=new Snapshot(System.nanoTime(),player.getServer(),player.getUuid(),player.getInventory().selectedSlot,
                hand,player.getMainHandStack().getItem(),stack.getCount(),
                gliding?GameplayRangedUse.componentIdentity(stack,player.getRegistryManager()):null,gliding,player.getStatHandler().getStat(Stats.USED,Items.FIREWORK_ROCKET));
    }
    public JsonObject evidence(){
        var j=new JsonObject();j.addProperty("attempts",attempts);j.addProperty("accepted",accepted);j.addProperty("rejected",rejected);j.addProperty("offhand_uses",offhandUses);
        j.addProperty("last_result",result);j.addProperty("controls_released",!held);j.addProperty("direct_velocity_or_stack_writes",false);
        var s=observed;if(s!=null){j.addProperty("server_uses",s.uses());j.addProperty("server_gliding",s.gliding());j.addProperty("server_count",s.count());}return j;
    }
}
