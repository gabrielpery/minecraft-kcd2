#pragma once
#include "stream_contract.hpp"
#include <cstring>
#if defined(_M_X64) || defined(__SSE2__)
#include <emmintrin.h>
#endif

namespace minecome::hud::stream {
// MCV2 only. Snapshot into separate private storage, reversing rows within
// each plane. For every 8-bit channel the Java straight-alpha conversion
// followed by premultiply_rgba yields min(channel,alpha), including alpha 0.
// The depth plane stays bit-exact for validation after releasing the mutex.
inline bool decode_bottom_up(std::span<const std::uint8_t> source,std::span<std::uint8_t> destination) noexcept {
    constexpr std::size_t pitch=1280*4,height=720,plane=pitch*height;
    if(source.size()!=3*plane || destination.size()!=3*plane)return false;
    const auto src=reinterpret_cast<std::uintptr_t>(source.data()),dst=reinterpret_cast<std::uintptr_t>(destination.data());
    if((src<dst?dst-src:src-dst)<3*plane)return false;
    for(std::size_t layer=0;layer<2;++layer)for(std::size_t y=0;y<height;++y){
        const auto *in=source.data()+layer*plane+(height-1-y)*pitch;
        auto *out=destination.data()+layer*plane+y*pitch;
#if defined(_M_X64) || defined(__SSE2__)
        static_assert(pitch%16==0);
        for(std::size_t x=0;x<pitch;x+=16){
            const auto rgba=_mm_loadu_si128(reinterpret_cast<const __m128i *>(in+x));
            const auto alpha=_mm_srli_epi32(rgba,24);
            const auto pair=_mm_or_si128(alpha,_mm_slli_epi32(alpha,8));
            const auto mask=_mm_or_si128(pair,_mm_slli_epi32(pair,16));
            _mm_storeu_si128(reinterpret_cast<__m128i *>(out+x),_mm_min_epu8(rgba,mask));
        }
#else
        for(std::size_t x=0;x<pitch;x+=4){
            const auto alpha=in[x+3];
            for(std::size_t c=0;c<3;++c)out[x+c]=in[x+c]<alpha?in[x+c]:alpha;
            out[x+3]=alpha;
        }
#endif
    }
    for(std::size_t y=0;y<height;++y)
        std::memcpy(destination.data()+2*plane+y*pitch,source.data()+2*plane+(height-1-y)*pitch,pitch);
    return true;
}
} // namespace minecome::hud::stream
