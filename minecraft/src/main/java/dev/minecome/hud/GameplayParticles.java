package dev.minecome.hud;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.minecome.hud.mixin.HudParticleAccessor;
import java.util.Queue;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.particle.ExplosionLargeParticle;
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

    // Yarn 1.21.1+build.3 Explosion.affectWorld 84..138,
    // ExplosionEmitterParticle.tick 3..154, ExplosionLargeParticle.getType 0..3.
    // The last TNT entity may already be gone when its first particle arrives.
    static Queue<Particle> explosions(MinecraftClient client){
        var manager=(HudParticleAccessor)client.particleManager;
        if(manager.minecome$world()!=client.world)return null;
        var lit=manager.minecome$particles().get(ParticleTextureSheet.PARTICLE_SHEET_LIT);
        if(lit!=null&&!lit.isEmpty())for(var p:lit)
            if(p instanceof ExplosionLargeParticle&&p.isAlive())return lit;
        return null;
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

    static int draw(MinecraftClient client,Queue<Particle> lit,GameplayWorldRenderer.View view,
                    MatrixStack matrices,float tickDelta){
        if(lit==null)return 0;
        // Mirror ParticleManager.renderParticles offsets 1..254 and
        // WorldRenderer.render 703..722 for the opaque, depth-writing lit
        // sheet only. The in-game manager also has unrelated custom sheets.
        var camera=new EffectCamera(view,matrices);
        var light=client.gameRenderer.getLightmapTextureManager();
        var stack=RenderSystem.getModelViewStack();
        int drawn=0;
        stack.pushMatrix();
        try{
            stack.mul(matrices.peek().getPositionMatrix());
            RenderSystem.applyModelViewMatrix();
            light.enable();
            RenderSystem.enableDepthTest();
            RenderSystem.setShader(GameRenderer::getParticleProgram);
            var vertices=ParticleTextureSheet.PARTICLE_SHEET_LIT.begin(Tessellator.getInstance(),client.getTextureManager());
            if(vertices==null)return 0;
            for(var p:lit){
                if(!(p instanceof ExplosionLargeParticle)||!p.isAlive())continue;
                p.buildGeometry(vertices,camera,tickDelta);
                drawn++;
            }
            var mesh=vertices.endNullable();
            if(mesh!=null)BufferRenderer.drawWithGlobalProgram(mesh);
            return drawn;
        }finally{
            stack.popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            light.disable();
        }
    }
}
