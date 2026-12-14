package dev.minecome.hud;

import java.nio.ByteBuffer;

/**
 * A coherently mapped pixel pack buffer. The GL thread grants one reader
 * after its completion fence. No mapped address escapes to the consumer.
 * Normal rendering skips busy buffers without waiting for the publisher.
 */
final class HudLayerMapping {
    private final ByteBuffer bytes;
    private volatile Claim reader;
    private boolean retired;

    HudLayerMapping(ByteBuffer source){
        if(!source.isDirect()||!source.hasRemaining())throw new IllegalArgumentException("Expected mapped pixels");
        bytes=source.slice().asReadOnlyBuffer();
    }
    boolean busy(){return reader!=null;}
    synchronized Claim claim(){
        if(retired||busy())throw new IllegalStateException("Readback buffer unavailable");
        return reader=new Claim();
    }
    // Shutdown may race the writer. Wait for an in-flight memory copy only,
    // never for a queued frame, a transport mutex or the producer thread.
    synchronized void retire(){retired=true;reader=null;}

    final class Claim implements AutoCloseable {
        private Claim(){}
        int size(){return bytes.capacity();}
        void copyTo(ByteBuffer target){
            if(target.remaining()!=size())throw new IllegalArgumentException("Readback target length mismatch");
            synchronized(HudLayerMapping.this){
                if(reader!=this)throw new IllegalStateException("Expired readback");
                target.put(target.position(),bytes,0,size());
            }
        }
        @Override public void close(){
            synchronized(HudLayerMapping.this){if(reader==this)reader=null;}
        }
    }
}
