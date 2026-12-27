package dev.minecome.terrain.mixin;

import dev.minecome.hud.GameplaySession;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.server.network.ServerPlayNetworkHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Inspected Minecraft 1.21.1 Yarn build 3 ServerPlayNetworkHandler.onPlayerMove
 * (javap -c). forceMainThread at 9, correction return at 993, accepted position
 * at 1007, ground state at 1181/1231, final return at 1370. Read the server
 * entity only. The packet coordinates are never used or changed. */
@Mixin(ServerPlayNetworkHandler.class)
public abstract class GameplayAcceptedMoveMixin {
    @Shadow public ServerPlayerEntity player;
    @Inject(method="onPlayerMove(Lnet/minecraft/network/packet/c2s/play/PlayerMoveC2SPacket;)V",at=@At("TAIL"))
    private void minecome$confirmedMove(PlayerMoveC2SPacket packet,CallbackInfo ci){
        if(packet.changesPosition())GameplaySession.acceptedPlayerMotion(player);
    }
}
