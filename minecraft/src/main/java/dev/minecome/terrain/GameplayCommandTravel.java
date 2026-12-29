package dev.minecome.terrain;

import dev.minecome.gameplay.GameplayBlocks;
import dev.minecome.gameplay.GameplayMineralSurvey;
import dev.minecome.gameplay.GameplayLanding;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.Vec3d;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import dev.minecome.hud.GameplaySession;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.command.argument.ColumnPosArgumentType;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.text.Text;
import net.minecraft.util.math.ColumnPos;

import java.util.Locale;
import java.util.Set;

import static net.minecraft.server.command.CommandManager.argument;
import static net.minecraft.server.command.CommandManager.literal;


/** Server-thread admission before TeleportCommand mutates the owned player.
 * Do not generate chunks or silently substitute the nearest clear location. */
public final class GameplayCommandTravel {
    private GameplayCommandTravel(){}

    /** Fabric command API v2 2.2.28+6ced4dd919, CommandRegistrationCallback
     * register(dispatcher,registryAccess,environment). ColumnPosArgumentType
     * resolves absolute and relative columns on the integrated server. */
    public static void register(){
        CommandRegistrationCallback.EVENT.register((dispatcher,registry,environment)->{
            if(!environment.integrated)return;
            var query=literal("survey").executes(ctx->survey(ctx.getSource(),null));
            for(String kind:GameplayMineralSurvey.KINDS)
                query.then(literal(kind).executes(ctx->survey(ctx.getSource(),kind)));
            dispatcher.register(literal("minecome")
                .then(query)
                .then(literal("encounters").requires(source->source.hasPermissionLevel(2))
                    .executes(ctx->encounters(ctx.getSource(),null))
                    .then(literal("status").executes(ctx->encounters(ctx.getSource(),null)))
                    .then(literal("on").executes(ctx->encounters(ctx.getSource(),true)))
                    .then(literal("off").executes(ctx->encounters(ctx.getSource(),false))))
                .then(literal("where").executes(ctx->{
                    var source=ctx.getSource();var player=source.getPlayerOrThrow();
                    String pos=coordinates(player.getPos());
                    source.sendFeedback(()->Text.literal("Minecraft position "+pos),false);
                    return 1;
                }))
                .then(literal("ground").requires(source->source.hasPermissionLevel(2))
                    .then(argument("column",ColumnPosArgumentType.columnPos()).executes(ctx->
                        jump(ctx.getSource(),ColumnPosArgumentType.getColumnPos(ctx,"column")))))
                .then(literal("back").requires(source->source.hasPermissionLevel(2))
                    .executes(ctx->jump(ctx.getSource(),null))));
        });
    }
    private static int encounters(ServerCommandSource source,Boolean enabled)throws CommandSyntaxException{
        var player=source.getPlayerOrThrow();var owner=GameplaySession.commandMovement();
        if(owner==null||!owner.ready()||source.getWorld()!=player.getServerWorld())
            throw new SimpleCommandExceptionType(Text.literal("Wait for the captured Overworld.")).create();
        String answer=owner.encounters(player,enabled);
        source.sendFeedback(()->Text.literal(answer),false);
        return 1;
    }
    private static int survey(ServerCommandSource source,String kind)throws CommandSyntaxException{
        var player=source.getPlayerOrThrow();var owner=GameplaySession.commandMovement();
        if(owner==null||!owner.ready()||source.getWorld()!=player.getServerWorld())
            throw new SimpleCommandExceptionType(Text.literal("Wait for the captured Overworld.")).create();
        String answer=owner.survey(player,kind);
        source.sendFeedback(()->Text.literal(answer),false);
        return 1;
    }
    private static String coordinates(Vec3d pos){
        return String.format(Locale.ROOT,"%.3f %.5f %.3f",pos.x,pos.y,pos.z);
    }
    private static int jump(ServerCommandSource source,ColumnPos column)throws CommandSyntaxException{
        var player=source.getPlayerOrThrow();
        var owner=GameplaySession.commandMovement();
        if(owner==null||!owner.ready()||source.getWorld()!=player.getServerWorld())
            throw new SimpleCommandExceptionType(Text.literal("Wait for the captured Overworld.")).create();
        var to=owner.travelDestination(column);
        // Yarn 1.21.1+build.3 ServerPlayerEntity.teleport, bytes 34 and 77,
        // adds the normal ticket and sends requestTeleport for this world.
        if(!owner.commandTeleport(player,player.getServerWorld(),to,()->player.teleport(player.getServerWorld(),
                to.x,to.y,to.z,Set.of(),player.getYaw(),player.getPitch())))return 0;
        source.sendFeedback(()->Text.literal("Travelled to "+coordinates(to)),false);
        return 1;
    }

    static String refusal(ServerPlayerEntity player,GroundSurface surface,GameplayBlocks blocks,Vec3d target){
        if(!player.isAlive()||player.isSpectator()||player.isSleeping()||player.hasVehicle()||
                player.hasPassengers()||player.isFallFlying()||player.getAbilities().flying||player.isUsingItem()||
                !player.isOnGround()||player.isSwimming()||player.isTouchingWater()||player.isInLava()||
                player.getVelocity().horizontalLengthSquared()>.0001)
            return "Stand still on dry ground to teleport.";
        double x=target.x,y=target.y,z=target.z;
        if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z)||!surface.containsFeet(x,z,.31)||
                y>GameplayBoundary.ceiling(surface)||y<player.getWorld().getBottomY())
            return "Teleport destination is outside the captured area.";
        if(!GameplayLanding.clear(player,target,y))
            return "Teleport destination is obstructed, unsafe or unloaded.";
        double floor=blocks.groundForFeet(player.getWorld(),x,y,z,.3);
        if(!Double.isFinite(floor))return "No captured ground at the destination.";
        if(y<floor-.00001||y>floor+.00001)
            return "Teleport to the ground at Y "+floor+".";
        return null;
    }
}
