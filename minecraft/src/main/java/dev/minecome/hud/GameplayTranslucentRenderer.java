package dev.minecome.hud;

import java.util.BitSet;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.fluid.FluidState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.random.Random;

/** Glass and water queue plus the shared vertex adapter for opaque and translucent fluids.
 * Inspected Yarn 1.21.1+build.3 BlockRenderManager.renderFluid (0..11) delegates
 * to FluidRenderer.render, which samples the world for heights, tint and hidden
 * faces and may return without emitting anything (339..369).
 */
final class GameplayTranslucentRenderer implements VertexConsumer {
    private Random random;
    // Two bits per snapshot index keep model-before-water order for panes.
    // A dry glass model never needs a second fluid state lookup.
    private BitSet pending;
    private VertexConsumer target;
    private MatrixStack.Entry view;
    private double sectionX,sectionY,sectionZ;
    private boolean emitted;

    private void queue(int bit){
        if(pending==null)pending=new BitSet();
        pending.set(bit);
    }
    void queueWater(int index){queue(2*index+1);}
    void queueModel(int index){queue(2*index);}

    // FluidRenderer.render (0..43) selects the real lava sprites or tinted
    // water. The vertices already include pos & 15 on each axis (641..669).
    // Only add the section base, including for negative coordinates.
    boolean renderFluid(MinecraftClient client,Vec3d origin,MatrixStack.Entry rotation,VertexConsumer buffer,
                        BlockPos pos,BlockState state,FluidState fluid){
        target=buffer;view=rotation;
        sectionX=(pos.getX()&~15)-origin.x;
        sectionY=(pos.getY()&~15)-origin.y;
        sectionZ=(pos.getZ()&~15)-origin.z;
        emitted=false;
        client.getBlockRenderManager().renderFluid(pos,client.world,this,state,fluid);
        return emitted;
    }

    // Flush once per panel after opaque models and entities, before changing
    // the viewport. Yarn 1.21.1+build.3 RenderLayers.method_23681 assigns both
    // water fluids to the same translucent layer as stained and tinted glass
    // (method_23685, 2442..2835). VertexConsumerProvider.Immediate
    // draw (9..47) sorts that layer's quads with the panel's BY_DISTANCE sorter.
    int draw(MinecraftClient client,Vec3d origin,MatrixStack matrices,GameplayBlockPass<BlockState> pass){
        if(pending==null)return 0;
        int first=pending.nextSetBit(0);
        if(first<0)return 0;
        var vertices=client.getBufferBuilders().getEntityVertexConsumers();
        var layer=RenderLayer.getTranslucent();
        var buffer=vertices.getBuffer(layer);
        var rotation=matrices.peek();
        int drawn=0;
        for(int bit=first;bit>=0;bit=pending.nextSetBit(bit+1)){
            int i=bit>>>1;
            var cell=pass.entry(i);
            var pos=cell.getKey();
            var state=cell.getValue();
            if((bit&1)==0){
                if(random==null)random=Random.create();
                matrices.push();
                try{
                    matrices.translate(pos.getX()-origin.x,pos.getY()-origin.y,pos.getZ()-origin.z);
                    client.getBlockRenderManager().renderBlock(state,pos,client.world,matrices,buffer,true,random);
                    pass.first(i);drawn++;
                }finally{matrices.pop();}
                continue;
            }
            // A waterlogged cell already contributed a model. Count each
            // occupied cell once per panel, including plain fluid cells.
            if(renderFluid(client,origin,rotation,buffer,pos,state,state.getFluidState())&&state.isOf(Blocks.WATER)){
                pass.first(i);drawn++;
            }
        }
        vertices.draw(layer);
        pending.clear();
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
