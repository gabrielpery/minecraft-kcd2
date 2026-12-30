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
    private record ServerOwner(long at,ServerPlayerEntity player,Object world,int slot,ItemStack stack,JsonElement identity,String unsupported,boolean wet){}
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
                    if(p.getActiveHand()!=Hand.MAIN_HAND||p.getInventory().selectedSlot!=owner.slot()||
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
    private boolean held,active,fired,firePending;private long firedAt;private long starts,releases,cancelled,rejected,preserved,crossbowLoadReleases,crossbowFires,tridentReleases,unsupported,riptideReleases,dryStarts,unsafeReleases;
    private record Weapons(int selected,ServerOwner[] slots) {
        private static final Weapons EMPTY=new Weapons(-1,new ServerOwner[0]);
        ServerOwner slot(int index){return index>=0&&index<slots.length?slots[index]:null;}
        ServerOwner current(){return slot(selected);}
    }
    private String result="idle";private volatile Weapons observed=Weapons.EMPTY;private ServerOwner drawOwner;
    private volatile long encodes,reuses;
    private long quickUses;
    private Cancellation cancellation;private UUID cancellationId;

    /** Main-hand ranged weapons; workstation block use remains ahead of this path. */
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
                if(spin&&!safeSpinRelease()){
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
        if(!ranged(client))return false;
        settleCancellation();settleFire(client);
        if(held||active||firePending)return true;
        // A number key or wheel and use can arrive before the next server tick.
        // Yarn 1.21.1+build.3 ClientPlayerInteractionManager.interactItem 15
        // calls syncSelectedSlot (14..42) before sending the use. The server
        // applies onUpdateSelectedSlot 9..101 on the same ordered connection.
        // Admit only the exact ranged stack already observed in that slot.
        var hotbar=observed;
        var owner=hotbar.slot(client.player.getInventory().selectedSlot);long now=System.nanoTime();
        if(cancellation!=null||!allowed||!usable(client)||!GameplayMode.bowFixtureEnabled(System.getProperties())&&!GameplayProjectiles.readyForDraw(client)||owner==null||now<owner.at()||now-owner.at()>500_000_000L||
            owner.player().getServer()!=client.getServer()||!owner.player().getUuid().equals(client.player.getUuid())||
            owner.slot()!=client.player.getInventory().selectedSlot||!owner.identity().equals(componentIdentity(client.player.getMainHandStack(),client.world.getRegistryManager()))||
            !ClientPlayNetworking.canSend(Cancel.ID)){
            rejected++;result="bow_unavailable";return true;
        }
        int level=riptideLevel(client.player.getMainHandStack());
        String unsupportedReason=unsupportedUse(client.player);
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
        mode=interaction.getCurrentGameMode();slot=player.getInventory().selectedSlot;selected=player.getMainHandStack().copy();drawOwner=owner;
        boolean loaded=selected.isOf(Items.CROSSBOW)&&CrossbowItem.isCharged(selected);
        held=true;fired=false;var accepted=GameplayItemUse.interact(client,Hand.MAIN_HAND);
        if(accepted.isAccepted()&&hotbar.selected()!=slot)quickUses++;
        active=accepted.isAccepted()&&!loaded&&player.isUsingItem()&&player.getActiveHand()==Hand.MAIN_HAND&&ranged(player.getActiveItem());
        if(loaded&&accepted.isAccepted()){
            // Charged crossbow use consumes the charge immediately, without an
            // active-use interval. Swallow its later button-up; do not cancel,
            // send a release, reload it, or edit its charged component ourselves.
            fired=true;firePending=true;firedAt=now;crossbowFires++;result="fired_vanilla_crossbow";
        }else if(active){starts++;result=selected.isOf(Items.CROSSBOW)?"charging_vanilla_crossbow":selected.isOf(Items.TRIDENT)?"charging_vanilla_trident":"drawing_vanilla_bow";}else{
            // interactItem already sent a packet even when client prediction
            // rejected it. Cancel in order in case server ammunition differed.
            rejected++;suspend(client);result="vanilla_bow_rejected";
        }
        return true;
    }
    public void tick(MinecraftClient client,boolean allowed){
        if(!enabled())return;settleCancellation();settleFire(client);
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
            if(player.isUsingItem()&&player.getActiveHand()==Hand.MAIN_HAND&&ranged(player.getActiveItem()))player.clearActiveItem();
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
            if(player!=null&&client.isOnThread()&&player.isUsingItem()&&player.getActiveHand()==Hand.MAIN_HAND&&ranged(player.getActiveItem()))player.clearActiveItem();
            held=false;active=false;result="bow_cancelled_without_release";
        }
    }
    private void settleFire(MinecraftClient client){
        if(!firePending)return;
        var owner=observed.current();
        // CrossbowItem.shootAll mutates the charged component only on the
        // server. Do not treat a second quick click against stale client/server
        // snapshots as another loaded shot (the server would begin a new draw).
        if(!owns(client)||!ranged(client)){firePending=false;return;}
        if(owner!=null&&owner.at()>firedAt&&owner.player().getUuid().equals(player.getUuid())&&
            owner.slot()==player.getInventory().selectedSlot&&
            owner.identity().equals(componentIdentity(player.getMainHandStack(),client.world.getRegistryManager()))&&
            (owner.slot()!=slot||!CrossbowItem.isCharged(owner.stack())))firePending=false;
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
            // Reuse immutable snapshots only inside the same registry and
            // generation. A changed charge, damage or enchantment invalidates
            // the key. Ammunition and wetness can change independently.
            var old=before.slot(i);
            boolean same=old!=null&&old.player()==player&&old.world()==player.getWorld()&&
                    ItemStack.areItemsAndComponentsEqual(old.stack(),current);
            var stack=same?old.stack():current.copy();
            var key=same?old.identity():componentIdentity(stack,player.getWorld().getRegistryManager());
            if(same)reuses++;else encodes++;
            String reason=same&&(!stack.isOf(Items.CROSSBOW)||CrossbowItem.isCharged(stack))?
                    old.unsupported():unsupportedUse(player,stack);
            slots[i]=new ServerOwner(now,player,player.getWorld(),i,stack,key,reason,
                    stack.isOf(Items.TRIDENT)&&player.isTouchingWaterOrRain());
        }
        observed=slots==null?Weapons.EMPTY:new Weapons(inventory.selectedSlot,slots);
    }
    public JsonObject evidence(){
        var j=new JsonObject();j.addProperty("experimental_fixture_only",GameplayMode.bowFixtureEnabled(System.getProperties()));j.addProperty("enabled",enabled());j.addProperty("held",held);j.addProperty("active",active);
        j.addProperty("same_tick_uses",quickUses);j.addProperty("identity_encodes",encodes);j.addProperty("identity_reuses",reuses);
        j.addProperty("crossbow_fire_pending",firePending);j.addProperty("crossbow_load_releases",crossbowLoadReleases);j.addProperty("crossbow_fires",crossbowFires);j.addProperty("unsupported",unsupported);
        j.addProperty("riptide_releases",riptideReleases);j.addProperty("riptide_dry",dryStarts);j.addProperty("riptide_cancelled",unsafeReleases);
        j.addProperty("trident_releases",tridentReleases);j.addProperty("starts",starts);j.addProperty("vanilla_releases",releases);j.addProperty("cancellations",cancelled);j.addProperty("rejected",rejected);j.addProperty("preserved_ticks",preserved);
        j.addProperty("cancel_pending",cancellation!=null&&!cancellation.done);j.addProperty("last_result",result);j.addProperty("synthetic_use_key",false);j.addProperty("projectiles_created_directly",false);return j;
    }
    private boolean valid(MinecraftClient client,boolean allowed){return allowed&&usable(client)&&owns(client)&&mode==interaction.getCurrentGameMode()&&
        slot==player.getInventory().selectedSlot&&ranged(client)&&ItemStack.areItemsAndComponentsEqual(selected,player.getMainHandStack())&&
        unsupportedUse(player)==null&&
        player.isUsingItem()&&player.getActiveHand()==Hand.MAIN_HAND&&ItemStack.areItemsAndComponentsEqual(selected,player.getActiveItem());}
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
    private static boolean ranged(MinecraftClient client){return client.player!=null&&ranged(client.player.getMainHandStack());}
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
    private boolean safeSpinRelease(){
        var snapshot=observed.current();
        if(snapshot==null||snapshot.player()!=drawOwner.player()||snapshot.slot()!=slot||!snapshot.wet()||
                !snapshot.identity().equals(drawOwner.identity())||!player.isTouchingWaterOrRain()||
                !GameplayGlideSafety.canUseRiptide(player))return false;
        long age=System.nanoTime()-snapshot.at();
        float strength=EnchantmentHelper.getTridentSpinAttackStrength(selected,player);
        return age>=0&&age<500_000_000L&&strength>0&&
                player.getVelocity().length()+strength<=GameplayGlideSafety.MAX_STEP;
    }
    private static String unsupportedUse(net.minecraft.entity.player.PlayerEntity player){
        return unsupportedUse(player,player.getMainHandStack());
    }
    private static String unsupportedUse(net.minecraft.entity.player.PlayerEntity player,ItemStack stack){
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
