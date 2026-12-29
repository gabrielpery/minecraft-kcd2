package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.terrain.mixin.GameplaySlotInvoker;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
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
    private record Pick(int source,ItemStack stack,long at){
        boolean waiting(ClientPlayerEntity player,long now){
            if(now<at||now-at>=500_000_000L)return false;
            return ItemStack.areEqual(player.getInventory().getStack(source),stack)||
                   !ItemStack.areEqual(player.getMainHandStack(),stack);
        }
    }
    private Swap swap;
    private Pick pendingPick;
    private long hotbar,inventory,created,missing,misses,full;
    private long swaps,singles,stacks,empty,blocked;
    static boolean handles(int code){return code=='F'||code=='Q';}
    void press(MinecraftClient client,int key,boolean control,boolean ready){
        var p=client.player;
        if(!handles(key)||!client.isOnThread())throw new IllegalStateException("Invalid item key or thread");
        long now=System.nanoTime();
        if(!available(client,ready,now))return;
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
    void observe(ClientPlayerEntity p){
        if((pendingPick==null&&swap==null)||p==null)return;
        long now=System.nanoTime();
        if(swap!=null&&!swap.waiting(p,now))swap=null;
        if(pendingPick!=null&&!pendingPick.waiting(p,now))pendingPick=null;
    }
    boolean picking(ClientPlayerEntity p){observe(p);return pendingPick!=null;}
    private boolean available(MinecraftClient client,boolean ready,long now){
        var p=client.player;
        if(!ready||p==null||client.interactionManager==null||client.getNetworkHandler()==null||
                client.currentScreen!=null||client.getOverlay()!=null||client.isPaused()||
                !p.isAlive()||p.isSpectator()||p.isUsingItem()||p.currentScreenHandler!=p.playerScreenHandler||
                !p.currentScreenHandler.getCursorStack().isEmpty()||
                swap!=null&&swap.waiting(p,now)||pendingPick!=null&&pendingPick.waiting(p,now)){
            blocked++;return false;
        }
        // A rapid Q after F or a storage pick must not discard the unacknowledged hand.
        swap=null;pendingPick=null;return true;
    }
    void pick(MinecraftClient client,BlockHitResult hit,boolean ready){
        if(!client.isOnThread())throw new IllegalStateException("Pick outside client thread");
        long now=System.nanoTime();
        if(!available(client,ready,now))return;
        if(hit==null||client.world==null){misses++;return;}
        var p=client.player;
        if(p.isUsingRiptide()){blocked++;return;}
        // Yarn 1.21.1+build.3 MinecraftClient.doItemPick 51..111,288..393.
        // Ctrl is sprint in Play. Never copy container data or arbitrary NBT.
        var pos=hit.getBlockPos();var state=client.world.getBlockState(pos);
        var stack=state.getBlock().getPickStack(client.world,pos,state);
        if(stack.isEmpty()){misses++;return;}
        var inv=p.getInventory();int slot=inv.getSlotWithStack(stack);
        var manager=client.interactionManager;
        var sync=(GameplaySlotInvoker)manager;
        if(PlayerInventory.isValidHotbarIndex(slot)){
            inv.selectedSlot=slot;
            sync.minecome$syncSelectedSlot();hotbar++;
        }else if(slot>=0){
            // ServerPlayNetworkHandler.onPickFromInventory 0..141 chooses the
            // destination and sends back both stacks and the selected slot.
            sync.minecome$syncSelectedSlot();
            pendingPick=new Pick(slot,inv.getStack(slot).copy(),now);
            manager.pickFromInventory(slot);inventory++;
        }else if(!p.isCreative()){
            p.sendMessage(Text.literal("No ").append(stack.getName()).append(" in inventory"),true);
            missing++;
        }else{
            int emptySlot=inv.getEmptySlot();
            if(emptySlot<0){
                p.sendMessage(Text.literal("Make room in your inventory to pick this block"),true);
                full++;return;
            }
            // PlayerInventory.addPickBlock 21..100 relocates the old stack
            // to empty storage if the hotbar is full. Sync that change too.
            inv.addPickBlock(stack);
            if(emptySlot>=9&&!inv.getStack(emptySlot).isEmpty())
                manager.clickCreativeStack(inv.getStack(emptySlot),emptySlot);
            manager.clickCreativeStack(p.getMainHandStack(),36+inv.selectedSlot);
            sync.minecome$syncSelectedSlot();created++;
        }
    }
    void reset(){swap=null;pendingPick=null;}
    JsonObject evidence(){
        var j=new JsonObject();
        j.addProperty("swap_requests",swaps);j.addProperty("single_drops",singles);
        j.addProperty("stack_drops",stacks);j.addProperty("empty",empty);j.addProperty("blocked",blocked);
        j.addProperty("pick_hotbar",hotbar);j.addProperty("pick_inventory",inventory);
        j.addProperty("pick_created",created);j.addProperty("pick_missing",missing);
        j.addProperty("pick_misses",misses);j.addProperty("pick_full",full);
        return j;
    }
}
