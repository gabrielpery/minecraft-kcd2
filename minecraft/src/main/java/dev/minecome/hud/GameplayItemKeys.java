package dev.minecome.hud;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.minecome.gameplay.GameplayRangedUse;
import dev.minecome.terrain.mixin.GameplaySlotInvoker;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import java.util.function.BooleanSupplier;

/** Client-thread Play hotkeys. Vanilla owns the exchange and drop entities. */
final class GameplayItemKeys {
    // An elapsed timer does not acknowledge a packet. The two stack
    // updates can arrive separately, including across an Alt-Tab.
    private record Swap(int slot,ItemStack main,ItemStack other){
        boolean waiting(ClientPlayerEntity player){
            return !ItemStack.areEqual(player.getInventory().getStack(slot),other)||
                   !ItemStack.areEqual(player.getOffHandStack(),main);
        }
    }
    private record Pick(int source,ItemStack stack){
        boolean waiting(ClientPlayerEntity player){
            return ItemStack.areEqual(player.getInventory().getStack(source),stack)||
                   !ItemStack.areEqual(player.getMainHandStack(),stack);
        }
    }
    private Swap swap;
    private Pick pendingPick;
    private long checkedAt,reconciled;
    private long hotbar,inventory,created,missing,misses,full;
    private long swaps,singles,stacks,empty,blocked;
    static boolean handles(int code){return code=='F'||code=='Q';}
    void press(MinecraftClient client,int key,boolean control,boolean ready){
        var p=client.player;
        if(!handles(key)||!client.isOnThread())throw new IllegalStateException("Invalid item key or thread");
        if(!available(client,ready))return;
        var main=p.getMainHandStack();var other=p.getOffHandStack();
        if(main.isEmpty()&&(key=='Q'||other.isEmpty())){empty++;return;}

        // Inspected Yarn 1.21.1+build.3 MinecraftClient.handleInputEvents
        // 428..525 and ClientPlayerEntity.dropSelectedItem 0..56. Sync
        // the real selected slot first, including a slot change in this
        // input batch. Reuse the manager's cache, never set it by hand.
        ((GameplaySlotInvoker)client.interactionManager).minecome$syncSelectedSlot();
        if(key=='F'){
            swap=new Swap(p.getInventory().selectedSlot,main.copy(),other.copy());
            checkedAt=System.nanoTime();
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
        if(swap!=null&&!swap.waiting(p))swap=null;
        if(pendingPick!=null&&!pendingPick.waiting(p))pendingPick=null;
    }
    // Never compare registry holder references or transfer a live stack
    // between the client and server. Counts are separate from the vanilla
    // uncounted component codec, just as they are for ranged equipment.
    private record Stack(int count,JsonElement components){
        static Stack read(PlayerEntity owner,ItemStack item){
            return new Stack(item.getCount(),GameplayRangedUse.componentIdentity(item,owner.getWorld().getRegistryManager()));
        }
    }
    private record Hands(int slot,int source,Stack main,Stack other,Stack original){
        static Hands read(PlayerEntity p,int source){
            return new Hands(p.getInventory().selectedSlot,source,Stack.read(p,p.getMainHandStack()),
                    Stack.read(p,p.getOffHandStack()),Stack.read(p,p.getInventory().getStack(source)));
        }
        boolean matches(PlayerEntity p){
            return p!=null&&p.isAlive()&&!p.isSpectator()&&!p.isUsingItem()&&
                    p.currentScreenHandler==p.playerScreenHandler&&p.currentScreenHandler.getCursorStack().isEmpty()&&
                    slot==p.getInventory().selectedSlot&&equals(read(p,source));
        }
    }
    boolean awaitingReceipt(){return swap!=null||pendingPick!=null;}
    static boolean recoveryDue(long elapsed,int keys,int buttons){
        return elapsed>=500_000_000L&&keys==0&&buttons==0;
    }
    /** A refused swap or a corrected stack can differ from the prediction.
     * Reconcile the same stable inventory on both game threads. Never replay
     * the blocked input or unlock merely because the request timed out. */
    void recover(MinecraftClient client,BooleanSupplier neutral){
        var p=client.player;var server=client.getServer();
        if(!awaitingReceipt()||p==null||server==null||!neutral.getAsBoolean())return;
        long at=checkedAt=System.nanoTime();
        var exchange=swap;var pick=pendingPick;var id=p.getUuid();
        var hands=Hands.read(p,exchange!=null?exchange.slot():pick.source());
        server.execute(()->{
            var owner=server.getPlayerManager().getPlayer(id);
            if(owner==null||owner.getWorld()!=server.getOverworld()||!hands.matches(owner))return;
            client.execute(()->{
                if(client.player!=p||client.getServer()!=server||exchange!=swap||pick!=pendingPick||
                        checkedAt!=at||!neutral.getAsBoolean()||!hands.matches(p))return;
                reset();reconciled++;
            });
        });
    }
    boolean recoveryDue(int keys,int buttons){
        return awaitingReceipt()&&recoveryDue(System.nanoTime()-checkedAt,keys,buttons);
    }
    static boolean blocksWorldEdge(int kind,boolean waitingSwap,boolean waitingPick){
        return kind==7&&(waitingSwap||waitingPick);
    }
    boolean blocksWorldEdge(ClientPlayerEntity player,HudInputProtocol.Event event){
        observe(player);
        if(!blocksWorldEdge(event.kind(),swap!=null,pendingPick!=null))return false;
        blocked++;return true;
    }
    private boolean available(MinecraftClient client,boolean ready){
        var p=client.player;
        observe(p);
        if(!ready||p==null||client.interactionManager==null||client.getNetworkHandler()==null||
                client.currentScreen!=null||client.getOverlay()!=null||client.isPaused()||
                !p.isAlive()||p.isSpectator()||p.isUsingItem()||p.currentScreenHandler!=p.playerScreenHandler||
                !p.currentScreenHandler.getCursorStack().isEmpty()||
                swap!=null||pendingPick!=null){
            blocked++;return false;
        }
        // A rapid Q after F or a storage pick must not discard the unacknowledged hand.
        return true;
    }
    void pick(MinecraftClient client,BlockHitResult hit,boolean ready){
        if(!client.isOnThread())throw new IllegalStateException("Pick outside client thread");
        if(!available(client,ready))return;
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
            pendingPick=new Pick(slot,inv.getStack(slot).copy());
            checkedAt=System.nanoTime();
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
    void reset(){swap=null;pendingPick=null;checkedAt=0;}
    JsonObject evidence(){
        var j=new JsonObject();
        j.addProperty("swap_requests",swaps);j.addProperty("single_drops",singles);
        j.addProperty("corrected_receipts",reconciled);
        j.addProperty("stack_drops",stacks);j.addProperty("empty",empty);j.addProperty("blocked",blocked);
        j.addProperty("pick_hotbar",hotbar);j.addProperty("pick_inventory",inventory);
        j.addProperty("pick_created",created);j.addProperty("pick_missing",missing);
        j.addProperty("pick_misses",misses);j.addProperty("pick_full",full);
        return j;
    }
}
