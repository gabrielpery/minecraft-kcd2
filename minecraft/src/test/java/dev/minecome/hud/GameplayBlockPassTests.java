package dev.minecome.hud;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import java.lang.management.ManagementFactory;
import java.util.*;

/** Compare selection and accounting only. The real fixture covers drawing. */
final class GameplayBlockPassTests {
    private record Frame(Vec3d origin,Vec3d[][] planes){}
    private static Frame[] frames(Map<BlockPos,String> blocks,int samples){
        var planner=new GameplayBlockViews.Planner();
        planner.prepare(blocks.keySet(),p->true,p->false);
        var result=new Frame[samples];
        for(int n=0;n<samples;n++){
            var view=GameplayViewBenchmark.view(n);
            var tiles=planner.project(view);
            var planes=new Vec3d[tiles.size()+1][];
            for(int i=0;i<tiles.size();i++)planes[i]=tiles.get(i).planes();
            planes[tiles.size()]=GameplayBlockViews.primary(view).planes();
            result[n]=new Frame(view.origin(),planes);
        }
        return result;
    }
    private static Map<BlockPos,String> blocks(int count){
        var states=new LinkedHashMap<BlockPos,String>();
        int limit=count==60?4:8;
        for(int y=64;states.size()<count;y++)
            for(int x=-limit;x<limit;x++)for(int z=-limit;z<limit;z++){
                if(x!=-limit&&z!=limit-1||states.size()>=count)continue;
                states.put(new BlockPos(x,y,z),(x+y+z)%2==0?"black":"white");
            }
        return Map.copyOf(states);
    }
    private static long reference(Frame frame,Map<BlockPos,String> blocks){
        var submitted=new HashSet<BlockPos>();
        long hash=1;
        for(var panel:frame.planes){
            hash=hash*31+7;
            for(var entry:blocks.entrySet()){
                var p=entry.getKey();
                if(!GameplayBlockViews.visible(panel,p,frame.origin))continue;
                hash=31*hash+p.asLong();
                hash=31*hash+entry.getValue().hashCode()+(submitted.add(p)?1:0);
            }
        }
        return hash*31+submitted.size();
    }
    private static long indexed(Frame frame,Map<BlockPos,String> blocks,GameplayBlockPass<String> pass){
        pass.begin(blocks);
        long hash=1;
        for(var panel:frame.planes){
            hash=hash*31+7;
            for(int i=0;i<pass.size();i++){
                var entry=pass.entry(i);
                var p=entry.getKey();
                if(!GameplayBlockViews.visible(panel,p,frame.origin))continue;
                hash=31*hash+p.asLong();
                hash=31*hash+entry.getValue().hashCode()+(pass.first(i)?1:0);
            }
        }
        return hash*31+pass.unique();
    }
    static void verify(){
        var pass=new GameplayBlockPass<String>();
        for(int size:new int[]{0,1,60,256,63,64,65,127,128,129,256,0}){
            var states=blocks(size);
            for(var frame:frames(states,60)){
                if(reference(frame,states)!=indexed(frame,states,pass))
                    throw new AssertionError("Submission differs at size "+size);
                pass.draws=pass.books=pass.culled=1;
                pass.cubes.put("test",true);
                pass.begin(states);
                if(!pass.cubes.isEmpty()||pass.draws!=0||pass.culled!=0||pass.books!=0||pass.unique()!=0)
                    throw new AssertionError("Previous frame retained");
            }
        }
        pass.begin(Map.of(BlockPos.ORIGIN,"lamp"));
        if(!pass.first(0)||pass.first(0))throw new AssertionError("Counted a repeated block");
        pass.begin(Map.of(BlockPos.ORIGIN,"lit"));
        if(!pass.first(0)||!pass.entry(0).getValue().equals("lit"))throw new AssertionError("Stale block state");
    }
    static void benchmark(){
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        var pass=new GameplayBlockPass<String>();
        for(int count:new int[]{60,256}){
            var states=blocks(count);
            var frames=frames(states,300);
            var timings=new long[3000];
            long expected=0;
            for(int round=0;round<8;round++){
                boolean reuse=round%2!=0;
                long hash=0,bytes=bean.getCurrentThreadAllocatedBytes();
                for(int i=0;i<timings.length;i++){
                    var frame=frames[i%frames.length];
                    long start=System.nanoTime();
                    hash=31*hash+(reuse?indexed(frame,states,pass):reference(frame,states));
                    timings[i]=System.nanoTime()-start;
                }
                long allocated=bean.getCurrentThreadAllocatedBytes()-bytes;
                if(round==0)expected=hash;
                else if(hash!=expected)throw new AssertionError("Render order or overlap changed");
                if(round<2)continue;
                Arrays.sort(timings);
                System.out.printf("BLOCK_PASS count=%d indexed=%s median_ns=%d p95_ns=%d bytes=%d%n",
                        count,reuse,timings[timings.length/2],timings[timings.length*95/100],allocated/timings.length);
            }
        }
    }
}
