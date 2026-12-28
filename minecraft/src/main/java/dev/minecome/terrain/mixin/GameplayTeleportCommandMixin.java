package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import dev.minecome.hud.GameplaySession;
import net.minecraft.entity.Entity;
import net.minecraft.network.packet.s2c.play.PositionFlag;
import net.minecraft.server.command.TeleportCommand;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import java.util.Set;

/** Pinned Yarn 1.21.1+build.3 TeleportCommand.teleport byte 52. Both
 * aliases resolve their coordinates before this single Entity.teleport.
 * Keep Brigadier, permission checks, relative packet flags, replies and
 * the ordinary vanilla teleport confirmation. Join/respawn do not call it. */
@Mixin(TeleportCommand.class)
abstract class GameplayTeleportCommandMixin {
    @WrapOperation(method="teleport",at=@At(value="INVOKE",
        target="Lnet/minecraft/entity/Entity;teleport(Lnet/minecraft/server/world/ServerWorld;DDDLjava/util/Set;FF)Z"))
    private static boolean minecome$command(Entity entity,ServerWorld world,double x,double y,double z,
            Set<PositionFlag> flags,float yaw,float pitch,Operation<Boolean> original)throws CommandSyntaxException{
        if(!(entity instanceof ServerPlayerEntity player)||!GameplaySession.controlsPlayerTravel())
            return original.call(entity,world,x,y,z,flags,yaw,pitch);
        var movement=GameplaySession.commandMovement();
        if(movement==null)throw new SimpleCommandExceptionType(Text.literal("Wait for the captured world to load.")).create();
        return movement.commandTeleport(player,world,new Vec3d(x,y,z),()->original.call(entity,world,x,y,z,flags,yaw,pitch));
    }
}
