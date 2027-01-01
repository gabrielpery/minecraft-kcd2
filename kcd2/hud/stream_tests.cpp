#include "stream_channel.hpp"
#include "gameplay_portrait.hpp"
#include "worker_upload.hpp"
#include "stream_bottom_up.hpp"
#include "hud_contract.hpp"
#include <algorithm>
#include <array>
#include <bit>
#include <limits>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <random>
#include <sstream>
#include <stdexcept>
#include <thread>

namespace st=minecome::hud::stream;
namespace {
unsigned checks=0;
void check(bool value, const char *label) {
    ++checks; if (!value) throw std::runtime_error(label);
}
void put32(std::span<std::uint8_t> h, std::size_t at, std::uint32_t n) {
    for (unsigned i=0;i<4;++i) h[at+i]=static_cast<std::uint8_t>(n >> (i*8));
}
void put64(std::span<std::uint8_t> h, std::size_t at, std::uint64_t n) {
    for (unsigned i=0;i<8;++i) h[at+i]=static_cast<std::uint8_t>(n >> (i*8));
}
void putf(std::span<std::uint8_t> h,std::size_t at,float value) { put32(h,at,std::bit_cast<std::uint32_t>(value)); }
st::Identity identity() { return {"0123456789abcdef0123456789abcdef",17,19,100,200,120000}; }
std::array<std::uint8_t,st::header_bytes> header(const st::Identity &id, std::uint32_t state=1, std::uint32_t format=1) {
    std::array<std::uint8_t,st::header_bytes> h{};
    std::memcpy(h.data(),id.schema==3?"MCHUDS03":"MCHUDS01",8); put32(h,8,id.schema); put32(h,12,256); std::memcpy(h.data()+16,id.run.data(),32);
    put32(h,48,id.producer_pid); put32(h,52,id.target_pid); put64(h,56,id.producer_start); put64(h,64,id.target_start);
    put64(h,72,id.expires_utc_ms); put32(h,112,format); put32(h,116,state);
    if (state != 0) { put64(h,80,1); put64(h,88,100000); put32(h,96,2); put32(h,100,1); put32(h,104,8); put32(h,108,format==2?24:8); }
    if(state!=0&&format==2) {
        putf(h,136,120.f);putf(h,140,2040.f);putf(h,144,58.f);
        putf(h,152,1.f);putf(h,168,1.f);putf(h,172,1.265f);putf(h,176,.05f);putf(h,180,512.f);
    }
    return h;
}
std::string arm(const st::Identity &id) {
    return "[HudStream]\nSchema="+std::to_string(id.schema)+"\nRun="+id.run+"\nTargetPid="+std::to_string(id.target_pid)+
        "\nTargetStart="+std::to_string(id.target_start)+"\nProducerPid="+std::to_string(id.producer_pid)+
        "\nProducerStart="+std::to_string(id.producer_start)+"\nExpiresUtcMs="+std::to_string(id.expires_utc_ms)+"\n";
}
void portrait_tests(){
    using minecome::hud::PortraitSignals;
    using minecome::hud::PortraitChannel;
    PortraitSignals signals;
    auto run=identity().run;
    auto name=L"Local\\MineComePortraitV1_"+std::wstring(run.begin(),run.end());
    st::Handle file(CreateFileMappingW(INVALID_HANDLE_VALUE,nullptr,PAGE_READWRITE,0,128,name.c_str()));
    check(file&&GetLastError()!=ERROR_ALREADY_EXISTS,"fresh test portrait mapping");
    auto p=static_cast<LONG*>(MapViewOfFile(file.value,FILE_MAP_ALL_ACCESS,0,0,128));
    check(p!=nullptr,"mapped portrait test channel");
    p[0]=0x31504344;p[1]=2;p[2]=7;
    {
        PortraitChannel channel(signals);channel.open(run);
        check(!p[26],"foreign portrait identity rejected");
        constexpr unsigned char id[]={1,35,69,103,137,171,205,239,1,35,69,103,137,171,205,239};
        std::memcpy(p+28,id,16);
        channel.open(run);
        check(p[26]==1,"compatible portrait mapping claimed");
        st::Header h{};h.portrait=7;h.camera_utc_ms=1000;
        channel.update(true,200);
        check(!p[3]&&signals.accepts(h,1100)&&!signals.accepts(h,1201)&&!signals.accepts(h,979),"requires a matching fresh pose");
        signals.rendered(7,210);channel.update(true,217);
        check(p[3]==7,"renderer returned exact shot");
        channel.update(true,321);check(!p[3],"stalled renderer revokes visibility");
        p[1]=3;p[2]=9;channel.update(true,350);
        check(signals.wanted==7,"half-written announcement ignored");
        p[1]=4;channel.update(true,360);
        check(!signals.accepts(h,1100)&&!p[3],"new camera cut withdraws the first");
        signals.rendered(7,361);channel.update(true,364);check(!p[3],"stale submission ignored");
        signals.rendered(9,365);channel.update(true,370);check(p[3]==9,"second shot");
        channel.update(false,371);check(!p[3]&&!signals.wanted,"focus or hold lost");
    }
    check(!p[26]&&!p[3],"released portrait capability");
    UnmapViewOfFile(p);
}
void contract_tests() {
    const auto id=identity(); st::Identity parsed; std::string error;
    check(st::parse_arm(arm(id),19,200,100000,parsed,error),"valid arm");
    check(parsed.run == id.run && parsed.producer_start == 100,"parsed identity");
    const std::array<std::string,9> badarms{arm(id)+"Schema=1\n",arm(id)+"Other=1\n",arm(id)+"[HudStream]\n",
        "[wrong]\n"+arm(id),std::string(4097,'a'),std::string("\xef\xbb\xbf")+arm(id),arm(id)+"#comment\n",arm(id)+std::string(1,'\0'),"[HudStream]\nSchema=1\n"};
    for (const auto &bad : badarms) check(!st::parse_arm(bad,19,200,100000,parsed,error),"malformed arm rejected");
    check(!st::parse_arm(arm(id),18,200,100000,parsed,error),"wrong target rejected");
    check(!st::parse_arm(arm(id),19,201,100000,parsed,error),"wrong target start rejected");
    check(!st::parse_arm(arm(id),19,200,120000,parsed,error),"expired arm rejected");
    auto longid=id; longid.expires_utc_ms=280001;
    check(!st::parse_arm(arm(longid),19,200,100000,parsed,error),"long arm rejected");
    auto invalidtoken=id; invalidtoken.run[0]='G';
    check(!st::parse_arm(arm(invalidtoken),19,200,100000,parsed,error),"uppercase run rejected");
    auto overflow=arm(id); overflow.replace(overflow.find("TargetPid=19"),12,"TargetPid=4294967296");
    check(!st::parse_arm(overflow,19,200,100000,parsed,error),"pid overflow rejected");
    st::Validator valid; st::Header out;
    check(valid.start(id,100000,5000),"lease starts");
    check(!valid.start(id,100000,5000),"lease cannot restart");
    auto h=header(id,0);
    check(valid.accept(h,100000,5000,out) == st::Result::waiting,"waiting accepted");
    check(!valid.fresh(100000,5000),"waiting not fresh");
    h=header(id);
    check(valid.accept(h,100000,5000,out) == st::Result::frame,"first frame accepted");
    check(valid.fresh(100500,5500),"500ms still fresh");
    check(!valid.fresh(100501,5501),"501ms stale");
    check(valid.accept(h,100900,5900,out) == st::Result::unchanged,"duplicate skipped");
    check(!valid.fresh(100900,5900),"duplicate cannot refresh");
    put64(h,80,8); put64(h,88,100901);
    check(valid.accept(h,100901,5901,out) == st::Result::frame,"sequence skips accepted");
    check(valid.fresh(100901,5901),"new publication resumes");
    check(!st::uploaded_fresh(5000,5901),"new pub cannot refresh old GPU resident");
    check(!st::uploaded_fresh(5901,5000),"resident rejects reversed clock");
    put32(h,116,2); put64(h,88,1);
    check(valid.accept(h,110000,15000,out) == st::Result::closed,"closed ignores old capture age");
    check(!valid.fresh(110000,15000),"closed hides");
    put32(h,116,1);
    check(valid.accept(h,110000,15000,out) == st::Result::invalid,"closed terminal");
    for (const auto offset : {0u,8u,12u,16u,48u,52u,56u,64u,72u,128u,255u}) {
        auto bad=header(id); bad[offset]^=1;
        st::Validator v; v.start(id,100000,5000);
        check(v.accept(bad,100000,5000,out) == st::Result::invalid,"immutable malformed rejected");
        check(!v.fresh(100000,5000),"malformed hidden");
    }
    for (const auto pair : {std::pair{96u,0u},{96u,1921u},{100u,1081u},{104u,9u},{108u,9u},{112u,2u},{116u,3u},{120u,9u},{124u,2u}}) {
        auto bad=header(id); put32(bad,pair.first,pair.second);
        st::Validator v; v.start(id,100000,5000);
        check(v.accept(bad,100000,5000,out) == st::Result::invalid,"frame fields rejected");
    }
    for (const auto timestamp : {0ULL,98999ULL,100251ULL}) {
        auto bad=header(id); put64(bad,88,timestamp);
        st::Validator v; v.start(id,100000,5000);
        check(v.accept(bad,100000,5000,out) == st::Result::invalid,"capture age rejected");
    }
    for (const auto timestamp : {99000ULL,100250ULL}) {
        auto boundary=header(id); put64(boundary,88,timestamp);
        st::Validator v; v.start(id,100000,5000);
        check(v.accept(boundary,100000,5000,out) == st::Result::frame,"capture boundary accepted");
    }
    for (const auto offset : {80u,88u,96u,100u,104u,108u,120u,124u}) {
        auto bad=header(id,0); bad[offset]=1;
        st::Validator v; v.start(id,100000,5000);
        check(v.accept(bad,100000,5000,out) == st::Result::invalid,"waiting zeros required");
    }
    for (int kind=0;kind<5;++kind) {
        st::Validator v; v.start(id,100000,5000);
        auto previous=header(id); put64(previous,80,2);
        check(v.accept(previous,100000,5000,out) == st::Result::frame,"baseline valid");
        if (kind==0) put64(previous,80,1);
        if (kind==1) put64(previous,80,0);
        if (kind==2) { put32(previous,96,1); put32(previous,104,4); put32(previous,108,4); }
        if (kind==3) previous=header(id,0);
        if (kind==4) put64(previous,72,120001);
        check(v.accept(previous,100001,5001,out) == st::Result::invalid,"replay resize renewal or waiting rejected");
    }
    st::Validator monotonic; monotonic.start(id,100000,5000);
    check(!monotonic.live(90000,25000),"backward wallclock cannot extend lease");
    check(!monotonic.live(100000,4999),"backward monotonic rejected");
    st::Validator expiry; expiry.start(id,100000,5000);
    check(expiry.accept(header(id),120000,6000,out) == st::Result::expired,"UTC expiry enforced");
    st::Validator short_header; short_header.start(id,100000,5000);
    const std::array<std::uint8_t,10> tiny{};
    check(short_header.accept(tiny,100000,5000,out) == st::Result::invalid,"short header rejected");
}
void layered_contract_tests() {
    auto id=identity();id.schema=3;st::Header out;st::Identity parsed;std::string error;
    check(st::mapping_for_schema(1)==st::mapping_bytes&&st::mapping_for_schema(3)==st::header_bytes+3*st::pixel_capacity,"schema capacities stay separate");
    check(st::parse_arm(arm(id),19,200,100000,parsed,error,3),"gameplay arm accepted");
    st::Validator layered;check(layered.start(id,100000,5000),"layered lease starts");
    check(layered.accept(header(id,0,2),100000,5000,out)==st::Result::waiting&&out.format==2,"layered waiting accepted");
    auto h=header(id,1,2);
    check(layered.accept(h,100000,5000,out)==st::Result::frame&&out.bytes==24&&out.pitch==8&&out.height==1,"three planes retain logical dimensions");
    check(layered.accept(h,100501,5501,out)==st::Result::unchanged&&!layered.fresh(100501,5501),"layered replay cannot refresh");
    put32(h,116,2);put64(h,88,1);
    check(layered.accept(h,110000,15000,out)==st::Result::closed,"layered closed permits old capture");
    st::Validator empty;empty.start(id,100000,5000);h=header(id,0,2);put32(h,116,2);
    check(empty.accept(h,100000,5000,out)==st::Result::closed,"layered closes before first frame");
    for(const auto initial:{0u,1u}) {
        st::Validator changing;changing.start(id,100000,5000);
        check(changing.accept(header(id,initial,2),100000,5000,out)==(initial?st::Result::frame:st::Result::waiting),"layered baseline for immutable format");
        h=header(id);put64(h,80,2);
        check(changing.accept(h,100001,5001,out)==st::Result::invalid&&changing.reason()=="frame_format_changed","format cannot change after waiting or frame");
    }
    for(const auto pair:{std::pair{108u,8u},{108u,23u},{108u,25u},{108u,0xffffffffu},{112u,3u},{96u,1921u},{100u,1081u}}) {
        st::Validator bad;bad.start(id,100000,5000);h=header(id,1,2);put32(h,pair.first,pair.second);
        check(bad.accept(h,100000,5000,out)==st::Result::invalid,"layered malformed dimensions or format refused");
    }
    st::Validator largest;largest.start(id,100000,5000);h=header(id,1,2);
    put32(h,96,1920);put32(h,100,1080);put32(h,104,1920*4);put32(h,108,static_cast<std::uint32_t>(st::gameplay_pixel_capacity));
    check(largest.accept(h,100000,5000,out)==st::Result::frame,"largest bounded layered frame accepted");
    {
        auto packed=header(id,1,2);
        put32(packed,96,1280);put32(packed,100,720);put32(packed,104,5120);put32(packed,108,1280*720*12);
        put64(packed,128,99990);put32(packed,184,1);
        st::Validator valid;valid.start(id,100000,5000);st::Header decoded{};
        check(valid.accept(packed,100000,5000,decoded)==st::Result::frame&&decoded.surround,"validated surround camera frame");
        check(!decoded.orientation_echo&&!decoded.bottom_up,"legacy reader receives no orientation or raw extension");
        put32(packed,188,0x3156434d);
        st::Validator echo;echo.start(id,100000,5000);
        check(echo.accept(packed,100000,5000,decoded)==st::Result::frame&&decoded.orientation_echo&&!decoded.bottom_up,"MCV1 orientation receiver stays top down");
        auto adaptive=packed;put32(adaptive,192,0x3150434d);
        auto accepts=[&](const auto &data){
            st::Validator reader;reader.start(id,100000,5000);
            return reader.accept(data,100000,5000,decoded)==st::Result::frame;
        };
        auto shot=packed;put32(shot,184,0);put32(shot,188,0);put32(shot,124,0);
        put32(shot,192,0x3144434d);put32(shot,196,23);
        check(accepts(shot)&&decoded.portrait==23&&!decoded.orientation_echo,"dialogue frame marked independently");
        for(auto [offset,value]:{std::pair{196u,0u},{196u,10000001u},{124u,1u},{184u,1u},{188u,0x3156434du},{200u,1u}}){
            auto bad=shot;put32(bad,offset,value);
            check(!accepts(bad),"malformed or ambiguous dialogue frame");
        }
        auto raw=packed;put32(raw,188,0x3256434d);
        check(accepts(raw)&&decoded.orientation_echo&&decoded.bottom_up&&decoded.surround,"MCV2 opts in to raw surround and orientation");
        auto flatEcho=packed;put32(flatEcho,184,0);
        check(accepts(flatEcho)&&decoded.orientation_echo&&!decoded.bottom_up&&!decoded.surround,"MCV1 still accepts a single primary camera");
        for(const auto [at,value]:{std::pair{184u,0u},{184u,2u},{188u,0x3356434du},{192u,1u},{128u,0u},
                                   {128u,98999u},{128u,100051u},{152u,0u},{172u,0u},{136u,0x7fc00000u},
                                   {96u,1279u},{100u,719u},{104u,5124u},{108u,1280u*720u*8u},{112u,1u},{252u,1u}}){
            auto bad=raw;put32(bad,at,value);
            check(!accepts(bad),"MCV2 rejects malformed extension, camera or dimensions");
        }
        for(auto state:{0u,1u}){
            auto bad=header(id,state,state==0?2:1);put32(bad,188,st::bottom_up_marker);
            st::Validator reader;reader.start(id,100000,5000);
            check(reader.accept(bad,100000,5000,decoded)==st::Result::invalid,"MCV2 refused on waiting or flat stream");
        }
        auto legacy=identity();auto lab=header(legacy);
        put32(lab,188,st::bottom_up_marker);
        st::Validator bounded;bounded.start(legacy,100000,5000);
        check(bounded.accept(lab,100000,5000,decoded)==st::Result::invalid,"MCV2 refused on schema 1");
        check(accepts(adaptive)&&decoded.panels==32768,"empty panel list uses full main view");
        put32(adaptive,196,3|(256<<16));put32(adaptive,200,128|(768<<16));put32(adaptive,204,1024);
        check(accepts(adaptive)&&decoded.panels==32771&&decoded.crops[0][0]==.25f&&decoded.crops[0][3]==.875f,"off axis panel bounds");
        raw=adaptive;put32(raw,188,st::bottom_up_marker);
        check(accepts(raw)&&decoded.bottom_up&&decoded.panels==32771&&decoded.crops[0][3]==.875f,"MCV2 retains adaptive crops");
        put32(raw,246,1);check(!accepts(raw),"MCV2 retains reserved field checks");
        for(const auto [at,value]:{std::pair{184u,0u},{196u,6u},{200u,128u},{204u,1025u},{246u,1u}}){
            auto bad=adaptive;put32(bad,at,value);check(!accepts(bad),"invalid adaptive panel rejected");
        }
        std::copy_n(adaptive.begin()+196,10,adaptive.begin()+206);
        check(!accepts(adaptive),"overlapping panel coverage rejected");
        for(const auto [at,value]:{std::pair{184u,2u},{188u,1u},{192u,1u},{96u,640u},{100u,1080u},{128u,0u}}){
            auto invalid=packed;put32(invalid,at,value);
            st::Validator refused;refused.start(id,100000,5000);
            check(refused.accept(invalid,100000,5000,decoded)==st::Result::invalid,"invalid surround field, size or camera refused");
        }
    }
    check(out.camera_position[0]==120.f&&out.camera_direction[1]==1.f&&out.camera_up[2]==1.f&&out.near_plane==.05f&&out.far_plane==512.f,"layered camera and lens decoded");
    for(const auto pair:{std::pair{136u,std::numeric_limits<float>::quiet_NaN()},{148u,1.f},{160u,2.f},{168u,0.f},{172u,0.f},{176u,0.f},{180u,.01f}}) {
        st::Validator bad;bad.start(id,100000,5000);h=header(id,1,2);putf(h,pair.first,pair.second);
        check(bad.accept(h,100000,5000,out)==st::Result::invalid&&bad.reason()=="frame_camera","malformed camera basis/lens refused");
    }
    for(const auto stamp:{98999ULL,100051ULL}) {
        st::Validator old;old.start(id,100000,5000);h=header(id,1,2);put64(h,128,stamp);
        check(old.accept(h,100000,5000,out)==st::Result::invalid&&old.reason()=="frame_camera_age","stale or future camera refused");
    }
    for(const auto stamp:{0ULL,99000ULL,100050ULL}) {
        st::Validator boundary;boundary.start(id,100000,5000);h=header(id,1,2);put64(h,128,stamp);
        check(boundary.accept(h,100000,5000,out)==st::Result::frame,"fixture camera or boundary age accepted");
    }
    h=header(id,1,2);std::fill(h.begin()+128,h.begin()+176,std::uint8_t{0});
    st::Validator overlay_only;overlay_only.start(id,100000,5000);
    check(overlay_only.accept(h,100000,5000,out)==st::Result::frame&&out.vertical_fov==0.f,"overlay-only camera sentinel accepted");
    for(const auto field:{128u,136u,176u}) {
        auto bad=h;if(field==128)put64(bad,field,100000);else putf(bad,field,field==176?0.f:1.f);
        st::Validator partial;partial.start(id,100000,5000);
        check(partial.accept(bad,100000,5000,out)==st::Result::invalid&&partial.reason()=="frame_camera","partial or timestamped empty camera refused");
    }
    st::Validator reserved;reserved.start(id,100000,5000);h=header(id,1,2);h[192]=1;
    check(reserved.accept(h,100000,5000,out)==st::Result::invalid&&reserved.reason()=="header_reserved","remaining layered extension reserved");
    st::Validator flat;flat.start(id,100000,5000);
    check(flat.accept(header(id),100000,5000,out)==st::Result::frame&&out.format==1&&out.bytes==8,"flat gameplay format preserved");
    auto lab=identity();st::Validator forbidden;forbidden.start(lab,100000,5000);
    check(forbidden.accept(header(lab,0,2),100000,5000,out)==st::Result::invalid,"lab waiting cannot select layered format");
}
struct Fixture {
    st::Identity id;
    st::Handle mapping,mutex;
    std::uint8_t *data=nullptr;
    explicit Fixture(unsigned serial, std::size_t size=0, std::uint32_t schema=1) {
        std::ostringstream run; run << std::hex; run.width(16); run.fill('0'); run << GetCurrentProcessId();
        run.width(16); run << (st::steady_ms()+serial);
        id={run.str(),GetCurrentProcessId(),GetCurrentProcessId(),st::process_start(),st::process_start(),st::utc_ms()+15000};
        id.schema=schema;if(!size)size=st::mapping_for_schema(schema);
        const std::wstring suffix(id.run.begin(),id.run.end());
        mapping.reset(CreateFileMappingW(INVALID_HANDLE_VALUE,nullptr,PAGE_READWRITE,0,static_cast<DWORD>(size),(L"Local\\MineComeHud_"+suffix).c_str()));
        check(mapping && GetLastError() != ERROR_ALREADY_EXISTS,"new fixture mapping");
        mutex.reset(CreateMutexW(nullptr,FALSE,(L"Local\\MineComeHudLock_"+suffix).c_str()));
        check(mutex && GetLastError() != ERROR_ALREADY_EXISTS,"new fixture mutex");
        data=static_cast<std::uint8_t *>(MapViewOfFile(mapping.value,FILE_MAP_WRITE,0,0,size));
        check(data != nullptr,"fixture mapped");
    }
    ~Fixture() { if (data) UnmapViewOfFile(data); }
    void write(std::uint64_t seq, std::uint32_t state=1, std::uint32_t format=1, float depth=.25f) {
        auto h=header(id,state,format); put64(h,80,seq); put64(h,88,st::utc_ms());
        check(WaitForSingleObject(mutex.value,5) == WAIT_OBJECT_0,"fixture mutex acquired");
        std::memcpy(data,h.data(),h.size());
        const std::array<std::uint8_t,8> pixels{200,100,50,128,99,80,33,0}; std::memcpy(data+256,pixels.data(),pixels.size());
        if(format==2) {
            const std::array<std::uint8_t,8> world{100,200,50,64,19,23,29,255};std::memcpy(data+264,world.data(),world.size());
            put32(std::span(data+272,8),0,std::bit_cast<std::uint32_t>(depth));put32(std::span(data+272,8),4,std::bit_cast<std::uint32_t>(1.f));
        }
        check(ReleaseMutex(mutex.value) != FALSE,"fixture mutex released");
    }
};
void channel_tests(const std::wstring &self) {
    Fixture fixture(1); fixture.write(1);
    st::Channel channel; check(channel.open(fixture.id),"channel opens existing objects");
    std::shared_ptr<const st::Frame> frame;
    check(channel.poll(frame) == st::Poll::frame,"coherent shared frame accepted");
    check(frame && frame->premultiplied[0] == 100 && frame->premultiplied[1] == 50 &&
        frame->premultiplied[3] == 128 && frame->premultiplied[4] == 0,"worker premultiplies exactly once");
    check(channel.poll(frame) == st::Poll::unchanged && !frame,"same sequence skipped");
    std::thread holder([&] {
        WaitForSingleObject(fixture.mutex.value,INFINITE); Sleep(80); ReleaseMutex(fixture.mutex.value);
    });
    Sleep(10); const auto began=st::steady_ms();
    check(channel.poll(frame) == st::Poll::busy,"busy mutex skipped");
    check(st::steady_ms()-began < 60,"mutex wait bounded"); holder.join();
    fixture.write(2); check(channel.poll(frame) == st::Poll::frame,"new frame after contention");
    fixture.write(2,2); check(channel.poll(frame) == st::Poll::closed,"closed delivered");
    check(!channel.fresh(),"closed channel hidden");
    check(!channel.open(fixture.id),"same channel cannot reopen");
    Fixture wrong(2); wrong.write(1); auto wrongid=wrong.id; ++wrongid.producer_start;
    st::Channel mismatched; check(!mismatched.open(wrongid) && mismatched.reason() == "process_identity","PID reuse identity rejected");
    Fixture small(3,256); st::Channel shortmap;
    check(!shortmap.open(small.id) && shortmap.reason() == "channel_mapping_size","short mapping refused");
    Fixture abandoned(4); abandoned.write(1);
    std::thread quitter([&] { WaitForSingleObject(abandoned.mutex.value,INFINITE); }); quitter.join();
    st::Channel orphan; check(orphan.open(abandoned.id),"abandoned fixture opens");
    check(orphan.poll(frame) == st::Poll::failed && orphan.reason() == "mutex_abandoned","abandonment terminal");
    Fixture changed(5); changed.write(1); st::Channel tampered;
    check(tampered.open(changed.id),"tamper fixture opens");
    check(tampered.poll(frame) == st::Poll::frame,"tamper baseline frame");
    WaitForSingleObject(changed.mutex.value,5); changed.data[16]^=1; ReleaseMutex(changed.mutex.value);
    check(tampered.poll(frame) == st::Poll::failed && !tampered.fresh(),"tampered identity hides immediately");
    Fixture dead(6);
    std::wstring command=L"\""+self+L"\" --child";
    STARTUPINFOW startup{}; startup.cb=sizeof(startup); PROCESS_INFORMATION process{};
    check(CreateProcessW(self.c_str(),command.data(),nullptr,nullptr,FALSE,CREATE_NO_WINDOW,nullptr,nullptr,&startup,&process) != FALSE,"original non-game child started");
    st::Handle child(process.hProcess), thread(process.hThread);
    dead.id.producer_pid=process.dwProcessId; dead.id.producer_start=st::process_start(child.value); dead.write(1);
    st::Channel mortality; check(mortality.open(dead.id),"live child identity opens");
    check(mortality.poll(frame) == st::Poll::frame,"live child frame received");
    check(WaitForSingleObject(child.value,3000) == WAIT_OBJECT_0,"child exits naturally");
    check(mortality.poll(frame) == st::Poll::failed && mortality.reason() == "producer_exited" && !mortality.fresh(),"producer death hides without new frame");
    auto absent=fixture.id; absent.run[0]=absent.run[0]=='a'?'b':'a'; st::Channel missing;
    check(!missing.open(absent) && missing.reason() == "channel_missing","no creation or reconnect on missing producer");
}
void sparse_upload_tests(){
    Fixture fixture(301,0,3);st::Channel channel;
    check(channel.open(fixture.id),"sparse channel opens");
    std::shared_ptr<const st::Frame> frame;
    constexpr std::uint32_t w=128,h=73,pitch=w*4,rows=h*3;
    std::vector<std::uint8_t> pixels(rows*pitch);
    auto publish=[&](unsigned seq){
        auto bytes=header(fixture.id,1,2);
        put64(bytes,80,seq);put64(bytes,88,st::utc_ms());
        put32(bytes,96,w);put32(bytes,100,h);put32(bytes,104,pitch);put32(bytes,108,rows*pitch);
        check(WaitForSingleObject(fixture.mutex.value,5)==WAIT_OBJECT_0,"sparse fixture lock");
        std::memcpy(fixture.data,bytes.data(),bytes.size());
        std::memcpy(fixture.data+bytes.size(),pixels.data(),pixels.size());
        check(ReleaseMutex(fixture.mutex.value)!=FALSE,"sparse fixture unlock");
        check(channel.poll(frame)==st::Poll::frame,"sparse fixture poll");
    };
    publish(1);check(!frame->changes.applies(0),"initial frame needs a full copy");
    auto texture=frame->premultiplied;
    auto apply=[&](unsigned resident){
        auto &changes=frame->changes;
        check(changes.applies(resident)&&!changes.applies(0)&&!changes.applies(resident-1),"exact resident sequence only");
        for(std::size_t i=0;i<changes.count;++i){
            const auto &band=changes.bands[i];
            check(band.bottom<=rows&&band.top<band.bottom&&band.top*pitch%512==0&&band.left<band.right&&band.right<=w&&
                  band.left%64==0&&band.right%64==0,"aligned and bounded footprint");
            for(auto y=band.top;y<band.bottom;++y){
                const auto at=y*pitch+band.left*4;
                std::copy_n(frame->premultiplied.begin()+at,(band.right-band.left)*4,texture.begin()+at);
            }
        }
        check(texture==frame->premultiplied,"sparse reconstruction matches every byte");
    };
    publish(2);apply(1);check(frame->changes.count==0,"identical payload needs no commands");
    pixels[3]=pixels[16*pitch+3]=pixels[95*pitch+3]=255;
    putf(pixels,pixels.size()-4,.875f);
    publish(3);apply(2);
    check(frame->changes.count==3&&frame->changes.bands[0].bottom==24&&frame->changes.bands[2].bottom==rows,"nearby bands coalesced, last depth row copied");
    std::fill(pixels.begin(),pixels.end(),std::uint8_t{0});publish(4);apply(3);
    check(texture==pixels,"disappeared pixels cleared");
    publish(6);check(frame->changes.base==0,"missed producer sequence needs a full copy");
    for(unsigned row=0;row<rows;row+=24)pixels[row*pitch+3]=0x3f;
    publish(7);apply(6);
    check(frame->changes.count==8,"fragmented updates merged into eight copy commands");
    std::fill(pixels.begin(),pixels.end(),std::uint8_t{0x3f});publish(8);
    check(frame->changes.base==0,"dense updates use full copy");
}
void rectangle_upload_tests(std::uint32_t width){
    Fixture fixture(500+width,0,3);st::Channel channel;
    check(channel.open(fixture.id),"rectangle channel opens");
    std::shared_ptr<const st::Frame> frame;
    constexpr std::uint32_t height=73,rows=height*3;
    const auto pitch=width*4,staging_pitch=(pitch+255u)&~255u;
    std::vector<std::uint8_t> pixels(pitch*rows),texture(pitch*rows,0xcc),upload(staging_pitch*rows);
    unsigned seq=0,resident=0;
    auto publish=[&](unsigned advance=1,bool skip_upload=false){
        auto bytes=header(fixture.id,1,2);seq+=advance;
        put64(bytes,80,seq);put64(bytes,88,st::utc_ms());
        put32(bytes,96,width);put32(bytes,100,height);put32(bytes,104,pitch);put32(bytes,108,pitch*rows);
        check(WaitForSingleObject(fixture.mutex.value,5)==WAIT_OBJECT_0,"rectangle fixture lock");
        std::memcpy(fixture.data,bytes.data(),bytes.size());
        std::memcpy(fixture.data+bytes.size(),pixels.data(),pixels.size());
        check(ReleaseMutex(fixture.mutex.value)!=FALSE,"rectangle fixture unlock");
        check(channel.poll(frame)==st::Poll::frame,"rectangle publication received");
        if(skip_upload)return;
        const auto &changes=frame->changes;
        const bool partial=changes.applies(resident);
        check(!partial || (resident+1==seq && pitch%512==0),"missing sequences and unaligned pitches require full upload");
        const st::RowBand full{0,rows,0,width};
        std::span<const st::RowBand> plan(&full,1);
        if(partial)plan=std::span(changes.bands).first(changes.count);
        check(plan.size()<=8,"copy count bounded");
        std::fill(upload.begin(),upload.end(),std::uint8_t{0xcd});
        std::uint32_t end=0;
        for(auto band:plan){
            const auto at=band.top*staging_pitch;
            check(band.top>=end&&band.top<band.bottom&&band.bottom<=rows&&band.left<band.right&&band.right<=width,"ordered bounded rectangles");
            check(at%512==0&&band.upload_pitch()%256==0&&band.upload_pitch()<=staging_pitch,"valid D3D12 placed footprint");
            band.stage(upload.data()+at,frame->premultiplied.data(),pitch);
            end=band.bottom;
        }
        // Simulate the GPU reading the packed footprints after all staging writes.
        for(auto band:plan){
            const auto at=band.top*staging_pitch;
            for(auto row=band.top;row<band.bottom;++row)
                std::memcpy(texture.data()+row*pitch+band.left*4,upload.data()+at+(row-band.top)*band.upload_pitch(),(band.right-band.left)*4);
        }
        check(texture==frame->premultiplied,"all overlay, world and raw depth bytes reconstruct exactly");
        resident=seq;
    };
    publish();
    pixels[129*4+3]=255;
    pixels[height*pitch+pitch-1]=255;
    putf(pixels,pixels.size()-4,1.f);
    publish();
    if(pitch%512==0){
        const auto &plan=frame->changes;
        check(plan.applies(1)&&plan.count==3&&plan.bands[0].left==128&&plan.bands[0].right==192&&
              plan.bands[2].left==width-64&&plan.bands[2].right==width&&plan.bands[2].bottom==rows,"trimmed interior and rightmost tail");
    }
    std::fill(pixels.begin(),pixels.end(),std::uint8_t{0});publish();
    check(texture==pixels,"partial transparent and depth clears");
    // Nine alternating columns in one vertical group exceed the split budget.
    for(unsigned i=0;i<9;++i)pixels[i*8*pitch+(i%2?3:pitch-1)]=255;
    publish();
    if(pitch%512==0){
        unsigned copied=0;
        for(auto band:std::span(frame->changes.bands).first(frame->changes.count))copied+=band.pixels();
        check(frame->changes.base!=0&&frame->changes.count==8&&copied==16*width+7*8*64,
              "ninth strip widens only the cheapest pair");
    }
    pixels[7]=255;publish(1,true);
    publish();
    if(pitch%512==0)check(frame->changes.count==0&&frame->changes.base==seq-1,"missed upload cannot use metadata-only delta");
    publish(2);check(frame->changes.base==0,"missed publication disables rectangles");
    std::mt19937 rng(43071+width);
    for(unsigned trial=0;trial<96;++trial){
        if(trial%13==0)std::fill(pixels.begin(),pixels.end(),std::uint8_t{0});
        for(unsigned i=0;i<trial%18;++i){
            const auto row=rng()%rows,x=rng()%width;
            const auto at=row*pitch+x*4;
            if(row>=height*2)putf(pixels,at,float(rng()%1025)/1024.f);
            else put32(pixels,at,rng());
        }
        publish(trial%19?1:2,trial%17==5);
    }
}
void bottom_up_tests(){
    constexpr unsigned width=1280,height=720,pitch=width*4,plane=pitch*height,bytes=3*plane;
    // Independent reference for HudLayerPixels.straightTopLeft, followed by
    // the original native conversion. In each RGBA plane every channel sees
    // every possible alpha/value pair, including overbright and hidden RGB.
    std::vector<std::uint8_t> storage(bytes+1),straight(bytes);
    auto raw=std::span(storage).subspan(1);
    for(unsigned i=0;i<width*height;++i){
        const auto from=i*4,to=(height-1-i/width)*pitch+(i%width)*4;
        for(unsigned p:{0u,plane}){
            const auto a=(i>>8)&255,r=(i+(p?31:0))&255;
            const unsigned channels[]={r,255-r,(r*73+a)&255};
            for(unsigned c=0;c<3;++c){
                const unsigned value=channels[c];
                raw[p+from+c]=static_cast<std::uint8_t>(value);
                straight[p+to+c]=static_cast<std::uint8_t>(a?std::min(255u,(value*255+a/2)/a):0);
            }
            raw[p+from+3]=straight[p+to+3]=static_cast<std::uint8_t>(a);
        }
        constexpr unsigned endpoints[]={0,0x80000000u,1u,0x3f7fffffu,0x3f800000u};
        const auto depth=i<5?endpoints[i]:(i*2654435761u)%0x3f800001u;
        put32(raw,2*plane+from,depth);put32(straight,2*plane+to,depth);
    }
    auto expected=straight;
    for(unsigned p:{0u,plane})check(minecome::hud::premultiply_rgba(std::span(expected).subspan(p,plane),width,height),"legacy reference conversion");
    {
        std::vector<std::uint8_t> output(bytes+3,0x77);
        auto decoded=std::span(output).subspan(3);
        st::depth_check depth=st::depth_check::valid;
        check(st::decode_bottom_up(raw,decoded,depth,false)&&depth==st::depth_check::unchecked&&
              output[2]==0x77&&std::equal(decoded.begin(),decoded.end(),expected.begin()),
              "baseline path matches every channel/alpha pair and exact depth");
        std::fill(decoded.begin(),decoded.end(),std::uint8_t{0x77});
        check(!st::decode_bottom_up(raw.first(bytes-1),decoded,depth)&&!st::decode_bottom_up(raw,decoded.first(bytes-1),depth)&&
              !st::decode_bottom_up(raw,raw,depth)&&!st::decode_bottom_up(raw,std::span(storage).first(bytes),depth),"incorrect or overlapping raw buffers rejected");
        check(st::decode_bottom_up(raw,decoded,depth)&&depth!=st::depth_check::invalid&&
              output[2]==0x77&&std::equal(decoded.begin(),decoded.end(),expected.begin()),
              "unaligned MCV2 snapshot matches all original colour and depth bytes");
        if(depth==st::depth_check::valid){
            const unsigned cases[]={0u,0x80000000u,1u,0x3f7fffffu,0x3f800000u,0x3f800001u,
                0x80000001u,0xff800000u,0x7f800000u,0x7f800001u,0xffffffffu};
            for(unsigned lane=0;lane<32;++lane){
                const auto offset=lane<16 ? 2*plane+lane*4 : bytes-128+lane*4;
                std::uint32_t old;
                std::memcpy(&old,raw.data()+offset,4);
                for(auto bits:cases){
                    put32(raw,offset,bits);
                    const auto result=bits<=0x3f800000u||bits==0x80000000u ? st::depth_check::valid : st::depth_check::invalid;
                    check(st::decode_bottom_up(raw,decoded,depth)&&depth==result,"first and last depth vectors checked in every lane");
                }
                put32(raw,offset,old);
            }
        }
    }
    Fixture fixture(1700,0,3);st::Channel channel;
    check(channel.open(fixture.id),"MCV2 channel opens");
    std::shared_ptr<const st::Frame> frame;
    auto publish=[&](st::Channel &receiver,unsigned sequence,unsigned marker,std::span<const std::uint8_t> payload,unsigned state=1){
        auto h=header(fixture.id,state,2);const auto now=st::utc_ms();
        put64(h,80,sequence);put64(h,88,now);put64(h,128,now);
        put32(h,96,width);put32(h,100,height);put32(h,104,pitch);put32(h,108,bytes);put32(h,184,1);put32(h,188,marker);
        check(WaitForSingleObject(fixture.mutex.value,5)==WAIT_OBJECT_0,"MCV2 fixture locked");
        std::memcpy(fixture.data,h.data(),h.size());
        std::memcpy(fixture.data+h.size(),payload.data(),payload.size());
        check(ReleaseMutex(fixture.mutex.value)!=FALSE,"MCV2 fixture unlocked");
        return receiver.poll(frame);
    };
    check(publish(channel,1,0x3156434d,straight)==st::Poll::frame&&!frame->header.bottom_up&&frame->premultiplied==expected,"MCV1 full reference image");
    auto prior=frame;
    check(publish(channel,2,st::bottom_up_marker,raw)==st::Poll::frame&&frame->header.bottom_up&&frame->header.orientation_echo&&
          frame->premultiplied==expected&&frame->bounds.top==prior->bounds.top&&frame->bounds.bottom==prior->bounds.bottom&&
          frame->changes.applies(1)&&frame->changes.count==0,"MCV2 and MCV1 have identical pixels, bounds and changes");
    check(publish(channel,3,0,straight)==st::Poll::frame&&!frame->header.bottom_up&&frame->premultiplied==expected,"raw mode never leaks into unmarked publication");
    putf(raw,bytes-4,.5f);
    check(publish(channel,4,st::bottom_up_marker,raw)==st::Poll::frame&&frame->changes.applies(3)&&frame->changes.count==1&&
          frame->changes.bands[0].top==2*height&&frame->changes.bands[0].right==width,"MCV2 depth-only change uses top-down GPU coordinates");
    check(publish(channel,4,st::bottom_up_marker,raw,2)==st::Poll::closed&&!frame&&!channel.fresh(),"MCV2 terminal camera header closes the channel");

    // The row copy must not clamp invalid depth to a valid value.
    put32(raw,bytes-4,0x7fc00123u);
    st::depth_check result{};
    check(st::decode_bottom_up(raw,expected,result)&&result!=st::depth_check::valid&&
          std::memcmp(raw.data()+bytes-4,expected.data()+2*plane+pitch-4,4)==0,"NaN payload copied bit-exactly");
    for(auto bits:{0x7fc00123u,0x7f800000u,0x80000001u,0x3f800001u}){
        put32(raw,bytes-4,bits);
        st::Channel invalid;
        check(invalid.open(fixture.id),"invalid depth receiver opens");
        check(publish(invalid,5,st::bottom_up_marker,raw)==st::Poll::failed&&!frame&&invalid.reason()=="depth_sample_invalid",
              "MCV2 malformed depth still rejected after snapshot");
    }
}
void depth_lane_tests() {
    constexpr unsigned count=9,pitch=count*4;
    const std::array<std::uint32_t,count> valid{0u,0x80000000u,1u,0x3f800000u,0x3f7fffffu,1u,0u,0x80000000u,1u};
    const std::array<std::uint32_t,count> invalid{0x80000001u,0x3f800001u,0x7f800000u,0xff800000u,0x7f800001u,0xffc00000u,0x80000001u,0x3f800001u,0x80000001u};
    for(unsigned lane=0;lane<=count;++lane) {
        // Construct a private frame before opening the consumer. Two SIMD
        // groups followed by one scalar, with the depth plane unaligned.
        Fixture fixture(401+lane,0,3);
        auto bytes=header(fixture.id,1,2);
        put64(bytes,88,st::utc_ms());put32(bytes,96,count);put32(bytes,104,pitch);put32(bytes,108,pitch*3);
        std::memcpy(fixture.data,bytes.data(),bytes.size());
        auto depth=std::span(fixture.data+bytes.size()+2*pitch,pitch);
        for(unsigned i=0;i<count;++i)put32(depth,i*4,i==lane?invalid[i]:valid[i]);
        st::Channel channel;std::shared_ptr<const st::Frame> frame;
        check(channel.open(fixture.id),"depth lane fixture opens");
        if(lane<count)check(channel.poll(frame)==st::Poll::failed&&!frame&&channel.reason()=="depth_sample_invalid","all depth lanes reject invalid bits");
        else check(channel.poll(frame)==st::Poll::frame&&frame&&std::equal(depth.begin(),depth.end(),frame->premultiplied.begin()+2*pitch),"signed zero, positive subnormal and endpoints preserved");
    }
}
void layered_channel_tests() {
    depth_lane_tests();
    bottom_up_tests();
    sparse_upload_tests();
    for(auto width:{139u,1280u,1920u})rectangle_upload_tests(width);
    Fixture layered(101,0,3);layered.write(1,1,2);st::Channel channel;
    check(channel.open(layered.id),"layered shared mapping opens");std::shared_ptr<const st::Frame> frame;
    check(channel.poll(frame)==st::Poll::frame&&frame&&frame->header.format==2&&frame->premultiplied.size()==24,"layered coherent publication received");
    check(frame->premultiplied[0]==100&&frame->premultiplied[1]==50&&frame->premultiplied[3]==128&&frame->premultiplied[4]==0,"overlay premultiplied independently");
    check(frame->premultiplied[8]==25&&frame->premultiplied[9]==50&&frame->premultiplied[11]==64&&frame->premultiplied[12]==19,"world premultiplied independently");
    const std::array<std::uint8_t,8> expected{0,0,128,62,0,0,128,63};
    check(std::equal(expected.begin(),expected.end(),frame->premultiplied.begin()+16),"depth bytes preserved without alpha conversion");
    auto retained=frame;
    for(unsigned i=2;i<=8;++i){
        layered.write(i,1,2,float(i)/16);
        check(channel.poll(frame)==st::Poll::frame&&frame->header.sequence==i,"layered replacement available");
        float depth;std::memcpy(&depth,frame->premultiplied.data()+16,sizeof(depth));
        check(depth==float(i)/16 && std::equal(expected.begin(),expected.end(),retained->premultiplied.begin()+16),
            "retained and current frame depths are independent when storage is recycled");
    }
    layered.write(8,2,2);check(channel.poll(frame)==st::Poll::closed&&!channel.fresh(),"layered normal closure");
    Fixture flat(102,0,3);flat.write(1);st::Channel flatChannel;
    check(flatChannel.open(flat.id)&&flatChannel.poll(frame)==st::Poll::frame&&frame->premultiplied.size()==8,"flat gameplay uses larger mapping without extra planes");
    Fixture tooSmall(103,st::mapping_bytes,3);st::Channel truncated;
    check(!truncated.open(tooSmall.id)&&truncated.reason()=="channel_mapping_size","gameplay rejects truncated mapping before payload reads");
    Fixture changed(104,0,3);changed.write(1,1,2);st::Channel immutable;
    check(immutable.open(changed.id)&&immutable.poll(frame)==st::Poll::frame,"layered change baseline");
    changed.write(2);check(immutable.poll(frame)==st::Poll::failed&&!immutable.fresh()&&immutable.reason()=="frame_format_changed","layered transport cannot silently downgrade");
    unsigned serial=110;
    for(float depth:{-.01f,1.01f,std::numeric_limits<float>::infinity(),std::numeric_limits<float>::quiet_NaN()}) {
        Fixture invalid(serial++,0,3);invalid.write(1,1,2,depth);st::Channel bad;
        check(bad.open(invalid.id),"invalid depth fixture opens");
        check(bad.poll(frame)==st::Poll::failed&&!frame&&!bad.fresh()&&bad.reason()=="depth_sample_invalid","nonfinite or out-of-range depth rejected");
    }
    Fixture oversize(120,0,3);oversize.write(1,1,2);
    WaitForSingleObject(oversize.mutex.value,5);put32(std::span(oversize.data,256),108,0xffffffffu);ReleaseMutex(oversize.mutex.value);
    st::Channel bounded;check(bounded.open(oversize.id),"oversize fixture opens");
    check(bounded.poll(frame)==st::Poll::failed&&bounded.reason()=="frame_dimensions","oversized layered byte count rejected before copy");
}
}
// Replay the pixel planes alone with a local fixture identity. These are
// separated views, so the byte counts measure large changes, not live FPS.
static void worker_upload_tests(){
    st::WorkerUpload pool;
    pool.width=128;pool.height=3;pool.pitch=512;
    std::vector<std::uint8_t> a(9*512),b(9*512);
    pool.slots[0].mapped=a.data();pool.slots[1].mapped=b.data();
    st::Frame frame{};
    frame.header.width=128;frame.header.height=3;frame.header.pitch=512;frame.header.format=2;
    frame.header.sequence=1;
    frame.premultiplied.assign(a.size(),23);
    check(pool.prepare(frame)&&a==frame.premultiplied,"full worker copy");
    check(!pool.claim(0,2,0)&&pool.claim(0,1,0),"match full frame");
    frame.header.sequence=2;frame.changes.base=1;
    check(!pool.prepare(frame),"metadata uses no upload");
    frame.changes.count=1;frame.changes.bands[0]={2,4,64,128};
    frame.premultiplied[2*512+256]=77;frame.premultiplied[3*512+256]=78;
    check(pool.prepare(frame)&&b[2*512]==77&&b[2*512+256]==78&&b[3*512]==0,
          "packed rows in a second buffer");
    check(!pool.claim(1,2,0)&&!pool.claim(1,2,3)&&pool.claim(1,2,1),"reject wrong resident");
    pool.recycle(0,5,4);
    pool.recycle(1,6,UINT64_MAX);
    frame.header.sequence=3;
    check(!pool.prepare(frame)&&a[2*512]==23,"never overwrite pending GPU reads");
    pool.recycle(0,5,5);
    check(pool.prepare(frame)&&!pool.claim(1,2,1),"reuse only signalled buffer");
    frame.header.sequence=4;
    check(pool.prepare(frame)&&!pool.claim(0,3,1),"supersede old offer");
    pool.discard_offers();
    check(!pool.claim(0,4,1)&&pool.prepare(frame)&&pool.claim(0,4,1)&&!pool.prepare(frame),
          "new session drops offers and preserves outstanding reads");
    pool.recycle(0,7,7);pool.retire();
    check(!pool.prepare(frame),"retired mapping never touched");
    st::WorkerUpload concurrent;
    concurrent.width=128;concurrent.height=3;concurrent.pitch=512;
    concurrent.slots[0].mapped=a.data();concurrent.slots[1].mapped=b.data();
    check(concurrent.prepare(frame)&&concurrent.claim(0,4,1),"claim before concurrent publication");
    const auto held=a;
    std::thread producer([&]{
        for(unsigned seq=5;seq<1005;++seq){
            frame.header.sequence=seq;
            frame.premultiplied[2*512+256]=static_cast<std::uint8_t>(seq);
            if(!concurrent.prepare(frame))break;
        }
    });
    for(unsigned i=0;i<1000;++i)concurrent.recycle(0,11,10);
    producer.join();
    check(a==held&&concurrent.claim(1,1004,1)&&b[2*512]==static_cast<std::uint8_t>(1004),
          "concurrent supersession leaves in-flight bytes untouched");
    concurrent.stop();
    concurrent.recycle(0,11,11);
    check(!concurrent.prepare(frame),"renderer failure disables further offers without waiting");
}
static void replay_uploads(int argc,wchar_t **argv){
    constexpr unsigned width=1280,height=720,pitch=4*width,bytes=pitch*height*3;
    Fixture fixture(2401,0,3);st::Channel channel;
    check(channel.open(fixture.id),"replay channel");
    std::shared_ptr<const st::Frame> frame;
    std::vector<std::uint8_t> texture(bytes),upload(bytes),raw(bytes);
    unsigned seq=0;
    std::uint64_t transferred=0,commands=0;
    for(int i=2;i<argc;++i){
        std::ifstream input(std::filesystem::path(argv[i]),std::ios::binary);
        std::array<char,256> marker{};
        check(input.read(marker.data(),marker.size()) && !std::memcmp(marker.data()+188,"MCV2",4) &&
              input.read(reinterpret_cast<char *>(raw.data()),bytes) && input.peek()==EOF,"expected a full MCV2 image");
        auto h=header(fixture.id,1,2);const auto now=st::utc_ms();
        put64(h,80,++seq);put64(h,88,now);put64(h,128,now);
        put32(h,96,width);put32(h,100,height);put32(h,104,pitch);put32(h,108,bytes);put32(h,184,1);put32(h,188,st::bottom_up_marker);
        check(WaitForSingleObject(fixture.mutex.value,5)==WAIT_OBJECT_0,"replay lock");
        std::memcpy(fixture.data,h.data(),h.size());
        std::memcpy(fixture.data+h.size(),raw.data(),bytes);
        check(ReleaseMutex(fixture.mutex.value)!=FALSE,"replay unlock");
        check(channel.poll(frame)==st::Poll::frame,"replay frame");
        if(seq==1){texture=frame->premultiplied;continue;}
        const st::RowBand full{0,height*3,0,width};
        std::span<const st::RowBand> plan(&full,1);
        if(frame->changes.applies(seq-1))plan=std::span(frame->changes.bands).first(frame->changes.count);
        commands+=plan.size();
        st::WorkerUpload pool;
        pool.width=width;pool.height=height;pool.pitch=pitch;pool.slots[0].mapped=upload.data();
        if(!plan.empty())check(pool.prepare(*frame)&&pool.claim(0,seq,frame->changes.base),"worker replay");
        for(auto band:plan)transferred+=band.pixels()*4;
        for(auto band:plan)for(unsigned y=band.top;y<band.bottom;++y)
            std::memcpy(texture.data()+y*pitch+band.left*4,upload.data()+band.top*pitch+(y-band.top)*band.upload_pitch(),(band.right-band.left)*4);
        check(texture==frame->premultiplied,"replayed texture differs from the complete frame");
    }
    std::cout<<"UPLOAD_REPLAY transitions="<<seq-1<<" bytes="<<transferred<<" commands="<<commands<<"\n";
}
int wmain(int argc, wchar_t **argv) {
    if (argc == 2 && std::wstring_view(argv[1]) == L"--child") { Sleep(500); return 0; }
    try {
        if(argc>=4 && std::wstring_view(argv[1])==L"--upload-replay"){replay_uploads(argc,argv);return 0;}
        portrait_tests();
        contract_tests(); layered_contract_tests(); channel_tests(st::module_path()); layered_channel_tests();
        worker_upload_tests();
        std::cout << "HUD_STREAM_TESTS checks=" << checks << " PASS\n"; return 0;
    }
    catch (const std::exception &e) { std::cerr << "HUD_STREAM_TESTS FAIL after " << checks << ": " << e.what() << '\n'; return 1; }
}
