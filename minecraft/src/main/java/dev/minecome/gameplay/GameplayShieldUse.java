package dev.minecome.gameplay;

import com.google.gson.JsonObject;
import dev.minecome.hud.HudInputProtocol;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.ToolItem;
import net.minecraft.util.Hand;
import net.minecraft.world.GameMode;

/** A held right click owns one vanilla ShieldItem.use. The integrated server
 * decides direction, warmup, cooldown, durability, breakage and damage. */
final class GameplayShieldUse {
    private ClientPlayerEntity player;
    private ClientPlayerInteractionManager interaction;
    private Object world,server;
    private GameMode mode;
    private Hand hand;
    private ItemStack shield=ItemStack.EMPTY;
    private int slot;
    private long starts,offhandStarts,preserved,interruptions,rejected;

    static boolean using(MinecraftClient client){
        return client.player!=null&&client.player.isUsingItem()&&client.player.getActiveItem().isOf(Items.SHIELD);
    }
    private static Hand choose(ClientPlayerEntity player){
        var main=player.getMainHandStack();
        if(main.isOf(Items.SHIELD))return Hand.MAIN_HAND;
        // Never steal placement, food or a weapon's own right-click action.
        if(player.getOffHandStack().isOf(Items.SHIELD)&&
                (main.isEmpty()||main.getItem() instanceof ToolItem||main.isOf(Items.MACE)))return Hand.OFF_HAND;
        return null;
    }
    boolean event(MinecraftClient c,HudInputProtocol.Event e,boolean allowed){
        if(e.code()!=1||(e.kind()!=7&&e.kind()!=8))return false;
        if(e.kind()==8){
            if(hand==null)return false;
            lower(c);return true;
        }
        if(hand!=null)return true;
        var chosen=c.player==null?null:choose(c.player);
        if(chosen==null)return false;
        if(!allowed||c.interactionManager==null||c.player.isUsingItem()||!usable(c)){rejected++;return true;}
        var result=c.interactionManager.interactItem(c.player,chosen);
        // Yarn 1.21.1+build.3 ShieldItem.use sets the current hand and
        // returns consume. A rejected use never starts our continuation.
        if(!result.isAccepted()||!using(c)||c.player.getActiveHand()!=chosen){rejected++;return true;}
        player=c.player;interaction=c.interactionManager;world=c.world;server=c.getServer();
        hand=chosen;slot=player.getInventory().selectedSlot;mode=interaction.getCurrentGameMode();
        shield=player.getStackInHand(hand).copy();
        starts++;if(hand==Hand.OFF_HAND)offhandStarts++;
        return true;
    }
    private static boolean usable(MinecraftClient c){
        return c.isOnThread()&&c.world!=null&&c.player!=null&&c.player.isAlive()&&!c.player.isSpectator()&&
                c.getServer()!=null&&c.isIntegratedServerRunning()&&c.currentScreen==null&&c.getOverlay()==null&&!c.isPaused();
    }
    private boolean owns(MinecraftClient c){
        return c.player==player&&c.interactionManager==interaction&&c.world==world&&c.getServer()==server;
    }
    private boolean valid(MinecraftClient c,boolean allowed){
        if(!allowed||!owns(c)||!usable(c)||mode!=interaction.getCurrentGameMode()||
                slot!=player.getInventory().selectedSlot||!using(c)||player.getActiveHand()!=hand||choose(player)!=hand)return false;
        var held=player.getStackInHand(hand);
        // A durability packet can update the held stack a frame before
        // LivingEntity.tickActiveItemStack rebinds activeItemStack to it.
        if(!sameAfterWear(player.getActiveItem(),held)||!sameAfterWear(shield,held))return false;
        if(held.getDamage()!=shield.getDamage())shield=held.copy();
        return true;
    }
    private static boolean sameAfterWear(ItemStack prior,ItemStack held){
        if(ItemStack.areItemsAndComponentsEqual(prior,held))return true;
        if(!prior.isOf(Items.SHIELD)||!held.isOf(Items.SHIELD)||held.getDamage()<=prior.getDamage())return false;
        var worn=prior.copy();worn.setDamage(held.getDamage());
        return ItemStack.areItemsAndComponentsEqual(worn,held);
    }
    void tick(MinecraftClient c,boolean allowed){if(hand!=null&&!valid(c,allowed))suspend(c);}
    boolean preserve(MinecraftClient c,boolean allowed){
        if(hand==null)return false;
        if(valid(c,allowed)){preserved++;return true;}
        // The original stopUsingItem runs when the redirect returns false.
        interruptions++;forget();return false;
    }
    void suspend(MinecraftClient c){
        if(hand!=null){interruptions++;lower(c);}
    }
    private void lower(MinecraftClient c){
        if(owns(c)&&c.isOnThread()&&using(c)&&player.getActiveHand()==hand)
            interaction.stopUsingItem(player);
        forget();
    }
    private void forget(){
        hand=null;shield=ItemStack.EMPTY;player=null;interaction=null;world=null;server=null;mode=null;
    }
    JsonObject evidence(){
        var j=new JsonObject();
        j.addProperty("starts",starts);j.addProperty("offhand_starts",offhandStarts);
        j.addProperty("preserved_ticks",preserved);j.addProperty("interruptions",interruptions);
        j.addProperty("rejected",rejected);j.addProperty("controls_released",hand==null);
        return j;
    }
}
