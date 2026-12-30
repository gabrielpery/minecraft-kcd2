package dev.minecome.hud;

import com.google.gson.JsonObject;
import dev.minecome.hud.mixin.GameplaySoundManagerAccessor;
import dev.minecome.terrain.GroundCollision;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.CreativeInventoryScreen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.client.sound.SoundInstance;
import net.minecraft.sound.BlockSoundGroup;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;

/** The hidden client owns its normal listener, mixer, resources and settings.
 * Yarn 1.21.1+build.3 MinecraftClient.render updates the listener independently
 * of WorldRenderer.render. onWindowFocusChanged only stores the focus flag.
 * Inspected bytecode in runtime/evidence/audio-source-20261227/.
 */
public final class GameplayAudio {
    private static final boolean MANAGED=Boolean.getBoolean("minecome.gameplay");
    private final boolean enabled;
    private final long[] submissions=new long[SoundCategory.values().length];
    private boolean armed,inventory;
    private long elytraLoops,fireworkLaunches;
    private boolean listenerSilent;
    private long focusMutes,focusRestores;
    private ClientPlayerEntity player;
    private float distance;
    private final Footfall footfall=new Footfall();
    private long requested,terrainSteps,inventoryCues;

    GameplayAudio(boolean enabled){this.enabled=enabled;}

    static boolean effect(SoundCategory category,String id){
        // /playsound can put a music event on an arbitrary channel.
        return category!=SoundCategory.MUSIC&&category!=SoundCategory.RECORDS
            &&!id.startsWith("music.")&&!id.startsWith("music_disc.");
    }

    public static boolean allow(SoundInstance sound){
        if(!MANAGED)return true;
        var audio=GameplaySession.audio();
        if(audio==null||!audio.armed||!effect(sound.getCategory(),sound.getId().getPath()))return false;
        audio.requested++;
        return true;
    }

    public static void submitted(SoundInstance sound){
        if(!MANAGED)return;
        var audio=GameplaySession.audio();
        if(audio==null||!audio.armed)return;
        audio.submissions[sound.getCategory().ordinal()]++;
        // Count the real mixer submissions, including any duplicate launches.
        if(SoundEvents.ITEM_ELYTRA_FLYING.getId().equals(sound.getId()))audio.elytraLoops++;
        if(SoundEvents.ENTITY_FIREWORK_ROCKET_LAUNCH.getId().equals(sound.getId()))audio.fireworkLaunches++;
    }

    // Entity.move (677-725) advances this counter at 0.6 times horizontal
    // travel and skips steps on air. Its first threshold is 1, then each
    // integer strictly exceeded. Never write to the player's movement fields.
    static boolean crossedStep(float previous,float current){
        return previous>=0&&current>previous&&current-previous<1
            &&Math.ceil(current)>Math.max(1,Math.ceil(previous));
    }
    // A downhill stride can cross the distance threshold a tick before
    // vanilla lands on the next column. Allow three simulation ticks to find
    // real ground, regardless of how often input is read between ticks.
    static final class Footfall {
        private int pending=-1;
        boolean consume(int age,boolean threshold,boolean grounded){
            if(threshold)pending=age;
            if(pending<0)return false;
            if(age<pending||age-pending>3){clear();return false;}
            if(!grounded)return false;
            clear();return true;
        }
        void clear(){pending=-1;}
    }

    void tick(MinecraftClient client,GroundSurface surface){
        if(!enabled)return;
        restoreListener(client);
        armed=true;
        var p=client.player;
        boolean open=client.currentScreen instanceof InventoryScreen||client.currentScreen instanceof CreativeInventoryScreen;
        if(p==player&&p!=null&&p.isAlive()&&client.getOverlay()==null&&!client.isPaused()){
            if(open!=inventory&&(open||client.currentScreen==null)){
                // InventoryScreen transitions are silent. Keep workstation
                // sounds and vanilla widget clicks on their original paths.
                var cue=open?SoundEvents.ITEM_BUNDLE_REMOVE_ONE:SoundEvents.ITEM_BUNDLE_INSERT;
                client.getSoundManager().play(PositionedSoundInstance.master(cue,1f,.25f));
                inventoryCues++;
            }
            boolean walking=client.currentScreen==null&&surface!=null&&p.distanceTraveled>=distance
                &&!p.isSneaky()&&!p.isSpectator()&&!p.getAbilities().flying&&!p.isFallFlying()&&!p.hasVehicle()
                &&!p.isSwimming()&&!p.isTouchingWater()&&!p.isSilent()&&p.getVelocity().y<=0;
            if(!walking)footfall.clear();
            else if(footfall.consume(p.age,crossedStep(distance,p.distanceTraveled),p.isOnGround())
                &&GroundCollision.matches(client.world,surface,false)&&client.world.getBlockState(p.getSteppingPos()).isAir()){
                double radius=p.getWidth()*.5,x=p.getX(),z=p.getZ();
                if(surface.containsFeet(x,z,radius)&&Math.abs(p.getY()-surface.groundForFeet(x,z,radius))<.002){
                    // The capture has heights but no material IDs. Use the
                    // dirt/gravel group at Entity.playStepSound's normal gain.
                    var group=BlockSoundGroup.GRAVEL;
                    p.playSound(group.getStepSound(),group.getVolume()*.15f,group.getPitch());
                    terrainSteps++;
                }
            }
        }else footfall.clear();
        player=p;distance=p==null?0:p.distanceTraveled;inventory=open;
    }

    // Keep the original sound instances advancing. stopAll() loses the
    // Elytra and minecart loops until the next glide or mount. A listener
    // gain of zero lets one-shots expire while allow() refuses new effects.
    void loseFocus(MinecraftClient client){
        if(!armed)return;
        armed=false;player=null;footfall.clear();
        listenerGain(client,0f);
        listenerSilent=true;focusMutes++;
    }

    private void restoreListener(MinecraftClient client){
        if(!listenerSilent)return;
        listenerGain(client,client.options.getSoundVolume(SoundCategory.MASTER));
        listenerSilent=false;focusRestores++;
    }

    private static void listenerGain(MinecraftClient client,float gain){
        var access=(GameplaySoundManagerAccessor)client.getSoundManager();
        access.minecome$soundSystem().updateSoundVolume(SoundCategory.MASTER,gain);
    }

    void suspend(MinecraftClient client){
        if(!armed&&!listenerSilent)return;
        armed=false;player=null;footfall.clear();
        try{client.getSoundManager().stopAll();}
        finally{restoreListener(client);}
    }

    JsonObject evidence(MinecraftClient client){
        var result=new JsonObject();
        result.addProperty("effects_enabled",enabled);
        result.addProperty("focus_mutes",focusMutes);
        result.addProperty("focus_restores",focusRestores);
        result.addProperty("listener_silent",listenerSilent);
        result.addProperty("terrain_step_requests",terrainSteps);
        result.addProperty("inventory_cue_requests",inventoryCues);
        result.addProperty("effects_requested",requested);
        result.addProperty("elytra_loops_submitted",elytraLoops);
        result.addProperty("firework_launches_submitted",fireworkLaunches);
        var counts=new JsonObject();
        for(var category:SoundCategory.values())counts.addProperty(category.getName(),submissions[category.ordinal()]);
        result.add("sources_submitted",counts);
        result.addProperty("master_volume",client.options.getSoundVolume(SoundCategory.MASTER));
        result.addProperty("player_volume",client.options.getSoundVolume(SoundCategory.PLAYERS));
        result.addProperty("block_volume",client.options.getSoundVolume(SoundCategory.BLOCKS));
        return result;
    }
}
