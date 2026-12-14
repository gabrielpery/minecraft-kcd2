#pragma once
#include "stream_channel.hpp"
#include <atomic>
#include <mutex>

namespace minecome::hud::stream {
// A single producer writes persistent mappings. Only the renderer touches
// resource handles and fence values. An offered frame can be superseded,
// but once claimed its buffer is owned by the GPU until the copy completes.
struct WorkerUpload {
    enum class Phase { idle, writing, ready, busy };
    static constexpr unsigned size=2;
    struct Slot {
        std::uint8_t *mapped=nullptr;
        std::atomic<Phase> phase{Phase::idle};
        std::uint64_t sequence=0,base=0;
    };
    Slot slots[size];
    std::uint32_t width=0,height=0,pitch=0;
    std::mutex lifetime;
    std::atomic<bool> stopped{false};

    // The lock is shared only with destruction. Recording a frame never
    // takes it. A worker retaining the pool after shutdown sees retired.
    void stop(){stopped.store(true);}
    void retire(){
        stop();
        std::lock_guard lock(lifetime);
    }
    void discard_offers(){
        // Called between sessions, with producer and renderer quiescent.
        for(auto &slot:slots)
            if(slot.phase.load()==Phase::ready)slot.phase.store(Phase::idle);
    }
    bool prepare(const Frame &frame){
        const auto &h=frame.header;
        if(h.format!=2||width!=h.width||height!=h.height||!h.sequence)return false;
        const RowBand full{0,3*height,0,width};
        const auto base=frame.changes.base;
        const auto bands=base?std::span<const RowBand>(frame.changes.bands.data(),frame.changes.count):
                              std::span<const RowBand>(&full,1);
        if(bands.empty())return false;
        std::lock_guard lock(lifetime);
        if(stopped.load())return false;
        for(auto available:{Phase::idle,Phase::ready})for(auto &slot:slots){
            auto expected=available;
            if(!slot.phase.compare_exchange_strong(expected,Phase::writing))continue;
            for(auto band:bands)
                band.stage(slot.mapped+std::size_t(band.top)*pitch,frame.premultiplied.data(),h.pitch);
            // Order write-combined stores before publishing to another core.
            std::atomic_thread_fence(std::memory_order_seq_cst);
            slot.sequence=h.sequence;
            slot.base=base;
            slot.phase.store(Phase::ready);
            return true;
        }
        return false;
    }
    bool claim(unsigned i,std::uint64_t sequence,std::uint64_t base){
        if(stopped.load())return false;
        auto &slot=slots[i];
        auto expected=Phase::ready;
        if(!slot.phase.compare_exchange_strong(expected,Phase::busy))return false;
        if(slot.sequence==sequence&&slot.base==base)return true;
        slot.phase.store(Phase::ready);
        return false;
    }
    void recycle(unsigned i,std::uint64_t fence,std::uint64_t completed){
        if(completed!=UINT64_MAX && fence && completed>=fence && slots[i].phase.load()==Phase::busy)
            slots[i].phase.store(Phase::idle);
    }
};
}
