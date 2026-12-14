#pragma once
#include <array>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <ostream>

namespace minecome::frame_profile {
enum stage : unsigned { stage_upload, record_copy, signal_copy, set_view, record_effects,
                        gpu_copy, gpu_rotation, gpu_translation, gpu_empty, count };
inline constexpr const char *names[count]={"stage_upload","record_copy","signal_copy","set_view","record_effects",
                                           "gpu_copy","gpu_rotation","gpu_translation","gpu_empty"};
using clock=std::chrono::steady_clock;
// Render thread writes. The diagnostics worker reads cumulative totals
// periodically, without waiting for the runtime lock or the GPU.
struct totals {
    struct row {std::atomic<std::uint64_t> samples{},ns{};};
    std::array<row,count> rows{};
    std::atomic<std::uint64_t> unavailable{};
    void add(stage which,std::uint64_t ns){
        rows[which].ns.fetch_add(ns,std::memory_order_relaxed);
        rows[which].samples.fetch_add(1,std::memory_order_relaxed);
    }
    void cpu(stage which,clock::time_point start){
        add(which,std::chrono::duration_cast<std::chrono::nanoseconds>(clock::now()-start).count());
    }
    void reset(){
        for(auto &r:rows){r.ns=0;r.samples=0;}
        unavailable=0;
    }
    void write(std::ostream &out)const{
        out<<"{\"unavailable\":"<<unavailable.load();
        for(unsigned i=0;i<count;++i)
            out<<",\""<<names[i]<<"\":{\"samples\":"<<rows[i].samples.load()<<",\"ns\":"<<rows[i].ns.load()<<"}";
        out<<"}";
    }
};

// Each pair belongs to one command list, never spans the upload fence.
// Use a different slot on the next sample and read only completed pairs.
// ReShade selective-r5 runtime.cpp:4077-4099 uses the same public timestamp
// API. d3d12_impl_command_list_immediate.cpp:56-72 resolves each timestamp
// and d3d12_impl_device.cpp:1896-1936 checks readiness before readback.
struct ring {
    static constexpr unsigned size=8;
    std::array<stage,size> pending{};
    unsigned next=0;
    void reset(){pending.fill(count);next=0;}
    ring(){reset();}
    template<class Reader>
    bool available(totals &report,std::uint64_t hz,Reader read){
        if(pending[next]==count)return true;
        std::uint64_t pair[2]{};
        if(!read(next*2,pair)){
            ++report.unavailable;
            // Leave this pair in flight. Try a different slot next time.
            next=(next+1)%size;
            return false;
        }
        if(hz && pair[1]>=pair[0] && pair[1]-pair[0]<=hz)
            report.add(pending[next],static_cast<std::uint64_t>((pair[1]-pair[0])*(1.e9/static_cast<double>(hz))));
        else ++report.unavailable;
        pending[next]=count;
        return true;
    }
    void complete(stage which){pending[next]=which;next=(next+1)%size;}
};
}
