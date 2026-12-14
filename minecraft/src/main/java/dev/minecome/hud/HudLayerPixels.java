package dev.minecome.hud;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicReferenceArray;

/** Format2: overlay RGBA, world RGBA, raw GL depth float32; each plane is equally sized. */
final class HudLayerPixels {
    private static final VarHandle RGBA=MethodHandles.byteArrayViewVarHandle(int[].class,ByteOrder.LITTLE_ENDIAN);
    private static final VarHandle PAIR=MethodHandles.byteArrayViewVarHandle(long[].class,ByteOrder.LITTLE_ENDIAN);
    private static final long PAIR_ALPHA=0xff000000ff000000L;
    private static final byte[] STRAIGHT=straightAlphaTable();
    private HudLayerPixels() {}
    private static byte[] straightAlphaTable(){
        byte[] table=new byte[256*256];
        for(int a=1;a<256;a++)for(int c=0;c<256;c++)
            table[(a<<8)|c]=(byte)Math.min(255,(c*255+a/2)/a);
        return table;
    }

    /** One owner each in readback, the latest-only mailbox and the publisher.
     * Keep all three when two fences complete together. No render-thread wait. */
    static final class ReadbackPool {
        private final AtomicReferenceArray<byte[]> spares=new AtomicReferenceArray<>(3);
        private long allocated,reused; // Render-thread counters.
        byte[] acquire(int width,int height){
            int bytes=byteSize(width,height);
            for(int i=0;i<spares.length();i++){
                byte[] buffer=spares.getAndSet(i,null);
                if(buffer!=null&&buffer.length==bytes){reused++;return buffer;}
            }
            allocated++;
            return new byte[bytes];
        }
        void release(byte[] buffer){
            for(int i=0;i<spares.length();i++)if(spares.compareAndSet(i,null,buffer))return;
        }
        long allocated(){return allocated;}
        long reused(){return reused;}
    }
    static int byteSize(int width,int height){return Math.multiplyExact(HudPixels.byteSize(width,height),3);}
    static void require(byte[] layers,int width,int height){
        if(layers==null||layers.length!=byteSize(width,height))throw new IllegalArgumentException("Incorrect layered HUD byte count");
    }
    static byte[] straightTopLeft(byte[] bottomUp,int width,int height){
        byte[] result=new byte[byteSize(width,height)];
        straightTopLeft(bottomUp,width,height,result);
        return result;
    }
    static void straightTopLeft(byte[] bottomUp,int width,int height,byte[] result){
        require(bottomUp,width,height);int plane=HudPixels.byteSize(width,height),row=width*4;
        require(result,width,height);
        if(result==bottomUp)throw new IllegalArgumentException("Layer conversion requires independent buffers");
        for(int p=0;p<2;p++)for(int y=0;y<height;y++){
            int source=p*plane+(height-1-y)*row,destination=p*plane+y*row;
            // Most rows start with large transparent or solid regions. Process two
            // pixels per load until the first mixed pair, then finish the row
            // scalarly, including an odd trailing pixel. Clear hidden RGB too.
            int x=0;
            for(;x<=row-8;x+=8){
                long pair=(long)PAIR.get(bottomUp,source+x);
                long alpha=pair&PAIR_ALPHA;
                if(alpha==0)pair=0;
                else if(alpha!=PAIR_ALPHA)break;
                PAIR.set(result,destination+x,pair);
            }
            for(;x<row;x+=4){
                int pixel=(int)RGBA.get(bottomUp,source+x),alpha=pixel>>>24;
                // Every destination byte must be overwritten, including last frame's opaque pixels.
                if(alpha==0)pixel=0;
                else if(alpha!=255){
                    int base=alpha<<8;
                    pixel=(pixel&0xff000000)|(STRAIGHT[base|(pixel&255)]&255)
                            |((STRAIGHT[base|((pixel>>>8)&255)]&255)<<8)
                            |((STRAIGHT[base|((pixel>>>16)&255)]&255)<<16);
                }
                RGBA.set(result,destination+x,pixel);
            }
        }
        // Depth is not colour. Preserve all IEEE754 bits, changing row order only.
        for(int y=0;y<height;y++)System.arraycopy(bottomUp,2*plane+(height-1-y)*row,result,2*plane+y*row,row);
    }
    /** Legacy fixture/PNG view only; the transport retains independent layers. */
    static byte[] flattenBottomUp(byte[] layers,int width,int height){
        require(layers,width,height);int plane=HudPixels.byteSize(width,height);byte[] result=new byte[plane];
        for(int p=0;p<plane;p+=4){int inverse=255-(layers[p+3]&255);
            for(int c=0;c<4;c++)result[p+c]=(byte)Math.min(255,(layers[p+c]&255)+((layers[plane+p+c]&255)*inverse+127)/255);
        }
        return result;
    }
}
