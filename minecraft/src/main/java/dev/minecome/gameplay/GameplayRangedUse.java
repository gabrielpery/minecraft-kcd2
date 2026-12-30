package dev.minecome.gameplay;

import com.google.gson.JsonObject;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.mojang.serialization.JsonOps;
import net.minecraft.registry.RegistryOps;
import net.minecraft.registry.RegistryWrapper;
import dev.minecome.hud.HudInputProtocol;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.ClientPlayerInteractionManager;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ToolItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.CrossbowItem;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ChargedProjectilesComponent;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.enchantment.EnchantmentHelper;
import dev.minecome.terrain.GameplayGlideSafety;
import net.minecraft.text.Text;
import net.minecraft.item.Items;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.world.GameMode;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Vanilla bow, crossbow and thrown trident input. Only use/release may load or create projectiles.
 * Pinned Yarn1.21.1+build.3 CrossbowItem.use fires charged stacks immediately;
 * onStoppedUsing loads after getPullTime (including Quick Charge). usageTick
 * only handles sounds. Inspected bytecode: runtime/evidence/crossbow-input-source-20261114/.
 */
public final class GameplayRangedUse {
    private record Cancel(UUID id) implements CustomPayload {
        private static final Id<Cancel> ID=new Id<>(Identifier.of("minecome","cancel_bow_use"));
        private static final PacketCodec<RegistryByteBuf,Cancel> CODEC=PacketCodec.of(
            (value,buf)->buf.writeUuid(value.id()),buf->new Cancel(buf.readUuid()));
        @Override public Id<Cancel> getId(){return ID;}
    }
    // Each snapshot belongs to the server that observed it. Client code
    // compares registry keys only and never calls into a ServerPlayerEntity.
    private record Passive(ItemStack stack,JsonElement identity,int count){}
    // One opaque identity per continuous server-observed charge in a physical
    // slot. Only the client remembers which identities have already been used.
    private record ServerOwner(long at,ServerPlayerEntity player,Object world,Object server,UUID id,
            int slot,Hand hand,ItemStack stack,JsonElement identity,Passive passive,String unsupported,Object charge,boolean wet){}
    private static final class Cancellation {
        final ServerOwner owner;final long at=System.nanoTime();
        volatile boolean done;volatile String failure;
        Cancellation(ServerOwner owner){this.owner=owner;}
    }
    private static final ConcurrentHashMap<UUID,Cancellation> cancellations=new ConcurrentHashMap<>();
    private static boolean registered;
    public static boolean enabled(){return GameplayMode.rangedUseEnabled(System.getProperties());}

    /** Fabric's typed receiver runs on the server thread, in packet order. */
    public static void register(){
        if(registered)return;registered=true;
        PayloadTypeRegistry.playC2S().register(Cancel.ID,Cancel.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Cancel.ID,(payload,context)->{
            var pending=cancellations.remove(payload.id());if(pending==null)return;
            try{
                var p=context.player();var owner=pending.owner;
                if(!enabled()||!context.server().isOnThread()||p!=owner.player()||p.getWorld()!=owner.world()||p.getServer()!=context.server()||
                    System.nanoTime()-pending.at>2_000_000_000L)throw new IllegalStateException("Bow cancellation owner or deadline changed");
                if(p.isUsingItem()){
                    if(p.getActiveHand()!=owner.hand()||owner.hand()==Hand.MAIN_HAND&&p.getInventory().selectedSlot!=owner.slot()||
                        !ranged(p.getActiveItem())||!ItemStack.areItemsAndComponentsEqual(owner.stack(),p.getActiveItem()))
                        throw new IllegalStateException("Bow cancellation active stack changed");
                    // Pinned LivingEntity.clearActiveItem does not call BowItem.onStoppedUsing.
                    // A RELEASE_USE_ITEM packet would fire, including on lost focus/inventory.
                    p.clearActiveItem();
                }
            }catch(Exception e){pending.failure=e.toString();}finally{pending.done=true;}
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server->cancellations.forEach((id,pending)->{
            // A disconnected connection may never deliver its queued cancel.
            // Release old player/world references without touching stopped state.
            if(pending.owner.player().getServer()==server&&cancellations.remove(id,pending))pending.done=true;
        }));
    }

    private Object world,server;private ClientPlayerEntity player;private ClientPlayerInteractionManager interaction;
    private GameMode mode;private int slot=-1;private ItemStack selected=ItemStack.EMPTY;
    private ItemStack passiveMain=ItemStack.EMPTY;
    private long offhandStarts,offhandFires;
    private boolean held,active,fired;private long starts,releases,cancelled,rejected,preserved,crossbowLoadReleases,crossbowFires,tridentReleases,unsupported,riptideReleases,dryStarts,unsafeReleases;
    private record Weapons(int selected,ServerOwner[] slots,ServerOwner offhand) {
        private static final ServerOwner[] NONE=new ServerOwner[0];
        private static final Weapons EMPTY=new Weapons(-1,NONE,null);
        ServerOwner slot(int index){return index>=0&&index<slots.length?slots[index]:null;}
        ServerOwner get(Hand hand,int index){return hand==Hand.OFF_HAND?offhand:slot(index);}
    }
    private String result="idle";private volatile Weapons observed=Weapons.EMPTY;private ServerOwner drawOwner;
    private volatile long encodes,reuses;
    private long quickUses,staleFiresBlocked;
    private final Object[] spentCharges=new Object[PlayerInventory.getHotbarSize()+1];
    private int chargeSlot(Hand hand,int slot){return hand==Hand.OFF_HAND?spentCharges.length-1:slot;}
    private boolean firePending(){
        var weapons=observed;
        for(int i=0;i<spentCharges.length;i++){
            if(spentCharges[i]==null)continue;
            var owner=i==spentCharges.length-1?weapons.offhand():weapons.slot(i);
            if(owner!=null&&owner.charge()==spentCharges[i])return true;
        }
        return false;
    }
    private Cancellation cancellation;private UUID cancellationId;

    /** Workstations, entity actions and usable main hands take priority. */
    public boolean event(MinecraftClient client,HudInputProtocol.Event event,boolean allowed){
        if(!enabled()||event.code()!=1||(event.kind()!=7&&event.kind()!=8))return false;
        if(event.kind()==8){
            if(!held&&!active&&cancellation==null)return false;
            if(fired){held=false;fired=false;return true;}
            if(held&&active&&valid(client,allowed)){
                // Inspected ClientPlayerInteractionManager sends vanilla RELEASE_USE_ITEM;
                // BowItem fires; CrossbowItem loads. Vanilla owns ammunition,
                // Quick Charge, Multishot, durability and the charged component.
                boolean crossbow=selected.isOf(Items.CROSSBOW);
                boolean spin=riptideLevel(selected)>0;
                if(spin&&!safeSpinRelease(client)){
                    suspend(client);unsafeReleases++;result="riptide_cancelled";return true;
                }
                interaction.stopUsingItem(player);releases++;held=false;active=false;
                if(crossbow){crossbowLoadReleases++;result="released_vanilla_crossbow_charge";}
                // Yarn 1.21.1+build.3 TridentItem.onStoppedUsing, bytecode 17..210:
                // vanilla checks charge and durability, damages the weapon, spawns
                // its exact stack in the projectile and removes it in Survival.
                else if(spin){riptideReleases++;result="released_vanilla_riptide";}
                else if(selected.isOf(Items.TRIDENT)){tridentReleases++;result="released_vanilla_trident";}
                else result="released_vanilla_bow";
            }else suspend(client);
            return true;
        }
        Hand chosen=choose(client.player);
        if(chosen==null)return false;
        settleCancellation();
        if(held||active)return true;
        // A number key or wheel and use can arrive before the next server tick.
        // Yarn 1.21.1+build.3 ClientPlayerInteractionManager.interactItem 15
        // calls syncSelectedSlot (14..42) before sending the use. The server
        // applies onUpdateSelectedSlot 9..101 on the same ordered connection.
        // Admit only the exact ranged stack already observed in that slot.
        var hotbar=observed;
        int index=client.player.getInventory().selectedSlot;
        if(index<0||index>=spentCharges.length-1){rejected++;result="bow_unavailable";return true;}
        var owner=hotbar.get(chosen,index);
        var weapon=client.player.getStackInHand(chosen);
        boolean loaded=weapon.isOf(Items.CROSSBOW)&&CrossbowItem.isCharged(weapon);
        int location=chargeSlot(chosen,index);
        // CrossbowItem.shootAll (1.21.1, 0..33) consumes only on the server.
        // Client slot changes, focus loss and button-up are not acknowledgments.
        // If the server has discharged but the client still displays the old
        // charge, swallow the click as well. A different load can fire at once.
        if(loaded&&spentCharges[location]!=null&&
                (owner==null||owner.charge()==null||owner.charge()==spentCharges[location])){
            staleFiresBlocked++;result="ignored_spent_crossbow";return true;
        }
        long now=System.nanoTime();
        if(cancellation!=null||!allowed||!usable(client)||client.player.isUsingItem()||
                !GameplayMode.bowFixtureEnabled(System.getProperties())&&!GameplayProjectiles.readyForDraw(client)||
                owner==null||loaded!=(owner.charge()!=null)||now<owner.at()||now-owner.at()>500_000_000L||!matches(client,owner)||
                !ClientPlayNetworking.canSend(Cancel.ID)){
            rejected++;result="bow_unavailable";return true;
        }
        int level=riptideLevel(weapon);
        String unsupportedReason=unsupportedUse(client.player,weapon);
        if(unsupportedReason==null)unsupportedReason=owner.unsupported();
        if(unsupportedReason==null&&level>0&&!GameplayGlideSafety.canUseRiptide(client.player))
            unsupportedReason="trident_riptide_requires_exploration";
        if(unsupportedReason!=null){
            rejected++;unsupported++;result=unsupportedReason;
            client.player.sendMessage(Text.literal(switch(unsupportedReason){
                case "trident_riptide_requires_exploration" -> "MineCome: Riptide needs an active exploration session.";
                case "trident_riptide_unsupported" -> "MineCome: tridents support Riptide I to III.";
                case "crossbow_piercing_unsupported" -> "MineCome: crossbows support Piercing I to IV.";
                default -> "MineCome: load arrows or standard flight 1–3 fireworks with up to seven stars.";
            }),true);
            return true;
        }
        // Yarn 1.21.1+build.3 TridentItem.use (24..47) declines a dry start.
        // Check both owners to avoid starting a predicted use across a dry edge.
        if(level>0&&(!client.player.isTouchingWaterOrRain()||!owner.wet())){
            dryStarts++;rejected++;result="trident_riptide_dry";
            client.player.sendMessage(Text.literal("MineCome: stand in water or rain to use Riptide."),true);
            return true;
        }
        world=client.world;server=client.getServer();player=client.player;interaction=client.interactionManager;
        mode=interaction.getCurrentGameMode();slot=player.getInventory().selectedSlot;selected=weapon.copy();drawOwner=owner;
        passiveMain=chosen==Hand.OFF_HAND?player.getMainHandStack().copy():ItemStack.EMPTY;
        held=true;fired=false;var accepted=GameplayItemUse.interact(client,chosen);
        if(accepted.isAccepted()&&hotbar.selected()!=slot)quickUses++;
        active=accepted.isAccepted()&&!loaded&&player.isUsingItem()&&player.getActiveHand()==chosen&&ranged(player.getActiveItem());
        if(chosen==Hand.OFF_HAND){
            if(active)offhandStarts++;
            if(loaded&&accepted.isAccepted())offhandFires++;
        }
        if(loaded&&accepted.isAccepted()){
            // Charged crossbow use consumes the charge immediately, without an
            // active-use interval. Swallow its later button-up; do not cancel,
            // send a release, reload it, or edit its charged component ourselves.
            fired=true;spentCharges[location]=owner.charge();crossbowFires++;result="fired_vanilla_crossbow";
        }else if(active){starts++;result=selected.isOf(Items.CROSSBOW)?"charging_vanilla_crossbow":selected.isOf(Items.TRIDENT)?"charging_vanilla_trident":"drawing_vanilla_bow";}else{
            // interactItem already sent a packet even when client prediction
            // rejected it. Cancel in order in case server ammunition differed.
            rejected++;suspend(client);result="vanilla_bow_rejected";
        }
        return true;
    }
    public void tick(MinecraftClient client,boolean allowed){
        if(!enabled())return;settleCancellation();
        if(fired){if(!allowed||!usable(client)||!owns(client)){held=false;fired=false;}return;}
        if((held||active)&&!valid(client,allowed))suspend(client);
    }
    /** Returns true also when cancelling here: the redirect must NOT send release. */
    public boolean interceptVanillaStop(MinecraftClient client,boolean allowed){
        if(!enabled())return false;
        if(cancellation!=null&&owns(client)){
            // A late USING_ITEM tracker update must not turn a pending cancel
            // back into RELEASE_USE_ITEM. The normal tick settles/raises an ACK
            // failure inside Session's cleanup boundary, never from this mixin.
            if(player.isUsingItem()&&player.getActiveHand()==cancellation.owner.hand()&&ranged(player.getActiveItem()))player.clearActiveItem();
            return true;
        }
        if(!held&&!active)return false;
        if(fired)return true;
        if(valid(client,allowed)){preserved++;return true;}
        suspend(client);return true;
    }
    public void suspend(MinecraftClient client){
        if(!held&&!active)return;
        if(fired){held=false;active=false;fired=false;return;}
        try{
            if(drawOwner!=null&&owns(client)&&client.getNetworkHandler()!=null&&ClientPlayNetworking.canSend(Cancel.ID)){
                cancellation=new Cancellation(drawOwner);cancellationId=UUID.randomUUID();cancellations.put(cancellationId,cancellation);
                // Same connection as the preceding use packet. No server.execute race,
                // invented slot switch, release packet or artificial projectile.
                try{ClientPlayNetworking.send(new Cancel(cancellationId));cancelled++;}
                catch(RuntimeException failed){cancellations.remove(cancellationId,cancellation);cancellation=null;cancellationId=null;throw failed;}
            }
        }finally{
            if(player!=null&&client.isOnThread()&&player.isUsingItem()&&drawOwner!=null&&player.getActiveHand()==drawOwner.hand()&&ranged(player.getActiveItem()))player.clearActiveItem();
            held=false;active=false;result="bow_cancelled_without_release";
        }
    }
    private void settleCancellation(){
        var pending=cancellation;if(pending==null)return;
        if(pending.done){cancellation=null;cancellationId=null;if(pending.failure!=null)throw new IllegalStateException(pending.failure);}
        else if(System.nanoTime()-pending.at>2_000_000_000L){cancellations.remove(cancellationId,pending);throw new IllegalStateException("Bow cancellation was not acknowledged");}
    }
    public void observe(ServerPlayerEntity player){
        if(!enabled())return;if(!player.getServer().isOnThread())throw new IllegalStateException("Bow observation requires server thread");
        if(!player.isAlive()){observed=Weapons.EMPTY;return;}
        var inventory=player.getInventory();
        int size=PlayerInventory.getHotbarSize();
        var before=observed;long now=System.nanoTime();
        ServerOwner[] slots=null;
        for(int i=0;i<size;i++){
            var current=inventory.getStack(i);
            if(!ranged(current))continue;
            if(slots==null)slots=new ServerOwner[size];
            slots[i]=snapshot(player,current,Hand.MAIN_HAND,i,now,before.slot(i));
        }
        var offStack=player.getOffHandStack();
        // Even an ineligible main hand may temporarily hide the fired crossbow.
        // Track its charge until the server actually removes or changes it.
        ServerOwner off=offhandCandidate(player)||offStack.isOf(Items.CROSSBOW)&&CrossbowItem.isCharged(offStack)?
                snapshot(player,offStack,Hand.OFF_HAND,inventory.selectedSlot,now,before.offhand()):null;
        observed=slots==null&&off==null?Weapons.EMPTY:
                new Weapons(inventory.selectedSlot,slots==null?Weapons.NONE:slots,off);
    }
    private ServerOwner snapshot(ServerPlayerEntity player,ItemStack current,Hand hand,int index,long now,ServerOwner old){
        // Never reuse a registry key across worlds, stack changes or owners.
        boolean owner=old!=null&&old.player()==player&&old.world()==player.getWorld();
        boolean same=owner&&ItemStack.areEqual(old.stack(),current);
        var stack=same?old.stack():current.copy();
        var registries=player.getWorld().getRegistryManager();
        var key=same?old.identity():componentIdentity(stack,registries);
        if(same)reuses++;else encodes++;
        Passive passive=null;
        if(hand==Hand.OFF_HAND&&offhandCandidate(player)){
            var main=player.getMainHandStack();
            var previous=owner?old.passive():null;
            passive=previous!=null&&ItemStack.areEqual(previous.stack(),main)?previous:
                    new Passive(main.copy(),componentIdentity(main,registries),main.getCount());
        }
        // Recheck ammunition on every uncharged crossbow observation.
        boolean charged=stack.isOf(Items.CROSSBOW)&&CrossbowItem.isCharged(stack);
        Object charge=charged?(same?old.charge():new Object()):null;
        String reason=same&&(!stack.isOf(Items.CROSSBOW)||charged)?old.unsupported():unsupportedUse(player,stack);
        return new ServerOwner(now,player,player.getWorld(),player.getServer(),player.getUuid(),index,hand,stack,key,
                passive,reason,charge,stack.isOf(Items.TRIDENT)&&player.isTouchingWaterOrRain());
    }
    private static boolean matches(MinecraftClient c,ServerOwner owner){
        var p=c.player;
        if(owner.server()!=c.getServer()||!owner.id().equals(p.getUuid())||owner.slot()!=p.getInventory().selectedSlot)return false;
        var registries=c.world.getRegistryManager();
        if(!owner.identity().equals(componentIdentity(p.getStackInHand(owner.hand()),registries)))return false;
        if(owner.hand()==Hand.MAIN_HAND)return true;
        var main=p.getMainHandStack();
        return owner.passive()!=null&&main.getCount()==owner.passive().count()&&owner.passive().identity().equals(componentIdentity(main,registries));
    }
    public JsonObject evidence(){
        var j=new JsonObject();j.addProperty("experimental_fixture_only",GameplayMode.bowFixtureEnabled(System.getProperties()));j.addProperty("enabled",enabled());j.addProperty("held",held);j.addProperty("active",active);
        j.addProperty("same_tick_uses",quickUses);j.addProperty("identity_encodes",encodes);j.addProperty("identity_reuses",reuses);
        j.addProperty("offhand_starts",offhandStarts);j.addProperty("offhand_fires",offhandFires);
        j.addProperty("crossbow_fire_pending",firePending());j.addProperty("stale_fires_blocked",staleFiresBlocked);j.addProperty("crossbow_load_releases",crossbowLoadReleases);j.addProperty("crossbow_fires",crossbowFires);j.addProperty("unsupported",unsupported);
        j.addProperty("riptide_releases",riptideReleases);j.addProperty("riptide_dry",dryStarts);j.addProperty("riptide_cancelled",unsafeReleases);
        j.addProperty("trident_releases",tridentReleases);j.addProperty("starts",starts);j.addProperty("vanilla_releases",releases);j.addProperty("cancellations",cancelled);j.addProperty("rejected",rejected);j.addProperty("preserved_ticks",preserved);
        j.addProperty("cancel_pending",cancellation!=null&&!cancellation.done);j.addProperty("last_result",result);j.addProperty("synthetic_use_key",false);j.addProperty("projectiles_created_directly",false);return j;
    }
    private boolean valid(MinecraftClient client,boolean allowed){
        if(!allowed||!usable(client)||!owns(client)||mode!=interaction.getCurrentGameMode()||drawOwner==null||
                slot!=player.getInventory().selectedSlot||!player.isUsingItem())return false;
        var hand=drawOwner.hand();
        return hand==choose(player)&&player.getActiveHand()==hand&&
                (hand==Hand.MAIN_HAND||ItemStack.areEqual(passiveMain,player.getMainHandStack()))&&
                ItemStack.areEqual(selected,player.getStackInHand(hand))&&unsupportedUse(player,selected)==null&&
                ItemStack.areItemsAndComponentsEqual(selected,player.getActiveItem());
    }
    private boolean owns(MinecraftClient client){return client.world==world&&client.player==player&&client.getServer()==server&&client.interactionManager==interaction;}
    /** Registry-key identity for comparing snapshots from separate client/server
     * registries. Enchantment RegistryEntry references are world-local, so raw
     * component equality can reject an otherwise identical synchronized weapon.
     * Pinned ItemStack.UNCOUNTED_CODEC preserves the complete persistent item
     * component changes, including enchantment levels and charged arrow data;
     * only stack count is excluded, matching areItemsAndComponentsEqual.
     * Call on the stack's owning thread with that world's registry lookup.
     */
    public static JsonElement componentIdentity(ItemStack stack,RegistryWrapper.WrapperLookup registries){
        if(stack.isEmpty())return JsonNull.INSTANCE;
        return ItemStack.UNCOUNTED_CODEC.encodeStart(RegistryOps.of(JsonOps.INSTANCE,registries),stack).getOrThrow();
    }
    private static Hand choose(PlayerEntity p){
        if(p==null)return null;
        return ranged(p.getMainHandStack())?Hand.MAIN_HAND:offhandCandidate(p)?Hand.OFF_HAND:null;
    }
    // Yarn 1.21.1+build.3 MinecraftClient.doItemUse tries MAIN_HAND first.
    // Tool use on compatible blocks is routed earlier by GameplayBlocks.
    static boolean offhandCandidate(PlayerEntity p){
        var off=p.getOffHandStack();
        if(!ranged(off))return false;
        var main=p.getMainHandStack();
        if(main.isEmpty())return true;
        if(main.contains(DataComponentTypes.FOOD))return false;
        return main.getItem() instanceof ToolItem||main.isOf(Items.MACE)||main.getItem().getClass()==Item.class||
                arrow(main)||off.isOf(Items.CROSSBOW)&&main.isOf(Items.FIREWORK_ROCKET)&&!p.isFallFlying();
    }
    private static boolean ranged(ItemStack stack){return stack.isOf(Items.BOW)||stack.isOf(Items.CROSSBOW)||stack.isOf(Items.TRIDENT);}
    private static boolean arrow(ItemStack stack){return stack.isOf(Items.ARROW)||stack.isOf(Items.SPECTRAL_ARROW)||stack.isOf(Items.TIPPED_ARROW);}
    private static int riptideLevel(ItemStack stack){
        if(stack.isOf(Items.TRIDENT))for(var e:stack.getEnchantments().getEnchantmentEntries())
            if(e.getKey().matchesKey(Enchantments.RIPTIDE))return e.getIntValue();
        return 0;
    }
    /** Yarn 1.21.1+build.3 TridentItem.onStoppedUsing (30..404) checks
     * ten ticks and wetness, applies durability, adds the spin velocity, and
     * lifts grounded players. Do not simulate any of those actions here. */
    private boolean safeSpinRelease(MinecraftClient client){
        var weapons=observed;
        // TridentItem.onStoppedUsing (Yarn 1.21.1+build.3, 98..104 and 371)
        // damages the active hand and starts the spin with that same stack.
        // An offhand release also needs the server's current passive stack.
        var snapshot=weapons.get(drawOwner.hand(),weapons.selected());
        if(snapshot==null||snapshot.hand()!=drawOwner.hand()||snapshot.player()!=drawOwner.player()||snapshot.slot()!=slot||!snapshot.wet()||
                !snapshot.identity().equals(drawOwner.identity())||!matches(client,snapshot)||!player.isTouchingWaterOrRain()||
                !GameplayGlideSafety.canUseRiptide(player))return false;
        long age=System.nanoTime()-snapshot.at();
        float strength=EnchantmentHelper.getTridentSpinAttackStrength(selected,player);
        return age>=0&&age<500_000_000L&&strength>0&&
                player.getVelocity().length()+strength<=GameplayGlideSafety.MAX_STEP;
    }
    private static String unsupportedUse(PlayerEntity player,ItemStack stack){
        if(riptideLevel(stack)>3)return "trident_riptide_unsupported";
        if(!stack.isOf(Items.CROSSBOW))return null;
        for(var enchantment:stack.getEnchantments().getEnchantmentEntries())
            if(enchantment.getKey().matchesKey(Enchantments.PIERCING)&&enchantment.getIntValue()>GameplayPiercingProtocol.MAX_LEVEL)return "crossbow_piercing_unsupported";
        var charged=stack.getOrDefault(DataComponentTypes.CHARGED_PROJECTILES,ChargedProjectilesComponent.DEFAULT);
        if(!charged.isEmpty()){
            // Vanilla selects one launch speed for the entire charge.
            // Reject mixed or oversized command-created loads before use.
            var rounds=charged.getProjectiles();
            boolean rockets=rounds.getFirst().isOf(Items.FIREWORK_ROCKET);
            if(rounds.size()>3)
                return "crossbow_projectile_unsupported";
            for(var round:rounds)if(rockets?!GameplayCrossbowRockets.compatible(round):!arrow(round))
                return "crossbow_projectile_unsupported";
        }else{
            var ammunition=player.getProjectileType(stack);
            if(!ammunition.isEmpty()&&!arrow(ammunition)&&!GameplayCrossbowRockets.compatible(ammunition))
                return "crossbow_projectile_unsupported";
        }
        return null;
    }
    private static boolean usable(MinecraftClient client){return client.isOnThread()&&client.world!=null&&client.player!=null&&client.player.isAlive()&&!client.player.isSpectator()&&
        client.interactionManager!=null&&client.getServer()!=null&&client.isIntegratedServerRunning()&&client.currentScreen==null&&client.getOverlay()==null&&!client.isPaused();}
}
