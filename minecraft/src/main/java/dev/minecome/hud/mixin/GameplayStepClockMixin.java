package dev.minecome.hud.mixin;

import dev.minecome.hud.GameplaySession;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderTickCounter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** javap -p -c, named Yarn 1.21.1+build.3. MinecraftClient.render 92..177
 * calls Dynamic.beginRenderTick(JZ)I before runTasks and its normal tick
 * loop. Dynamic.beginRenderTick(J)I 0..61 stores lastFrameDuration in
 * ticks, returns the integer count and retains tickDelta for rendering.
 * getTickDelta(Z)F 0..31 has separate freeze and pause cases. */
@Mixin(RenderTickCounter.Dynamic.class)
public abstract class GameplayStepClockMixin {
    @Shadow private float tickDelta;
    @Shadow private float lastFrameDuration;
    @Shadow private boolean tickFrozen;
    @Shadow private boolean paused;

    @Inject(method="beginRenderTick(JZ)I",at=@At("RETURN"),cancellable=true)
    private void minecome$phase(long timeMillis,boolean tick,CallbackInfoReturnable<Integer> result){
        if(!tick||paused||tickFrozen)return;
        var client=MinecraftClient.getInstance();
        if(client==null||client.getRenderTickCounter()!=(Object)this)return;
        int count=result.getReturnValueI();
        double adjusted=GameplaySession.tickBudget(client,count,tickDelta,lastFrameDuration);
        if(adjusted<0)return;
        int next=(int)adjusted;
        tickDelta=Math.min(Math.nextDown(1f),(float)(adjusted-next));
        if(next!=count)result.setReturnValue(next);
    }
}
