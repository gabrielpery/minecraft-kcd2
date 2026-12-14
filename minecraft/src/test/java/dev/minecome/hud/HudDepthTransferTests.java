package dev.minecome.hud;

import org.lwjgl.opengl.GL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Random;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL44C.*;

/** Real D24 and coherent pack-buffer regression in a private, invisible OpenGL context. */
public final class HudDepthTransferTests {
    private static final int WIDTH=1280,HEIGHT=720,PIXELS=WIDTH*HEIGHT,PLANE=4*PIXELS;
    private static final int PACK=GL_PIXEL_PACK_BUFFER,SSBO=GL_SHADER_STORAGE_BUFFER;

    private static void check(boolean condition,String message){
        if(!condition)throw new AssertionError(message);
    }
    public static void main(String[] args){
        check(glfwInit(),"GLFW initialization failed");
        long window=0;
        try{
            glfwWindowHint(GLFW_VISIBLE,GLFW_FALSE);
            glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR,3);
            glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR,2);
            glfwWindowHint(GLFW_OPENGL_PROFILE,GLFW_OPENGL_CORE_PROFILE);
            window=glfwCreateWindow(32,32,"MineCome depth regression",0,0);
            check(window!=0,"OpenGL context creation failed");
            glfwMakeContextCurrent(window);
            var gl=GL.createCapabilities();
            check(gl.OpenGL44||(gl.GL_ARB_buffer_storage&&gl.GL_ARB_shader_storage_buffer_object&&gl.GL_ARB_compute_shader),
                "Hardware regression requires buffer storage, shader storage and compute support");
            verify();
            check(glGetError()==GL_NO_ERROR,"OpenGL error during cleanup");
            System.out.println("PASS D24 depth transfer on "+glGetString(GL_RENDERER)+
                " (3 frames, "+3*PIXELS+" bitwise samples, both color planes, GL state and fallback)");
        }finally{
            if(window!=0)glfwDestroyWindow(window);
            glfwTerminate();
        }
    }

    // Keep a nonzero program and different textures on units 0 and 3 across each transfer.
    private static int sentinelProgram(){
        int shader=glCreateShader(GL_VERTEX_SHADER),program=glCreateProgram();
        glShaderSource(shader,"""
                #version 150
                void main(){
                    vec3 pos[3]=vec3[3](vec3(-.95,-.95,-.9),vec3(.95,-.8,.8),vec3(0,.95,.1));
                    gl_Position=vec4(pos[gl_VertexID],1);
                }
                """);
        glCompileShader(shader);
        check(glGetShaderi(shader,GL_COMPILE_STATUS)!=0,glGetShaderInfoLog(shader));
        int fragment=glCreateShader(GL_FRAGMENT_SHADER);
        glShaderSource(fragment,"#version 150\nout vec4 rgba; void main(){rgba=vec4(1.0);}");
        glCompileShader(fragment);
        check(glGetShaderi(fragment,GL_COMPILE_STATUS)!=0,glGetShaderInfoLog(fragment));
        glAttachShader(program,shader);glAttachShader(program,fragment);glLinkProgram(program);
        glDeleteShader(shader);glDeleteShader(fragment);
        check(glGetProgrami(program,GL_LINK_STATUS)!=0,glGetProgramInfoLog(program));
        return program;
    }
    private record State(int program,int active,int bound,int unitZero,int pack,int generic,int indexed,
                         int read,int draw){
        static State capture(){
            int active=glGetInteger(GL_ACTIVE_TEXTURE),bound=glGetInteger(GL_TEXTURE_BINDING_2D);
            glActiveTexture(GL_TEXTURE0);
            int zero=glGetInteger(GL_TEXTURE_BINDING_2D);
            glActiveTexture(active);
            return new State(glGetInteger(GL_CURRENT_PROGRAM),active,bound,zero,glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING),
                glGetInteger(GL_SHADER_STORAGE_BUFFER_BINDING),glGetIntegeri(GL_SHADER_STORAGE_BUFFER_BINDING,0),
                glGetInteger(GL_READ_FRAMEBUFFER_BINDING),glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING));
        }
    }
    private static void copy(HudDepthTransfer transfer,int texture,int pack,int width,int height,boolean expected){
        var before=State.capture();
        check(transfer.copy(texture,pack,width,height)==expected,"Unexpected depth transfer admission");
        check(before.equals(State.capture()),"Transfer changed caller state");
        check(glGetError()==GL_NO_ERROR,"OpenGL error in depth transfer");
    }
    private static void verify(){
        int depth=glGenTextures(),color=glGenTextures(),fbo=glGenFramebuffers();
        glBindFramebuffer(GL_FRAMEBUFFER,fbo);
        glBindTexture(GL_TEXTURE_2D,depth);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_COMPARE_MODE,GL_NONE);
        glTexImage2D(GL_TEXTURE_2D,0,GL_DEPTH_COMPONENT24,WIDTH,HEIGHT,0,GL_DEPTH_COMPONENT,GL_FLOAT,(ByteBuffer)null);
        check(glGetTexLevelParameteri(GL_TEXTURE_2D,0,GL_TEXTURE_DEPTH_SIZE)==24,"D24 unavailable");
        glFramebufferTexture2D(GL_FRAMEBUFFER,GL_DEPTH_ATTACHMENT,GL_TEXTURE_2D,depth,0);
        glBindTexture(GL_TEXTURE_2D,color);
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,WIDTH,HEIGHT,0,GL_RGBA,GL_UNSIGNED_BYTE,(ByteBuffer)null);
        glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,color,0);
        check(glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE,"Invalid test framebuffer");

        int pack=glGenBuffers(),guard=glGenBuffers(),program=sentinelProgram(),vao=glGenVertexArrays();
        glBindVertexArray(vao);
        glViewport(0,0,WIDTH,HEIGHT);
        glBindBuffer(PACK,pack);
        int flags=GL_MAP_READ_BIT|GL_MAP_PERSISTENT_BIT|GL_MAP_COHERENT_BIT;
        glBufferStorage(PACK,3L*PLANE,flags|GL_CLIENT_STORAGE_BIT);
        var pixels=glMapBufferRange(PACK,0,3L*PLANE,flags);
        check(pixels!=null,"Persistent mapping unavailable");
        pixels.order(ByteOrder.LITTLE_ENDIAN);
        glUseProgram(program);
        glActiveTexture(GL_TEXTURE3);
        int other=glGenTextures();glBindTexture(GL_TEXTURE_2D,other);
        glBindBuffer(SSBO,guard);glBufferData(SSBO,256,GL_STATIC_DRAW);
        check(glGetError()==GL_NO_ERROR,"Invalid GL fixture");
        var random=new Random(342);
        var values=new float[PIXELS];
        try(var transfer=new HudDepthTransfer()){
            copy(transfer,0,pack,WIDTH,HEIGHT,false);
            copy(transfer,depth,pack,WIDTH-1,HEIGHT,false);
            copy(transfer,depth,pack,WIDTH,HEIGHT-1,false);
            for(int frame=0;frame<3;frame++){
                for(int i=0;i<PIXELS;i++)values[i]=switch((i+frame)%8){
                    case 0->0f;case 1->1f;case 2->.999988f;case 3->.05f;default->random.nextFloat();
                };
                glBindTexture(GL_TEXTURE_2D,depth);
                glTexSubImage2D(GL_TEXTURE_2D,0,0,0,WIDTH,HEIGHT,GL_DEPTH_COMPONENT,GL_FLOAT,values);
                glBindTexture(GL_TEXTURE_2D,other);
                if(frame==2){
                    glEnable(GL_DEPTH_TEST);
                    glDepthFunc(GL_LEQUAL);
                    glDrawArrays(GL_TRIANGLES,0,3);
                    glDisable(GL_DEPTH_TEST);
                }
                glBindBuffer(PACK,0);
                glReadPixels(0,0,WIDTH,HEIGHT,GL_DEPTH_COMPONENT,GL_FLOAT,values);
                if(frame==2){
                    int changed=0;
                    for(int i=7;i<PIXELS;i+=8)if(values[i]<1f)changed++;
                    check(changed>PIXELS/32,"Expected a rasterized depth silhouette");
                }
                glBindBuffer(PACK,pack);
                // Play reads the world, then replaces depth and color for the
                // hands and GUI before the single completion fence.
                glClearColor(0,1,0,1);glClear(GL_COLOR_BUFFER_BIT);
                glReadPixels(0,0,WIDTH,HEIGHT,GL_RGBA,GL_UNSIGNED_BYTE,(long)PLANE);
                if(frame==1){
                    glBindBufferBase(SSBO,0,guard);
                    copy(transfer,depth,pack,WIDTH,HEIGHT,false);
                    glBindBufferBase(SSBO,0,0);glBindBuffer(SSBO,guard);
                    if(GL.getCapabilities().GL_ARB_sampler_objects||GL.getCapabilities().OpenGL33){
                        int sampler=glGenSamplers();
                        glBindSampler(0,sampler);
                        try{copy(transfer,depth,pack,WIDTH,HEIGHT,false);}
                        finally{glBindSampler(0,0);glDeleteSamplers(sampler);}
                    }
                }
                copy(transfer,depth,pack,WIDTH,HEIGHT,true);
                glClearColor(1,0,0,1);glClearDepth(1.0);
                glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
                glReadPixels(0,0,WIDTH,HEIGHT,GL_RGBA,GL_UNSIGNED_BYTE,0L);
                checkFence();
                for(int i=0;i<PIXELS;i++){
                    if(pixels.getInt(i*4)!=0xff0000ff||pixels.getInt(PLANE+i*4)!=0xff00ff00)
                        throw new AssertionError("Changed color at "+i);
                    if(pixels.getInt(2*PLANE+i*4)!=Float.floatToRawIntBits(values[i]))
                        throw new AssertionError("Depth mismatch on frame "+frame+" at "+i);
                }
            }
        }finally{
            check(glUnmapBuffer(PACK),"Mapping became invalid");
            glUseProgram(0);glDeleteProgram(program);
            glDeleteVertexArrays(vao);
            glDeleteBuffers(pack);glDeleteBuffers(guard);
            glDeleteFramebuffers(fbo);glDeleteTextures(depth);glDeleteTextures(color);glDeleteTextures(other);
        }
    }
    private static void checkFence(){
        long fence=glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE,0);
        try{
            glFlush();
            long deadline=System.nanoTime()+2_000_000_000L;
            do{
                int status=glClientWaitSync(fence,0,0);
                if(status==GL_ALREADY_SIGNALED||status==GL_CONDITION_SATISFIED)return;
                check(status==GL_TIMEOUT_EXPIRED,"GPU fence failed");
                Thread.onSpinWait();
            }while(System.nanoTime()<deadline);
            throw new AssertionError("GPU fence did not complete");
        }finally{glDeleteSync(fence);}
    }
}
