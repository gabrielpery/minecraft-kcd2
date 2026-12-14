#pragma once
#include <array>
#include <cstdint>
#include <cstring>
#include <span>

namespace minecome::hud {
// The two disjoint row ranges keep the original raster order even if
// overlapping fragments tie in the depth resolve. Splitting at row 560
// works both with and without a strip of secondary views.
struct WorldBounds {
    static constexpr int compact_limit=1280*180;
    using Rect=std::array<int,3>; // first pixel, width (nonzero), pixel count
    Rect top{0,1280,1280*560},bottom{1280*560,1280,1280*160};
    int count() const {return top[2]+bottom[2];}
    bool compact() const {return count()>0 && count()<=compact_limit;}
    // Larger builds commonly fill the width but only part of the height.
    // A contiguous span per layer preserves tie order and needs no dynamic
    // divide in the vertex shader. Never omit a partially occupied row.
    WorldBounds row_bounds() const {
        auto expand=[](const Rect &r)->Rect {
            if(!r[2])return {0,1,0};
            return {r[0]/1280*1280,1280,r[2]/r[1]*1280};
        };
        return {expand(top),expand(bottom)};
    }
    int row_batch() const {
        if(!count()||compact())return 0;
        const int cells=row_bounds().count();
        return cells<=1280*360?1:cells<=1280*504?2:0;
    }
};

// Worker only. Conservative all-byte test on actual premultiplied world
// colour, never on overlay or depth. Retain any nonzero byte, including a
// single alpha byte at the edge. Unrecognized geometry takes the full path.
inline WorldBounds world_bounds(std::span<const std::uint8_t> colour,int width,int height) {
    if(width!=1280 || height!=720 || colour.size()!=1280*720*4)return {};
    const auto scan=[&](int start,int end)->WorldBounds::Rect {
        constexpr int step=64;
        static constexpr std::array<std::uint8_t,step*4> zero{};
        int left=width,right=0,top=end,bottom=start;
        for(int y=start;y<end;++y){
            const auto row=colour.data()+y*width*4;
            const auto clear=[&](int x){return std::memcmp(row+x*4,zero.data(),zero.size())==0;};
            int x=0;
            while(x<width && clear(x))x+=step;
            if(x==width)continue;
            int last=width;
            while(last>x+step && clear(last-step))last-=step;
            if(x<left)left=x;
            if(last>right)right=last;
            if(y<top)top=y;
            bottom=y+1;
        }
        if(right==0)return {0,1,0};
        return {top*width+left,right-left,(right-left)*(bottom-top)};
    };
    return {scan(0,560),scan(560,720)};
}
} // namespace minecome::hud
