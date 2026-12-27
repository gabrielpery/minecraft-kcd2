package dev.minecome.hud;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

final class HudCameraFileTests {
    private static final int LIMIT=HudMovementView.MAX_BYTES;
    @FunctionalInterface private interface Attempt{void run()throws IOException;}
    private static void refused(Attempt work)throws IOException{
        try{work.run();throw new AssertionError("Invalid camera source accepted");}
        catch(IOException expected){}
    }
    private static void require(boolean value){if(!value)throw new AssertionError("Camera file contents changed");}

    static int run()throws IOException{
        Path dir=Files.createTempDirectory("minecome-frame-");
        Path file=dir.resolve("frame");
        try{
            var source=new HudCameraFile();
            refused(()->source.read(dir));
            refused(()->source.read(file));
            var data=new byte[LIMIT];
            Arrays.fill(data,(byte)'x');
            Files.write(file,data);
            var a=source.read(file);
            require(Arrays.equals(a,data)&&source.read(file)==a);
            data[data.length-1]='y';
            Files.write(file,data);
            var b=source.read(file);
            require(a!=b&&a[LIMIT-1]=='x'&&Arrays.equals(b,data)&&b==source.read(file));
            Files.write(file,new byte[LIMIT+1]);
            refused(()->source.read(file));
            Files.writeString(file,"\u00e9");
            var c=source.read(file);
            require(c.length==2&&HudCameraFile.text(c).equals("\u00e9")&&b[LIMIT-1]=='y');
            refused(()->HudCameraFile.text(new byte[]{(byte)0xff}));
            Files.write(file,new byte[0]);
            require(source.read(file).length==0);
            return 8;
        }finally{Files.deleteIfExists(file);Files.deleteIfExists(dir);}
    }

    private static byte[] oldRead(Path file)throws IOException{
        var a=Files.readAttributes(file,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!a.isRegularFile()||a.isSymbolicLink())throw new IOException("Invalid source");
        try(var stream=Files.newInputStream(file)){return stream.readNBytes(LIMIT+1);}
    }
    private static void measure(Path file,boolean reuse,boolean report)throws IOException{
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        var source=new HudCameraFile();
        var expected=source.read(file);
        int count=3000;
        var samples=new long[count];
        long allocated=bean.getCurrentThreadAllocatedBytes();
        for(int i=0;i<count;i++){
            long before=System.nanoTime();
            var bytes=reuse?source.read(file):oldRead(file);
            require(Arrays.equals(expected,bytes));
            samples[i]=System.nanoTime()-before;
        }
        long bytes=(bean.getCurrentThreadAllocatedBytes()-allocated)/count;
        Arrays.sort(samples);
        if(report)System.out.printf("CAMERA_READ reusable=%s count=%d bytes=%d p50_ns=%d p95_ns=%d%n",
                reuse,count,bytes,samples[count/2],samples[count*95/100]);
    }
    private static byte[] frame(int seq){
        var b=new byte[512+(seq%13)*19];
        Arrays.fill(b,(byte)seq);
        ByteBuffer.wrap(b).putInt(seq);
        return b;
    }
    static void stress()throws Exception{
        Path dir=Files.createTempDirectory("minecome-stream-stress-");
        Path file=dir.resolve("frame"),temp=dir.resolve("next");
        var stop=new AtomicBoolean();
        var failure=new AtomicReference<Throwable>();
        int count=1600;
        int[] observed=new int[2];
        var workers=new Thread[observed.length];
        try{
            Files.write(file,frame(0));
            for(int i=0;i<6;i++)measure(file,i%2==1,i>1);
            for(int i=0;i<workers.length;i++){
                int id=i;
                workers[i]=new Thread(()->{
                    var source=new HudCameraFile();
                    int last=0;
                    try{
                        while(!stop.get()){
                            byte[] bytes;
                            try{bytes=source.read(file);}
                            catch(java.nio.file.FileSystemException transientRead){Thread.sleep(1);continue;}
                            int seq=ByteBuffer.wrap(bytes).getInt();
                            require(seq>=last&&seq<=count&&Arrays.equals(bytes,frame(seq)));
                            if(seq>last)observed[id]++;
                            last=seq;
                            Thread.sleep(id+1);
                        }
                        require(Arrays.equals(source.read(file),frame(count)));
                    }catch(Throwable error){failure.compareAndSet(null,error);}
                },"MineComeSnapshotStress-"+id);
                workers[i].start();
            }
            long max=0;
            for(int i=1;i<=count&&failure.get()==null;i++){
                Files.write(temp,frame(i));
                long start=System.nanoTime();
                if(!HudFixtureCameraFiles.replace(temp,file))throw new AssertionError("Replacement deadline at "+i);
                max=Math.max(max,System.nanoTime()-start);
                Thread.sleep(1);
            }
            stop.set(true);
            for(var worker:workers)worker.join();
            if(failure.get()!=null)throw new AssertionError("Concurrent camera read",failure.get());
            require(observed[0]>count/4&&observed[1]>count/4);
            System.out.printf("CAMERA_STRESS published=%d seen=%d,%d max_replace_us=%d%n",count,observed[0],observed[1],max/1000);
        }finally{
            stop.set(true);
            for(var worker:workers)if(worker!=null)worker.join();
            Files.deleteIfExists(temp);Files.deleteIfExists(file);Files.deleteIfExists(dir);
        }
    }
}
