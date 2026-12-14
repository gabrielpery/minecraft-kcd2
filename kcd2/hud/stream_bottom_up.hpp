#pragma once
#include "stream_contract.hpp"
#include <cstring>
#if defined(_MSC_VER) && defined(_M_X64) && !defined(__clang__)
#include <Windows.h>
#include <immintrin.h>
#endif
#if defined(_M_X64) || defined(__SSE2__)
#include <emmintrin.h>
#endif

namespace minecome::hud::stream {
enum class depth_check { unchecked, valid, invalid };
namespace detail {
#if defined(_MSC_VER) && defined(_M_X64) && !defined(__clang__) && defined(PF_AVX2_INSTRUCTIONS_AVAILABLE)
// Keep this routine isolated from the baseline instruction set. All
// three planes are full rows. Reversing rows leaves each pixel intact.
__declspec(noinline) inline void decode_colours_avx2(const std::uint8_t *source,std::uint8_t *destination) noexcept {
    constexpr std::size_t pitch=1280*4,height=720,plane=pitch*height;
    const auto indices=_mm256_setr_epi8(3,3,3,3,7,7,7,7,11,11,11,11,15,15,15,15,
                                         3,3,3,3,7,7,7,7,11,11,11,11,15,15,15,15);
    for(std::size_t layer=0;layer<2;++layer)for(std::size_t y=0;y<height;++y){
        const auto *in=source+layer*plane+(height-1-y)*pitch;
        auto *out=destination+layer*plane+y*pitch;
        for(std::size_t x=0;x<pitch;x+=32){
            const auto rgba=_mm256_loadu_si256(reinterpret_cast<const __m256i *>(in+x));
            const auto alpha=_mm256_shuffle_epi8(rgba,indices);
            _mm256_storeu_si256(reinterpret_cast<__m256i *>(out+x),_mm256_min_epu8(rgba,alpha));
        }
    }
    _mm256_zeroupper();
}
// IEEE nonnegative bit patterns are ordered as unsigned integers. Ignore
// negative zero in the comparison only. Keep the original depth bytes, even
// for malformed frames, and check both halves of every cache line.
__declspec(noinline) inline depth_check copy_depth_avx2(const std::uint8_t *source,std::uint8_t *destination) noexcept {
    constexpr std::size_t pitch=1280*4,height=720;
    static_assert(pitch%64==0);
    const auto negative_zero=_mm256_set1_epi32(INT32_MIN);
    auto a=_mm256_setzero_si256(),b=a;
    for(std::size_t y=0;y<height;++y){
        const auto *in=source+(height-1-y)*pitch;
        auto *out=destination+y*pitch;
        for(std::size_t x=0;x<pitch;x+=64){
            const auto p=_mm256_loadu_si256(reinterpret_cast<const __m256i *>(in+x));
            const auto q=_mm256_loadu_si256(reinterpret_cast<const __m256i *>(in+x+32));
            _mm256_storeu_si256(reinterpret_cast<__m256i *>(out+x),p);
            _mm256_storeu_si256(reinterpret_cast<__m256i *>(out+x+32),q);
            a=_mm256_max_epu32(a,_mm256_andnot_si256(_mm256_cmpeq_epi32(p,negative_zero),p));
            b=_mm256_max_epu32(b,_mm256_andnot_si256(_mm256_cmpeq_epi32(q,negative_zero),q));
        }
    }
    const auto one=_mm256_set1_epi32(0x3f800000);
    const auto high=_mm256_max_epu32(a,b);
    const bool ok=_mm256_movemask_epi8(_mm256_cmpeq_epi32(_mm256_max_epu32(high,one),one))==-1;
    _mm256_zeroupper();
    return ok ? depth_check::valid : depth_check::invalid;
}
#endif
} // namespace detail

// MCV2 only. Snapshot into separate private storage, reversing rows within
// each plane. For every 8-bit channel the Java straight-alpha conversion
// followed by premultiply_rgba yields min(channel,alpha), including alpha 0.
// True means the byte copy completed. Only the AVX2 path also validates
// depth here. All other paths use the ordinary validator after the copy.
inline bool decode_bottom_up(std::span<const std::uint8_t> source,std::span<std::uint8_t> destination,
                             depth_check &depth,bool allow_avx2=true) noexcept {
    constexpr std::size_t pitch=1280*4,height=720,plane=pitch*height;
    depth=depth_check::unchecked;
    if(source.size()!=3*plane || destination.size()!=3*plane)return false;
    const auto src=reinterpret_cast<std::uintptr_t>(source.data()),dst=reinterpret_cast<std::uintptr_t>(destination.data());
    if((src<dst?dst-src:src-dst)<3*plane)return false;
#if defined(_MSC_VER) && defined(_M_X64) && !defined(__clang__) && defined(PF_AVX2_INSTRUCTIONS_AVAILABLE)
    static const bool avx2=IsProcessorFeaturePresent(PF_AVX2_INSTRUCTIONS_AVAILABLE)!=FALSE;
    if(avx2&&allow_avx2){
        detail::decode_colours_avx2(source.data(),destination.data());
        depth=detail::copy_depth_avx2(source.data()+2*plane,destination.data()+2*plane);
        return true;
    }
#else
    (void)allow_avx2;
#endif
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
