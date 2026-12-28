package dev.minecome.gameplay;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.WorldSavePath;
import net.minecraft.world.GameMode;
import java.io.IOException;
import java.util.List;

/** Fresh Survival worlds only. The sampled landscape has no harvestable
 * ore or timber. The player can grow trees, farm and build a generator
 * with these supplies. No respawn, resume or mode-change entitlement. */
final class GameplayStarterSupplies {
    private record Supply(int slot,Item item,int count){}
    private static final List<Supply> CONTENTS=List.of(
            new Supply(0,Items.OAK_LOG,4),new Supply(1,Items.DIRT,12),
            new Supply(2,Items.OAK_SAPLING,2),new Supply(3,Items.BONE_MEAL,8),
            new Supply(4,Items.BREAD,8),new Supply(5,Items.TORCH,4),
            new Supply(6,Items.WATER_BUCKET,1),
            // Keep two hotbar slots free for crafts. Start lava in the pack.
            new Supply(9,Items.WATER_BUCKET,1),new Supply(10,Items.LAVA_BUCKET,1),
            new Supply(11,Items.WHEAT_SEEDS,4),new Supply(12,Items.CARROT,2),
            new Supply(13,Items.SUGAR_CANE,1));
    private GameplayStarterSupplies(){}

    // Called on Fabric END_SERVER_TICK as soon as the local owner has
    // joined. The launcher can close during preload, before input begins.
    static boolean supply(MinecraftServer server,GameplayWorld save)throws IOException{
        if(!server.isOnThread()||!save.newlyCreated()||!server.getSaveProperties().getLevelName().equals(save.saveName()))
            throw new IllegalStateException("Survival supplies outside a new owned world");
        var host=server.getHostProfile();
        if(host==null)return false;
        var player=server.getPlayerManager().getPlayer(host.getId());
        if(player==null)return false;
        if(server.getPlayerManager().getPlayerList().size()!=1||player.getWorld()!=server.getOverworld()||
                !server.getSavePath(WorldSavePath.ROOT).toRealPath().equals(save.directory())||
                player.interactionManager.getGameMode()!=GameMode.SURVIVAL||!player.isAlive()||
                player.currentScreenHandler!=player.playerScreenHandler||!player.playerScreenHandler.getCursorStack().isEmpty())
            throw new IllegalStateException("Unexpected Survival starter owner or player state");
        save.verifyOwnership();
        var inventory=player.getInventory();
        if(!inventory.isEmpty())throw new IllegalStateException("Refusing to overwrite a nonempty starter inventory");
        // Yarn 1.21.1+build.3 PlayerInventory.insertStack(int, ItemStack)
        // calls addStack(slot, stack) at 42 and decrements the input stack.
        for(var entry:CONTENTS){
            var stack=new ItemStack(entry.item,entry.count);
            if(!inventory.insertStack(entry.slot,stack)||!stack.isEmpty()||
                    !inventory.getStack(entry.slot).isOf(entry.item)||inventory.getStack(entry.slot).getCount()!=entry.count)
                throw new IllegalStateException("Starter stack did not fit slot "+entry.slot);
        }
        inventory.markDirty();
        player.playerScreenHandler.sendContentUpdates();
        return true;
    }
}
