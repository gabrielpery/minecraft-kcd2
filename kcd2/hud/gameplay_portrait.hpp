// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "stream_channel.hpp"
#include <atomic>
#include <cstring>

namespace minecome::hud {
// No game or mapping access in the render callback. The worker publishes
// the requested generation and acknowledges a recent, submitted actor frame.
struct PortraitSignals {
    std::atomic<std::uint32_t> wanted{0},drawn{0};
    std::atomic<std::uint64_t> presented{0};

    bool accepts(const stream::Header &h,std::uint64_t utc) const noexcept {
        return h.portrait && h.portrait==wanted.load(std::memory_order_acquire) &&
               h.camera_utc_ms<=utc+20 && utc<=h.camera_utc_ms+200;
    }
    void rendered(std::uint32_t shot,std::uint64_t now) noexcept {
        presented.store(now,std::memory_order_relaxed);
        drawn.store(shot,std::memory_order_release);
    }
    std::uint32_t poll(std::uint32_t shot,std::uint64_t now) noexcept {
        if(wanted.exchange(shot,std::memory_order_acq_rel)!=shot || !shot){
            drawn.store(0,std::memory_order_release);
            return 0;
        }
        if(drawn.load(std::memory_order_acquire)!=shot)return 0;
        const auto last=presented.load(std::memory_order_relaxed);
        return last && now>=last && now-last<=110 ? shot : 0;
    }
};

// Local, optional, held only by the existing input worker. Layout and
// run identity match scripts/GameplayPortrait.cs and GameplayPortrait.java.
class PortraitChannel {
    static constexpr std::size_t bytes=128;
    stream::Handle file_;
    volatile LONG *view_=nullptr;
    PortraitSignals &signals_;
    LONG ack_=0;
public:
    explicit PortraitChannel(PortraitSignals &signals):signals_(signals){}
    ~PortraitChannel(){close();}
    void open(const std::string &run){
        if(run.size()!=32||view_)return;
        const auto name=L"Local\\MineComePortraitV1_"+std::wstring(run.begin(),run.end());
        file_.reset(OpenFileMappingW(FILE_MAP_READ|FILE_MAP_WRITE,FALSE,name.c_str()));
        if(!file_)return;
        auto p=static_cast<LONG *>(MapViewOfFile(file_.value,FILE_MAP_READ|FILE_MAP_WRITE,0,0,bytes));
        if(!p)return;
        const auto id=reinterpret_cast<const unsigned char*>(p)+112;
        constexpr char digits[]="0123456789abcdef";
        bool valid=p[0]==0x31504344;
        for(unsigned i=0;valid&&i<16;++i)
            valid=run[i*2]==digits[id[i]>>4]&&run[i*2+1]==digits[id[i]&15];
        if(!valid||InterlockedCompareExchange(p+26,1,0)!=0){UnmapViewOfFile(p);return;}
        view_=p;
    }
    void update(bool enabled,std::uint64_t now) noexcept {
        if(!view_)return;
        LONG shot=0;
        if(enabled){
            const auto seq=view_[1];
            if(seq&1)return;
            MemoryBarrier();
            shot=view_[2];
            MemoryBarrier();
            if(view_[1]!=seq)return;
            if(seq<=0||shot<0||shot>10000000)shot=0;
        }else if(!ack_&&!signals_.wanted.load(std::memory_order_acquire))return;
        const auto ack=static_cast<LONG>(signals_.poll(static_cast<std::uint32_t>(shot),now));
        if(ack!=ack_){InterlockedExchange(view_+3,ack);ack_=ack;}
    }
    void close() noexcept {
        signals_.poll(0,0);
        if(!view_)return;
        InterlockedExchange(view_+3,0);
        InterlockedExchange(view_+26,0);
        UnmapViewOfFile(const_cast<LONG*>(view_));view_=nullptr;
    }
};
} // namespace minecome::hud
