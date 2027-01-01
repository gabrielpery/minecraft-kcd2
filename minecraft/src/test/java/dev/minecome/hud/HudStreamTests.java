package dev.minecome.hud;

import com.google.gson.*;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;

/** Binary contract plus actual Windows named-object lifecycle; no Minecraft or KCD launched. */
public final class HudStreamTests {
    private static int checks;
    private static void check(boolean value,String reason){checks++;if(!value)throw new AssertionError(reason);}
    private static void rejects(Runnable action,String reason){try{action.run();throw new AssertionError(reason);}catch(IllegalArgumentException expected){checks++;}}
    private static void waitFor(java.util.function.BooleanSupplier done,String reason)throws Exception {
        long limit=System.nanoTime()+3_000_000_000L;
        // The publisher periodically wakes from awaiting_frame to check its
        // mailbox. A second read after observing success can catch that wake.
        boolean observed;
        while(!(observed=done.getAsBoolean())&&System.nanoTime()<limit)Thread.sleep(5);
        check(observed,reason);
    }
    private static HudStreamProducer producer(Path root,Path parent,String child,HudStreamProducer.Identity id){return new HudStreamProducer(root,parent.resolve(child),id,"MineCome-HudStream-"+UUID.randomUUID(),false);}
    private static HudStreamProducer.Frame frame(long time){return new HudStreamProducer.Frame(2,1,new byte[]{64,0,0,(byte)128,0,0,0,0},time,1,0,"{\"state\":\"fixture\"}");}
    public static void main(String[] args)throws Exception {
        if(Arrays.equals(args,new String[]{"frame-metadata"})){GameplayFrameDetailsTests.benchmark();return;}
        GameplayFrameDetailsTests.verify();
        checks+=GameplayPortraitTests.run();
        mappedLifetime();
        sampleStates();
        var layout=HudStreamLayout.configured();
        check(layout.width()==1280 && layout.height()==720 && layout.guiScale()==2,"stream default1280x720 GUI2");
        check(layout.width()/layout.guiScale()==640 && layout.height()/layout.guiScale()==360,"vanilla logical canvas independent of host fit");
        check(new HudStreamLayout(1920,1080,4).guiScale()==4,"bounded explicit GUI scale");
        rejects(()->new HudStreamLayout(1921,1080,2),"oversized capture");
        rejects(()->new HudStreamLayout(640,480,3),"GUI scale below vanilla minimum canvas");
        rejects(()->new HudStreamLayout(1280,720,0),"automatic GUI scale refused");
        var id=new HudStreamProducer.Identity("0123456789abcdef0123456789abcdef",123,0x0102030405060708L,1_800_000_000_000L);
        layeredFrames(id);
        splitWorldReadback();
        exhaustiveLayerConversion();
        check(id.frameReadyName().equals("Local\\MineComeHudFrameReady_"+id.run()),"session frame wake name");
        byte[] bytes=HudStreamProducer.header(id,456,0x1122334455667788L,9,1_700_000_000_000L,2,1,3,1,1);
        var b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        check(bytes.length==256,"header size");check(new String(bytes,0,8,java.nio.charset.StandardCharsets.US_ASCII).equals("MCHUDS01"),"magic");
        check(b.getInt(8)==1 && b.getInt(12)==256,"schema/layout");check(b.getInt(48)==456 && b.getInt(52)==123,"PIDs");
        check(b.getLong(56)==0x1122334455667788L && b.getLong(64)==id.targetStart(),"exact FILETIMEs");
        check(b.getLong(72)==id.expiresUtcMs() && b.getLong(80)==9 && b.getLong(88)==1_700_000_000_000L,"lease/sequence/time");
        check(b.getInt(96)==2 && b.getInt(100)==1 && b.getInt(104)==8 && b.getInt(108)==8,"dimensions");
        check(b.getInt(112)==1 && b.getInt(116)==1 && b.getInt(120)==3 && b.getInt(124)==1,"format/state/slot/screen");
        for(int i=128;i<256;i++)check(bytes[i]==0,"zero reserved bytes");
        var waiting=ByteBuffer.wrap(HudStreamProducer.header(id,456,88,0,0,0,0,0,0,0)).order(ByteOrder.LITTLE_ENDIAN);
        check(waiting.getLong(80)==0 && waiting.getLong(88)==0 && waiting.getInt(96)==0 && waiting.getInt(108)==0,"waiting fields zero");
        rejects(()->new HudStreamProducer.Identity("BAD",1,1,1),"invalid run");rejects(()->new HudStreamProducer.Identity(id.run(),0,1,1),"zero pid");
        rejects(()->HudStreamProducer.header(id,1,1,0,1,1,1,0,0,1),"zero frame sequence");
        rejects(()->new HudStreamProducer.Frame(1,1,new byte[3],1,0,0,"{}"),"incorrect pixels");
        rejects(()->new HudStreamProducer.Frame(1,1,new byte[4],1,9,0,"{}"),"invalid selected slot");
        var info=JsonParser.parseString("{\"state\":\"hotbar\",\"captured_utc_ms\":1234,\"selected_slot\":1,\"screen\":0}").getAsJsonObject();
        String original=info.toString();
        var complete=new HudReadback.Completed(1,1,1,new byte[4],HudFrameMetadata.take(info),null,null);
        var offered=new HudStreamProducer.Frame(1,1,complete.bottomUp(),1234,1,0,complete.description(),null,null);
        check(complete.metadata().equals(original)&&offered.metadata().equals(original),"Fixture metadata text preserved");
        check(offered.description().readOnly()==info,"The fenced camera reaches the publisher without reparsing");
        var large=new JsonObject();large.addProperty("label","x".repeat(16384));
        rejects(()->new HudStreamProducer.Frame(1,1,new byte[4],1,0,0,HudFrameMetadata.take(large),null,null),"Captured metadata limit");
        Path root=Path.of("..").toAbsolutePath().normalize(), evidence=root.resolve("runtime/evidence");Files.createDirectories(evidence);
        Path parent=Files.createDirectory(evidence.resolve("hud-stream-java-tests-"+UUID.randomUUID()));
        var liveId=new HudStreamProducer.Identity(UUID.randomUUID().toString().replace("-",""),123,123456789,System.currentTimeMillis()+30_000);
        var p=producer(root,parent,"success",liveId);p.start();waitFor(p::isReady,"worker ready");
        JsonObject ready=JsonParser.parseString(Files.readString(parent.resolve("success/stream-ready.json"))).getAsJsonObject();
        check(ready.get("producer_pid").getAsInt()==ProcessHandle.current().pid(),"actual producer pid");
        Kernel32 api=Kernel32.INSTANCE;
        var creation=new WinBase.FILETIME();check(api.GetProcessTimes(api.GetCurrentProcess(),creation,new WinBase.FILETIME(),new WinBase.FILETIME(),new WinBase.FILETIME()),"native process time");
        long actual=(Integer.toUnsignedLong(creation.dwHighDateTime)<<32)|Integer.toUnsignedLong(creation.dwLowDateTime);
        check(ready.get("producer_start_filetime").getAsString().equals(Long.toUnsignedString(actual)),"exact native producer time");
        WinNT.HANDLE map=api.OpenFileMapping(WinNT.FILE_MAP_READ,false,liveId.mappingName());check(map!=null,"mapping opens");
        Pointer view=api.MapViewOfFile(map,WinNT.FILE_MAP_READ,0,0,HudStreamProducer.MAPPING_BYTES);check(view!=null,"mapping view opens");
        // Opening via CreateMutex is a fixture API convenience; it must already exist.
        WinNT.HANDLE mutex=api.CreateMutex(null,false,liveId.mutexName());check(api.GetLastError()==WinError.ERROR_ALREADY_EXISTS,"mutex exists");
        try {
            check(api.WaitForSingleObject(mutex,5)==WinBase.WAIT_OBJECT_0,"reader owns mutex");
            try {check(view.getInt(116)==0,"initial waiting state");}finally{api.ReleaseMutex(mutex);}
            p.offer(frame(System.currentTimeMillis()));waitFor(()->p.publishedFrames()==1,"first publication");
            check(api.WaitForSingleObject(mutex,5)==WinBase.WAIT_OBJECT_0,"read lock");
            try {
                check(view.getInt(116)==1 && view.getLong(80)==1,"published frame identity");
                check((view.getByte(256)&255)==128 && (view.getByte(259)&255)==128,"worker straight-alpha conversion");
                check(view.getByte(260)==0 && view.getByte(263)==0,"zero alpha pixels clear");
            }finally{api.ReleaseMutex(mutex);}
            var collision=producer(root,parent,"collision",liveId);collision.start();waitFor(collision::isFinished,"collision ends");
            check(collision.failure()!=null && collision.failure().contains("existing"),"existing mapping refused");
            check(api.WaitForSingleObject(mutex,5)==WinBase.WAIT_OBJECT_0,"busy fixture lock");
            try {p.offer(frame(System.currentTimeMillis()));Thread.sleep(70);check(p.publishedFrames()==1,"busy producer skips bounded wait");}finally{api.ReleaseMutex(mutex);}
            p.offer(frame(System.currentTimeMillis()-2000));Thread.sleep(70);check(p.publishedFrames()==1,"stale capture dropped");
            p.offer(frame(System.currentTimeMillis()));waitFor(()->p.publishedFrames()==2,"resume after busy");
            p.finish("fixture",null);check(p.awaitFinished(3000),"worker finishes");check(p.failure()==null,"worker success");
            check(view.getInt(116)==2 && view.getLong(80)==2,"closed retains final sequence");
            var result=JsonParser.parseString(Files.readString(parent.resolve("success/stream-result.json"))).getAsJsonObject();
            check(result.get("closed_published").getAsBoolean() && result.get("mapping_handle_closed").getAsBoolean() && result.get("mutex_handle_closed").getAsBoolean(),"terminal cleanup receipt");
            check(result.get("published_frames").getAsInt()==2 && result.get("samples").getAsJsonArray().size()==1,"bounded samples and actual frame count");
        }finally{p.close();p.awaitFinished(3000);api.UnmapViewOfFile(view);api.CloseHandle(mutex);api.CloseHandle(map);}
        var noMapping=api.OpenFileMapping(WinNT.FILE_MAP_READ,false,liveId.mappingName());check(noMapping==null,"all mapping handles released");if(noMapping!=null)api.CloseHandle(noMapping);
        cameraFeedback(p.producerPid(),p.producerStart());
        reusableLayerPublication(root,parent);
        mouseModeReceipts(root,parent);
        stoneModeReceipts(root,parent);
        System.out.println("HudStreamTests: "+checks+" checks passed; original Win32 transport fixture, no games launched; evidence="+parent);
    }
    private static void cameraFeedback(int pid,long start)throws Exception {
        // Both ends use the verified fixture process, with a real v6 mapping.
        var id=new HudInputProtocol.Identity(UUID.randomUUID().toString().replace("-",""),pid,start,pid,start,System.currentTimeMillis()+30_000);
        var posts=new java.util.concurrent.atomic.AtomicInteger();
        var wake=new dev.minecome.terrain.GameplayStepClock.FrameWake(posts::incrementAndGet);
        var reader=new HudInputReader(id,true,true,true,true,wake);
        var api=Kernel32.INSTANCE;
        var map=api.CreateFileMapping(WinBase.INVALID_HANDLE_VALUE,null,WinNT.PAGE_READWRITE,0,HudInputProtocol.MAPPING_BYTES,id.mapping());
        check(map!=null&&api.GetLastError()!=WinError.ERROR_ALREADY_EXISTS,"new camera test mapping");
        var mutex=api.CreateMutex(null,false,id.mutex());
        var view=api.MapViewOfFile(map,WinNT.FILE_MAP_ALL_ACCESS,0,0,HudInputProtocol.MAPPING_BYTES);
        try {
            check(mutex!=null&&view!=null,"camera test mutex and view");
            var b=ByteBuffer.allocate(128).order(ByteOrder.LITTLE_ENDIAN);
            b.put("MCHUDI06".getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt(6).putInt(HudInputProtocol.MAPPING_BYTES);
            b.put(id.run().getBytes(java.nio.charset.StandardCharsets.US_ASCII)).putInt(pid).putInt(pid).putLong(start).putLong(start).putLong(id.expires());
            b.putLong(88,System.currentTimeMillis());
            view.write(0,b.array(),0,128);
            wake.begin();
            reader.start();
            waitFor(reader::connected,"v6 input worker connected");
            check(reader.orientation()==null,"no prearm orientation");
            for(int sign:new int[]{1,-1}){
                int selected=sign==1?0:1;
                long now=System.currentTimeMillis();
                reader.acknowledge(new HudInputReader.Acknowledgement(0,now,1,0,selected));
                b.putLong(88,now).putInt(96,1).putInt(104,0x3156434d).putLong(108,now);
                b.putShort(116,(short)(sign*32767)).putShort(126,(short)32767);
                check(api.WaitForSingleObject(mutex,100)==WinBase.WAIT_OBJECT_0,"camera test writer lock");
                try{view.write(0,b.array(),0,128);}finally{api.ReleaseMutex(mutex);}
                waitFor(()->{
                    var axes=reader.orientation();
                    return axes!=null&&axes.fx()==sign&&axes.uz()==1&&axes.capturedUtcMs()==now;
                },"latest orientation with original UTC");
                waitFor(()->{
                    if(api.WaitForSingleObject(mutex,100)!=WinBase.WAIT_OBJECT_0)return false;
                    try{return view.getInt(144)==1&&view.getInt(152)==selected;}
                    finally{api.ReleaseMutex(mutex);}
                },"updated guest ACK");
                check(reader.poll()==null,"camera feedback creates no input event");
            }
            // Keep the same reader and mapping. Fill the ring, commit a
            // second batch across the wrap, then change only the view.
            check(posts.get()==0&&!wake.claim(),"camera-only input must not shorten a render wait");
            wake.end();
            long delivered=0;
            var records=ByteBuffer.allocate(HudInputProtocol.MAPPING_BYTES-256).order(ByteOrder.LITTLE_ENDIAN);
            for(int added:new int[]{64,6,0}){
                int priorPosts=posts.get();
                wake.begin();
                long stamp=System.currentTimeMillis();
                long end=delivered+added;
                for(long seq=delivered+1;seq<=end;seq++){
                    int off=(int)((seq-1)%64)*40;
                    records.putLong(off,seq).putLong(off+8,stamp).putInt(off+16,(seq&1)==1?1:2).putInt(off+20,'W');
                }
                b.putLong(80,end).putLong(88,stamp).putInt(100,64).putLong(108,stamp);
                b.putShort(116,(short)(added==0?32767:-32767));
                check(api.WaitForSingleObject(mutex,100)==WinBase.WAIT_OBJECT_0,"ring test writer lock");
                try{
                    view.write(0,b.array(),0,128);
                    view.write(256,records.array(),0,records.capacity());
                }finally{api.ReleaseMutex(mutex);}
                if(added!=0){
                    waitFor(()->posts.get()>priorPosts,"walking input wakes the waiting frame");
                    check(wake.claim()&&!wake.claim()&&reader.pendingWalkUtc()==stamp,
                            "wake leaves the first key and its timestamp in the queue");
                }
                var events=new java.util.ArrayList<HudInputProtocol.Event>();
                waitFor(()->{
                    HudInputProtocol.Event event;
                    while((event=reader.poll())!=null)events.add(event);
                    var orientation=reader.orientation();
                    return events.size()==added&&orientation!=null&&orientation.capturedUtcMs()==stamp&&
                            orientation.fx()==(added==0?1:-1);
                },"reader consumed exactly the new input and camera");
                for(var event:events){
                    delivered++;
                    check(event.sequence()==delivered&&event.code()=='W'&&event.kind()==((delivered&1)==1?1:2)&&
                            event.capturedUtcMs()==stamp,"ordered W press and release");
                }
                int screen=added==0?0:2,selected=added==0?0:8;
                long ack=System.currentTimeMillis();
                reader.acknowledge(new HudInputReader.Acknowledgement(end,ack,1,screen,selected));
                waitFor(()->{
                    if(api.WaitForSingleObject(mutex,100)!=WinBase.WAIT_OBJECT_0)return false;
                    try{return view.getLong(128)==end&&view.getLong(136)==ack&&view.getInt(144)==1&&
                            view.getInt(148)==screen&&view.getInt(152)==selected;}
                    finally{api.ReleaseMutex(mutex);}
                },"all fields in the reused ACK buffer were updated");
                check(!reader.hasEvents(),"camera refresh cannot replay consumed W");
                check(posts.get()==priorPosts+(added==0?0:1),"one wake per new movement batch, none for a repeated camera");
                wake.end();
            }
            reader.acknowledge(new HudInputReader.Acknowledgement(70,System.currentTimeMillis(),2,0,1));
            reader.close();
            waitFor(reader::isFinished,"camera reader shutdown");
            check(reader.orientation()==null&&reader.closedAcknowledgementPublished()&&reader.cleanupComplete()&&
                    view.getLong(128)==70&&view.getInt(144)==2&&view.getInt(148)==0&&view.getInt(152)==1,
                    "camera discarded on acknowledged clean close");
            for(int i=156;i<256;i++)check(view.getByte(i)==0,"reserved ACK byte "+i);
        }finally{
            reader.close();
            if(view!=null)api.UnmapViewOfFile(view);
            if(mutex!=null)api.CloseHandle(mutex);
            api.CloseHandle(map);
        }
    }
    private static void layeredFrames(HudStreamProducer.Identity id){
        var camera=JsonParser.parseString("{\"utc_ms\":1234,\"origin\":{\"x\":12.5,\"y\":23,\"z\":34},\"forward\":{\"x\":0,\"y\":1,\"z\":0},\"up\":{\"x\":0,\"y\":0,\"z\":1},\"vertical_fov\":1.2,\"near\":0.05,\"far\":512}").getAsJsonObject();
        var head=ByteBuffer.wrap(HudStreamProducer.header(id,456,88,1,1235,1,2,0,0,1,3,2,camera)).order(ByteOrder.LITTLE_ENDIAN);
        check(head.getInt(8)==3&&head.getInt(104)==4&&head.getInt(108)==24&&head.getInt(112)==2,"Layered schema3 has three planes and one colour/depth pixel pitch");
        check(head.getLong(128)==1234&&head.getFloat(136)==12.5f&&head.getFloat(144)==34&&head.getFloat(152)==1&&head.getFloat(168)==1,"Layer camera bytes follow the exact native offsets");
        check(head.getFloat(172)==1.2f&&head.getFloat(176)==.05f&&head.getFloat(180)==512,"Layer projection keeps the actual GL near/far");
        for(int i=184;i<256;i++)check(head.get(i)==0,"Layer reserved bytes stay zero");
        var portrait=camera.deepCopy();portrait.addProperty("portrait",42);
        var shot=ByteBuffer.wrap(HudStreamProducer.header(id,456,88,2,1236,1280,720,0,0,1,3,2,portrait)).order(ByteOrder.LITTLE_ENDIAN);
        check(shot.getInt(192)==0x3144434d&&shot.getInt(196)==42&&shot.getInt(188)==0,"Dialogue shot without camera feedback");
        rejects(()->HudStreamProducer.header(id,456,88,2,1236,1280,720,0,1,1,3,2,portrait),"no inventory on actor frame");
        portrait.addProperty("portrait",1.5);
        rejects(()->HudStreamProducer.header(id,456,88,2,1236,1280,720,0,0,1,3,2,portrait),"fractional dialogue shot rejected");
        portrait.addProperty("portrait",3);portrait.addProperty("orientation_echo",true);
        rejects(()->HudStreamProducer.header(id,456,88,2,1236,1280,720,0,0,1,3,2,portrait),"portrait is never a gameplay camera");
        var surround=camera.deepCopy();surround.addProperty("surround",true);
        var echo=camera.deepCopy();echo.addProperty("orientation_echo",true);
        var feedback=ByteBuffer.wrap(HudStreamProducer.header(id,456,88,2,1236,1280,720,0,0,1,3,2,echo)).order(ByteOrder.LITTLE_ENDIAN);
        check(feedback.getInt(188)==0x3156434d&&feedback.getInt(184)==0&&feedback.getLong(128)==1234,"Explicit orientation opt-in preserves original camera lease");
        var full=ByteBuffer.wrap(HudStreamProducer.header(id,456,88,2,1236,1280,720,0,0,1,3,2,surround)).order(ByteOrder.LITTLE_ENDIAN);
        check(full.getInt(184)==1&&full.getLong(128)==1234&&full.getLong(88)==1236,"Surround marks its atlas without renewing the camera");
        for(int i=188;i<256;i++)check(full.get(i)==0,"Surround preserves remaining reserved bytes");
        var closed=ByteBuffer.wrap(HudStreamProducer.header(id,456,88,2,1236,1280,720,0,0,2,3,2,surround)).order(ByteOrder.LITTLE_ENDIAN);
        check(closed.getInt(184)==1,"Closed frame preserves the last camera layout");
        var adaptive=surround.deepCopy();var tiles=new com.google.gson.JsonArray();adaptive.add("tiles",tiles);
        for(int value:new int[]{3,10,20,300,1024})tiles.add(value);
        var packed=ByteBuffer.wrap(HudStreamProducer.header(id,456,88,2,1236,1280,720,0,0,1,3,2,adaptive)).order(ByteOrder.LITTLE_ENDIAN);
        check(packed.getInt(192)==0x3150434d&&packed.getShort(196)==3&&packed.getShort(204)==1024&&packed.getShort(206)==0,"Adaptive crop tuple");
        var eligible=adaptive.deepCopy();eligible.addProperty("orientation_echo",true);
        byte[] live=HudStreamProducer.header(id,456,88,2,1236,1280,720,0,0,1,3,2,eligible);
        byte[] original=live.clone(),planes=new byte[1280*720*12];
        check(HudStreamProducer.rawPayload(live,false,planes)==null&&Arrays.equals(live,original),"Raw transport off preserves MCV1");
        rejects(()->HudStreamProducer.rawPayload(live,true,new byte[24]),"Truncated PBO");
        check(Arrays.equals(live,original),"Bad PBO length never marks a header");
        check(HudStreamProducer.rawPayload(live,true,planes)==planes,"Raw transport uses the original PBO array");
        ByteBuffer.wrap(original).order(ByteOrder.LITTLE_ENDIAN).putInt(188,0x3256434d);
        check(Arrays.equals(live,original),"MCV2 changes only the version marker, preserving adaptive crops and timestamps");
        var empty=eligible.deepCopy();
        empty.add("tiles",GameplayBlockViews.encode(java.util.List.of()));
        byte[] noBlocks=HudStreamProducer.header(id,456,88,2,1236,1280,720,0,0,1,3,2,empty);
        var emptyHeader=ByteBuffer.wrap(noBlocks).order(ByteOrder.LITTLE_ENDIAN);
        check(HudStreamProducer.rawPayload(noBlocks,true,planes)==planes&&emptyHeader.getInt(188)==0x3256434d&&
                emptyHeader.getInt(192)==0x3150434d&&Arrays.equals(noBlocks,196,246,new byte[50],0,50),
                "Play without owned blocks keeps the full-height adaptive layout and raw planes");
        for(byte[] legacy:new byte[][]{head.array(),feedback.array(),full.array(),packed.array(),
                HudStreamProducer.header(id,456,88,2,1236,1280,720,0,0,2,3,2,eligible),
                HudStreamProducer.header(id,456,88,0,0,0,0,0,0,0,3,2,null),
                HudStreamProducer.header(id,456,88,2,1236,1280,720,0,0,1,3,1,null)}){
            byte[] copy=legacy.clone();
            check(HudStreamProducer.rawPayload(legacy,true,planes)==null&&Arrays.equals(copy,legacy),"Only live surround frames with echo can change format");
        }
        tiles.set(3,new com.google.gson.JsonPrimitive(10));
        rejects(()->HudStreamProducer.header(id,456,88,2,1236,1280,720,0,0,1,3,2,adaptive),"Empty panel");
        var overlay=ByteBuffer.wrap(HudStreamProducer.header(id,456,88,1,1235,1280,720,0,0,1,3,2,null)).order(ByteOrder.LITTLE_ENDIAN);
        check(overlay.getLong(128)==0&&overlay.getInt(184)==0,"Overlay sentinel stays flat");
        rejects(()->HudStreamProducer.header(id,456,88,1,1235,1,2,0,0,1,3,2,surround),"Atlas size mismatch");
        rejects(()->HudStreamProducer.header(id,456,88,1,1235,1280,720,0,0,1,3,1,surround),"Flat frame with surround");
        rejects(()->HudStreamProducer.header(id,456,88,0,0,0,0,0,0,0,3,2,surround),"Waiting state with surround");
        surround.addProperty("utc_ms",0);
        rejects(()->HudStreamProducer.header(id,456,88,1,1235,1280,720,0,0,1,3,2,surround),"Unverified surround camera");
        surround.addProperty("surround","true");
        rejects(()->HudStreamProducer.header(id,456,88,1,1235,1280,720,0,0,1,3,2,surround),"Malformed surround flag");
        surround.addProperty("utc_ms",1234);surround.addProperty("surround",false);
        check(Arrays.equals(head.array(),HudStreamProducer.header(id,456,88,1,1235,1,2,0,0,1,3,2,surround)),"False surround preserves prior layered bytes");
        var waiting=ByteBuffer.wrap(HudStreamProducer.header(id,456,88,0,0,0,0,0,0,0,3,2,null)).order(ByteOrder.LITTLE_ENDIAN);
        check(waiting.getInt(112)==2&&waiting.getInt(108)==0,"Waiting layer format is fixed");
        for(int i=128;i<256;i++)check(waiting.get(i)==0,"Waiting layer camera extension remains zero");
        rejects(()->HudStreamProducer.header(id,456,88,1,1235,1,2,0,0,1,1,2,camera),"Legacy schema cannot carry layers");
        var invalid=camera.deepCopy();invalid.addProperty("near",.1);rejects(()->HudStreamProducer.header(id,456,88,1,1235,1,2,0,0,1,3,2,invalid),"Wrong near plane rejected");
        byte[] layers={64,0,0,(byte)128, 0,0,0,0, 0,80,0,(byte)255, 10,20,30,(byte)255, 0,0,0,0, 0,0,(byte)128,63};
        byte[] wire=HudLayerPixels.straightTopLeft(layers,1,2);
        check(wire[0]==0&&(wire[4]&255)==128&&(wire[7]&255)==128,"Overlay rows flip and only colour unpremultiplies");
        check(wire[8]==10&&wire[9]==20&&wire[10]==30&&wire[13]==80,"World colour rows flip independently");
        var raw=ByteBuffer.wrap(wire).order(ByteOrder.LITTLE_ENDIAN);
        check(raw.getInt(16)==0x3f800000&&raw.getInt(20)==0,"Raw float depth bits survive row flip and alpha conversion");
        byte[] flat=HudLayerPixels.flattenBottomUp(layers,1,2);
        check((flat[0]&255)==64&&(flat[1]&255)==40&&(flat[3]&255)==255&&flat[4]==10&&flat[6]==30,"Legacy evidence composites premultiplied overlay over world without using depth as colour");
        var frame=new HudStreamProducer.Frame(1,2,null,1235,0,0,"{}",layers);
        check(Arrays.equals(frame.bottomUp(),flat),"Layered frame retains lazy legacy fixture pixels");
        rejects(()->new HudStreamProducer.Frame(1,2,null,1235,0,0,"{}",new byte[23]),"Truncated depth plane rejected");
        check(HudStreamProducer.GAMEPLAY_MAPPING_BYTES==256+1920*1080*12&&HudStreamProducer.MAPPING_BYTES==256+1920*1080*4,"Schema3 mapping reserves all planes while schema1 remains unchanged");
    }
    private static void splitWorldReadback(){
        var stage=new HudReadback.WorldStage();
        check(!stage.pending()&&stage.captureUtc(7)==7,"Ordinary capture uses its own UTC");
        stage.reserve(2,41,1280,720,100);
        check(stage.pending()&&stage.require(41,1280,720)==2&&stage.captureUtc(116)==100,
                "The overlay completes the reserved PBO with the earlier world timestamp");
        for(Runnable invalid:List.<Runnable>of(()->stage.reserve(0,41,1280,720,117),
                ()->stage.require(42,1280,720),()->stage.require(41,720,1280),()->stage.require(41,1280,721))){
            try{invalid.run();throw new AssertionError("Nested or mismatched split read accepted");}
            catch(IllegalStateException expected){check(stage.require(41,1280,720)==2,"Mismatch preserves original reservation for cleanup");}
        }
        check(stage.release()==2&&!stage.pending()&&stage.captureUtc(117)==117,"Cancelled render drops its slot and UTC");
        try{stage.require(41,1280,720);throw new AssertionError("Unpaired overlay accepted");}
        catch(IllegalStateException expected){check(stage.release()==-1,"Prior reservation cannot replay");}
        stage.reserve(0,43,640,360,118);
        check(stage.require(43,640,360)==0&&stage.captureUtc(130)==118&&stage.release()==0,
                "A fresh render may reuse the ring after cancellation");
    }
    private static void exhaustiveLayerConversion(){
        int width=256,height=256,row=width*4,plane=row*height;byte[] input=new byte[plane*3];
        new Random(173).nextBytes(input); // Includes arbitrary raw depth bits.
        for(int layer=0;layer<2;layer++)for(int alpha=0;alpha<256;alpha++)for(int colour=0;colour<256;colour++){
            int p=layer*plane+alpha*row+colour*4;
            input[p]=(byte)colour;input[p+1]=(byte)(colour+85);input[p+2]=(byte)(colour+170);input[p+3]=(byte)alpha;
        }
        byte[] output=new byte[input.length];Arrays.fill(output,(byte)0xff);
        HudLayerPixels.straightTopLeft(input,width,height,output);
        rejects(()->HudLayerPixels.straightTopLeft(input,width,height,input),"In-place layer conversion would overwrite future source rows");
        rejects(()->HudLayerPixels.straightTopLeft(input,width,height,new byte[input.length-1]),"Truncated layer destination refused");
        for(int layer=0;layer<2;layer++)for(int alpha=0;alpha<256;alpha++)for(int colour=0;colour<256;colour++){
            int source=layer*plane+alpha*row+colour*4,destination=layer*plane+(255-alpha)*row+colour*4;
            if((output[destination+3]&255)!=alpha)throw new AssertionError("Layer alpha changed");
            for(int component=0;component<3;component++){
                int expected=alpha==0?0:Math.min(255,((input[source+component]&255)*255+alpha/2)/alpha);
                if((output[destination+component]&255)!=expected)throw new AssertionError("Layer byte differs at alpha="+alpha+" colour="+colour);
                int premultiplied=(expected*alpha+127)/255;
                if(premultiplied!=Math.min(input[source+component]&255,alpha))throw new AssertionError("MCV2 clamp differs from MCV1 round trip");
            }
        }
        check(true,"All 65536 colour/alpha pairs in both planes retain exact straight-alpha bytes and flipped rows");
        check(true,"Every MCV2 colour/alpha pair clamps to the original premultiplied MCV1 result");
        for(int y=0;y<height;y++)for(int x=0;x<row;x++)
            if(output[2*plane+y*row+x]!=input[2*plane+(height-1-y)*row+x])throw new AssertionError("Raw depth bits changed");
        check(true,"Opaque fast path never changes raw depth bits");
        for(int w:new int[]{1,2,3,7,32,39,1279,1280,1920}){
            int h=11,bytes=HudPixels.byteSize(w,h);
            byte[] src=new byte[bytes*3],dst=new byte[src.length];
            Random random=new Random(w);
            for(int frame=0;frame<3;frame++){
                random.nextBytes(src);
                for(int i=0;i<bytes*2;i+=4){
                    int x=i/4%w;
                    // Unequal alphas, partially transparent starts, hidden RGB,
                    // changing row boundaries and a fully clear final frame.
                    if(frame==2)src[i+3]=0;
                    else if(frame==0||x<(i/4/w)%h)src[i+3]=(byte)((x&2)==0?255:0);
                }
                HudLayerPixels.straightTopLeft(src,w,h,dst);
                for(int layer=0;layer<2;layer++){
                    int start=layer*bytes;
                    byte[] expected=HudPixels.straightTopLeft(Arrays.copyOfRange(src,start,start+bytes),w,h);
                    check(Arrays.equals(expected,0,bytes,dst,start,start+bytes),"Paired pixels match reference at width "+w+" frame "+frame);
                }
                for(int y=0;y<h;y++){
                    int a=2*bytes+(h-1-y)*w*4,b=2*bytes+y*w*4;
                    if(!Arrays.equals(src,a,a+w*4,dst,b,b+w*4))throw new AssertionError("Layer conversion crossed depth row");
                }
            }
        }
    }
    private static void reusableLayerPublication(Path root,Path parent)throws Exception {
        var burst=new HudLayerPixels.ReadbackPool();
        for(int frame=0;frame<1000;frame++){
            byte[] reading=burst.acquire(2,2),queued=burst.acquire(2,2),writing=burst.acquire(2,2);
            if(reading==queued||reading==writing||writing==queued)throw new AssertionError("Concurrent frame alias");
            burst.release(queued);burst.release(reading);burst.release(writing);
        }
        check(burst.allocated()==3&&burst.reused()==2997,"Burst completions retain all three independent owners");
        var pool=new HudLayerPixels.ReadbackPool();
        byte[] first=pool.acquire(1,1),second=pool.acquire(1,1);
        check(first!=second,"A pending readback cannot be borrowed twice");
        pool.release(first);
        check(pool.acquire(1,1)==first,"A completed publication can be reused");
        pool.release(second);
        check(pool.acquire(2,1).length==24,"A changed readback size cannot reuse an undersized frame");
        String gameplay=System.setProperty("minecome.gameplay","true");
        String world=System.setProperty("minecome.gameplayWorldBlocks","true");
        try {
            var id=new HudStreamProducer.Identity(UUID.randomUUID().toString().replace("-",""),123,123456789,System.currentTimeMillis()+15_000);
            Path folder=parent.resolve("layered-reuse");
            var producer=new HudStreamProducer(root,folder,id,dev.minecome.gameplay.GameplayWorld.SAVE_NAME,true,0,pool);
            var api=Kernel32.INSTANCE;
            WinNT.HANDLE map=null;Pointer view=null;
            try {
                producer.start();waitFor(producer::isReady,"Layered worker ready");
                map=api.OpenFileMapping(WinNT.FILE_MAP_READ,false,id.mappingName());check(map!=null,"Layered mapping opens");
                view=api.MapViewOfFile(map,WinNT.FILE_MAP_READ,0,0,HudStreamProducer.GAMEPLAY_MAPPING_BYTES);
                check(view!=null,"Layered view opens");
                for(int i=0;i<8;i++){
                    byte[] layers=pool.acquire(1,1);
                    Arrays.fill(layers,(byte)0);
                    if(i==0){layers[4]=(byte)255;layers[7]=(byte)255;}
                    else layers[0]=layers[4]=64; // Nonzero RGB with zero alpha must clear the previous frame.
                    ByteBuffer.wrap(layers).order(ByteOrder.LITTLE_ENDIAN).putInt(8,0x3f000000+i);
                    producer.offer(new HudStreamProducer.Frame(1,1,null,System.currentTimeMillis(),0,0,"{\"state\":\"hotbar\"}",layers));
                    long expected=i+1;
                    waitFor(()->producer.publishedFrames()==expected&&"awaiting_frame".equals(producer.diagnostics().get("stage").getAsString()),"Layer publication completed");
                }
                producer.finish("fixture",null);
                check(producer.awaitFinished(3000)&&producer.failure()==null,"Layered producer finished");
                var timing=JsonParser.parseString(Files.readString(folder.resolve("stream-result.json"))).getAsJsonObject().getAsJsonObject("publication_timing");
                double spanMs=timing.get("publication_span_ms").getAsDouble();
                check(spanMs>0&&Math.abs(spanMs*timing.get("published_fps").getAsDouble()-7000)<.001,"Published rate uses seven real gaps for eight frames");
                check(pool.reused()==8,"Seven consecutive raw frames returned by the publisher plus one local reuse");
                check(view.getLong(256)==0&&view.getInt(264)==0x3f000007,"No previous colour remains and final depth bits match");
                byte[] initial=HudPixels.png(new byte[]{(byte)255,0,0,(byte)255},1,1);
                check(Arrays.equals(initial,Files.readAllBytes(folder.resolve("sample-hotbar.png"))),"Delayed PNG keeps original world even after reuse");
            }finally{
                producer.close();producer.awaitFinished(3000);
                if(view!=null)api.UnmapViewOfFile(view);
                if(map!=null)api.CloseHandle(map);
            }
            rawLayerPublication(root,parent);
        }finally{
            if(gameplay==null)System.clearProperty("minecome.gameplay");else System.setProperty("minecome.gameplay",gameplay);
            if(world==null)System.clearProperty("minecome.gameplayWorldBlocks");else System.setProperty("minecome.gameplayWorldBlocks",world);
        }
    }
    private static void unavailable(Runnable action){
        try{action.run();throw new AssertionError("Reused or invalidated mapping accepted");}
        catch(IllegalStateException expected){checks++;}
    }
    private static void mappedLifetime(){
        rejects(()->new HudLayerMapping(ByteBuffer.allocate(4)),"No borrowed heap storage");
        var source=ByteBuffer.allocateDirect(16).putLong(0,789);
        var storage=new HudLayerMapping(source);
        var first=storage.claim();
        check(storage.busy(),"Writer owns the slot");
        unavailable(storage::claim);
        var out=ByteBuffer.allocateDirect(16);
        rejects(()->first.copyTo(ByteBuffer.allocate(15)),"Short mapping rejected");
        first.copyTo(out);
        check(out.getLong(0)==789&&out.position()==0,"Mapped copy retains bytes and position");
        first.close();
        var second=storage.claim();
        first.close();
        unavailable(()->first.copyTo(out));
        check(storage.busy(),"Stale release cannot free newer frame");
        storage.retire();
        unavailable(()->second.copyTo(out));
        unavailable(storage::claim);
        second.close();
    }
    private static void rawLayerPublication(Path root,Path parent)throws Exception {
        var id=new HudStreamProducer.Identity(UUID.randomUUID().toString().replace("-",""),123,123456789,System.currentTimeMillis()+15_000);
        var folder=parent.resolve("layered-raw");
        var pool=new HudLayerPixels.ReadbackPool();
        var api=Kernel32.INSTANCE;
        WinNT.HANDLE map=null;Pointer view=null;
        String flag=System.setProperty("minecome.gameplayRawLayers","true");
        try(var producer=new HudStreamProducer(root,folder,id,dev.minecome.gameplay.GameplayWorld.SAVE_NAME,true,0,pool)){
            producer.start();waitFor(producer::isReady,"Raw worker ready");
            map=api.OpenFileMapping(WinNT.FILE_MAP_READ,false,id.mappingName());check(map!=null,"Raw mapping opens");
            view=api.MapViewOfFile(map,WinNT.FILE_MAP_READ,0,0,HudStreamProducer.GAMEPLAY_MAPPING_BYTES);
            check(view!=null&&view.getInt(116)==0&&view.getInt(188)==0,"Waiting frame has no raw marker");
            var camera=JsonParser.parseString("{\"utc_ms\":1234,\"origin\":{\"x\":0,\"y\":0,\"z\":1},\"forward\":{\"x\":0,\"y\":1,\"z\":0},\"up\":{\"x\":0,\"y\":0,\"z\":1},\"vertical_fov\":1.2,\"near\":0.05,\"far\":512,\"orientation_echo\":true}").getAsJsonObject();
            var meta=new JsonObject();meta.addProperty("state","hotbar");meta.add("world_camera",camera);
            int plane=1280*720*4;
            var source=ByteBuffer.allocateDirect(plane*3);
            var mapping=new HudLayerMapping(source);
            HudFrameMetadata firstProof=null;
            for(int i=0;i<5;i++){
                boolean raw=i!=1;
                camera.addProperty("surround",raw);
                byte[] layers=pool.acquire(1280,720);
                Arrays.fill(layers,(byte)0);
                ByteBuffer data=ByteBuffer.wrap(layers).order(ByteOrder.LITTLE_ENDIAN);
                data.putInt(0,0x800030e0+i).putInt(plane-4,0x00112233).putInt(plane,0xffcc2211);
                data.putInt(plane*2,0x7fc01234+i).putInt(plane*3-4,0x3f800000);
                byte[] expected=raw?layers.clone():HudLayerPixels.straightTopLeft(layers,1280,720);
                if(i>=3){
                    source.put(0,layers);
                    pool.release(layers);
                    var captured=HudFrameMetadata.take(meta.deepCopy());
                    producer.offer(new HudStreamProducer.Frame(1280,720,null,System.currentTimeMillis(),0,0,captured,null,mapping.claim()));
                }else if(i==0){
                    firstProof=HudFrameMetadata.take(meta.deepCopy());
                    producer.offer(new HudStreamProducer.Frame(1280,720,null,System.currentTimeMillis(),0,0,firstProof,layers,null));
                }else producer.offer(new HudStreamProducer.Frame(1280,720,null,System.currentTimeMillis(),0,0,meta.toString(),layers));
                long sequence=i+1;
                waitFor(()->producer.publishedFrames()==sequence&&"awaiting_frame".equals(producer.diagnostics().get("stage").getAsString()),"Raw publication completed");
                check(view.getLong(80)==sequence&&view.getInt(188)==(raw?0x3256434d:0x3156434d),"Marker follows the current camera on every frame");
                check(view.getByteBuffer(256,expected.length).equals(ByteBuffer.wrap(expected)),"Mapped colours and depth match this frame's declared encoding");
                check(!mapping.busy(),"Writer returned mapped slot");
            }
            producer.finish("fixture",null);
            check(producer.awaitFinished(3000)&&producer.failure()==null,"Raw producer finished");
            check(firstProof!=null&&firstProof.text().equals(firstProof.readOnly().toString()),
                    "Annotating the first sample and closing the stream left the original camera and metadata untouched");
            check(view.getInt(116)==2&&view.getInt(188)==0x3156434d,"Closed header restores MCV1");
            var result=JsonParser.parseString(Files.readString(folder.resolve("stream-result.json"))).getAsJsonObject();
            check(result.get("mapped_frames").getAsLong()==2&&result.get("raw_layer_frames").getAsLong()==4&&result.get("published_frames").getAsLong()==5,"Count only successful raw publications");
        }finally{
            if(flag==null)System.clearProperty("minecome.gameplayRawLayers");else System.setProperty("minecome.gameplayRawLayers",flag);
            if(view!=null)api.UnmapViewOfFile(view);
            if(map!=null)api.CloseHandle(map);
        }
    }
    private static void mouseModeReceipts(Path root,Path parent)throws Exception {
        String previous=System.getProperty("minecome.hudStreamLiveMouse");
        try{
            for(int variant=0;variant<3;variant++){
                boolean live=variant==2;int mode=variant==1?2:1;
                if(live)System.setProperty("minecome.hudStreamLiveMouse","true");else System.clearProperty("minecome.hudStreamLiveMouse");
                String child="mouse-mode-"+variant;var id=new HudStreamProducer.Identity(UUID.randomUUID().toString().replace("-",""),123,123456789,System.currentTimeMillis()+10_000);
                var producer=new HudStreamProducer(root,parent.resolve(child),id,"MineCome-HudStream-"+UUID.randomUUID(),false,mode);
                try{
                    producer.start();waitFor(producer::isReady,"mouse mode receipt worker ready");
                    var ready=JsonParser.parseString(Files.readString(parent.resolve(child+"/stream-ready.json"))).getAsJsonObject();
                    check(ready.get("ui_input_live_mouse").getAsJsonPrimitive().isBoolean() && ready.get("ui_input_live_mouse").getAsBoolean()==live,"ready receipt records explicit live mouse mode");
                    check(ready.get("ui_input_fixture").getAsBoolean()==(mode==2),"fixture identity stays separate from live opt-in");
                    check(!ready.get("ui_input_stone_live").getAsBoolean() && !ready.get("ui_input_stone_bridge").getAsBoolean(),"ordinary input does not opt into stone live mode");
                    producer.finish("fixture",null);check(producer.awaitFinished(3000) && producer.failure()==null,"transport-only mode check closes normally");
                    var terminal=JsonParser.parseString(Files.readString(parent.resolve(child+"/stream-result.json"))).getAsJsonObject();
                    check(terminal.get("ui_input_live_mouse").getAsBoolean()==live && terminal.get("result").getAsString().equals("fixture"),"terminal keeps mode without claiming actual game input");
                }finally{producer.close();producer.awaitFinished(3000);}
            }
            var id=new HudStreamProducer.Identity(UUID.randomUUID().toString().replace("-",""),123,123456789,System.currentTimeMillis()+10_000);
            String save="MineCome-HudStream-"+UUID.randomUUID();
            rejects(()->new HudStreamProducer(root,parent.resolve("invalid-ordinary"),id,save,false,0),"forced live mouse rejects non-input producer");
            rejects(()->new HudStreamProducer(root,parent.resolve("invalid-fixture"),id,save,false,2),"forced live mouse rejects fixture producer");
            check(!Files.exists(parent.resolve("invalid-ordinary")) && !Files.exists(parent.resolve("invalid-fixture")),"invalid forced modes create no output/session");
        }finally{if(previous==null)System.clearProperty("minecome.hudStreamLiveMouse");else System.setProperty("minecome.hudStreamLiveMouse",previous);}
    }
    private static void sampleStates()throws Exception {
        var combined=new HashSet<String>();
        for(String phase:List.of("settling","inventory_blocked","hotbar_ready","scripted_walking","aimed_interactions",
                "extended_wait","post_walk_inventory_blocked","final_settling","cleanup")){
            String stage="fixture_"+phase;
            check(HudStreamProducer.recordSampleState(combined,stage,true),"Complete combined sequence retains one image per observed phase including cleanup");
            check(!HudStreamProducer.recordSampleState(combined,stage,true),"Repeated phase does not retain additional pixels");
        }
        check(combined.size()==9,"Combined evidence remains bounded to exactly nine possible states");
        try{HudStreamProducer.recordSampleState(combined,"fixture_unknown",true);throw new AssertionError("Accepted unknown combined phase");}
        catch(java.io.IOException expected){checks++;}
        check(combined.size()==9,"Rejected combined phase is never retained");
        var regular=new HashSet<String>();
        for(int i=0;i<8;i++)check(HudStreamProducer.recordSampleState(regular,"state_"+i,false),"Existing mode preserves eight-image budget");
        try{HudStreamProducer.recordSampleState(regular,"state_8",false);throw new AssertionError("Accepted ninth ordinary state");}
        catch(java.io.IOException expected){checks++;}
        check(regular.size()==8,"Ordinary over-budget state is rejected before retention");
        for(String invalid:List.of("../escape","","X")){
            try{HudStreamProducer.recordSampleState(new HashSet<>(),invalid,false);throw new AssertionError("Accepted malformed state");}
            catch(java.io.IOException expected){checks++;}
        }
    }
    private static void stoneModeReceipts(Path root,Path parent)throws Exception {
        String[] properties={"minecome.hudStoneBridge","minecome.hudStoneFixture","minecome.hudStoneLive","minecome.hudStreamLiveMouse","minecome.hudStreamOffscreenPresentation","minecome.hudStreamOffscreenTrial"};
        var previous=new HashMap<String,String>();for(String key:properties)previous.put(key,System.getProperty(key));
        try{
            for(boolean live:new boolean[]{false,true}){
                for(String key:properties)System.clearProperty(key);
                System.setProperty("minecome.hudStoneBridge","true");System.setProperty("minecome.hudStreamOffscreenPresentation","true");
                System.setProperty(live?"minecome.hudStoneLive":"minecome.hudStoneFixture","true");
                System.setProperty(live?"minecome.hudStreamLiveMouse":"minecome.hudStreamOffscreenTrial","true");
                String child=live?"stone-live-mode":"stone-fixture-mode";
                var id=new HudStreamProducer.Identity(UUID.randomUUID().toString().replace("-",""),123,123456789,System.currentTimeMillis()+10_000);
                var producer=new HudStreamProducer(root,parent.resolve(child),id,"MineCome-HudStream-"+UUID.randomUUID(),false,live?1:2);
                try{
                    producer.start();waitFor(producer::isReady,"stone mode transport ready");
                    var ready=JsonParser.parseString(Files.readString(parent.resolve(child+"/stream-ready.json"))).getAsJsonObject();
                    check(ready.get("ui_input_stone_bridge").getAsBoolean(),"stone bridge opt-in emitted");
                    check(ready.get("ui_input_stone_live").getAsJsonPrimitive().isBoolean() && ready.get("ui_input_stone_live").getAsBoolean()==live,"live stone mode remains explicit");
                    check(ready.get("ui_input_stone_fixture").getAsBoolean()!=live && ready.get("ui_input_fixture").getAsBoolean()!=live,"standalone identity remains separate");
                    producer.finish("fixture",null);check(producer.awaitFinished(3000) && producer.failure()==null,"stone marker transport closes without claiming games");
                    var terminal=JsonParser.parseString(Files.readString(parent.resolve(child+"/stream-result.json"))).getAsJsonObject();
                    check(terminal.get("ui_input_stone_live").getAsBoolean()==live && terminal.get("result").getAsString().equals("fixture"),"terminal retains stone marker");
                }finally{producer.close();producer.awaitFinished(3000);}
            }
            System.setProperty("minecome.hudStoneFixture","true");
            var id=new HudStreamProducer.Identity(UUID.randomUUID().toString().replace("-",""),123,123456789,System.currentTimeMillis()+10_000);
            rejects(()->new HudStreamProducer(root,parent.resolve("invalid-stone-mixed"),id,"MineCome-HudStream-"+UUID.randomUUID(),false,1),"mixed fixture/live stone producer refused");
            check(!Files.exists(parent.resolve("invalid-stone-mixed")),"mixed stone modes create no output or session");
        }finally{for(String key:properties){if(previous.get(key)==null)System.clearProperty(key);else System.setProperty(key,previous.get(key));}}
    }
}
