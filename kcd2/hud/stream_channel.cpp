#include "stream_channel.hpp"
#include "stream_bottom_up.hpp"
#include "hud_contract.hpp"
#include <bcrypt.h>
#include <algorithm>
#include <array>
#include <bit>
#include <cstring>
#if defined(_M_X64) || defined(__SSE2__)
#include <emmintrin.h>
#endif

namespace minecome::hud::stream {
std::uint64_t utc_ms() noexcept {
    FILETIME time{}; GetSystemTimeAsFileTime(&time);
    const auto ticks = (std::uint64_t(time.dwHighDateTime) << 32) | time.dwLowDateTime;
    return ticks >= 116444736000000000ULL ? (ticks-116444736000000000ULL)/10000 : 0;
}
std::uint64_t steady_ms() noexcept { return GetTickCount64(); }
std::uint64_t process_start(HANDLE process) noexcept {
    FILETIME creation{}, exit{}, kernel{}, user{};
    if (!GetProcessTimes(process, &creation, &exit, &kernel, &user)) return 0;
    return (std::uint64_t(creation.dwHighDateTime) << 32) | creation.dwLowDateTime;
}
std::wstring module_path(HMODULE module) {
    std::wstring path(32768, L'\0');
    const DWORD n = GetModuleFileNameW(module, path.data(), static_cast<DWORD>(path.size()));
    if (!n || n >= path.size()) return {};
    path.resize(n); return path;
}
namespace {
struct Hash {
    BCRYPT_ALG_HANDLE algorithm = nullptr; BCRYPT_HASH_HANDLE value = nullptr;
    Hash() {
        if (BCryptOpenAlgorithmProvider(&algorithm, BCRYPT_SHA256_ALGORITHM, nullptr, 0) >= 0 &&
            BCryptCreateHash(algorithm, &value, nullptr, 0, nullptr, 0, 0) < 0) value = nullptr;
    }
    ~Hash() { if (value) BCryptDestroyHash(value); if (algorithm) BCryptCloseAlgorithmProvider(algorithm, 0); }
    bool add(std::span<const std::uint8_t> data) {
        return value && BCryptHashData(value, const_cast<PUCHAR>(data.data()), static_cast<ULONG>(data.size()), 0) >= 0;
    }
    std::string finish() {
        std::array<std::uint8_t,32> digest{};
        if (!value || BCryptFinishHash(value, digest.data(), static_cast<ULONG>(digest.size()), 0) < 0) return {};
        constexpr char hex[] = "0123456789abcdef"; std::string result;
        for (auto b : digest) { result += hex[b >> 4]; result += hex[b & 15]; }
        return result;
    }
};
}
bool read_file(const std::wstring &path, std::uint64_t maximum, HANDLE stop,
               std::vector<std::uint8_t> *bytes, std::string *sha256) {
    if (path.size() < 3 || path[1] != L':' || (path[2] != L'\\' && path[2] != L'/')) return false;
    wchar_t drive[]{path[0],L':',L'\\',0};
    if (GetDriveTypeW(drive) != DRIVE_FIXED || !stop || WaitForSingleObject(stop,0) != WAIT_TIMEOUT) return false;
    Handle file(CreateFileW(path.c_str(),GENERIC_READ,FILE_SHARE_READ,nullptr,OPEN_EXISTING,
        FILE_FLAG_OVERLAPPED|FILE_FLAG_SEQUENTIAL_SCAN|FILE_FLAG_OPEN_REPARSE_POINT,nullptr));
    BY_HANDLE_FILE_INFORMATION info{}; LARGE_INTEGER length{};
    if (!file || !GetFileInformationByHandle(file.value,&info) || !GetFileSizeEx(file.value,&length) ||
        (info.dwFileAttributes & (FILE_ATTRIBUTE_DIRECTORY|FILE_ATTRIBUTE_REPARSE_POINT)) ||
        length.QuadPart <= 0 || std::uint64_t(length.QuadPart) > maximum) return false;
    Handle completed(CreateEventW(nullptr,TRUE,FALSE,nullptr));
    if (!completed) return false;
    if (bytes) { bytes->clear(); bytes->reserve(static_cast<std::size_t>(length.QuadPart)); }
    Hash hash; if (sha256 && !hash.value) return false;
    std::array<std::uint8_t,65536> chunk{};
    for (std::uint64_t offset = 0; offset < std::uint64_t(length.QuadPart);) {
        if (WaitForSingleObject(stop,0) != WAIT_TIMEOUT) return false;
        OVERLAPPED io{}; io.Offset = static_cast<DWORD>(offset); io.OffsetHigh = static_cast<DWORD>(offset >> 32); io.hEvent = completed.value;
        ResetEvent(completed.value);
        const auto want = static_cast<DWORD>(std::min<std::uint64_t>(chunk.size(), std::uint64_t(length.QuadPart)-offset));
        DWORD got = 0;
        if (!ReadFile(file.value,chunk.data(),want,nullptr,&io)) {
            if (GetLastError() != ERROR_IO_PENDING) return false;
            HANDLE events[]{stop,completed.value};
            if (WaitForMultipleObjects(2,events,FALSE,2000) != WAIT_OBJECT_0+1) {
                CancelIoEx(file.value,&io); GetOverlappedResult(file.value,&io,&got,TRUE); return false;
            }
        }
        if (!GetOverlappedResult(file.value,&io,&got,FALSE) || got != want) return false;
        if (bytes) bytes->insert(bytes->end(),chunk.begin(),chunk.begin()+got);
        if (sha256 && !hash.add(std::span(chunk.data(),got))) return false;
        offset += got;
    }
    if (sha256) { *sha256 = hash.finish(); if (sha256->empty()) return false; }
    return WaitForSingleObject(stop,0) == WAIT_TIMEOUT;
}
void RowBand::stage(std::uint8_t *destination,const std::uint8_t *source,std::uint32_t source_pitch) const noexcept {
    const auto pitch=upload_pitch(),bytes=(right-left)*4;
    source+=std::size_t(top)*source_pitch+left*4;
    if(bytes==source_pitch && bytes==pitch){
        std::memcpy(destination,source,std::size_t(bottom-top)*bytes);
        return;
    }
    for(std::uint32_t row=0;row<bottom-top;++row)
        std::memcpy(destination+std::size_t(row)*pitch,source+std::size_t(row)*source_pitch,bytes);
}
namespace {
// IEEE positive encodings are ordered. Check bits so denormals, signed zero
// and NaNs are handled identically even when the game enables DAZ/FTZ.
bool valid_depth(std::span<const std::uint8_t> bytes) noexcept {
    static_assert(std::endian::native==std::endian::little);
    if(bytes.size()%4)return false;
    std::size_t i=0;
#if defined(_M_X64) || defined(__SSE2__)
    const auto negative_zero=_mm_set1_epi32(INT32_MIN),one=_mm_set1_epi32(0x3f800000);
    for(;i+16<=bytes.size();i+=16){
        const auto bits=_mm_loadu_si128(reinterpret_cast<const __m128i *>(bytes.data()+i));
        const auto normalized=_mm_andnot_si128(_mm_cmpeq_epi32(bits,negative_zero),bits);
        // The sign bit rejects negatives. Signed comparison catches all
        // positive values above one, including infinity and NaNs.
        const auto invalid=_mm_or_si128(normalized,_mm_cmpgt_epi32(normalized,one));
        if(_mm_movemask_ps(_mm_castsi128_ps(invalid)))return false;
    }
#endif
    for(;i<bytes.size();i+=4){
        std::uint32_t bits;
        std::memcpy(&bits,bytes.data()+i,sizeof(bits));
        if(bits>0x3f800000u && bits!=0x80000000u)return false;
    }
    return true;
}
constexpr std::uint32_t step=8;
// Skip columns that we already know we will copy. Stop scanning a side
// as soon as its first changed chunk is found. Pitch is a multiple of 512.
RowBand trim_columns(const Frame &before,const Frame &after,std::uint32_t top,std::uint32_t bottom) noexcept {
    // Each rectangle starts at its reserved row's aligned staging offset.
    // Its horizontal extent only needs the 256-byte D3D12 row alignment.
    constexpr std::uint32_t chunk=64;
    const auto width=after.header.width;
    RowBand band{top,bottom,width,0};
    for(auto row=top;row<bottom && (band.left || band.right!=width);++row){
        const auto offset=std::size_t(row)*after.header.pitch;
        auto different=[&](std::uint32_t x){
            const auto at=offset+x*4;
            return std::memcmp(before.premultiplied.data()+at,after.premultiplied.data()+at,chunk*4)!=0;
        };
        for(std::uint32_t x=0;x<band.left;x+=chunk){
            if(!different(x))continue;
            band.left=x;
            if(!band.right)band.right=x+chunk;
            break;
        }
        if(!band.right)continue;
        for(auto end=width;end>band.right;end-=chunk){
            if(!different(end-chunk))continue;
            band.right=end;
            break;
        }
    }
    return band;
}
RowBand joined_band(RowBand a,RowBand b) noexcept {
    return {a.top,b.bottom,std::min(a.left,b.left),std::max(a.right,b.right)};
}
void append_band(RowUpdates &plan,RowBand next) noexcept {
    if(plan.count){
        auto &last=plan.bands[plan.count-1];
        if(next.top-last.bottom<=step){
            const auto joined=joined_band(last,next);
            // Avoid turning a narrow vertical stroke and a nearby wide strip
            // into one large upload. Keep the ordinary single-gap coalescing.
            if((last.left==next.left && last.right==next.right) ||
               joined.pixels()*8 <= (last.pixels()+next.pixels())*11){
                last=joined;
                return;
            }
        }
    }
    if(plan.count==plan.bands.size()){
        // Keep the eight-copy limit. Merge the neighbouring pair which
        // adds the fewest unchanged texels, including the incoming strip.
        // All rows come from this complete image, even across a gap.
        std::uint32_t extra=UINT32_MAX;
        std::size_t first=0;
        for(std::size_t i=0;i<plan.count;++i){
            const auto a=plan.bands[i],b=i+1<plan.count?plan.bands[i+1]:next;
            const auto cost=joined_band(a,b).pixels()-a.pixels()-b.pixels();
            if(cost<extra){first=i;extra=cost;}
        }
        if(first+1==plan.count){plan.bands[first]=joined_band(plan.bands[first],next);return;}
        plan.bands[first]=joined_band(plan.bands[first],plan.bands[first+1]);
        for(auto i=first+1;i+1<plan.count;++i)plan.bands[i]=plan.bands[i+1];
        --plan.count;
    }
    plan.bands[plan.count++]=next;
}
// Compare the exact post-validation GPU bytes, including transparent clears
// and depth. Run on the worker, outside the producer mutex. The consumer can
// always fall back to this frame's complete image if it missed the base.
RowUpdates changed_rows(const Frame &before,const Frame &after) noexcept {
    const auto &h=after.header;
    if(h.sequence!=before.header.sequence+1 || h.pitch%512!=0)return {};
    RowUpdates result;
    const auto rows=h.height*3;
    std::uint32_t minimum=0;
    for(std::uint32_t top=0;top<rows;top+=step){
        const auto bottom=std::min(top+step,rows);
        const auto at=std::size_t(top)*h.pitch;
        if(!std::memcmp(before.premultiplied.data()+at,after.premultiplied.data()+at,std::size_t(bottom-top)*h.pitch))continue;
        const auto band=trim_columns(before,after,top,bottom);
        minimum+=band.pixels();
        if(minimum*4>=rows*h.width*3)return {};
        append_band(result,band);
    }
    std::uint32_t copied=0;
    for(std::size_t i=0;i<result.count;++i)copied+=result.bands[i].pixels();
    if(copied*4>=rows*h.width*3)return {}; // Dense change: one ordinary upload.
    result.base=before.header.sequence;
    return result;
}
}
Channel::~Channel() { close(); }
void Channel::close() {
    previous_.reset();
    if (mapped_) { UnmapViewOfFile(mapped_); mapped_ = nullptr; }
    mapping_.reset(); mutex_.reset(); producer_.reset(); target_.reset(); opened_ = false;
}
bool Channel::open(const Identity &id) {
    if (!validator_.start(id,utc_ms(),steady_ms())) return false;
    producer_.reset(OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION|SYNCHRONIZE,FALSE,id.producer_pid));
    target_.reset(OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION|SYNCHRONIZE,FALSE,id.target_pid));
    if (!producer_ || !target_ || process_start(producer_.value) != id.producer_start ||
        process_start(target_.value) != id.target_start) {
        validator_.invalidate("process_identity"); close(); return false;
    }
    const auto suffix = std::wstring(id.run.begin(),id.run.end());
    mapping_.reset(OpenFileMappingW(FILE_MAP_READ,FALSE,(L"Local\\MineComeHud_"+suffix).c_str()));
    mutex_.reset(OpenMutexW(SYNCHRONIZE|MUTEX_MODIFY_STATE,FALSE,(L"Local\\MineComeHudLock_"+suffix).c_str()));
    if (!mapping_ || !mutex_) { validator_.invalidate("channel_missing"); close(); return false; }
    const auto size = mapping_for_schema(id.schema);
    mapped_ = static_cast<const std::uint8_t *>(MapViewOfFile(mapping_.value,FILE_MAP_READ,0,0,size));
    if (!mapped_) { validator_.invalidate("channel_mapping_size"); close(); return false; }
    opened_ = true; return true;
}
bool Channel::live() const { return opened_ && validator_.live(utc_ms(),steady_ms()); }
bool Channel::fresh() const { return opened_ && validator_.fresh(utc_ms(),steady_ms()); }
Poll Channel::poll(std::shared_ptr<const Frame> &next) {
    next.reset();
    auto fail = [&](std::string_view reason) { validator_.invalidate(reason); return Poll::failed; };
    if (!opened_) return fail("channel_not_open");
    if (!validator_.live(utc_ms(),steady_ms())) return fail("expired");
    if (WaitForSingleObject(producer_.value,0) != WAIT_TIMEOUT) return fail("producer_exited");
    if (WaitForSingleObject(target_.value,0) != WAIT_TIMEOUT) return fail("target_exited");
    if(scratch_.empty() && payload_bytes_){
        { std::scoped_lock lock(spare_->mutex); scratch_.swap(spare_->bytes); }
        scratch_.resize(payload_bytes_);
    }
    const DWORD wait = WaitForSingleObject(mutex_.value,5);
    if (wait == WAIT_TIMEOUT) return Poll::busy;
    if (wait == WAIT_ABANDONED) { ReleaseMutex(mutex_.value); return fail("mutex_abandoned"); }
    if (wait != WAIT_OBJECT_0) return fail("mutex_failed");
    // Copy and validate the small private header before trusting its payload
    // length. The mutex makes all three planes one coherent publication.
    // MCV2 folds row reversal and alpha clamping into this private copy.
    // AVX2 checks the same depth values it copies. The fallback depth check,
    // bounds and change detection stay outside the mutex.
    depth_check depth=depth_check::unchecked;
    std::array<std::uint8_t,header_bytes> snapshot;
    std::memcpy(snapshot.data(),mapped_,header_bytes);
    Header header;
    Result accepted;
    try {
        accepted = validator_.accept(snapshot,utc_ms(),steady_ms(),header);
        if (accepted == Result::frame) {
            payload_bytes_=header.bytes;
            scratch_.resize(payload_bytes_); // first frame establishes immutable dimensions
            if(header.bottom_up){
                if(!decode_bottom_up({mapped_+header_bytes,payload_bytes_},scratch_,depth)){
                    validator_.invalidate("bottom_up_payload");accepted=Result::invalid;
                }
            }else std::memcpy(scratch_.data(),mapped_+header_bytes,payload_bytes_);
        }
    } catch (...) { ReleaseMutex(mutex_.value); throw; }
    if (!ReleaseMutex(mutex_.value)) return fail("mutex_release_failed");
    switch (accepted) {
    case Result::waiting: return Poll::waiting;
    case Result::unchanged: return Poll::unchanged;
    case Result::closed: return Poll::closed;
    case Result::invalid: case Result::expired: return Poll::failed;
    case Result::frame: break;
    }
    auto frame = std::shared_ptr<Frame>(new Frame,[spare=spare_](Frame *retired){
        // Never make the render thread wait to recycle memory.
        { std::unique_lock lock(spare->mutex,std::try_to_lock);
          if(lock && spare->bytes.empty())retired->premultiplied.swap(spare->bytes); }
        delete retired;
    });
    frame->header = header; frame->observation = validator_.observed();
    frame->premultiplied.swap(scratch_);
    auto payload=std::span(frame->premultiplied);const auto plane=std::size_t(header.pitch)*header.height;
    if (!header.bottom_up && !minecome::hud::premultiply_rgba(payload.first(plane),header.width,header.height)) return fail("premultiply_failed");
    if (header.format == 2) {
        if (!header.bottom_up && !minecome::hud::premultiply_rgba(payload.subspan(plane,plane),header.width,header.height)) return fail("premultiply_failed");
        // Do not reinterpret depth as RGBA/alpha. Reject malformed depth rather
        // than letting NaN/Inf or out-of-range samples affect native visibility.
        if(depth==depth_check::invalid || (depth==depth_check::unchecked && !valid_depth(payload.subspan(plane*2))))
            return fail("depth_sample_invalid");
        frame->bounds=world_bounds(payload.subspan(plane,plane),header.width,header.height);
        // Validator pins format, dimensions and pitch for this channel.
        if(previous_)frame->changes=changed_rows(*previous_,*frame);
    }
    // A dead producer cannot gain an extra publication while conversion ran.
    if (WaitForSingleObject(producer_.value,0) != WAIT_TIMEOUT) return fail("producer_exited");
    if (!validator_.live(utc_ms(),steady_ms())) return fail("expired");
    if(header.format==2)previous_=frame;
    next = std::move(frame); return Poll::frame;
}
} // namespace minecome::hud::stream
