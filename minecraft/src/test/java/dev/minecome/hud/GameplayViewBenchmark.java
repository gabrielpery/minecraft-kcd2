package dev.minecome.hud;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** No game bootstrap. Sweep the same opaque walls as GameplayCourtyard.ps1. */
final class GameplayViewBenchmark {
    static List<BlockPos> courtyard(){
        var positions=new ArrayList<BlockPos>(60);
        for(int x=-4;x<=3;x++)for(int z=-4;z<=3;z++)if(x==-4||z==3)
            for(int y=66;y<=69;y++)positions.add(new BlockPos(x,y,z));
        return List.copyOf(positions);
    }
    static GameplayWorldRenderer.View view(int i){
        double t=i/60.,pan=.70+.60*Math.sin(6.28*t*(.55+.018*t)),tilt=.2*Math.sin(5*t);
        double s=Math.sin(pan),c=Math.cos(pan),st=Math.sin(tilt),ct=Math.cos(tilt);
        return new GameplayWorldRenderer.View(new Vec3d(.4*Math.sin(7*t),65.73,.4*Math.cos(6*t)),
                new Vec3d(-s*ct,st,c*ct),new Vec3d(s*st,ct,-c*st),1.26);
    }
    static long fingerprint(long h,List<GameplayBlockViews.Tile> tiles){
        h=h*31+tiles.size();
        for(int n=0;n<tiles.size();n++){
            var t=tiles.get(n);
            h=31*h+t.face().column();h=h*31+t.left();h=h*31+t.bottom();h=h*31+t.right();h=h*31+t.top();
        }
        return h;
    }
    static void run(){
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        var samples=new GameplayWorldRenderer.View[1200];
        for(int i=0;i<samples.length;i++)samples[i]=view(i);
        var cells=courtyard();
        var planner=new GameplayBlockViews.Planner();
        planner.prepare(cells,p->true,p->false);
        long[] times=new long[12000];
        long expected=0;
        for(int round=0;round<4;round++){
            long checksum=0;
            long allocated=bean.getCurrentThreadAllocatedBytes();
            long start=System.nanoTime();
            for(int i=0;i<times.length;i++){
                long before=System.nanoTime();
                var tiles=planner.project(samples[i%samples.length]);
                times[i]=System.nanoTime()-before;
                checksum=fingerprint(checksum,tiles);
            }
            long elapsed=System.nanoTime()-start;
            long bytes=bean.getCurrentThreadAllocatedBytes()-allocated;
            if(round==0){expected=checksum;continue;}
            if(checksum!=expected)throw new AssertionError("layout changed across runs");
            Arrays.sort(times);
            System.out.printf("VIEW_PACK round=%d count=%d mean_ns=%d median_ns=%d p95_ns=%d allocated_bytes=%d layout=%016x%n",
                    round,times.length,elapsed/times.length,times[times.length/2],times[times.length*95/100],bytes/times.length,checksum);
        }
    }
}
