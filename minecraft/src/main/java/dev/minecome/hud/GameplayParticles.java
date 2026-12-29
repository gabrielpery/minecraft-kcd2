package dev.minecome.hud;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.minecome.hud.mixin.HudParticleAccessor;
import dev.minecome.hud.mixin.HudFireworkSpark;
import net.minecraft.client.particle.FireworksSparkParticle;
import java.util.Queue;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.particle.BlockDustParticle;
import net.minecraft.client.particle.DamageParticle;
import net.minecraft.client.particle.FishingParticle;
import net.minecraft.client.particle.WaterBubbleParticle;
import net.minecraft.client.particle.WaterSplashParticle;
import net.minecraft.client.particle.EmotionParticle;
import net.minecraft.client.particle.ExplosionLargeParticle;
import net.minecraft.client.particle.CampfireSmokeParticle;
import net.minecraft.client.particle.FireSmokeParticle;
import net.minecraft.client.particle.FlameParticle;
import net.minecraft.client.particle.SweepAttackParticle;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleTextureSheet;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.util.math.MatrixStack;

/** Submit vanilla billboard geometry once in the full resolution view. The
 * registered Minecraft client, including its particle option, still decides
 * which particles exist. No particle is spawned or ticked from a render. */
final class GameplayParticles {
    private GameplayParticles(){}

    // Yarn 1.21.1+build.3 ParticleManager.<clinit> 24..39 orders terrain,
    // opaque, lit, translucent, custom. Keep campfire smoke last so it
    // blends over solid particles with its own sheet state. Never draw
    // unrelated custom effects (some require their own renderer).
    record Sheets(Queue<Particle> terrain,Queue<Particle> opaque,Queue<Particle> lit,Queue<Particle> translucent){}
    record Counts(int blasts,int chips,int smoke,int fire,int hits,int sweeps,int hearts,int water,int fireworks){
        static final Counts EMPTY=new Counts(0,0,0,0,0,0,0,0,0);
        int total(){return blasts+chips+smoke+fire+hits+sweeps+hearts+water+fireworks;}
    }

    // These are live client queues. They are consumed synchronously in the
    // same world pass and never retained by a camera, frame or receipt.
    static Sheets active(MinecraftClient client){
        var manager=(HudParticleAccessor)client.particleManager;
        if(manager.minecome$world()!=client.world)return null;
        var map=manager.minecome$particles();
        var terrain=selected(map.get(ParticleTextureSheet.TERRAIN_SHEET));
        var opaque=selected(map.get(ParticleTextureSheet.PARTICLE_SHEET_OPAQUE));
        var lit=selected(map.get(ParticleTextureSheet.PARTICLE_SHEET_LIT));
        var translucent=selected(map.get(ParticleTextureSheet.PARTICLE_SHEET_TRANSLUCENT));
        if(terrain==null&&opaque==null&&lit==null&&translucent==null)return null;
        return new Sheets(terrain,opaque,lit,translucent);
    }
    private static Queue<Particle> selected(Queue<Particle> queue){
        if(queue!=null&&!queue.isEmpty())for(var p:queue)
            if(supported(p)&&p.isAlive())return queue;
        return null;
    }
    private static boolean supported(Particle p){
        return p instanceof HudFireworkSpark||p instanceof FireworksSparkParticle.Flash||
                p instanceof BlockDustParticle||p instanceof FireSmokeParticle||p instanceof CampfireSmokeParticle||p instanceof FlameParticle||
                p instanceof DamageParticle||p instanceof EmotionParticle||
                p instanceof ExplosionLargeParticle||p instanceof SweepAttackParticle||
                p instanceof FishingParticle||p instanceof WaterBubbleParticle||p instanceof WaterSplashParticle;
    }

    // BillboardParticle.buildGeometry 4..55 reads the rotation and emits
    // camera-relative world vertices. Use the exact inverse of the current
    // view, including third-person translation and any roll. Never mutate
    // the vanilla camera used by the hand, input or audio passes.
    private static final class EffectCamera extends Camera {
        EffectCamera(GameplayWorldRenderer.View view,MatrixStack matrices){
            setPos(view.origin());
            getRotation().setFromNormalized(matrices.peek().getPositionMatrix()).conjugate();
        }
    }

    static Counts draw(MinecraftClient client,Sheets effects,GameplayWorldRenderer.View view,
                       MatrixStack matrices,float tickDelta){
        if(effects==null)return Counts.EMPTY;
        // Mirror ParticleManager.renderParticles 1..254 and WorldRenderer.render
        // 703..722. A detonation may still be visible after the last TNT entity
        // has been removed (Explosion.affectWorld 84..138, emitter.tick 3..154).
        var camera=new EffectCamera(view,matrices);
        var light=client.gameRenderer.getLightmapTextureManager();
        var stack=RenderSystem.getModelViewStack();
        var batch=new Batch();
        stack.pushMatrix();
        try{
            stack.mul(matrices.peek().getPositionMatrix());
            RenderSystem.applyModelViewMatrix();
            light.enable();
            RenderSystem.enableDepthTest();
            batch.draw(client,camera,tickDelta,ParticleTextureSheet.TERRAIN_SHEET,effects.terrain(),1024);
            batch.draw(client,camera,tickDelta,ParticleTextureSheet.PARTICLE_SHEET_OPAQUE,effects.opaque(),512);
            batch.draw(client,camera,tickDelta,ParticleTextureSheet.PARTICLE_SHEET_LIT,effects.lit(),1024);
            batch.draw(client,camera,tickDelta,ParticleTextureSheet.PARTICLE_SHEET_TRANSLUCENT,effects.translucent(),512);
            return new Counts(batch.blasts,batch.chips,batch.smoke,batch.fire,batch.hits,batch.sweeps,batch.hearts,batch.water,batch.fireworks);
        }finally{
            stack.popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            light.disable();
        }
    }

    // Independent budgets keep dense debris from crowding out a fuse or hit.
    // Dropping geometry here never removes particles from Minecraft.
    private static final class Batch {
        int blasts,chips,smoke,fire,hits,sweeps,hearts,water,fireworks;
        void draw(MinecraftClient client,Camera camera,float delta,ParticleTextureSheet sheet,
                  Queue<Particle> particles,int budget){
            if(particles==null)return;
            RenderSystem.setShader(GameRenderer::getParticleProgram);
            var vertices=sheet.begin(Tessellator.getInstance(),client.getTextureManager());
            if(vertices==null)return;
            for(var p:particles){
                if(!supported(p)||!p.isAlive())continue;
                p.buildGeometry(vertices,camera,delta);
                if(p instanceof HudFireworkSpark||p instanceof FireworksSparkParticle.Flash)fireworks++;
                else if(p instanceof ExplosionLargeParticle)blasts++;
                else if(p instanceof BlockDustParticle)chips++;
                else if(p instanceof FireSmokeParticle||p instanceof CampfireSmokeParticle)smoke++;
                else if(p instanceof FlameParticle)fire++;
                else if(p instanceof DamageParticle)hits++;
                else if(p instanceof SweepAttackParticle)sweeps++;
                else if(p instanceof EmotionParticle)hearts++;
                else if(p instanceof FishingParticle||p instanceof WaterBubbleParticle||p instanceof WaterSplashParticle)water++;
                if(--budget==0)break;
            }
            var mesh=vertices.endNullable();
            if(mesh!=null)BufferRenderer.drawWithGlobalProgram(mesh);
        }
    }
}
