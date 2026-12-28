package dev.minecome.hud;

import java.util.BitSet;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.util.math.random.Random;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.Vec3d;

/** One panel's glass and water cells, indexed into the same immutable snapshot as the models.
 * Inspected Yarn 1.21.1+build.3 BlockRenderManager.renderFluid (0..11) delegates
 * to FluidRenderer.render, which samples the world for heights, tint and hidden
 * faces and may return without emitting anything (339..369).
 */
final class GameplayTranslucentRenderer implements VertexConsumer {
    private final BitSet models=new BitSet();
    private final Random random=Random.create();
    private final BitSet pending=new BitSet();
    private VertexConsumer target;
    private MatrixStack.Entry view;
    private double sectionX,sectionY,sectionZ;
    private boolean emitted;

    void queueWater(int index){pending.set(index);}
    void queueModel(int index){pending.set(index);models.set(index);}

    // Flush once per panel after opaque models and entities, before changing
    // the viewport. Yarn 1.21.1+build.3 RenderLayers.method_23681 assigns both
    // water fluids to the same translucent layer as stained and tinted glass
    // (method_23685, 2442..2835). VertexConsumerProvider.Immediate
    // draw (9..47) sorts that layer's quads with the panel's BY_DISTANCE sorter.
    int draw(MinecraftClient client,Vec3d origin,MatrixStack matrices,GameplayBlockPass<BlockState> pass){
        int first=pending.nextSetBit(0);
        if(first<0)return 0;
        var vertices=client.getBufferBuilders().getEntityVertexConsumers();
        var layer=RenderLayer.getTranslucent();
        target=vertices.getBuffer(layer);
        view=matrices.peek();
        int drawn=0;
        for(int i=first;i>=0;i=pending.nextSetBit(i+1)){
            var cell=pass.entry(i);
            var pos=cell.getKey();
            var state=cell.getValue();
            if(models.get(i)){
                matrices.push();
                try{
                    matrices.translate(pos.getX()-origin.x,pos.getY()-origin.y,pos.getZ()-origin.z);
                    client.getBlockRenderManager().renderBlock(state,pos,client.world,matrices,target,true,random);
                    pass.first(i);drawn++;
                }finally{matrices.pop();}
                if(state.getFluidState().isEmpty())continue;
            }
            // FluidRenderer.render (641..669) already includes pos & 15 on
            // every axis. Add only the section base, including below zero.
            sectionX=(pos.getX()&~15)-origin.x;
            sectionY=(pos.getY()&~15)-origin.y;
            sectionZ=(pos.getZ()&~15)-origin.z;
            emitted=false;
            client.getBlockRenderManager().renderFluid(pos,client.world,this,state,state.getFluidState());
            // A waterlogged cell already contributed a model. Count each
            // occupied cell once per panel, including plain fluid cells.
            if(emitted&&state.isOf(net.minecraft.block.Blocks.WATER)){pass.first(i);drawn++;}
        }
        vertices.draw(layer);
        pending.clear();models.clear();
        return drawn;
    }

    // FluidRenderer.vertex (0..47) chains every attribute through the returned
    // consumer. Keep the adapter in that chain to rotate the final normal too.
    @Override public VertexConsumer vertex(float x,float y,float z){
        target.vertex(view,(float)(sectionX+x),(float)(sectionY+y),(float)(sectionZ+z));
        emitted=true;
        return this;
    }
    @Override public VertexConsumer color(int r,int g,int b,int a){target.color(r,g,b,a);return this;}
    @Override public VertexConsumer texture(float u,float v){target.texture(u,v);return this;}
    @Override public VertexConsumer overlay(int u,int v){target.overlay(u,v);return this;}
    @Override public VertexConsumer light(int u,int v){target.light(u,v);return this;}
    @Override public VertexConsumer normal(float x,float y,float z){target.normal(view,x,y,z);return this;}
}
