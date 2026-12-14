package dev.minecome.hud;

import org.lwjgl.opengl.ARBComputeShader;
import org.lwjgl.opengl.GL;

import static org.lwjgl.opengl.GL43C.*;

/**
 * Render-thread depth pack for the fixed Play atlas. Yarn 1.21.1+build.3
 * WindowFramebuffer.init (98..161) and Framebuffer.initFbo (86..178) attach
 * level zero of a nearest, non-comparing 2D depth texture. Neither promises
 * a particular depth bit count. Fetch normalized depth, never raw D24 bits.
 *
 * ARB_compute_shader and ARB_shader_storage_buffer_object are optional on
 * the game's 3.2 context. The only destination is the depth plane of an
 * already allocated, persistently/coherently mapped pixel pack buffer.
 */
final class HudDepthTransfer implements AutoCloseable {
    private static final int WIDTH=1280,HEIGHT=720,PLANE=WIDTH*HEIGHT*Float.BYTES;
    private static final String KERNEL="""
            layout(local_size_x=16,local_size_y=16) in;
            uniform sampler2D depthTex;
            layout(std430) writeonly buffer Result { float data[]; };
            void main() {
                ivec2 p=ivec2(gl_GlobalInvocationID.xy);
                data[p.y*1280+p.x]=texelFetch(depthTex,p,0).r;
            }
            """;
    private int program;
    private boolean attempted,samplers;
    private String status="unused";
    String status(){return status;}

    private int create(){
        var caps=GL.getCapabilities();
        status="unsupported";
        if(!(caps.OpenGL43||caps.GL_ARB_compute_shader&&caps.GL_ARB_shader_storage_buffer_object)
                ||caps.glDispatchCompute==0)return 0;
        samplers=caps.OpenGL33||caps.GL_ARB_sampler_objects;
        int alignment=glGetInteger(GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT);
        if(alignment<1||2*PLANE%alignment!=0||glGetInteger(GL_MAX_COMPUTE_SHADER_STORAGE_BLOCKS)<1
                ||glGetInteger(GL_MAX_COMPUTE_WORK_GROUP_INVOCATIONS)<256)return 0;
        String version=caps.OpenGL43?"#version 430\n":
                (caps.OpenGL42?"#version 420\n":"#version 150\n")+
                "#extension GL_ARB_compute_shader : require\n"+
                "#extension GL_ARB_shader_storage_buffer_object : require\n";
        status="compile_failed";
        int shader=glCreateShader(GL_COMPUTE_SHADER);
        if(shader==0)return 0;
        try{
            glShaderSource(shader,version+KERNEL);
            glCompileShader(shader);
            if(glGetShaderi(shader,GL_COMPILE_STATUS)==0)return 0;
            status="link_failed";
            int linked=glCreateProgram();
            if(linked==0)return 0;
            glAttachShader(linked,shader);
            glLinkProgram(linked);
            // Both the texture unit and the single storage block default
            // to binding zero immediately after a successful link.
            if(glGetProgrami(linked,GL_LINK_STATUS)!=0){status="ready";return linked;}
            glDeleteProgram(linked);
            return 0;
        }finally{glDeleteShader(shader);}
    }

    boolean copy(int texture,int pbo,int width,int height){
        if(texture<=0||pbo<=0||width!=WIDTH||height!=HEIGHT)return false;
        if(!attempted){attempted=true;program=create();}
        // Do not displace an indexed binding owned by another renderer.
        if(program==0||glGetIntegeri(GL_SHADER_STORAGE_BUFFER_BINDING,0)!=0)return false;
        int unit=glGetInteger(GL_ACTIVE_TEXTURE);
        if(unit!=GL_TEXTURE0)glActiveTexture(GL_TEXTURE0);
        try{
            if(samplers&&glGetInteger(GL_SAMPLER_BINDING)!=0)return false;
            int previous=glGetInteger(GL_CURRENT_PROGRAM);
            int bound=glGetInteger(GL_TEXTURE_BINDING_2D);
            int buffer=glGetInteger(GL_SHADER_STORAGE_BUFFER_BINDING);
            // No managed GL calls inside this scope. Restore both the
            // indexed and generic buffer bindings and Minecraft's texture.
            try{
                glBindTexture(GL_TEXTURE_2D,texture);
                glUseProgram(program);
                glBindBufferRange(GL_SHADER_STORAGE_BUFFER,0,pbo,2L*PLANE,PLANE);
                ARBComputeShader.glDispatchCompute(WIDTH/16,HEIGHT/16,1);
                // No subsequent GPU consumer. The HUD read writes a
                // disjoint range. The post-HUD fence gates CPU access to
                // all three planes under ARB_buffer_storage coherence.
                return true;
            }finally{
                glBindBufferBase(GL_SHADER_STORAGE_BUFFER,0,0);
                if(buffer!=0)glBindBuffer(GL_SHADER_STORAGE_BUFFER,buffer);
                glUseProgram(previous);
                glBindTexture(GL_TEXTURE_2D,bound);
            }
        }finally{if(unit!=GL_TEXTURE0)glActiveTexture(unit);}
    }

    @Override public void close(){
        if(program!=0){glDeleteProgram(program);program=0;}
    }
}
