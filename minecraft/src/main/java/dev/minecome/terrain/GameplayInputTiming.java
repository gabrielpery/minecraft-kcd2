package dev.minecome.terrain;

import com.google.gson.JsonObject;

/** Bounded software timings. No key identities or wall-clock history are saved. */
public final class GameplayInputTiming {
    private final int[] ms=new int[501];
    private long count,maximum,invalid;
    public void add(long captureUtc,long observedUtc){
        if(captureUtc<=0||observedUtc<captureUtc){invalid++;return;}
        record(observedUtc-captureUtc);
    }
    public void elapsed(long startNs,long endNs){
        long delta=endNs-startNs;
        if(delta<0){invalid++;return;}
        record(delta/1_000_000L);
    }
    private void record(long age){
        if(age>500){invalid++;return;}
        count++;ms[(int)age]++;maximum=Math.max(maximum,age);
    }
    private int percentile(long percent){
        long rank=(count*percent+99)/100;
        for(int i=0;i<ms.length;i++)if((rank-=ms[i])<=0)return i;
        return 0;
    }
    public JsonObject json(){
        var j=new JsonObject();j.addProperty("count",count);j.addProperty("out_of_range",invalid);
        j.addProperty("p50_ms",percentile(50));j.addProperty("p95_ms",percentile(95));j.addProperty("max_ms",maximum);
        return j;
    }
}
