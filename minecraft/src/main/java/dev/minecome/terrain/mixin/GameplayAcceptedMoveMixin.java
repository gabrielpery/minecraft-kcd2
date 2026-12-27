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
    // Minecraft 1.21.1, Yarn 1.21.1+build.3, javap -c onTeleportConfirm:
    // forceMainThread at 9, teleport ID check at 17, invalid return at 40.
    // Only a matched reply clears requestedTeleportPos at 135. Observing
    // TAIL alone would also accept a mismatched ID at the shared return.
    @Inject(method="onTeleportConfirm(Lnet/minecraft/network/packet/c2s/play/TeleportConfirmC2SPacket;)V",
            at=@At(value="FIELD",target="Lnet/minecraft/server/network/ServerPlayNetworkHandler;requestedTeleportPos:Lnet/minecraft/util/math/Vec3d;",
                   opcode=org.objectweb.asm.Opcodes.PUTFIELD,shift=At.Shift.AFTER))
    private void minecome$confirmedTeleport(net.minecraft.network.packet.c2s.play.TeleportConfirmC2SPacket packet,CallbackInfo ci){
        GameplaySession.confirmedPlayerTeleport(player);
    }
    @Inject(method="onPlayerMove(Lnet/minecraft/network/packet/c2s/play/PlayerMoveC2SPacket;)V",at=@At("TAIL"))
    private void minecome$confirmedMove(PlayerMoveC2SPacket packet,CallbackInfo ci){
        if(packet.changesPosition())GameplaySession.acceptedPlayerMotion(player);
    }
}
