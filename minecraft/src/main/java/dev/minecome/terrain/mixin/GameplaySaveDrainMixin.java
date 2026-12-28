package dev.minecome.terrain.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.minecome.gameplay.GameplaySaveBatch;
import dev.minecome.gameplay.GameplayMode;
import dev.minecome.gameplay.GameplayWorld;
import net.minecraft.server.world.ServerChunkLoadingManager;
import net.minecraft.server.world.ServerWorld;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Queue;

/** Pinned Yarn 1.21.1+build.3, javap. MinecraftServer.runServer sets
 * stopped before shutdown (390/394). Its shutdown loop uses an always
 * true supplier (method_40055) at 201 and pumps server tasks at 214.
 * ServerChunkLoadingManager.method_60440 (1..13) can immediately enqueue
 * its own retry on an already complete saving future while a reference
 * remains live (ChunkHolder.isSavable 1..14). An unbounded drain then
 * starves the server tasks that release the reference.
 *
 * Visit only the queue snapshot for this pass, leaving any new tasks on
 * the original queue. shouldDelayShutdown (53..61) sees that very queue.
 * Every retry and the final vanilla saves still run. */
@Mixin(ServerChunkLoadingManager.class)
abstract class GameplaySaveDrainMixin {
    @Shadow @Final private ServerWorld world;

    @ModifyExpressionValue(method="unloadChunks",at=@At(value="INVOKE",target="Ljava/util/Queue;size()I",remap=false))
    private int minecome$snapshot(int queued,@Share("minecome$drain") LocalRef<GameplaySaveBatch> batch){
        var server=world.getServer();
        boolean closing=server.isStopped()&&GameplayMode.enabled()&&!server.isDedicated()&&
                GameplayWorld.SAVE_NAME.equals(server.getSaveProperties().getLevelName());
        batch.set(closing?new GameplaySaveBatch(queued):null);
        return queued;
    }

    @WrapOperation(method="unloadChunks",at=@At(value="INVOKE",target="Ljava/util/Queue;poll()Ljava/lang/Object;",remap=false))
    private Object minecome$drain(Queue<?> queue,Operation<Object> poll,@Share("minecome$drain") LocalRef<GameplaySaveBatch> batch){
        var pass=batch.get();
        return pass==null||pass.allowPoll()?poll.call(queue):null;
    }
}
