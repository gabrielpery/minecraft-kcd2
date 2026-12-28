package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.terrain.mixin.GameplaySlotInvoker;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

/** Client-thread Play hotkeys. Vanilla owns the exchange and drop entities. */
final class GameplayItemKeys {
    private record Swap(int slot,ItemStack main,ItemStack other,long at){
        boolean waiting(ClientPlayerEntity player,long now){
            if(now<at||now-at>=500_000_000L)return false;
            return !ItemStack.areEqual(player.getInventory().getStack(slot),other)||
                   !ItemStack.areEqual(player.getOffHandStack(),main);
        }
    }
    private Swap swap;
    private long swaps,singles,stacks,empty,blocked;
    static boolean handles(int code){return code=='F'||code=='Q';}
    void press(MinecraftClient client,int key,boolean control,boolean ready){
        var p=client.player;
        if(!handles(key)||!client.isOnThread())throw new IllegalStateException("Invalid item key or thread");
        if(!ready||p==null||client.interactionManager==null||client.getNetworkHandler()==null||
                client.currentScreen!=null||client.getOverlay()!=null||client.isPaused()||
                !p.isAlive()||p.isSpectator()||p.isUsingItem()||p.currentScreenHandler!=p.playerScreenHandler||
                !p.currentScreenHandler.getCursorStack().isEmpty()){
            blocked++;return;
        }
        long now=System.nanoTime();
        // A rapid Q after F must never discard the unacknowledged hand.
        if(swap!=null&&swap.waiting(p,now)){blocked++;return;}
        swap=null;
        var main=p.getMainHandStack();var other=p.getOffHandStack();
        if(main.isEmpty()&&(key=='Q'||other.isEmpty())){empty++;return;}

        // Inspected Yarn 1.21.1+build.3 MinecraftClient.handleInputEvents
        // 428..525 and ClientPlayerEntity.dropSelectedItem 0..56. Sync
        // the real selected slot first, including a slot change in this
        // input batch. Reuse the manager's cache, never set it by hand.
        ((GameplaySlotInvoker)client.interactionManager).minecome$syncSelectedSlot();
        if(key=='F'){
            swap=new Swap(p.getInventory().selectedSlot,main.copy(),other.copy(),now);
            client.getNetworkHandler().sendPacket(new PlayerActionC2SPacket(
                    PlayerActionC2SPacket.Action.SWAP_ITEM_WITH_OFFHAND,BlockPos.ORIGIN,Direction.DOWN));
            swaps++;
        }else if(p.dropSelectedItem(control)){
            p.swingHand(Hand.MAIN_HAND);
            if(control)stacks++;else singles++;
        }
    }
    void reset(){swap=null;}
    JsonObject evidence(){
        var j=new JsonObject();
        j.addProperty("swap_requests",swaps);j.addProperty("single_drops",singles);
        j.addProperty("stack_drops",stacks);j.addProperty("empty",empty);j.addProperty("blocked",blocked);
        return j;
    }
}
