package dev.minecome.gameplay;

import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;

/** The caller already selected and validated the hand. The interaction
 * manager sends the use packet, but the client owns the animation. */
final class GameplayItemUse {
    private GameplayItemUse(){}

    static ActionResult interact(MinecraftClient client,Hand hand){
        var action=client.interactionManager.interactItem(client.player,hand);
        feedback(client,hand,action);
        return action;
    }

    // Yarn 1.21.1+build.3 MinecraftClient.doItemUse 361..413. Bucket
    // dispatch commits its intent before playing the normal response.
    static void feedback(MinecraftClient client,Hand hand,ActionResult action){
        if(!action.isAccepted())return;
        if(action.shouldSwingHand())client.player.swingHand(hand);
        client.gameRenderer.firstPersonRenderer.resetEquipProgress(hand);
    }

    static ActionResult interactBlock(MinecraftClient client,Hand hand,BlockHitResult hit){
        var stack=client.player.getStackInHand(hand);
        int count=stack.getCount();
        var action=client.interactionManager.interactBlock(client.player,hand,hit);
        blockFeedback(client,hand,action,stack,count);
        return action;
    }

    // MinecraftClient.doItemUse 64..73, 254..343 checks the original
    // ItemStack after local prediction, including on the last item.
    static void blockFeedback(MinecraftClient client,Hand hand,ActionResult action,ItemStack stack,int before){
        if(!action.isAccepted()||!action.shouldSwingHand())return;
        client.player.swingHand(hand);
        if(!stack.isEmpty()&&(stack.getCount()!=before||client.interactionManager.hasCreativeInventory()))
            client.gameRenderer.firstPersonRenderer.resetEquipProgress(hand);
    }
}
