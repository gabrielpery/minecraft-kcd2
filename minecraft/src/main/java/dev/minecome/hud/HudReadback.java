package dev.minecome.hud;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gl.Framebuffer;
import org.lwjgl.opengl.*;
import java.nio.ByteBuffer;
import java.util.function.Consumer;

/** Exact1.21.1 OpenGL backend: three bounded PBOs, zero-timeout fence polls, skip when busy. */
final class HudReadback implements AutoCloseable {
    static final class Completed {
        private final HudLayerMapping.Claim mapped;
        private final int id,width,height;private byte[] bottomUp;private final String metadata;private final byte[] layersBottomUp;
        Completed(int id,int width,int height,byte[] bottomUp,String metadata){this(id,width,height,bottomUp,metadata,null);}
        Completed(int id,int width,int height,byte[] bottomUp,String metadata,byte[] layersBottomUp){this(id,width,height,bottomUp,metadata,layersBottomUp,null);}
        Completed(int id,int width,int height,byte[] bottomUp,String metadata,byte[] layersBottomUp,HudLayerMapping.Claim mapped){this.id=id;this.width=width;this.height=height;this.bottomUp=bottomUp;this.metadata=metadata;this.layersBottomUp=layersBottomUp;this.mapped=mapped;}
        HudLayerMapping.Claim mapped(){return mapped;}
        int id(){return id;}int width(){return width;}int height(){return height;}String metadata(){return metadata;}byte[] layersBottomUp(){return layersBottomUp;}
        byte[] bottomUp(){if(bottomUp==null)bottomUp=HudLayerPixels.flattenBottomUp(layersBottomUp,width,height);return bottomUp;}
    }
    private static final class Slot {
        int buffer,width,height,id,bytes; boolean layered,share; long fence,preReadFence,preReadObservedAt,enqueuedAt; String metadata;
        HudLayerMapping mapping;
        boolean busy(){return fence!=0||mapping!=null&&mapping.busy();}
        void releaseStorage(){
            if(mapping!=null){mapping.retire();mapping=null;}
            if(buffer!=0)GL15.glDeleteBuffers(buffer);
            buffer=bytes=0;
        }
    }
    private final Slot[] slots={new Slot(),new Slot(),new Slot()};
    // Render-paced Play reserves one slot between the world and HUD draws.
    // No fence means pollCompleted cannot map the half-written slot.
    static final class WorldStage {
        private int slot=-1,source,width,height;
        private long utc;
        boolean pending(){return slot>=0;}
        void reserve(int index,int framebuffer,int w,int h,long captured){
            if(pending()||index<0)throw new IllegalStateException("World read already reserved or missing");
            slot=index;source=framebuffer;width=w;height=h;utc=captured;
        }
        int require(int framebuffer,int w,int h){
            if(!pending()||source!=framebuffer||width!=w||height!=h)
                throw new IllegalStateException("World and HUD targets differ within one frame");
            return slot;
        }
        long captureUtc(long fallback){return pending()?utc:fallback;}
        int release(){int index=slot;slot=-1;return index;}
    }
    private final WorldStage staged=new WorldStage();
    private final HudDepthTransfer depthTransfer=new HudDepthTransfer();
    private long packedDepth;
    private static final int[] STORES={GL11.GL_PACK_ALIGNMENT,GL11.GL_PACK_ROW_LENGTH,GL11.GL_PACK_SKIP_ROWS,
            GL11.GL_PACK_SKIP_PIXELS,GL11.GL_PACK_SWAP_BYTES};
    private final int[] previous=new int[STORES.length];
    private long directReads,directPairs,directDiscards,directBusyFallbacks;
    private boolean persistent,storageSupported;
    private long mappedFrames,mappingFallbacks,mappedAllocations;
    void enablePersistent(){
        RenderSystem.assertOnRenderThread();
        var gl=GL.getCapabilities();
        storageSupported=(gl.OpenGL44||gl.GL_ARB_buffer_storage)&&gl.glBufferStorage!=0;
        persistent=storageSupported&&!pairedFenceDiagnostics;
    }
    private final boolean pairedFenceDiagnostics;
    private long captureCalls,enqueued,busySkips,fenceTimeouts,completed;
    private long maxPendingAge,maxCompletionAge,maxEnqueueDuration,maxPollDuration,maxMapCopyDuration;
    private long lastEnqueueUtc,lastCompletionUtc;
    private long preReadCompleted,preReadTimeouts,maxPreReadObservedAge,maxPostReadAfterPreObserved;
    HudReadback(){this(false);}
    HudReadback(boolean pairedFenceDiagnostics){this.pairedFenceDiagnostics=pairedFenceDiagnostics;}
    boolean stageWorld(Framebuffer source,boolean share){
        RenderSystem.assertOnRenderThread();
        if(staged.pending()||pairedFenceDiagnostics)throw new IllegalStateException("Invalid split HUD readback");
        long begun=System.nanoTime();
        try{
            if(!enqueue(source,source,0,null,begun,true))return false;
            Slot slot=slots[staged.slot];
            slot.share=share&&slot.mapping!=null;
            return true;
        }
        finally{maxEnqueueDuration=Math.max(maxEnqueueDuration,System.nanoTime()-begun);}
    }
    boolean hasStagedWorld(){return staged.pending();}
    boolean onlyMappedPending(){
        boolean pending=false;
        for(Slot slot:slots)if(slot.fence!=0){
            if(!slot.share)return false;
            pending=true;
        }
        return pending;
    }
    long captureUtc(){return staged.captureUtc(System.currentTimeMillis());}
    void discardStagedWorld(){
        RenderSystem.assertOnRenderThread();
        if(!staged.pending())return;
        // A cancelled render has no completion fence. Retire its storage
        // instead of making the next frame reuse an unfinished read.
        Slot slot=slots[staged.release()];
        slot.releaseStorage();slot.enqueuedAt=0;
        directDiscards++;
    }
    boolean capture(Framebuffer framebuffer,int id,String metadata) {
        return capture(framebuffer,null,id,metadata);
    }
    boolean capture(Framebuffer framebuffer,Framebuffer world,int id,String metadata) {
        RenderSystem.assertOnRenderThread();long begun=System.nanoTime();captureCalls++;
        try {return enqueue(framebuffer,world,id,metadata,begun,false);}
        finally {maxEnqueueDuration=Math.max(maxEnqueueDuration,System.nanoTime()-begun);}
    }
    private boolean enqueue(Framebuffer framebuffer,Framebuffer world,int id,String metadata,long begun,boolean worldOnly) {
        boolean finishWorld=staged.pending();
        boolean layered=world!=null||finishWorld;int plane=HudPixels.byteSize(framebuffer.textureWidth,framebuffer.textureHeight),size=layered?plane*3:plane;
        if(world!=null&&(world.textureWidth!=framebuffer.textureWidth||world.textureHeight!=framebuffer.textureHeight||!world.useDepthAttachment))throw new IllegalArgumentException("World readback dimensions/depth differ");
        if(layered&&java.nio.ByteOrder.nativeOrder()!=java.nio.ByteOrder.LITTLE_ENDIAN)throw new IllegalStateException("Layered HUD requires little-endian GL floats");
        int index;
        if(finishWorld){
            index=staged.require(framebuffer.fbo,framebuffer.textureWidth,framebuffer.textureHeight);
            if(world!=null||slots[index].bytes!=size||slots[index].buffer==0||slots[index].fence!=0)
                throw new IllegalStateException("Reserved world PBO changed");
        }else{
            index=0;
            while(index<slots.length&&slots[index].busy())index++;
            if(index==slots.length){if(worldOnly)directBusyFallbacks++;else busySkips++;return false;}
        }
        Slot free=slots[index];
        int pack=GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING), read=GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int targetRead=-1,worldRead=-1;
        int changed=0;
        try {
            if(!finishWorld)free.share=false;
            if(free.mapping!=null&&(free.width!=framebuffer.textureWidth||free.height!=framebuffer.textureHeight||free.bytes!=size))
                free.releaseStorage();
            if(free.buffer==0)free.buffer=GL15.glGenBuffers();
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER,free.buffer);
            if(free.width!=framebuffer.textureWidth || free.height!=framebuffer.textureHeight||free.bytes!=size){
                if(persistent&&layered&&framebuffer.textureWidth==1280&&framebuffer.textureHeight==720){
                    // ARB_buffer_storage, core 4.4. Coherent server writes
                    // become visible after the existing post-read GL fence.
                    int flags=GL30.GL_MAP_READ_BIT|GL44.GL_MAP_COHERENT_BIT|GL44.GL_MAP_PERSISTENT_BIT;
                    ARBBufferStorage.glBufferStorage(GL21.GL_PIXEL_PACK_BUFFER,size,flags|GL44.GL_CLIENT_STORAGE_BIT);
                    ByteBuffer bytes=GL15.glGetBufferParameteri(GL21.GL_PIXEL_PACK_BUFFER,GL15.GL_BUFFER_SIZE)==size
                            ?GL30.glMapBufferRange(GL21.GL_PIXEL_PACK_BUFFER,0,size,flags):null;
                    if(bytes!=null){free.mapping=new HudLayerMapping(bytes);mappedAllocations++;}
                    else{
                        persistent=false;mappingFallbacks++;
                        free.releaseStorage();free.buffer=GL15.glGenBuffers();
                        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER,free.buffer);
                    }
                }
                if(free.mapping==null)GL15.glBufferData(GL21.GL_PIXEL_PACK_BUFFER,size,GL15.GL_STREAM_READ);
                free.width=framebuffer.textureWidth;free.height=framebuffer.textureHeight;free.bytes=size;
            }
            free.layered=layered;
            if(read!=framebuffer.fbo)GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,framebuffer.fbo);
            targetRead=GL11.glGetInteger(GL11.GL_READ_BUFFER);
            if(targetRead!=GL30.GL_COLOR_ATTACHMENT0)GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
            // RGBA8 and float depth both have four bytes per pixel.
            // The normal pack defaults already produce tightly packed rows.
            for(int i=0;i<STORES.length;i++){
                int value=GL11.glGetInteger(STORES[i]);
                if(i==0?(free.width*4)%value==0:value==0)continue;
                previous[i]=value;changed|=1<<i;
                GlStateManager._pixelStore(STORES[i],i==0?1:0);
            }
            if(pairedFenceDiagnostics){
                free.preReadFence=GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE,0);
                if(free.preReadFence==0)throw new IllegalStateException("HUD pre-read GL fence creation failed");
            }
            if(!worldOnly)GL11.glReadPixels(0,0,free.width,free.height,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,0L);
            if(world!=null){
                if(!worldOnly){
                    GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,world.fbo);
                    worldRead=GL11.glGetInteger(GL11.GL_READ_BUFFER);
                    if(worldRead!=GL30.GL_COLOR_ATTACHMENT0)GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
                }else staged.reserve(index,framebuffer.fbo,free.width,free.height,System.currentTimeMillis());
                GL11.glReadPixels(0,0,free.width,free.height,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,(long)plane);
                if(worldOnly&&free.mapping!=null&&depthTransfer.copy(world.getDepthAttachment(),free.buffer,free.width,free.height)){
                    packedDepth++;
                }else GL11.glReadPixels(0,0,free.width,free.height,GL11.GL_DEPTH_COMPONENT,GL11.GL_FLOAT,2L*plane);
                if(worldOnly){
                    free.enqueuedAt=begun;directReads++;
                    return true;
                }
            }
            // The final fence always follows all three planes in this GL
            // context, including any reads issued before the hand pass.
            free.fence=GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE,0);
            if(free.fence==0)throw new IllegalStateException("HUD GL fence creation failed");
            if(finishWorld){staged.release();directPairs++;}else free.enqueuedAt=begun;
            free.id=id;free.metadata=metadata;enqueued++;lastEnqueueUtc=System.currentTimeMillis();return true;
        } catch(RuntimeException|Error failure){
            deleteFences(free);free.enqueuedAt=0;free.metadata=null;
            discardStagedWorld();throw failure;
        } finally {
            for(int i=0;i<STORES.length;i++)if((changed&(1<<i))!=0)GlStateManager._pixelStore(STORES[i],previous[i]);
            // GL_READ_BUFFER belongs to the FBO on which it was selected.
            if(worldRead>=0&&worldRead!=GL30.GL_COLOR_ATTACHMENT0)GL11.glReadBuffer(worldRead);
            if(targetRead>=0&&targetRead!=GL30.GL_COLOR_ATTACHMENT0){
                if(worldRead>=0)GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,framebuffer.fbo);
                GL11.glReadBuffer(targetRead);
            }
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER,pack);
            if(read!=framebuffer.fbo||worldRead>=0)GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,read);
        }
    }
    void poll(Consumer<Completed> consumer) {
        poll(null,consumer);
    }
    void poll(HudLayerPixels.ReadbackPool pool,Consumer<Completed> consumer) {
        RenderSystem.assertOnRenderThread();long begun=System.nanoTime();
        try {pollCompleted(pool,consumer);}
        finally {maxPollDuration=Math.max(maxPollDuration,System.nanoTime()-begun);}
    }
    private void pollCompleted(HudLayerPixels.ReadbackPool pool,Consumer<Completed> consumer) {
        int pack=0;boolean rebound=false; // Fence checks and mapped claims never change the binding.
        try {
            for(Slot slot:slots) {
                if(slot.fence==0)continue;
                try {
                maxPendingAge=Math.max(maxPendingAge,System.nanoTime()-slot.enqueuedAt);
                if(slot.preReadFence!=0){
                    int before=GL32.glClientWaitSync(slot.preReadFence,0,0L);
                    if(before==GL32.GL_TIMEOUT_EXPIRED)preReadTimeouts++;
                    else if(before==GL32.GL_ALREADY_SIGNALED || before==GL32.GL_CONDITION_SATISFIED){
                        slot.preReadObservedAt=System.nanoTime();preReadCompleted++;
                        maxPreReadObservedAge=Math.max(maxPreReadObservedAge,slot.preReadObservedAt-slot.enqueuedAt);
                        GL32.glDeleteSync(slot.preReadFence);slot.preReadFence=0;
                    }else throw new IllegalStateException("HUD pre-read GL fence poll failed: "+before);
                }
                int state=GL32.glClientWaitSync(slot.fence,0,0L);
                if(state==GL32.GL_TIMEOUT_EXPIRED){fenceTimeouts++;continue;}
                if(state!=GL32.GL_ALREADY_SIGNALED && state!=GL32.GL_CONDITION_SATISFIED)throw new IllegalStateException("HUD GL fence poll failed: "+state);
                // Only this original post-read fence authorizes pixel mapping. A
                // pre-read fence is diagnostic and never advances capture freshness.
                if(slot.preReadObservedAt!=0)maxPostReadAfterPreObserved=Math.max(maxPostReadAfterPreObserved,System.nanoTime()-slot.preReadObservedAt);
                long mapAt=System.nanoTime();byte[] pixels=null;
                HudLayerMapping.Claim claim=null;
                try {
                    if(slot.mapping!=null){
                        if(slot.share){claim=slot.mapping.claim();mappedFrames++;}
                        else try(var copy=slot.mapping.claim()){
                            pixels=pool.acquire(slot.width,slot.height);
                            copy.copyTo(ByteBuffer.wrap(pixels));
                        }
                    }else{
                        if(!rebound){pack=GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);rebound=true;}
                        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER,slot.buffer);
                        ByteBuffer mapped=GL30.glMapBufferRange(GL21.GL_PIXEL_PACK_BUFFER,0,slot.bytes,GL30.GL_MAP_READ_BIT);
                        if(mapped==null)throw new IllegalStateException("HUD completed PBO map failed");
                        try {
                            pixels=pool!=null&&slot.layered?pool.acquire(slot.width,slot.height):new byte[slot.bytes];
                            if(mapped.remaining()!=pixels.length)throw new IllegalStateException("HUD PBO byte count changed");
                            mapped.get(pixels);
                        } finally {if(!GL15.glUnmapBuffer(GL21.GL_PIXEL_PACK_BUFFER))throw new IllegalStateException("HUD PBO contents invalidated");}
                    }
                } finally {maxMapCopyDuration=Math.max(maxMapCopyDuration,System.nanoTime()-mapAt);}
                deleteFences(slot);
                completed++;lastCompletionUtc=System.currentTimeMillis();maxCompletionAge=Math.max(maxCompletionAge,System.nanoTime()-slot.enqueuedAt);slot.enqueuedAt=0;
                try{consumer.accept(new Completed(slot.id,slot.width,slot.height,slot.layered?null:pixels,slot.metadata,slot.layered?pixels:null,claim));}
                catch(RuntimeException|Error failure){if(claim!=null)claim.close();throw failure;}
                slot.metadata=null;
                }catch(RuntimeException|Error failure){deleteFences(slot);slot.enqueuedAt=0;slot.metadata=null;throw failure;}
            }
        } finally {if(rebound)GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER,pack);}
    }
    /** Bounded CPU-only evidence; never waits for, maps, or polls GPU work. */
    JsonObject diagnostics(){
        RenderSystem.assertOnRenderThread();long now=System.nanoTime(),pendingAge=0;int pending=0;
        for(Slot slot:slots)if(slot.fence!=0){pending++;pendingAge=Math.max(pendingAge,now-slot.enqueuedAt);}
        maxPendingAge=Math.max(maxPendingAge,pendingAge);
        var result=new JsonObject();result.addProperty("capture_calls",captureCalls);result.addProperty("enqueued",enqueued);result.addProperty("busy_skips",busySkips);
        result.addProperty("direct_world_reads",directReads);result.addProperty("direct_world_pairs",directPairs);
        result.addProperty("gpu_depth_packs",packedDepth);
        result.addProperty("gpu_depth_program",depthTransfer.status());
        result.addProperty("mapped_frames",mappedFrames);result.addProperty("mapping_fallbacks",mappingFallbacks);
        result.addProperty("storage_supported",storageSupported);result.addProperty("mapped_allocations",mappedAllocations);
        result.addProperty("direct_world_discarded",directDiscards);result.addProperty("direct_world_busy_fallbacks",directBusyFallbacks);
        result.addProperty("fence_timeout_polls",fenceTimeouts);result.addProperty("completed",completed);result.addProperty("pending_slots",pending);
        result.addProperty("current_pending_age_ms",pendingAge/1_000_000);result.addProperty("max_pending_age_ms",maxPendingAge/1_000_000);result.addProperty("max_completion_age_ms",maxCompletionAge/1_000_000);
        result.addProperty("max_enqueue_duration_ms",maxEnqueueDuration/1_000_000.0);result.addProperty("max_poll_duration_ms",maxPollDuration/1_000_000.0);result.addProperty("max_map_copy_duration_ms",maxMapCopyDuration/1_000_000.0);
        result.addProperty("last_enqueue_utc_ms",lastEnqueueUtc);result.addProperty("last_completion_utc_ms",lastCompletionUtc);
        result.addProperty("paired_fence_diagnostics",pairedFenceDiagnostics);
        if(pairedFenceDiagnostics){
            int before=0,after=0;long beforeAge=0,afterAge=0;var states=new JsonArray();
            for(Slot slot:slots)if(slot.fence!=0){
                var state=new JsonObject();state.addProperty("capture_id",slot.id);state.addProperty("enqueued_age_ms",(now-slot.enqueuedAt)/1_000_000);
                state.addProperty("pre_read_signaled_observed",slot.preReadObservedAt!=0);state.addProperty("post_read_pending",true);
                if(slot.preReadObservedAt==0){before++;beforeAge=Math.max(beforeAge,now-slot.enqueuedAt);}
                else{after++;afterAge=Math.max(afterAge,now-slot.preReadObservedAt);state.addProperty("pre_read_observed_age_ms",(slot.preReadObservedAt-slot.enqueuedAt)/1_000_000);state.addProperty("post_read_after_pre_observed_ms",(now-slot.preReadObservedAt)/1_000_000);}
                states.add(state);
            }
            result.addProperty("pre_read_fences_completed",preReadCompleted);result.addProperty("pre_read_fence_timeout_polls",preReadTimeouts);
            result.addProperty("pre_read_pending_slots",before);result.addProperty("post_read_pending_after_pre_slots",after);
            result.addProperty("current_pre_read_pending_age_ms",beforeAge/1_000_000);result.addProperty("current_post_read_after_pre_observed_ms",afterAge/1_000_000);
            result.addProperty("max_pre_read_observed_age_ms",maxPreReadObservedAge/1_000_000);result.addProperty("max_post_read_after_pre_observed_ms",maxPostReadAfterPreObserved/1_000_000);
            result.addProperty("fence_age_semantics","CPU zero-timeout poll observations; coarse bounds, not GPU timer durations");result.add("pending_fences",states);
        }
        return result;
    }
    private static void deleteFences(Slot slot){
        if(slot.fence!=0){GL32.glDeleteSync(slot.fence);slot.fence=0;}
        if(slot.preReadFence!=0){GL32.glDeleteSync(slot.preReadFence);slot.preReadFence=0;}
        slot.preReadObservedAt=0;
    }
    @Override public void close(){
        discardStagedWorld();
        RenderSystem.assertOnRenderThread();
        depthTransfer.close();
        for(Slot slot:slots){deleteFences(slot);slot.releaseStorage();slot.enqueuedAt=0;slot.metadata=null;}
    }
}
