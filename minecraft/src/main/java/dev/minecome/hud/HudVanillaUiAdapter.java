package dev.minecome.hud;

import com.google.gson.*;
import dev.minecome.hud.mixin.HudCreativeScreenAccessor;
import dev.minecome.hud.mixin.HudHandledScreenAccessor;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ChatScreen;
import net.minecraft.client.gui.screen.DeathScreen;
import net.minecraft.client.gui.screen.DownloadingTerrainScreen;
import net.minecraft.client.gui.screen.ingame.*;
import net.minecraft.entity.passive.HorseEntity;
import net.minecraft.entity.vehicle.ChestBoatEntity;
import java.util.*;

/** Real vanilla Screen entry points on the exact owned client thread/world. */
final class HudVanillaUiAdapter {
    private final Object world,player,server;
    private final boolean mouseAllowed,commandsAllowed;
    private final Set<Integer> keys=new HashSet<>(),editKeys=new HashSet<>();
    private Screen ownedText;
    private final HudAnvilInput anvilName=new HudAnvilInput();
    private boolean closedPointerScreen;
    private final RideInventoryRequest rideRequest=new RideInventoryRequest();
    private final GameplayHotbarScroll hotbar=new GameplayHotbarScroll();
    JsonObject hotbarDiagnostics(){return hotbar.evidence();}
    private final HudPointerState pointer=new HudPointerState();
    private Screen pointerScreen;
    private long screenGeneration,cleanupReleases,lateReleasesConsumed,mouseDragCalls,wheelCalls,mouseClickCalls,mouseReleaseCalls;
    private long chatOpenCalls,chatTextCalls,chatEditDownCalls,chatEditUpCalls,chatSubmitCalls,chatCancelCalls,chatTailEvents;
    private double x=0.5,y=0.5;
    private boolean pointerKnown;
    HudVanillaUiAdapter(MinecraftClient client,boolean mouseAllowed){this(client,mouseAllowed,false);}
    HudVanillaUiAdapter(MinecraftClient client,boolean mouseAllowed,boolean commandsAllowed){world=client.world;player=client.player;server=client.getServer();this.mouseAllowed=mouseAllowed;this.commandsAllowed=commandsAllowed;}
    HudVanillaUiAdapter respawned(MinecraftClient client){
        if(!client.isOnThread()||client.world!=world||client.getServer()!=server||client.player==player||
                !(player instanceof net.minecraft.client.network.ClientPlayerEntity old)||old.isAlive()||client.player==null||
                !client.player.isAlive()||!old.getUuid().equals(client.player.getUuid()))throw new IllegalStateException("Unowned UI respawn replacement");
        releasePointerScreen();var next=new HudVanillaUiAdapter(client,mouseAllowed,commandsAllowed);
        // The real mouse-up may arrive after its Respawn mouse-down replaced the
        // player. Carry only canceled release edges, never a held input action.
        for(int button=0;button<2;button++)if(pointer.awaitingRelease(button))next.pointer.press(button);
        // The new player may have no screen by the time queued events from
        // the old DeathScreen arrive. Treat them as a closed UI, even when
        // the loading screen opened and closed in a single tick.
        next.closedPointerScreen=true;
        next.pointer.releaseScreen();pointer.clear();keys.clear();editKeys.clear();ownedText=null;return next;
    }
    static boolean inventory(Screen screen){return screen instanceof InventoryScreen || screen instanceof CreativeInventoryScreen || screen instanceof HorseScreen || screen instanceof MerchantScreen || screen instanceof CraftingScreen ||
        screen instanceof AnvilScreen || screen instanceof GrindstoneScreen || screen instanceof StonecutterScreen || screen instanceof SmithingScreen || screen instanceof EnchantmentScreen || screen instanceof ShulkerBoxScreen || screen instanceof Generic3x3ContainerScreen || screen instanceof HopperScreen || screen instanceof BrewingStandScreen || screen instanceof FurnaceScreen || screen instanceof BlastFurnaceScreen || screen instanceof SmokerScreen ||
        screen instanceof GenericContainerScreen container &&
                (container.getScreenHandler().getRows()==3||container.getScreenHandler().getRows()==6);}
    static boolean chat(Screen screen){return screen instanceof ChatScreen;}
    static boolean textEntry(Screen screen){return chat(screen)||screen instanceof SignEditScreen;}
    static boolean death(Screen screen){return screen instanceof DeathScreen||screen instanceof GameplaySession.DeathPrompt;}
    void releaseRespawnButton(int button){
        if(pointer.awaitingRelease(button)){pointer.release(button);lateReleasesConsumed++;}
    }
    static boolean transition(Screen screen){return screen instanceof DownloadingTerrainScreen;}
    private static boolean pointerScreen(Screen screen){return inventory(screen)||death(screen);}
    static int screenKind(Screen screen){return screen==null?0:textEntry(screen)?2:pointerScreen(screen)||transition(screen)?1:-1;}
    int inputMode(Screen screen){return screen instanceof AnvilScreen&&anvilName.active()?2:screenKind(screen);}
    boolean editingAnvil(){return anvilName.active();}
    boolean matchesAnvilName(String value){return anvilName.matches(value);}
    // Inspected Yarn 1.21.1 ChatScreen: constructor seeds chatField; vanilla
    // keyPressed submits through sendMessage/sendChatCommand and owns history.
    // This subclass only exposes field text to the actual-Minecraft fixture.
    private static final class OwnedChatScreen extends ChatScreen {
        OwnedChatScreen(String initial){super(initial);}
        String text(){return chatField.getText();}
    }
    String chatText(MinecraftClient client){
        requireOwned(client);
        if(client.currentScreen!=ownedText||!(ownedText instanceof OwnedChatScreen chat))
            throw new IllegalStateException("No actual owned vanilla chat");
        return chat.text();
    }
    private void requireOwned(MinecraftClient client){if(!client.isOnThread() || client.world!=world || client.player!=player || client.getServer()!=server || !client.isIntegratedServerRunning())throw new IllegalStateException("Vanilla UI owner/thread changed");}
    // Only one server request per mount can be pending. E toggles the desired
    // state and Escape cancels it, even before the server supplies a sync ID.
    static final class RideInventoryRequest {
        private Object mount;
        private boolean closeOnOpen;
        boolean toggle(Object vehicle){
            if(mount==vehicle){closeOnOpen=!closeOnOpen;return false;}
            mount=vehicle;closeOnOpen=false;return true;
        }
        boolean boatPending(){return mount instanceof ChestBoatEntity;}
        void cancel(){if(mount!=null)closeOnOpen=true;}
        boolean opened(Object vehicle){
            boolean close=mount!=null&&(mount!=vehicle||closeOnOpen);
            clear();return close;
        }
        void clear(){mount=null;closeOnOpen=false;}
    }
    private void openInventory(MinecraftClient client){
        // Yarn 1.21.1+build.3 javap in runtime/evidence/latency-20261229/:
        // MinecraftClient.txt:4988-5008, ClientPlayerInteractionManager.txt:1169-1185,
        // ClientPlayerEntity.txt:809-819, Entity.txt:6450-6458,8475-8481,8699-8703.
        // AbstractHorseEntity.txt:275-280,851-872 checks rider and tameness.
        // Its controlling passenger requires a saddle (2509-2523), so checking
        // that instead would prevent equipping the first saddle.
        // ChestBoatEntity.openInventory 0..5 opens the ordinary 9x3
        // handler via the same RideableInventory packet (server 243..259).
        var seat=client.player.getVehicle();
        if((seat instanceof HorseEntity horse&&horse.isTame()||seat instanceof ChestBoatEntity)&&
                seat.hasPassenger(client.player)&&client.interactionManager!=null&&client.interactionManager.hasRidingInventory()){
            if(rideRequest.toggle(seat))client.player.openRidingInventory();
        }else{
            rideRequest.clear();
            client.setScreen(new InventoryScreen(client.player));
        }
    }
    void apply(MinecraftClient client,HudInputProtocol.Event event){
        synchronizeScreen(client);Screen screen=client.currentScreen;
        if(screen!=null && !pointerScreen(screen) && !transition(screen) && screen!=ownedText)throw new IllegalStateException("Unowned screen during HUD input");
        if(event.kind()==6&&event.code()==1){
            if(!commandsAllowed||!mouseAllowed)throw new IllegalStateException("Gameplay hotbar input is disabled");
            boolean worldReady=screen==null&&client.getOverlay()==null&&!client.isPaused()&&client.player.isAlive()
                &&client.player.currentScreenHandler==client.player.playerScreenHandler;
            int steps=hotbar.consume(event.value(),worldReady,client.options.getDiscreteMouseScroll().getValue(),
                client.options.getMouseWheelSensitivity().getValue());
            var inventory=client.player.getInventory();
            for(int i=0;i<Math.abs(steps);i++)inventory.scrollInHotbar(steps);
            if(steps!=0)hotbar.selected(inventory.selectedSlot);
            return;
        }
        // Keep vanilla's enabled Respawn button authoritative. World keys, chat,
        // E and Escape must not close or bypass death/terrain loading screens.
        if(event.kind()==5 && pointer.awaitingRelease(event.code())){pointer.release(event.code());lateReleasesConsumed++;return;}
        if(transition(screen)||(death(screen)&&(event.kind()<=2||event.kind()>=7)))return;
        if(event.kind()>=9){
            if(!commandsAllowed)throw new IllegalStateException("Live chat forwarding is disabled");
            if(anvilName.active()){anvilName.input(event);return;}
            // Closing chat or a sign can remove it synchronously. Remaining input
            // captured before the next screen acknowledgement must not leak.
            if(screen==null||screen!=ownedText){chatTailEvents++;return;}
            if(event.kind()==9){for(char character:GameplayChatInput.characters(event.code()))screen.charTyped(character,0);chatTextCalls++;}
            else if(event.kind()==10){int glfw=GameplayChatInput.glfw(event.code());editKeys.add(glfw);screen.keyPressed(glfw,0,0);chatEditDownCalls++;if(chat(screen)&&event.code()==13)chatSubmitCalls++;if(chat(screen)&&event.code()==27)chatCancelCalls++;}
            else if(event.kind()==11){int glfw=GameplayChatInput.glfw(event.code());editKeys.remove(glfw);screen.keyReleased(glfw,0,0);chatEditUpCalls++;}
            else throw new IllegalArgumentException("Unexpected chat input kind");
            return;
        }
        if(anvilName.active()){
            if(event.kind()==2)keys.remove(event.code());
            if(event.kind()==4){pointer.press(event.code());pointer.releaseScreen();}
            return; // No slot hotkeys or stale clicks during the keyboard handoff.
        }
        if(event.kind()<=2&&event.code()==0x70){
            if(event.kind()==1&&commandsAllowed&&screen==null)GameplaySession.toggleHud(client);
            return;
        }
        if(event.kind()<=2&&GameplayItemKeys.handles(event.code())){
            if(event.kind()==1&&commandsAllowed&&screen==null)GameplaySession.itemAction(client,event.code());
            return;
        }
        if(event.kind()<=2){
            int glfw=event.code()==0x1b?256:event.code()==0x74?294:event.code();
            if(screen==ownedText && ownedText!=null){if(event.kind()==2)keys.remove(glfw);return;}
            if(event.kind()==2){keys.remove(glfw);if(screen!=null)screen.keyReleased(glfw,0,0);return;}
            if(!keys.add(glfw)&&event.code()==0x45)return;
            if(commandsAllowed&&GameplayChatInput.opens(event.code())){if(screen==null){ownedText=new OwnedChatScreen(event.code()==0xbf?"/":"");client.setScreen(ownedText);chatOpenCalls++;}}
            else if(event.code()==0x45){if(screen==null)openInventory(client);else closeInventory(screen);}
            else if(event.code()==0x1b){if(screen!=null)closeInventory(screen);else rideRequest.cancel();}
            // F5 requests host camera authority; it must not change the local
            // perspective ahead of the matching native camera acknowledgement.
            // Consume it in other profiles/screens instead of corrupting slot 67.
            else if(event.code()==0x74){if(commandsAllowed&&screen==null)GameplaySession.requestPerspective();}
            else if(screen!=null)screen.keyPressed(glfw,0,0);
            else if(event.code()>=0x31&&event.code()<=0x39)client.player.getInventory().selectedSlot=event.code()-0x31;
            else throw new IllegalArgumentException("Unexpected world UI key");
            return;
        }
        if(!mouseAllowed)throw new IllegalStateException("Live mouse forwarding is disabled");
        if(screen==ownedText && ownedText!=null)return;
        if(screen==null&&closedPointerScreen){
            // A server-closed menu or a respawn can leave a final batch
            // in flight before the native ACK changes.
            // Do not route those UI events to a world action or a new screen.
            if(event.kind()==4){pointer.press(event.code());pointer.releaseScreen();}
            return;
        }
        if(screen==null)throw new IllegalStateException("Pointer event without actual vanilla inventory");
        double oldX=logicalX(screen),oldY=logicalY(screen);x=event.x();y=event.y();pointerKnown=true;
        double nextX=logicalX(screen),nextY=logicalY(screen);screen.mouseMoved(nextX,nextY);
        switch(event.kind()){
            case 3 -> {int button=pointer.activeButton();if(button!=-1){screen.mouseDragged(nextX,nextY,button,nextX-oldX,nextY-oldY);mouseDragCalls++;}}
            case 4 -> {
                pointer.press(event.code());screen.mouseClicked(nextX,nextY,event.code());mouseClickCalls++;
                if(commandsAllowed&&event.code()==0&&screen instanceof AnvilScreen anvil)anvilName.press(anvil,nextX,nextY);
            }
            case 5 -> {
                pointer.release(event.code());screen.mouseReleased(nextX,nextY,event.code());mouseReleaseCalls++;
                if(event.code()==0)anvilName.release(nextX,nextY,pointer.heldCount());
            }
            case 6 -> {screen.mouseScrolled(nextX,nextY,0,HudPointerState.wheel(event.value(),client.options.getDiscreteMouseScroll().getValue(),client.options.getMouseWheelSensitivity().getValue()));wheelCalls++;}
            default -> throw new IllegalArgumentException("Unexpected UI input kind");
        }
    }
    void synchronizeScreen(MinecraftClient client){
        requireOwned(client);Screen current=client.currentScreen;
        if(current!=null)hotbar.reset();
        // Yarn 1.21.1+build.3 runtime/evidence/latency-20261229/:
        // ServerPlayNetworkHandler.txt:4367-4380, ServerPlayerEntity.txt:2770-2811.
        // ClientPlayNetworkHandler.onOpenHorseScreen (javap -p -c lines 2739-2796)
        // installs the handler before the screen. HorseScreen.txt:2,21-35 and
        // HorseScreenHandler.txt:23-26,37-166 give saddle, body, 27 player and 9 hotbar
        // slots for a horse with zero storage columns (AbstractHorseEntity.txt:2771-2780).
        // Slot 1 retains the entity's armor inventory (javap -p -c HorseScreenHandler$2:5-19,
        // ArmorSlot:9-16, Slot:13-19). A late packet must not target a different mount.
        if(current instanceof HorseScreen horse){
            var menu=horse.getScreenHandler();
            if(menu!=client.player.currentScreenHandler||menu.syncId<=0||menu.slots.size()!=38)
                throw new IllegalStateException("Horse screen handler ownership changed");
            var vehicle=client.player.getVehicle();
            if((vehicle instanceof HorseEntity mount&&menu.slots.get(1).inventory!=mount.getInventory())||
                    rideRequest.opened(vehicle)){
                closeInventory(horse);closedPointerScreen=true;current=client.currentScreen;
            }
        }else if(current instanceof GenericContainerScreen container&&rideRequest.boatPending()){
            var h=container.getScreenHandler();
            if(h!=client.player.currentScreenHandler||h.syncId<=0||h.getRows()!=3||h.getInventory().size()!=27||h.slots.size()!=63)
                throw new IllegalStateException("Boat screen handler ownership changed");
            if(rideRequest.opened(client.player.getVehicle())){
                closeInventory(container);closedPointerScreen=true;current=client.currentScreen;
            }
        }else if(current!=null||!client.player.hasVehicle())rideRequest.clear();
        // MerchantScreenHandler.<init> 26..208: two inputs, the trade
        // output and the player's 36 inventory slots. MerchantScreen
        // syncRecipeIndex 11..46 uses the server's SelectMerchantTrade
        // packet. Let the vanilla buttons handle scrolling and selection.
        if(current instanceof MerchantScreen merchant){
            var h=merchant.getScreenHandler();
            if(h!=client.player.currentScreenHandler||h.syncId<=0||h.slots.size()!=39)
                throw new IllegalStateException("Merchant screen handler ownership changed");
        }
        // Pinned Yarn1.21.1 CraftingScreen wraps the server-opened handler.
        // Keep cursor routing and native movement suppression on the existing
        // inventory state, but never admit a detached/stale crafting screen.
        if(current instanceof CraftingScreen crafting && (crafting.getScreenHandler()!=client.player.currentScreenHandler || crafting.getScreenHandler().syncId<=0))
            throw new IllegalStateException("Crafting screen handler ownership changed");
        // Yarn 1.21.1 EnchantmentScreen.mouseClicked sends the offer and live
        // handler sync id via ClientPlayerInteractionManager.clickButton.
        if(current instanceof EnchantmentScreen enchanting && (enchanting.getScreenHandler()!=client.player.currentScreenHandler ||
                enchanting.getScreenHandler().syncId<=0))
            throw new IllegalStateException("Enchanting screen handler ownership changed");
        // SmithingScreen is a ForgingScreen like AnvilScreen, with template,
        // base and material slots. It does not acquire anvil text input.
        if(current instanceof SmithingScreen smith && (smith.getScreenHandler()!=client.player.currentScreenHandler ||
                smith.getScreenHandler().syncId<=0))
            throw new IllegalStateException("Smithing screen handler ownership changed");
        // Yarn 1.21.1+build.3 StonecutterScreen.mouseClicked sends the actual
        // recipe index. Keep vanilla's input, result and 36 inventory slots.
        if(current instanceof StonecutterScreen saw&&(saw.getScreenHandler()!=client.player.currentScreenHandler||
                saw.getScreenHandler().syncId<=0||saw.getScreenHandler().slots.size()!=38))
            throw new IllegalStateException("Stonecutter screen handler ownership changed");
        // Yarn 1.21.1+build.3 GrindstoneScreen extends HandledScreen. Vanilla
        // returns both temporary inputs on close and awards XP on taking output.
        if(current instanceof GrindstoneScreen grind && (grind.getScreenHandler()!=client.player.currentScreenHandler ||
                grind.getScreenHandler().syncId<=0))
            throw new IllegalStateException("Grindstone screen handler ownership changed");
        // Yarn 1.21.1+build.3 AnvilScreen extends ForgingScreen<AnvilScreenHandler>.
        if(current instanceof AnvilScreen anvil && (anvil.getScreenHandler()!=client.player.currentScreenHandler ||
                anvil.getScreenHandler().syncId<=0))
            throw new IllegalStateException("Anvil screen handler ownership changed");
        // Yarn 1.21.1+build.3 Generic3x3ContainerScreenHandler.<init> adds
        // nine slots followed by the normal 27 inventory and nine hotbar slots.
        if(current instanceof Generic3x3ContainerScreen grid&&(grid.getScreenHandler()!=client.player.currentScreenHandler||
                grid.getScreenHandler().syncId<=0||grid.getScreenHandler().slots.size()!=45))
            throw new IllegalStateException("Dropper screen handler ownership changed");
        // Yarn 1.21.1+build.3 HopperScreenHandler adds the hopper's five
        // slots before the normal player inventory and hotbar.
        if(current instanceof HopperScreen hopper&&(hopper.getScreenHandler()!=client.player.currentScreenHandler||
                hopper.getScreenHandler().syncId<=0||hopper.getScreenHandler().slots.size()!=41))
            throw new IllegalStateException("Hopper screen handler ownership changed");
        // Yarn 1.21.1+build.3 BrewingStandScreenHandler constructs
        // five stand slots and the normal 36 player inventory slots.
        if(current instanceof BrewingStandScreen stand&&(stand.getScreenHandler()!=client.player.currentScreenHandler||
                stand.getScreenHandler().syncId<=0||stand.getScreenHandler().slots.size()!=41))
            throw new IllegalStateException("Brewing stand screen handler ownership changed");
        // The three vanilla AbstractFurnaceScreen subclasses inherit HandledScreen slot/close behavior.
        // recipes, fuel and stored contents remain on its actual server handler.
        // Inspected runtime/evidence/furnace-source-20261108/FurnaceScreen.txt.
        if(current instanceof AbstractFurnaceScreen<?> furnace && (furnace.getScreenHandler()!=client.player.currentScreenHandler || furnace.getScreenHandler().syncId<=0))
            throw new IllegalStateException("Furnace screen handler ownership changed");
        // ShulkerBoxScreen owns its own handler type, with 27 box slots
        // followed by the 36 player slots. Keep it in ordinary pointer mode.
        if(current instanceof ShulkerBoxScreen shulker){
            var menu=shulker.getScreenHandler();
            if(menu!=client.player.currentScreenHandler||menu.syncId<=0||menu.slots.size()!=63)
                throw new IllegalStateException("Shulker box screen ownership changed");
        }
        // Yarn 1.21.1+build.3 BarrelBlockEntity, Ender chest and ChestBlock use the
        // vanilla 9x3 or 9x6 handler. Its inventory precedes the player's.
        if(current instanceof GenericContainerScreen container){
            var h=container.getScreenHandler();int rows=h.getRows();
            if(h!=client.player.currentScreenHandler||h.syncId<=0||(rows!=3&&rows!=6)||
                    h.getInventory().size()!=rows*9||h.slots.size()!=rows*9+36)
                throw new IllegalStateException("Storage screen handler ownership changed");
        }
        if(ownedText!=null&&current!=ownedText){releaseTextKeys();ownedText=null;}
        // Yarn 1.21.1+build.3 SignItem.postPlacement (31..82) and
        // AbstractSignBlock.openEditScreen transfer text input to the
        // vanilla sign editor. Do not forward text to an unrelated GUI.
        if(commandsAllowed&&current instanceof SignEditScreen editor){
            var owner=GameplaySession.worldController();
            var sign=((dev.minecome.hud.mixin.HudSignScreenAccessor)editor).minecome$signEntity();
            if(owner==null||!owner.ownsEditor(client,sign)){
                // A blast can remove the sign between the normal screen
                // ticks. End only an editor we previously admitted.
                if(ownedText!=editor)throw new IllegalStateException("Unowned sign editor");
                releaseTextKeys();ownedText=null;editor.close();
                return;
            }
            ownedText=editor;
        }
        anvilName.synchronize(current);
        if(current!=null)closedPointerScreen=transition(current);
        else if(pointerScreen!=null)closedPointerScreen=true;
        if(commandsAllowed&&current!=null&&!pointerScreen(current)&&!transition(current)&&current!=ownedText)throw new IllegalStateException("Unowned screen during gameplay chat");
        if(current==pointerScreen)return;
        releasePointerScreen();pointerKnown=false;
        pointerScreen=pointerScreen(current)?current:null;
        if(pointerScreen!=null)screenGeneration++;
    }
    /** Focus loss fences the input stream. Preserve the actual menu, cursor
     * stack, editor and text, but never turn an interrupted press into a click. */
    void pauseInput(MinecraftClient client){
        keys.clear();editKeys.clear();pointer.clear();hotbar.reset();
        if(!anvilName.active())anvilName.clear();
        Screen screen=pointerScreen;
        if(screen==null||!client.isOnThread()||client.world!=world||client.player!=player||
                client.getServer()!=server||client.currentScreen!=screen||!client.isIntegratedServerRunning())return;
        screen.setDragging(false);
        if(screen instanceof HandledScreen<?> handled){
            // Yarn 1.21.1+build.3 HandledScreen.mouseReleased 60..237,587..859
            // can commit PICKUP_ALL, QUICK_CRAFT or a drop. Abandon only the
            // local preview. mouseClicked 66..107 starts the next fresh press.
            handled.endTouchDrag();
            var gesture=(HudHandledScreenAccessor)handled;
            gesture.minecome$setCursorDragging(false);
            gesture.minecome$cursorDragSlots().clear();
            gesture.minecome$setDoubleClicking(false);
            gesture.minecome$setLastClickedButton(-1);
            gesture.minecome$setCancelNextRelease(true);
            // CreativeInventoryScreen.mouseReleased 23..79 normally stops
            // scrolling and may also change tabs. Keep the selected tab.
            if(handled instanceof CreativeInventoryScreen creative)
                ((HudCreativeScreenAccessor)creative).minecome$setScrolling(false);
        }
    }
    private void releasePointerScreen(){
        var released=pointer.releaseScreen();Screen screen=pointerScreen;pointerScreen=null;
        if(screen!=null)for(int button:released){screen.mouseReleased(logicalX(screen),logicalY(screen),button);cleanupReleases++;}
    }
    // HandledScreen.close sends ClientPlayerEntity.closeHandledScreen before
    // closing the GUI, returning crafting inputs through the real server.
    // Yarn 1.21.1+build.3 runtime/evidence/crafting-source-20261108/HandledScreen.txt:2044-2058
    // and runtime/evidence/latency-20261229/ClientPlayerEntity.txt:672-685.
    private void closeInventory(Screen screen){releasePointerScreen();pointerKnown=false;screen.close();closedPointerScreen=true;}
    private void releaseTextKeys(){if(ownedText!=null)for(int key:editKeys)ownedText.keyReleased(key,0,0);editKeys.clear();}
    void releaseAndClose(MinecraftClient client){
        rideRequest.clear();
        if(!client.isOnThread() || client.world!=world || client.player!=player || client.getServer()!=server){pointer.clear();pointerScreen=null;pointerKnown=false;keys.clear();editKeys.clear();ownedText=null;anvilName.clear();closedPointerScreen=false;return;}
        Screen screen=client.currentScreen;
        try{
            releasePointerScreen();
            releaseTextKeys();
            if(inventory(screen)){
                for(int key:keys)screen.keyReleased(key,0,0);
                screen.close();
            }
            else if(screen!=null&&screen==ownedText)screen.close();
        }finally{pointer.clear();pointerScreen=null;pointerKnown=false;keys.clear();editKeys.clear();ownedText=null;anvilName.clear();closedPointerScreen=false;}
    }
    private double logicalX(Screen screen){return Math.min(screen.width-0.001,x*screen.width);}
    private double logicalY(Screen screen){return Math.min(screen.height-0.001,y*screen.height);}
    JsonObject pointerDiagnostics(){
        var proof=new JsonObject();proof.addProperty("held_buttons",pointer.heldCount());proof.addProperty("pending_releases",pointer.pendingReleaseCount());proof.addProperty("active_button",pointer.activeButton());
        proof.addProperty("cleanup_releases",cleanupReleases);proof.addProperty("late_releases_consumed",lateReleasesConsumed);proof.addProperty("screen_generation",screenGeneration);proof.addProperty("mouse_drag_calls",mouseDragCalls);proof.addProperty("wheel_calls",wheelCalls);
        proof.addProperty("mouse_click_calls",mouseClickCalls);proof.addProperty("mouse_release_calls",mouseReleaseCalls);return proof;
    }
    JsonObject chatDiagnostics(){
        var proof=new JsonObject();proof.addProperty("enabled",commandsAllowed);proof.addProperty("open_calls",chatOpenCalls);proof.addProperty("text_scalar_calls",chatTextCalls);
        proof.addProperty("edit_down_calls",chatEditDownCalls);proof.addProperty("edit_up_calls",chatEditUpCalls);proof.addProperty("submit_key_calls",chatSubmitCalls);proof.addProperty("cancel_key_calls",chatCancelCalls);
        proof.addProperty("closed_screen_tail_events",chatTailEvents);proof.addProperty("held_edit_keys",editKeys.size());return proof;
    }
    Double windowX(MinecraftClient client){return pointerKnown && pointerScreen(client.currentScreen)?Math.min(client.getWindow().getWidth()-0.001,x*client.getWindow().getWidth()):null;}
    Double windowY(MinecraftClient client){return pointerKnown && pointerScreen(client.currentScreen)?Math.min(client.getWindow().getHeight()-0.001,y*client.getWindow().getHeight()):null;}
    JsonArray fixtureTargets(MinecraftClient client){
        requireOwned(client);if(!(client.currentScreen instanceof HandledScreen<?> screen) || !inventory(screen))throw new IllegalStateException("No actual inventory handler for fixture targets");
        var origin=(HudHandledScreenAccessor)screen;var result=new JsonArray();
        for(int index=0;index<2;index++){
            final int wanted=index;var slot=screen.getScreenHandler().slots.stream().filter(value->value.inventory==client.player.getInventory() && value.getIndex()==wanted).findFirst().orElseThrow(()->new IllegalStateException("Actual player hotbar slot unavailable"));
            var value=new JsonObject();value.addProperty("slot",index);value.addProperty("x",(origin.minecome$originX()+slot.x+8.0)/screen.width);value.addProperty("y",(origin.minecome$originY()+slot.y+8.0)/screen.height);
            result.add(value);
        }
        return result;
    }
}
