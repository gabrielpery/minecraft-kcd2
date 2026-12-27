package dev.minecome.hud;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.minecome.terrain.GroundSurface;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

/** Captured heightfield geometry writes depth only, before owned block models.
 * Uses the same immutable surface as collision; no terrain colour or native
 * object geometry is invented. Pinned 1.21.1 RenderSystem/BufferRenderer API:
 * runtime/evidence/terrain-depth-source-20261106. Hands clear depth afterwards.
 */
final class GameplayTerrainDepth {
    private GameplayTerrainDepth(){}
    private static final java.nio.ByteBuffer mask=BufferUtils.createByteBuffer(4);
    static final int MIN_X=1,MAX_X=2,MIN_Y=4,MAX_Y=8,MIN_Z=16,MAX_Z=32,ALL_FACES=63;

    // Coordinates are already relative to the eye. A ray into a convex box
    // meets a facing side first, so its exit cannot win the LEQUAL test.
    // When the near plane could remove the entry, keep all six sides.
    // Use the actual view rotation for each panel, including tilted views.
    static int depthFaces(Matrix4f rotation,float x0,float y0,float z0,float x1,float y1,float z1){
        float nearestZ=rotation.m02()*(rotation.m02()>0?x1:x0)
                +rotation.m12()*(rotation.m12()>0?y1:y0)
                +rotation.m22()*(rotation.m22()>0?z1:z0);
        if(nearestZ>=-.051f)return ALL_FACES; // .05 near distance plus a rounding margin
        return (x0>0?MIN_X:x1<0?MAX_X:0)
                |(y0>0?MIN_Y:y1<0?MAX_Y:0)
                |(z0>0?MIN_Z:z1<0?MAX_Z:0);
    }

    // The camera-to-model segment stays within the horizontal rectangle
    // enclosing its endpoints. Two blocks of padding beyond the model centre
    // cover the palette, book animation, outline and raster precision.
    // Entity passes keep the original full depth region.
    static final int MAX_RADIUS=64;
    static int blockRadius(Vec3d origin,Iterable<net.minecraft.util.math.BlockPos> blocks){
        double limit=0;
        for(var p:blocks){
            limit=Math.max(limit,Math.max(Math.abs(p.getX()+.5-origin.x),Math.abs(p.getZ()+.5-origin.z))+2);
            if(limit>=MAX_RADIUS)return MAX_RADIUS;
        }
        return (int)Math.ceil(limit);
    }

    static int render(MatrixStack matrices,Vec3d origin,GroundSurface surface,Vec3d[] planes,int radius){
        RenderSystem.assertOnRenderThread();
        if(surface==null||radius==0)return 0;
        if(radius<MAX_RADIUS)GameplayRenderEntities.limitedDepth();
        var slabs=surface.slabsNear(origin.x,origin.z,radius);
        int first=0;
        if(planes!=null)while(first<slabs.size()&&!GameplayBlockViews.visible(planes,slabs.get(first),origin))first++;
        // Upward and narrow panels frequently have no terrain. Test this
        // before changing GL state, without re-testing the accepted prefix.
        if(first==slabs.size())return 0;
        var shader=RenderSystem.getShader();
        GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK,mask);
        boolean cull=GL11.glIsEnabled(GL11.GL_CULL_FACE),depth=GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean write=GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);int function=GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
        try{
            RenderSystem.colorMask(false,false,false,false);
            RenderSystem.enableDepthTest();RenderSystem.depthMask(true);RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.disableCull();RenderSystem.setShader(GameRenderer::getPositionProgram);
            net.minecraft.client.render.BufferBuilder vertices=null;
            var matrix=matrices.peek().getPositionMatrix();int count=0;
            for(int i=first;i<slabs.size();i++){
                var slab=slabs.get(i);
                if(i!=first&&planes!=null&&!GameplayBlockViews.visible(planes,slab,origin))continue;
                if(vertices==null)vertices=Tessellator.getInstance().begin(VertexFormat.DrawMode.QUADS,VertexFormats.POSITION);
                float x0=(float)(slab.minX()-origin.x),y0=(float)(slab.minY()-origin.y),z0=(float)(slab.minZ()-origin.z);
                float x1=(float)(slab.maxX()-origin.x),y1=(float)(slab.maxY()-origin.y),z1=(float)(slab.maxZ()-origin.z);
                int faces=depthFaces(matrix,x0,y0,z0,x1,y1,z1);
                if((faces&MIN_Y)!=0)quad(vertices,matrix,x0,y0,z0,x1,y0,z0,x1,y0,z1,x0,y0,z1);
                if((faces&MAX_Y)!=0)quad(vertices,matrix,x0,y1,z0,x0,y1,z1,x1,y1,z1,x1,y1,z0);
                if((faces&MIN_Z)!=0)quad(vertices,matrix,x0,y0,z0,x0,y1,z0,x1,y1,z0,x1,y0,z0);
                if((faces&MAX_Z)!=0)quad(vertices,matrix,x0,y0,z1,x1,y0,z1,x1,y1,z1,x0,y1,z1);
                if((faces&MIN_X)!=0)quad(vertices,matrix,x0,y0,z0,x0,y0,z1,x0,y1,z1,x0,y1,z0);
                if((faces&MAX_X)!=0)quad(vertices,matrix,x1,y0,z0,x1,y1,z0,x1,y1,z1,x1,y0,z1);
                count++;
            }
            if(vertices!=null)BufferRenderer.drawWithGlobalProgram(vertices.end());
            return count;
        }finally{
            RenderSystem.colorMask(mask.get(0)!=0,mask.get(1)!=0,mask.get(2)!=0,mask.get(3)!=0);
            if(cull)RenderSystem.enableCull();else RenderSystem.disableCull();
            if(depth)RenderSystem.enableDepthTest();else RenderSystem.disableDepthTest();
            RenderSystem.depthMask(write);RenderSystem.depthFunc(function);RenderSystem.setShader(()->shader);
        }
    }

    private static void quad(VertexConsumer v,Matrix4f m,float ax,float ay,float az,float bx,float by,float bz,
                             float cx,float cy,float cz,float dx,float dy,float dz){
        v.vertex(m,ax,ay,az);v.vertex(m,bx,by,bz);v.vertex(m,cx,cy,cz);v.vertex(m,dx,dy,dz);
    }
}
