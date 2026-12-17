package dev.minecome.hud;

import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Optional rate changes for the disposable courtyard fixture only. */
final class GameplayRateProbe {
    private final String run;
    private final Path directory;
    private Path request;
    private final com.google.gson.JsonArray rates=new com.google.gson.JsonArray();
    private int phase,limit;
    private long changed,begin,beginUtc,swaps;
    private volatile Window current;
    private final ThreadMXBean threads=ManagementFactory.getThreadMXBean();
    private volatile ServerTick serverTick;
    private CpuSample before;

    // Server state belongs to its tick thread. Take CPU counters only at
    // phase boundaries and leave VM-wide accounting settings untouched.
    record ServerTick(long id,int tick,int simulation,int view){}
    record CpuSample(ServerTick server,long clientId,long serverNs,long clientNs){
        JsonObject delta(CpuSample start){
            if(start==null||server.id!=start.server.id||clientId!=start.clientId||
                    server.simulation!=start.server.simulation||server.view!=start.server.view||
                    server.tick<=start.server.tick||start.serverNs<0||start.clientNs<0||
                    serverNs<start.serverNs||clientNs<start.clientNs)return null;
            var result=new JsonObject();
            result.addProperty("server_ticks",server.tick-start.server.tick);
            result.addProperty("simulation_chunks",server.simulation);
            result.addProperty("view_chunks",server.view);
            result.addProperty("server_cpu_ns",serverNs-start.serverNs);
            result.addProperty("render_cpu_ns",clientNs-start.clientNs);
            return result;
        }
    }
    void onServerTick(net.minecraft.server.MinecraftServer server){
        var players=server.getPlayerManager();
        serverTick=new ServerTick(Thread.currentThread().threadId(),server.getTicks(),
                players.getSimulationDistance(),players.getViewDistance());
    }
    private CpuSample cpu(){
        var stamp=serverTick;
        if(stamp==null||!threads.isThreadCpuTimeSupported()||!threads.isThreadCpuTimeEnabled())return null;
        return new CpuSample(stamp,Thread.currentThread().threadId(),
                threads.getThreadCpuTime(stamp.id),threads.getCurrentThreadCpuTime());
    }

    GameplayRateProbe(Path directory,String run){
        this.directory=directory;this.run=run;
        request=file(1,"start");
    }
    private Path file(int index,String suffix){return directory.resolve("courtyard-rate-"+index+"."+suffix);}
    void logRates(JsonObject capture){
        if(phase==0)return;
        capture.add("render_paced_initial_fps",capture.remove("render_paced_fps_limit"));
        capture.add("render_paced_fps_sweep",rates.deepCopy());
    }

    void tick(MinecraftClient client,boolean armed,long hiddenSwaps)throws IOException{
        long now=System.nanoTime();
        if(changed==0){
            if(phase>=9||!Files.exists(request))return;
            if(!armed||!client.isOnThread()||!client.isIntegratedServerRunning()||client.currentScreen!=null||
                    Files.size(request)>40)throw new IOException("Invalid courtyard rate request");
            String text=Files.readString(request);
            if(!text.startsWith(run+" ")||!text.substring(run.length()+1).matches("0|[1-9][0-9]{1,2}"))
                throw new IOException("Wrong courtyard rate session");
            limit=Integer.parseInt(text.substring(run.length()+1));
            client.options.getMaxFps().setValue(GameplayCaptureCadence.option(limit));
            rates.add(limit);
            phase++;
            changed=now;
            // A reader can observe a newly created file before Java closes
            // its write handle. Rename the already closed request as the ACK.
            Files.move(request,file(phase,"ready"),java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            return;
        }
        if(!armed||client.currentScreen!=null||client.options.getEnableVsync().getValue()||
                client.getWindow().getFramerateLimit()!=GameplayCaptureCadence.option(limit))
            throw new IOException("Courtyard lost the requested foreground frame settings");
        if(current==null){
            if(now-changed<3_000_000_000L)return;
            begin=now;beginUtc=System.currentTimeMillis();swaps=hiddenSwaps;
            before=cpu();
            current=new Window();
        }else if(now-changed>=18_000_000_000L){
            var finished=current;current=null;
            var after=cpu();
            var result=finished.summary();
            if(after!=null){
                var work=after.delta(before);
                if(work!=null)result.add("threads",work);
            }
            result.addProperty("run",run);result.addProperty("phase",phase);result.addProperty("fps_limit",limit);
            result.addProperty("start_utc_ms",beginUtc);result.addProperty("end_utc_ms",System.currentTimeMillis());
            result.addProperty("elapsed_ms",(now-begin)/1e6);result.addProperty("renders",hiddenSwaps-swaps);
            Files.writeString(file(phase,"json"),result.toString(),StandardOpenOption.CREATE_NEW);
            changed=0;request=file(phase+1,"start");
        }
    }
    void draw(long utc,long directionUtc){
        var window=current;
        if(window!=null)window.draw.add(utc-directionUtc);
    }
    void published(JsonObject meta,long utc,long captured){
        var window=current;
        if(window!=null)window.published(utc,captured,meta.has("rate_direction_utc")?meta.get("rate_direction_utc").getAsLong():0);
    }
    static final class Ages {
        private final int[] bins=new int[1002];
        private int count;
        void add(long age){bins[(int)Math.clamp(age,0,1001)]++;count++;}
        int percentile(int pct){
            int cumulative=0;
            for(int i=0;i<bins.length;i++)if((cumulative+=bins[i])*100>=count*pct)return i;
            throw new IllegalStateException();
        }
        void report(JsonObject out,String name,String total){
            out.addProperty(total,count);
            out.addProperty(name+"_p50_ms",percentile(50));out.addProperty(name+"_p95_ms",percentile(95));
        }
    }
    static final class Window {
        final Ages draw=new Ages(),publish=new Ages(),orientation=new Ages();
        private boolean sealed;
        // Only the writer publishes. Serialize the last sample against the
        // client thread taking its snapshot, outside the transport mutex.
        synchronized void published(long utc,long captured,long direction){
            if(sealed)return;
            publish.add(utc-captured);
            if(direction>0)orientation.add(utc-direction);
        }
        synchronized JsonObject summary(){
            sealed=true;
            var out=new JsonObject();
            draw.report(out,"draw","draws");publish.report(out,"publish","published");
            orientation.report(out,"orientation_publish","orientation_samples");
            return out;
        }
    }
}
