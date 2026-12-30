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
import net.minecraft.command.CommandSource;
import com.mojang.brigadier.arguments.StringArgumentType;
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
                .then(literal("death").executes(ctx->death(ctx.getSource(),false))
                    .then(literal("track").executes(ctx->death(ctx.getSource(),true))))
                .then(literal("mark").then(argument("name",StringArgumentType.word()).executes(ctx->
                    waypoint(ctx.getSource(),WaypointAction.MARK,StringArgumentType.getString(ctx,"name")))))
                .then(literal("marks").executes(ctx->waypoint(ctx.getSource(),WaypointAction.LIST,null)))
                .then(literal("unmark").then(savedName().executes(ctx->
                    waypoint(ctx.getSource(),WaypointAction.REMOVE,StringArgumentType.getString(ctx,"name")))))
                .then(literal("track").then(savedName().executes(ctx->
                    waypoint(ctx.getSource(),WaypointAction.TRACK,StringArgumentType.getString(ctx,"name")))))
                .then(literal("untrack").executes(ctx->waypoint(ctx.getSource(),WaypointAction.STOP,null)))
                .then(literal("visit").requires(source->source.hasPermissionLevel(2)).then(savedName().executes(ctx->
                    waypoint(ctx.getSource(),WaypointAction.VISIT,StringArgumentType.getString(ctx,"name")))))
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
    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<ServerCommandSource,String> savedName(){
        return argument("name",StringArgumentType.word()).suggests((ctx,builder)->{
            var source=ctx.getSource();var owner=GameplaySession.commandMovement();
            if(owner==null||!source.getServer().isOnThread())return builder.buildFuture();
            try{
                return CommandSource.suggestMatching(owner.waypoints(source.getPlayerOrThrow()).names().stream(),builder);
            }catch(CommandSyntaxException unavailable){return builder.buildFuture();}
        });
    }

    private enum WaypointAction { MARK, LIST, REMOVE, TRACK, STOP, VISIT }
    private static int waypoint(ServerCommandSource source,WaypointAction action,String name)throws CommandSyntaxException{
        var player=source.getPlayerOrThrow();var owner=GameplaySession.commandMovement();
        if(owner==null||!owner.ready()||source.getWorld()!=player.getServerWorld())
            throw GameplayWaypoints.error("Wait for the captured Overworld.");
        String answer;
        if(action==WaypointAction.STOP){
            owner.selectWaypoint(player,null);answer="Waypoint guide off.";
        }else{
            var book=owner.waypoints(player);
            switch(action){
                case LIST->answer=book.names().isEmpty()?"No waypoints. Save one with /minecome mark home.":
                        "Waypoints ("+book.names().size()+"/"+GameplayWaypoints.LIMIT+")  "+String.join(", ",book.names());
                case MARK->{
                    var point=book.mark(name,owner.waypointPosition(player));
                    book.save(player.getServer().getDataCommandStorage());
                    answer="Marked "+point.name()+" at "+coordinates(point.pos())+". Use /minecome track "+point.name()+".";
                }
                case REMOVE->{
                    var point=book.remove(name);
                    book.save(player.getServer().getDataCommandStorage());
                    owner.removedWaypoint(point.name());
                    answer="Removed waypoint "+point.name()+".";
                }
                case TRACK->{
                    var point=book.get(name);
                    owner.selectWaypoint(player,point);
                    answer="Tracking "+point.name()+" at "+coordinates(point.pos())+". Use /minecome untrack to stop.";
                }
                case VISIT->{return jump(source,owner,player,book.get(name).pos());}
                default->throw new IllegalStateException("Unexpected waypoint operation");
            }
        }
        source.sendFeedback(()->Text.literal(answer),false);
        return 1;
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
    private static int death(ServerCommandSource source,boolean track)throws CommandSyntaxException{
        var player=source.getPlayerOrThrow();var owner=GameplaySession.commandMovement();
        if(owner==null||!owner.ready()||source.getWorld()!=player.getServerWorld())
            throw GameplayWaypoints.error("Wait for the captured Overworld.");
        owner.commandBlocks(player);
        var last=lastDeath(player);
        String description=describeDeath(player,last);
        if(track&&last.isPresent()&&last.get().dimension().equals(player.getServerWorld().getRegistryKey().getValue().toString())){
            owner.selectWaypoint(player,last.get().guide());
            description+="\nTracking. Use /minecome untrack to stop.";
        }
        String answer=description;
        source.sendFeedback(()->Text.literal(answer),false);
        return 1;
    }
    /** Yarn 1.21.1+build.3 ServerPlayerEntity.onDeath records the feet block
     * (331..347) and copyFrom retains it (355..359). PlayerEntity persists
     * LastDeathLocation. Use that save data without maintaining a second log. */
    private static java.util.Optional<GameplayDeathDirections> lastDeath(ServerPlayerEntity player){
        return player.getLastDeathPos().map(death->{
            var pos=death.pos();
            return new GameplayDeathDirections(death.dimension().getValue().toString(),pos.getX(),pos.getY(),pos.getZ());
        });
    }
    private static String describeDeath(ServerPlayerEntity player,java.util.Optional<GameplayDeathDirections> last){
        return GameplayDeathDirections.describe(last,player.getServerWorld().getRegistryKey().getValue().toString(),
                player.getX(),player.getY(),player.getZ());
    }
    static void suggestRecovery(ServerPlayerEntity player){
        if(player.getServerWorld().getGameRules().getBoolean(net.minecraft.world.GameRules.KEEP_INVENTORY))return;
        var last=lastDeath(player);
        if(last.isPresent()&&last.get().dimension().equals(player.getServerWorld().getRegistryKey().getValue().toString()))
            // Keep the full command together, even after a vertical offset.
            player.sendMessage(Text.literal(describeDeath(player,last)+"\nUse /minecome death track for directions."),false);
    }
    private static String coordinates(Vec3d pos){
        return String.format(Locale.ROOT,"%.3f %.5f %.3f",pos.x,pos.y,pos.z);
    }
    private static int jump(ServerCommandSource source,ColumnPos column)throws CommandSyntaxException{
        var player=source.getPlayerOrThrow();
        var owner=GameplaySession.commandMovement();
        if(owner==null||!owner.ready()||source.getWorld()!=player.getServerWorld())
            throw new SimpleCommandExceptionType(Text.literal("Wait for the captured Overworld.")).create();
        return jump(source,owner,player,owner.travelDestination(column));
    }
    private static int jump(ServerCommandSource source,GameplayMovement owner,ServerPlayerEntity player,Vec3d to)
            throws CommandSyntaxException{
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
