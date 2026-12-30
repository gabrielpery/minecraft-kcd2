package dev.minecome.gameplay;

import com.google.gson.JsonObject;
import dev.minecome.hud.HudInputProtocol;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.ToolItem;
import net.minecraft.registry.Registries;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.stat.Stats;
import net.minecraft.util.Hand;
import net.minecraft.world.GameMode;

/** Food and drinks through vanilla use, effects and container returns. */
public final class GameplayFoodUse {
    private Object world,server;
    private ClientPlayerEntity player;
    private ClientPlayerInteractionManager interaction;
    private GameMode mode;
    private Hand hand;
    private ItemStack selected=ItemStack.EMPTY,passiveMain=ItemStack.EMPTY;
    private int slot=-1;
    private boolean held,active,enabled;
    private long lastAttempt,starts,drinkStarts,rejected,interruptions,preservedTicks,endedUses;
    private long offhandStarts,offhandInterruptions;
    private String lastResult="idle";
    private Item consuming; // Server thread only.
    private Hand consumingHand;
    private int usesAtStart;
    private long serverConsumptions,offhandConsumptions;
    private record ServerState(long at,long consumptions,long offhandConsumptions,int food,float saturation,float health,String item,int count,boolean using){}
    private volatile ServerState serverState;

    // Yarn 1.21.1+build.3 MinecraftClient.doItemUse 45..90,254..413
    // considers each hand in order. ToolItem (including SwordItem) and
    // MaceItem inherit ordinary Item.use. Their block actions run first.
    public static boolean offhandCandidate(PlayerEntity player){
        if(player==null||!consumable(player.getOffHandStack()))return false;
        var main=player.getMainHandStack();
        return main.isEmpty()||!consumable(main)&&(main.getItem() instanceof ToolItem||main.isOf(Items.MACE));
    }

    /** Claim a consumable only after any interactive block or tool has had priority. */
    public boolean event(MinecraftClient client,HudInputProtocol.Event event,boolean allowed){
        if(event.code()!=1||(event.kind()!=7&&event.kind()!=8))return false;
        if(event.kind()==8){
            if(!held&&!active)return false;
            suspend(client,"released");return true;
        }
        if(client.player==null)return false;
        Hand chosen=consumable(client.player.getMainHandStack())?Hand.MAIN_HAND:
                offhandCandidate(client.player)?Hand.OFF_HAND:null;
        if(chosen==null)return false;
        if(held||active)suspend(client,"new_press");
        if(!allowed||!usable(client)){rejected++;lastResult="unavailable";return true;}
        world=client.world;server=client.getServer();player=client.player;interaction=client.interactionManager;
        mode=interaction.getCurrentGameMode();slot=player.getInventory().selectedSlot;
        hand=chosen;selected=player.getStackInHand(hand).copy();
        passiveMain=hand==Hand.OFF_HAND?player.getMainHandStack().copy():ItemStack.EMPTY;
        held=true;enabled=true;lastAttempt=0;tick(client,allowed);return true;
    }

    /** Run before vanilla input processing and at the controller's normal end-tick. */
    public void tick(MinecraftClient client,boolean allowed){
        enabled=allowed;
        if(!held&&!active)return;
        if(!allowed||!usable(client)||!owns(client)){suspend(client,"authority_or_owner_lost");return;}
        if(mode!=interaction.getCurrentGameMode()){suspend(client,"mode_changed");return;}
        if(slot!=player.getInventory().selectedSlot){suspend(client,"slot_changed");return;}
        if(active&&!player.isUsingItem()){
            active=false;endedUses++;lastResult="vanilla_use_ended";
            // The vanilla server can replace the stack with a bowl, bottle or bucket.
            // Never turn a held food button into an unrelated item/block action.
            if(!ItemStack.areItemsAndComponentsEqual(selected,player.getStackInHand(hand))){
                suspend(client,"food_finished_or_stack_changed");return;
            }
        }
        if(!sameConsumable(client)){suspend(client,"stack_changed");return;}
        if(active){
            if(!usingSelected())
                suspend(client,"active_item_changed");
            return;
        }
        if(!held||player.isUsingItem())return;
        long now=System.nanoTime();if(lastAttempt!=0&&now-lastAttempt<250_000_000L)return;lastAttempt=now;
        var result=GameplayItemUse.interact(client,hand);
        active=result.isAccepted()&&usingSelected();
        if(active){
            starts++;if(hand==Hand.OFF_HAND)offhandStarts++;
            if(drink(selected)){drinkStarts++;lastResult="using_vanilla_drink";}
            else lastResult="using_vanilla_food";
        }
        else{rejected++;lastResult="vanilla_use_rejected";}
    }

    /** Only the inspected handleInputEvents cancellation is suppressed for this live hold. */
    public boolean preserve(MinecraftClient client,boolean authorityFresh){
        if(!authorityFresh||!enabled||!held||!active||!usable(client)||!owns(client)||mode!=interaction.getCurrentGameMode()||
                slot!=player.getInventory().selectedSlot||!sameConsumable(client)||!usingSelected()){
            if(held||active){if(active)interrupted();held=false;active=false;enabled=false;lastResult="continuation_rejected";}
            // The redirect invokes vanilla stopUsingItem itself on this false path.
            return false;
        }
        preservedTicks++;return true;
    }

    public void suspend(MinecraftClient client){suspend(client,"suspended");}
    private void suspend(MinecraftClient client,String reason){
        boolean wasHeld=held||active;
        // A stale food hold must not release a newly active bow or trident.
        if(active&&player!=null&&usingSelected()){
            if(owns(client)&&client.isOnThread())interaction.stopUsingItem(player);
            else player.stopUsingItem(); // Drop local old-owner state without sending on another world's connection.
            interrupted();
        }
        held=false;active=false;enabled=false;
        if(wasHeld)lastResult=reason;
    }
    private void interrupted(){interruptions++;if(hand==Hand.OFF_HAND)offhandInterruptions++;}
    private boolean usingSelected(){
        return player.isUsingItem()&&player.getActiveHand()==hand&&
                ItemStack.areItemsAndComponentsEqual(selected,player.getActiveItem());
    }

    /** Read-only evidence from the same owned server player as the block controller. */
    public void observe(ServerPlayerEntity player){
        if(!player.getServer().isOnThread())throw new IllegalStateException("Food observation requires server thread");
        var stack=player.getMainHandStack();
        // PlayerEntity.eatFood and the drink finishUsing methods advance
        // Stats.USED, but BlockItem.place can also use the same stat for
        // carrots and potatoes. Count only a use observed as eating/drinking.
        var active=player.isUsingItem()?player.getActiveItem():ItemStack.EMPTY;
        Item next=consumable(active)?active.getItem():null;
        Hand nextHand=next==null?null:player.getActiveHand();
        if(next!=consuming||nextHand!=consumingHand){
            if(consuming!=null&&player.getStatHandler().getStat(Stats.USED,consuming)>usesAtStart){
                serverConsumptions++;if(consumingHand==Hand.OFF_HAND)offhandConsumptions++;
            }
            consuming=next;consumingHand=nextHand;
            if(next!=null)usesAtStart=player.getStatHandler().getStat(Stats.USED,next);
        }
        serverState=new ServerState(System.nanoTime(),serverConsumptions,offhandConsumptions,player.getHungerManager().getFoodLevel(),
            player.getHungerManager().getSaturationLevel(),player.getHealth(),Registries.ITEM.getId(stack.getItem()).toString(),stack.getCount(),player.isUsingItem());
    }

    public JsonObject evidence(MinecraftClient client){
        var j=new JsonObject();j.addProperty("schema",1);j.addProperty("kind","minecome_gameplay_food_use_v1");
        j.addProperty("held",held);j.addProperty("active",active);j.addProperty("starts",starts);j.addProperty("drink_starts",drinkStarts);j.addProperty("rejected",rejected);
        j.addProperty("interruptions",interruptions);j.addProperty("preserved_ticks",preservedTicks);j.addProperty("client_ended_uses",endedUses);
        j.addProperty("last_result",lastResult);j.addProperty("controls_released",!held&&!active);j.addProperty("synthetic_use_key",false);
        j.addProperty("health_food_stack_written_directly",false);j.addProperty("main_hand_only",false);
        j.addProperty("offhand_starts",offhandStarts);j.addProperty("offhand_interruptions",offhandInterruptions);
        var observed=serverState;
        if(observed!=null){j.addProperty("server_consumptions",observed.consumptions());j.addProperty("server_observation_age_ms",(System.nanoTime()-observed.at())/1_000_000L);
            j.addProperty("offhand_server_consumptions",observed.offhandConsumptions());
            j.addProperty("food_server",observed.food());j.addProperty("saturation_server",observed.saturation());j.addProperty("health_server",observed.health());
            j.addProperty("selected_item_server",observed.item());j.addProperty("selected_count_server",observed.count());j.addProperty("server_using_item",observed.using());}
        if(client.player!=null){var stack=client.player.getMainHandStack();j.addProperty("selected_item",Registries.ITEM.getId(stack.getItem()).toString());
            j.addProperty("selected_count",stack.getCount());j.addProperty("client_using_item",client.player.isUsingItem());
            j.addProperty("food_client",client.player.getHungerManager().getFoodLevel());j.addProperty("health_client",client.player.getHealth());}
        return j;
    }
    private boolean owns(MinecraftClient client){return client.world==world&&client.player==player&&client.getServer()==server&&client.interactionManager==interaction;}
    private boolean sameConsumable(MinecraftClient client){
        var stack=client.player.getStackInHand(hand);
        return consumable(stack)&&ItemStack.areItemsAndComponentsEqual(selected,stack)&&
                (hand==Hand.MAIN_HAND||ItemStack.areEqual(passiveMain,client.player.getMainHandStack()));
    }
    private static boolean consumable(ItemStack stack){
        return !stack.isEmpty()&&(stack.contains(DataComponentTypes.FOOD)||drink(stack));
    }
    private static boolean drink(ItemStack stack){
        // ThrowablePotionItem inherits PotionItem. Never start a splash or
        // lingering projectile by treating every potion subclass as a drink.
        return stack.isOf(Items.POTION)||stack.isOf(Items.MILK_BUCKET)||
            stack.isOf(Items.HONEY_BOTTLE)||stack.isOf(Items.OMINOUS_BOTTLE);
    }
    private static boolean usable(MinecraftClient client){return client.isOnThread()&&client.world!=null&&client.player!=null&&client.player.isAlive()&&!client.player.isSpectator()&&
        client.interactionManager!=null&&client.getServer()!=null&&client.isIntegratedServerRunning()&&client.currentScreen==null&&client.getOverlay()==null&&!client.isPaused();}
}
