#include "host_depth.hpp"
#include "frame_profile.hpp"
#include <iostream>
#include <stdexcept>
#include <string>
#include <filesystem>
#include <fstream>
#include <iterator>
#include <future>
#include <thread>
#include <random>

using namespace minecome::host_depth;
static void check(bool value,const char *message) { if (!value) throw std::runtime_error(message); }

static void upload_checks() {
    alignas(64) std::array<std::byte,max_constant_bytes+64> input;
    for(std::size_t i=0;i<input.size();++i)input[i]=std::byte((i*97+i/13)&255);
    upload_observations snapshot;
    for(const auto offset:{0u,1u,8u,15u,16u,32u})for(const bool stream:{false,true}){
        for(const auto n:{1u,15u,16u,17u,31u,32u,63u,64u,65u,1136u,4095u,4096u}){
            snapshot.first.fill(std::byte{0xab});snapshot.second.fill(std::byte{0xcd});
            snapshot.read(input.data()+offset,n,stream);
            check(snapshot.size==n && snapshot.coherent() &&
                  std::memcmp(snapshot.first.data(),input.data()+offset,n)==0,"independent upload reads match source bytes");
            if(n<max_constant_bytes)check(snapshot.first[n]==std::byte{0xab} && snapshot.second[n]==std::byte{0xcd},"partial vector does not overwrite tail");
            snapshot.second[n-1]^=std::byte{1};
            check(!snapshot.coherent(),"last byte disagreement rejects mapped range");
        }
    }
    snapshot.read(input.data(),0);check(!snapshot.coherent(),"zero length ruled out");
    snapshot.read(input.data(),max_constant_bytes+1);check(!snapshot.coherent(),"oversized range ruled out");
    snapshot.read(nullptr,1136);check(!snapshot.coherent(),"null mapping ruled out");
}

// Optional local comparison on a CPU mapping. Never a test pass threshold
// or an estimate of the driver's mapping cost or KCD2 frame time.
static void upload_timing() {
    constexpr std::size_t bytes=1136; // Size confirmed by the installed fixture below.
    const auto release=[](void *p){VirtualFree(p,0,MEM_RELEASE);};
    std::unique_ptr<void,decltype(release)> wc(
        VirtualAlloc(nullptr,max_constant_bytes,MEM_RESERVE|MEM_COMMIT,PAGE_READWRITE|PAGE_WRITECOMBINE),release);
    if(!wc){std::cout<<"UPLOAD_TIMING skipped=write_combine_unavailable\n";return;}
    alignas(64) std::array<std::byte,bytes> expected;
    for(std::size_t i=0;i<bytes;++i)expected[i]=std::byte((31*i+i/43)&255);
    std::memcpy(wc.get(),expected.data(),bytes);
    MemoryBarrier();
    upload_observations snapshot;
    auto measure=[&](bool streaming){
        constexpr int repeats=128;
        const auto start=std::chrono::steady_clock::now();
        for(int i=0;i<repeats;++i){
            snapshot.read(wc.get(),bytes,streaming);
            check(snapshot.coherent(),"write-combined observations disagree");
        }
        const auto duration=std::chrono::steady_clock::now()-start;
        check(std::memcmp(snapshot.first.data(),expected.data(),bytes)==0,"write-combined mapping bytes differ");
        return std::chrono::duration<double,std::micro>(duration).count()/repeats;
    };
    measure(false);measure(true);
    std::array<double,9> baseline{},candidate{};
    for(std::size_t i=0;i<baseline.size();++i){
        if(i%2){candidate[i]=measure(true);baseline[i]=measure(false);}
        else{baseline[i]=measure(false);candidate[i]=measure(true);}
    }
    std::sort(baseline.begin(),baseline.end());std::sort(candidate.begin(),candidate.end());
    std::cout<<"UPLOAD_TIMING mapping=PAGE_WRITECOMBINE bytes="<<bytes<<" sse41="<<upload_streaming_supported()
             <<" memcpy_pair_median_us="<<baseline[4]<<" guarded_pair_median_us="<<candidate[4]<<"\n";
}

// Local timing only. Vary the share of descriptors we can actually track.
// Use the same sequence of source slots and a rolling destination heap.
static void descriptor_timing(){
    constexpr api::descriptor_heap cpu{0x27100},gpu{0x37200};
    for(unsigned density:{0u,1u,4u,16u}){
        descriptor_buffers slots;
        for(unsigned i=0;i<4096;++i){
            if(i%16>=density)continue;
            if(i%64==0)slots.update_view(cpu,i,descriptor_buffers::texture_view{{i+1},api::resource_view_desc{api::format::r32_float}});
            else slots.update(cpu,i,api::buffer_range{{1+i%64},256ull*i,1136});
        }
        std::array<double,9> times{};
        constexpr unsigned copies=131072;
        std::minstd_rand rng(731);
        for(auto &time:times){
            const auto begin=std::chrono::steady_clock::now();
            for(unsigned i=0;i<copies;++i)slots.copy(cpu,rng()%4096,gpu,i%8192,1);
            time=std::chrono::duration<double,std::nano>(std::chrono::steady_clock::now()-begin).count()/copies;
        }
        std::sort(times.begin(),times.end());
        unsigned tracked=0;
        for(unsigned i=0;i<8192;++i)tracked+=slots.find(gpu,i).has_value()||slots.find_view(gpu,i).has_value();
        std::cout<<"DESCRIPTOR_TIMING tracked_parts_per_16="<<density<<" destination_slots="<<tracked<<" ns_per_copy="<<times[4]<<"\n";
    }
}

static void descriptor_churn_checks(){
    const api::descriptor_heap heap{0x1000};
    struct resolver {
        unsigned calls{};
        void get_descriptor_heap_offset(api::descriptor_table table,unsigned binding,unsigned array,
                                        api::descriptor_heap *out,unsigned *offset){
            ++calls;check(!array,"invalid array offset sent to ReShade");
            *out={table.handle};*offset=binding;
        }
    } device;
    descriptor_buffers slots;
    const api::descriptor_table_copy first{{heap.handle},1,0,{heap.handle},2,0,1};
    const api::descriptor_table_copy next{{heap.handle},2,0,{heap.handle},3,0,1};
    const auto a=descriptor_copy_addresses::resolve(&device,first);
    const auto b=descriptor_copy_addresses::resolve(&device,next);
    slots.update(heap,1,api::buffer_range{{119},128,1024});
    for(auto item:{a,b})slots.copy(item.source,item.source_offset,item.destination,item.destination_offset,1);
    check(device.calls==4 && slots.find(heap,3) && slots.find(heap,3)->buffer.handle==119,
          "address resolution never snapshots descriptor contents before the locked batch");
    auto bad=first;bad.dest_array_offset=1;
    const auto invalid=descriptor_copy_addresses::resolve(&device,bad);
    check(device.calls==5 && invalid.destination==heap && !invalid.source.handle,"invalid array can only identify heap to erase");
    bad.dest_table={};descriptor_copy_addresses::resolve(&device,bad);
    check(device.calls==5,"absent destination has no descriptor lookup");
    slots.clear();

    // Removing a colliding head must keep the remaining bucket visible
    // even when the other end of the next copy is in an empty bucket.
    slots.update(heap,3,api::buffer_range{{21},0,1024});
    slots.update(heap,3+65536,api::buffer_range{{22},0,1024});
    slots.erase_resource({22});
    slots.copy(heap,3,heap,7,1);
    check(slots.find(heap,7) && slots.find(heap,7)->buffer.handle==21,"collision hid surviving CBV source");
    const descriptor_buffers::texture_view depth{{23},api::resource_view_desc{api::format::r32_float}};
    slots.update_view(heap,7,depth);
    slots.update_view(heap,7+16384,depth);
    slots.update_view(heap,7+16384,{});
    slots.copy(heap,8,heap,7,1);
    check(!slots.find_view(heap,7),"collision hid overwritten SRV destination");
    slots.clear();

    // Deliberate long hash collisions and frequent re-use of freed indices.
    // Track each operation against an independent flat, slot-by-slot model.
    struct expected {std::uint64_t id{};bool view{};};
    std::array<expected,96> reference{};
    auto offset=[](unsigned i){return (i%32)*65536u+i/32;};
    std::minstd_rand random(23);
    for(unsigned n=0;n<8000;++n){
        const unsigned dst=random()%96,src=random()%96;
        const api::resource resource{1+random()%17};
        switch(random()%12){
        case 0:
            slots.erase_resource(resource);
            for(auto &v:reference)if(v.id==resource.handle)v={};
            break;
        case 1:
            slots.update(heap,offset(dst),{});reference[dst]={};break;
        case 2:case 3:case 4:
            slots.update(heap,offset(dst),api::buffer_range{resource,256,1024});
            reference[dst]={resource.handle,false};break;
        case 5:case 6:
            slots.update_view(heap,offset(dst),descriptor_buffers::texture_view{resource,api::resource_view_desc{api::format::r32_float}});
            reference[dst]={resource.handle,true};break;
        default:
            slots.copy(heap,offset(src),heap,offset(dst),1);reference[dst]=reference[src];break;
        }
        if(n%64==0 || n==7999)for(unsigned i=0;i<reference.size();++i){
            auto buffer=slots.find(heap,offset(i));auto view=slots.find_view(heap,offset(i));
            check((buffer?buffer->buffer.handle:0)==(reference[i].view?0:reference[i].id) &&
                  (view?view->resource.handle:0)==(reference[i].view?reference[i].id:0),"colliding records diverged from reference");
        }
    }
    slots.erase_heap(heap);
    for(unsigned i=0;i<reference.size();++i)
        check(!slots.find(heap,offset(i))&&!slots.find_view(heap,offset(i)),"heap release left a recycled slot alive");
}

using prior_cbvs=std::unordered_map<std::uint64_t,api::buffer_range>;
static void cbv_checks(){
    root_cbvs slots;
    prior_cbvs reference;
    const auto key=[](unsigned p,unsigned b){return (std::uint64_t(p)<<32)|b;};
    std::minstd_rand random(671);
    const std::array<unsigned,6> params{0,1,14,15,16,UINT32_MAX};
    const std::array<unsigned,5> bindings{0,1,2,UINT32_MAX-1,UINT32_MAX};
    for(unsigned i=0;i<4096;++i){
        const auto k=key(params[random()%params.size()],bindings[random()%bindings.size()]);
        const api::resource resource{random()%7};
        if(i%107==0){slots.clear();reference.clear();}
        else if(i%7==0){
            const auto erased=std::erase_if(reference,[&](const auto &v){return v.second.buffer==resource;});
            check(slots.erase_resource(resource)==(erased!=0),"CBV release must report any removed alias");
        }else if(i%5==0){slots.erase(k);reference.erase(k);}
        else slots[k]=reference[k]={resource,i,UINT64_MAX-i};
        for(auto p:params)for(auto b:bindings){
            const auto *v=slots.find(key(p,b));
            const auto it=reference.find(key(p,b));
            check(it==reference.end()?!v:v&&v->buffer==it->second.buffer&&v->offset==it->second.offset&&v->size==it->second.size,
                  "packed CBV keys and resource invalidations match exact map");
        }
    }
    slots.clear();
    const api::buffer_range ranges[]{{{67},123,512},{{68},234,256}};
    const api::descriptor_table_update write{{},0,0,2,api::descriptor_type::constant_buffer,ranges};
    slots.push(15,write);
    check(slots.find(key(15,0))->offset==123&&slots.find(key(15,1))->offset==234,"multi-binding write");
    for(unsigned i=0;i<3;++i){
        slots.push(15,write);
        auto bad=write;bad.count=1;
        if(i==0)bad.type=api::descriptor_type::shader_resource_view;
        if(i==1)bad.array_offset=1;
        if(i==2)bad.descriptors=nullptr;
        slots.push(15,bad);
        check(!slots.find(key(15,0))&&slots.find(key(15,1)),"overwrites erase only addressed bindings");
    }
    for(unsigned i=0;i<2;++i){
        slots.push(15,write);
        auto bad=write;
        if(i)bad.count=257;else bad.binding=UINT32_MAX-1;
        slots.push(4,bad);
        check(!slots.find(key(15,0))&&!slots.find(key(15,1)),"malformed CBV range clears both stores");
    }
    slots.push(2,write);
    slots.clear();
    check(!slots[key(2,0)].buffer.handle&&!slots[key(2,1)].buffer.handle,"reset cannot resurrect CBVs");
}

static void cbv_benchmark(){
    root_cbvs slots;
    prior_cbvs prior;
    for(unsigned reset:{16u,256u,65536u}){
        auto run=[reset](auto &storage){
            storage.clear();
            std::uint64_t sum=0;
            const auto start=std::chrono::steady_clock::now();
            for(unsigned i=0;i<262144;++i){
                if(i%reset==0)storage.clear();
                const auto parameter=(i*7)%12;
                const api::buffer_range value{{i+1},i*256ull,UINT64_MAX};
                const auto read=std::uint64_t((i*5)%12)<<32;
                if constexpr(std::is_same_v<decltype(storage),root_cbvs &>){
                    storage.push(parameter,{{},0,0,1,api::descriptor_type::constant_buffer,&value});
                    if(const auto *v=storage.find(read))sum+=v->buffer.handle+v->offset;
                }else{
                    storage.insert_or_assign(std::uint64_t(parameter)<<32,value);
                    if(auto it=storage.find(read);it!=storage.end())sum+=it->second.buffer.handle+it->second.offset;
                }
            }
            return std::pair{sum,std::chrono::duration<double,std::nano>(std::chrono::steady_clock::now()-start).count()/262144};
        };
        std::array<double,9> a{},b{};
        for(unsigned i=0;i<=a.size();++i){
            const auto left=i%2?run(prior):run(slots);
            const auto right=i%2?run(slots):run(prior);
            check(left.first&&left.first==right.first,"CBV timing checksum mismatch");
            if(i){a[i-1]=i%2?left.second:right.second;b[i-1]=i%2?right.second:left.second;}
        }
        std::sort(a.begin(),a.end());std::sort(b.begin(),b.end());
        std::cout<<"CBV_BENCHMARK reset="<<reset<<" map_ns="<<a[4]<<" inline_ns="<<b[4]<<"\n";
    }
}

static void root_timing(){
    struct slot {api::descriptor_table pending{};api::descriptor_heap heap{};std::uint32_t offset{};};
    root_tables<slot> local;
    std::unordered_map<std::uint32_t,slot> prior;
    for(unsigned reset:{16u,256u,65536u}){
        auto run=[reset](auto &storage){
            std::uint64_t sum=0;
            storage.clear();
            const auto start=std::chrono::steady_clock::now();
            for(unsigned i=0;i<262144;++i){
                if(i%reset==0)storage.clear();
                const auto key=(i*7)%12;
                storage[key]=slot{{i+31}, {}, 0};
                const auto read=(i*5)%12;
                auto found=storage.find(read);
                if constexpr(std::is_pointer_v<decltype(found)>){
                    if(found)sum+=found->pending.handle;
                }else if(found!=storage.end())sum+=found->second.pending.handle;
            }
            return std::pair{sum,std::chrono::duration<double,std::nano>(std::chrono::steady_clock::now()-start).count()/262144};
        };
        std::array<double,7> a{},b{};
        for(unsigned j=0;j<8;++j){
            const auto reference=run(prior),candidate=run(local);
            check(reference.first&&reference.first==candidate.first,"root timing requires matching lookups");
            if(j){a[j-1]=reference.second;b[j-1]=candidate.second;}
        }
        std::sort(a.begin(),a.end());std::sort(b.begin(),b.end());
        std::cout<<"ROOT_TIMING reset="<<reset<<" map_ns="<<a[3]<<" inline_ns="<<b[3]<<"\n";
    }
}

static void depth_session_checks() {
    // Opaque identities only. No D3D12 device or real command list is needed.
    auto *cmd=reinterpret_cast<api::command_list *>(0x2000);
    auto *device=reinterpret_cast<api::device *>(0x1357);
    auto *window=reinterpret_cast<void *>(0x5678);
    auto state=std::make_unique<tracker>();
    state->set_compatible(true);
    const bool profiling=state->profile_counters().enabled;
    for(unsigned run=0;run<2;++run){
        state->set_presented_sampling(true);
        state->arm(true,{1920,1080});
        const auto fresh=state->profile_counters();
        check(fresh.enabled==profiling,"profiling setting survives disarm");
        for(const auto &row:fresh.categories)check(!row.calls,"no prior session or idle recording times");
        check(!state->counters().presentation_identity,"presentation counters start fresh");
        state->bind_pipeline(cmd,api::pipeline_stage::all_graphics,api::pipeline{9});
        check(!state->take_current_presentation(device,window,{8},{9},10),"new session requires a fresh presentation");
        check(state->counters().presentation_identity==1,"new session records its own diagnostics");
        const auto active=state->profile_counters();
        for(const auto category:{profile_category::read,profile_category::list_pipeline})
            check(active.categories[static_cast<std::size_t>(category)].calls==(profiling?1:0),"current session profiles device and list");
        state->arm(false,{});
        check(!state->counters().presentation_identity,"disarm clears presentation counters");
        state->reset_command_list(cmd,true); // Lifetime callbacks continue while disarmed.
    }
}

int wmain(int argc,wchar_t **argv) {
    try {
        upload_checks();
        depth_session_checks();
        {
            namespace fp=minecome::frame_profile;
            fp::ring ring;
            fp::totals stats;
            const auto ready=[](unsigned,auto *times){times[0]=123;times[1]=223;return true;};
            for(unsigned i=0;i<ring.size;++i){
                check(ring.available(stats,1000000,ready),"unused timestamp pair");
                ring.complete(i==1?fp::gpu_rotation:fp::gpu_copy);
            }
            check(!ring.available(stats,1000000,[](unsigned,auto *){return false;})&&stats.unavailable==1,
                  "pending timestamp read never spins or permits re-use");
            check(ring.available(stats,1000000,ready)&&stats.rows[fp::gpu_rotation].ns==100000&&
                  !stats.rows[fp::gpu_copy].samples,"GPU timing attributed to original render path");
            ring.complete(fp::gpu_empty);
            check(ring.available(stats,1000000,[](unsigned,auto *t){t[0]=100;t[1]=3;return true;})&&stats.unavailable==2,
                  "reversed timestamps discarded");
            ring.reset();stats.reset();
            check(!stats.rows[fp::gpu_rotation].samples&&!stats.unavailable&&ring.pending[0]==fp::count,"fresh profiling epoch");
        }
        {
            draw_metadata_cache cache;
            auto *device=reinterpret_cast<api::device *>(0x1357);
            // These three different keys have identical pipeline ^ (layout << 3).
            cache.remember({device,5,1,0,0,depth_access::read_only});
            cache.remember({device,5,9,1,2,depth_access::writing});
            cache.remember({device,5,9,1,4,depth_access::writing});
            const auto *older=cache.find(device,5,1,0);
            const auto *current=cache.find(device,5,9,1);
            check(older&&older->access==depth_access::read_only&&current&&current->key==4&&cache.secondary_hits()==1,
                  "repeated primary writes preserve exact second entry");
            check(!cache.find(nullptr,5,1,0)&&!cache.find(device,6,1,0)&&!cache.find(device,5,17,2),
                  "collision never substitutes wrong device, epoch or layout");
            cache.remember({device,5,17,2,0,depth_access::read_only});
            check(!cache.find(device,5,1,0)&&cache.find(device,5,9,1)&&cache.find(device,5,17,2),"third entry evicts oldest");
        }
        descriptor_churn_checks();
        cbv_checks();
        if(argc==2 && std::wstring(argv[1])==L"--cbv-benchmark"){cbv_benchmark();return 0;}
        if(argc==2 && std::wstring(argv[1])==L"--root-timing"){root_timing();return 0;}
        if(argc==2 && std::wstring(argv[1])==L"--upload-timing"){upload_timing();return 0;}
        if(argc==2 && std::wstring(argv[1])==L"--descriptor-timing"){descriptor_timing();return 0;}
        {
            struct bindings {
                std::uint64_t pipeline{12},root_layout{43};
                api::resource source_depth{55};
                root_cbvs buffers;
                struct slot {api::descriptor_table pending{};api::descriptor_heap heap{};std::uint32_t offset{};};
                root_tables<slot> tables;
                api::viewport viewport{0,0,2560,1440,0,1};
            } list;
            for(auto i:{0u,1u,15u,16u,31u,63u,64u,UINT32_MAX}){
                list.tables[i].heap={17};
                check(list.tables.find(i)->heap.handle==17,"bound lookup across inline and overflow slots");
                list.tables.erase(i);
                check(!list.tables.contains(i)&&!list.tables[i].heap.handle,"erased root rebinds empty");
                list.tables[i].pending={23};
            }
            list.tables.clear();
            for(auto i:{0u,1u,15u,16u,31u,63u,64u,UINT32_MAX})
                check(!list.tables.contains(i)&&!list.tables[i].pending.handle,"signature change drops all pending descriptors");
            list.tables.clear();
            constexpr auto key=(std::uint64_t(3)<<32)|4;
            list.buffers[key]={api::resource{111},512,2048};
            direct_draw prior{7,12,43,key,list.source_depth,list.buffers[key],list.viewport};
            check(prior.matches(list,7) && !prior.matches(list,8),"repeat requires matching live epoch");
            list.tables[2].heap={17};
            check(prior.matches(list,7),"unrelated table does not change direct camera binding");
            list.tables[3].heap={17};
            check(!prior.matches(list,7),"a changed table alias needs a fresh lookup");
            list.tables.clear();
            auto other=list;
            other.viewport.min_depth=.5f;check(!prior.matches(other,7),"changed viewport");
            other=list;other.source_depth={56};check(!prior.matches(other,7),"changed depth");
            other=list;++other.root_layout;check(!prior.matches(other,7),"changed layout");
            other=list;++other.pipeline;check(!prior.matches(other,7),"changed pipeline");
            other=list;++other.buffers[key].offset;check(!prior.matches(other,7),"changed camera offset");
            other=list;--other.buffers[key].size;check(!prior.matches(other,7),"changed range size");
            other=list;other.buffers[key].buffer={121};check(!prior.matches(other,7),"changed camera buffer");
            draw_metadata_cache cache;
            auto *device=reinterpret_cast<api::device *>(0x1234);
            const auto key2=(std::uint64_t(1)<<32)|7;
            prior.reflection.size=128;
            other=list;other.pipeline=63;other.root_layout=31;other.buffers[key2]=list.buffers[key];
            cache.remember({device,5,63,31,key2,depth_access::writing,prior.reflection});
            auto *m=cache.find(device,5,63,31);
            check(m&&prior.matches(other,7,m),"verified matching root and reflected camera across pipeline switches");
            check(!cache.find(device,6,63,31)&&!cache.find(device,5,63,32)&&!cache.find(device,5,64,31)&&
                  !cache.find(nullptr,5,63,31),"wrong metadata generation, layout, pipeline or device rejected");
            check(!prior.matches(other,8,m),"changed presentation invalidates otherwise identical roots");
            ++other.buffers[key2].offset;check(!prior.matches(other,7,m),"pipeline switch preserves changed camera offsets");
            --other.buffers[key2].offset;
            ++prior.reflection.offsets[0];check(!prior.matches(other,7,m),"different reflected field needs full lookup");
            --prior.reflection.offsets[0];
            prior.table={{17},11};prior.descriptors=22;
            other.tables[1].heap={17};other.tables[1].offset=4;
            check(prior.matches(other,7,m,22),"identical resolved table alias and version");
            check(!prior.matches(other,7,m,23),"descriptor write needs new proof");
            other.tables[1].pending={1};check(!prior.matches(other,7,m,22),"unresolved table rejected");
            other.tables[1].pending={};++other.tables[1].offset;check(!prior.matches(other,7,m,22),"shifted table rejected");
            other.tables[1].offset=4;other.tables[1].heap={18};check(!prior.matches(other,7,m,22),"other heap rejected");
            other.tables.clear();check(!prior.matches(other,7,m,22),"table/direct ambiguity rejected");
            prior.table={};prior.descriptors=0;
            list.buffers.clear();check(!prior.matches(list,7),"missing root");
        }
        {
            scene_extent_cache cached;
            constexpr std::uint64_t full=(2560ull<<32)|1440;
            const api::viewport screen{0,0,2560,1440,0,1}, shadow{0,0,1024,1024,0,1};
            check(!cached.accepts(full,1024,1024,shadow)&&!cached.accepts(full,1024,1024,shadow),"skip repeated square shadow pass");
            check(cached.accepts(0,1024,1024,shadow)&&cached.accepts(full,0,0,shadow),"missing dimensions require full validation");
            check(cached.accepts((1024ull<<32)|1024,1024,1024,shadow),"resizing the output changes coverage");
            check(!cached.accepts(full,1024,1024,shadow),"recheck after returning to widescreen");
            cached.invalidate();
            check(cached.accepts(full,1024,1024,screen),"viewport alone can require full validation");
            cached.invalidate();
            check(cached.accepts(full,1280,720,shadow),"scaled depth alone can require full validation");
            cached.invalidate();
            check(!cached.accepts(full,1024,1024,shadow),"new depth binding discarded previous result");
            command_records<unsigned> lists(true);
            std::array<std::jthread,8> workers;
            for(unsigned i=0;i<workers.size();++i)workers[i]=std::jthread([&,i]{
                for(unsigned j=0;j<2000;++j){
                    auto *cmd=reinterpret_cast<api::command_list *>(std::uintptr_t(0x1000+16*(i%4)));
                    auto &bucket=lists.for_list(cmd);
                    auto guard=bucket.record(profile_category::list_push);
                    ++bucket.get(cmd);
                    ++bucket.cached_nonwriters;
                }
            });
            for(auto &worker:workers)worker.join();
            unsigned count=0;
            lists.each([&](auto *,unsigned n){check(n==4000,"command list retained all concurrent bind updates");++count;});
            check(count==4,"unrelated command list state remains separate");
            auto *cmd=reinterpret_cast<api::command_list *>(std::uintptr_t(0x1000));
            auto &shard=lists.for_list(cmd);
            {
                std::scoped_lock guard(shard.mutex);
                auto *other=reinterpret_cast<api::command_list *>(std::uintptr_t(0x1000+0x400000));
                check(&lists.for_list(other)==&shard,"exercise collision in one list shard");
                shard.get(other)=5;
                check(*shard.find(cmd)==4000&&shard.get(other)==5,"colliding command keys retain exact ownership");
                shard.erase(other);
                check(!shard.find(other)&&shard.get(other)==0,"list reset never resurrects previous binding");
            }
            lists.clear();
            check(lists.cached_nonwriters()==16000,"draw counts survive concurrent recording and list reset");
            profile_snapshot total{true};
            lists.add_timings(total);
            const auto &push=total.categories[static_cast<std::size_t>(profile_category::list_push)];
            check(push.calls==16000&&push.samples==64&&push.hold_ns>=push.max_hold_ns&&push.wait_ns>=push.max_wait_ns,
                "combine list timings across concurrent workers and resets");
            command_records<unsigned> unprofiled;
            {auto guard=unprofiled.for_list(cmd).record(profile_category::list_push);}
            unprofiled.add_timings(total);
            check(push.calls==16000,"disabled command profiling leaves totals unchanged");
            {
                std::scoped_lock guard(shard.mutex);
                check(!shard.find(cmd),"device teardown clears last command lookup");
            }
            lists.each([](auto *,unsigned){throw std::runtime_error("list retained after device reset");});
            auto *device=reinterpret_cast<api::device *>(0x1357);
            {
                std::scoped_lock guard(shard.mutex);
                shard.get(cmd)=7;
                shard.metadata->remember({device,5,1,0,0,depth_access::read_only});
                shard.metadata->remember({device,5,9,1,2,depth_access::writing});
                check(shard.metadata->find(device,5,1,0)&&shard.metadata->secondary_hits()==1,"count first session cache hit");
            }
            lists.clear(true);
            std::uint64_t hits=0;
            check(!lists.cached_nonwriters(&hits)&&!hits,"session clears draw and cache counters");
            total.reset_counts();lists.add_timings(total);
            check(!push.calls&&total.enabled,"session clears shard timings while keeping profiling enabled");
            {
                std::scoped_lock guard(shard.mutex);
                check(!shard.find(cmd)&&shard.metadata->find(device,5,1,0),"session retires commands but retains validated pipeline metadata");
            }
        }
        {
            std::mutex mutex;std::atomic<std::uint64_t> contention{0};std::uint64_t waits=0;
            std::unique_lock held(mutex);
            auto skipped=std::async(std::launch::async,[&]{return lock_recording(mutex,false,contention).owns_lock();});
            check(!skipped.get()&&contention.load()==1,"legacy recording remains opportunistic");
            std::promise<void> started;std::promise<bool> acquired;
            auto ready=started.get_future();auto result=acquired.get_future();
            std::jthread recorder([&]{started.set_value();auto guard=lock_recording(mutex,true,contention,&waits);acquired.set_value(guard.owns_lock());});
            ready.wait();
            check(result.wait_for(std::chrono::milliseconds(10))==std::future_status::timeout,"complete presentation recording waits instead of dropping callback");
            held.unlock();
            check(result.get(),"complete recording acquires original state after contention");recorder.join();
            check(waits==1&&contention.load()==2,"contention counted once without invalidating a completed observation");
        }
        {
            std::mutex mutex;profile_snapshot disabled;
            check(profile_started(disabled,profile_category::draw)==profile_clock::time_point{},"disabled profile does not request timestamps");
            {profiled_lock guard{std::unique_lock<std::mutex>{mutex},disabled,profile_category::draw,{}};check(guard.owns_lock(),"disabled profiling retains the lock");}
            check(disabled.categories[0].calls==0&&disabled.categories[0].samples==0,"disabled profiling leaves counters untouched");
            profile_snapshot enabled{true};
            for(std::uint32_t i=0;i<257;++i){
                const auto started=profile_started(enabled,profile_category::draw);
                profiled_lock original{std::unique_lock<std::mutex>{mutex},enabled,profile_category::draw,started};
                profiled_lock moved{std::move(original)};
                check(moved.owns_lock()&&!original.owns_lock(),"moving sampled guard preserves sole lock ownership");
            }
            const auto &row=enabled.categories[0];
            check(row.calls==257&&row.samples==2,"all acquired callbacks counted with first/every256 timing and no move duplication");
            check(row.max_wait_ns<=row.wait_ns&&row.max_hold_ns<=row.hold_ns,"sample maxima cannot exceed total elapsed times");
            check(mutex.try_lock(),"profiling guard releases original mutex after recording");mutex.unlock();
            {profiled_lock failed{std::unique_lock<std::mutex>{mutex,std::defer_lock},enabled,profile_category::draw,profile_clock::now()};}
            check(row.calls==257&&row.samples==2,"unacquired callback does not write mutex-protected profiling counters");
        }
        // This is an original synthetic shader deliberately using a different
        // declaration order/padding from the game. Reflection must supply offsets.
        const std::string source=R"(
cbuffer CBPerViewGlobal : register(b6) {
 float4 padding[3];
 float4 CV_ScreenSize, CV_WorldViewPosition, CV_CameraFrontVector, CV_CameraUpVector;
 row_major float4x4 CV_ProjMatr;
 float4 CV_CameraRightVector, CV_NearFarClipDist, CV_ProjRatioNearestScaled, CV_ProjRatio, CV_HPosScale;
};
float4 main(float4 position:SV_Position):SV_Target {
 return padding[0]+CV_ScreenSize+CV_WorldViewPosition+CV_CameraFrontVector+CV_CameraUpVector+
 CV_ProjMatr[0]+CV_CameraRightVector+CV_NearFarClipDist+CV_ProjRatioNearestScaled+CV_ProjRatio+CV_HPosScale;
})";
        ID3DBlob *code=nullptr,*errors=nullptr;
        const auto hr=D3DCompile(source.data(),source.size(),nullptr,nullptr,nullptr,"main","ps_5_0",0,0,&code,&errors);
        if (errors) errors->Release();
        check(SUCCEEDED(hr) && code,"synthetic shader compiles");
        const auto layout=reflect(code->GetBufferPointer(),code->GetBufferSize());
        code->Release();
        check(layout.has_value(),"b6 layout reflects");
        check(layout->register_index==6 && layout->register_space==0,"legacy register and space reflected");
        check(layout->projection_row_major,"row-major matrix reflection retained");
        check(!layout->has_unjittered,"legacy shader without a resolved lens still reflects");
        check(layout->offsets[static_cast<std::size_t>(field::screen)]==48,"synthetic offset retained");
        check(!reflect(source.data(),source.size()),"non-bytecode rejected");

        std::array<std::byte,max_constant_bytes> bytes{};
        const auto put=[&](field target,const void *value,std::size_t count) {
            std::memcpy(bytes.data()+layout->offsets[static_cast<std::size_t>(target)],value,count);
        };
        const auto put4=[&](field target,vec4 value) {put(target,value.data(),16);};
        constexpr float near_plane=.1f, far_plane=1000.0f, fov=1.0f;
        const float a=far_plane/(far_plane-near_plane),b=-near_plane/(far_plane-near_plane);
        put4(field::ratio,{a,b,0,0}); put4(field::nearest,{a,b,0,0});
        put4(field::clips,{near_plane,far_plane,0,1.0f/far_plane});
        put4(field::position,{1,2,3,1}); put4(field::front,{0,-1,0,0});
        put4(field::up,{0,0,1,0}); put4(field::right,{1,0,0,0});
        put4(field::screen,{1920,1080,1.0f/1920,1.0f/1080}); put4(field::hpos,{1,1,1,1});
        std::array<float,16> projection{};
        projection[5]=1.0f/std::tan(fov*.5f); projection[0]=projection[5]/(1920.0f/1080.0f);
        put(field::projection,projection.data(),64);
        sample s{}; check(parse(*layout,bytes.data(),layout->size,s),"synthetic buffer parses");
        check(s.projection_row_major,"sample retains reflected matrix packing");
        s.viewport={0,0,1920,1080,0,1};
        expected_view expected{1920,1080,{1,2,3},{0,1,0},{0,0,1},fov,1000};
        check(validate(s,expected,1100),"matching main forward view accepted");
        check(!s.reversed && s.far_metres==far_plane,"forward projection detected");
        const float device_at_ten=a+b*far_plane/10.0f;
        check(std::abs(linear_metres(s,device_at_ten)-10.0f)<.001f,"forward metric depth");
        check(std::isinf(linear_metres(s,1.0f)),"forward sky ignored");
        auto wrong=s; wrong.position[0]+=2; check(!validate(wrong,expected,1100),"shadow camera rejected");
        wrong=s; wrong.front[1]=1; check(!validate(wrong,expected,1100),"opposite camera rejected");
        wrong=s; wrong.viewport.width=1024; check(!validate(wrong,expected,1100),"wrong viewport rejected");
        wrong=s; wrong.projection[5]*=2; check(!validate(wrong,expected,1100),"wrong lens rejected");
        check(!validate(s,expected,1300),"stale camera rejected");
        check(validate_reason(s,expected,1300)==view_rejection::age,"stale camera diagnostic distinguished");
        wrong=s;wrong.position[0]+=2;check(validate_reason(wrong,expected,1100)==view_rejection::position,"position diagnostic distinguished");
        wrong=s;wrong.front[1]=1;check(validate_reason(wrong,expected,1100)==view_rejection::basis,"direction diagnostic distinguished");
        wrong=s;wrong.projection[5]*=2;check(validate_reason(wrong,expected,1100)==view_rejection::projection,"lens diagnostic distinguished");
        check(!validate(s,expected,900),"future camera rejected");
        check(!parse(*layout,bytes.data(),layout->size-1,wrong),"truncated buffer rejected");
        {
            // Asymmetric jitter terms catch an accidental matrix transpose;
            // diagonal-only FOV checks cannot establish projection packing.
            auto column_source=source;column_source.replace(column_source.find("row_major"),9,"column_major");
            code=nullptr;errors=nullptr;
            const auto column_hr=D3DCompile(column_source.data(),column_source.size(),nullptr,nullptr,nullptr,"main","ps_5_0",0,0,&code,&errors);
            if(errors)errors->Release();
            check(SUCCEEDED(column_hr)&&code,"column-major fixture compiles");
            const auto column_layout=reflect(code->GetBufferPointer(),code->GetBufferSize());code->Release();
            check(column_layout && !column_layout->projection_row_major,"column-major reflection retained");
            projection[2]=.002f;projection[6]=-.003f;projection[11]=-.1f;projection[14]=1.0f;
            put(field::projection,projection.data(),64);
            sample row;check(parse(*layout,bytes.data(),layout->size,row),"row projection parses");
            auto column_bytes=bytes;std::array<float,16> transposed{};
            for(unsigned r=0;r<4;++r)for(unsigned c=0;c<4;++c)transposed[c*4+r]=projection[r*4+c];
            std::memcpy(column_bytes.data()+column_layout->offsets[static_cast<std::size_t>(field::projection)],transposed.data(),64);
            sample column;check(parse(*column_layout,column_bytes.data(),column_layout->size,column),"column projection parses");
            check(row.projection_element(0,2)==.002f&&column.projection_element(0,2)==.002f&&column.projection_element(2,0)==0,
                "projection accessor canonicalizes asymmetric jitter without changing raw bytes");
            check(same_native_view(row,column),"canonical projection compares equal across matrix packing");
        }
        {
            auto paired=source;
            paired.insert(paired.find(" row_major")," column_major float4x4 CV_ProjMatrUnjittered;\n");
            paired.insert(paired.find("padding[0]"),"CV_ProjMatrUnjittered[0]+");
            code=nullptr;errors=nullptr;
            const auto ok=D3DCompile(paired.data(),paired.size(),nullptr,nullptr,nullptr,"main","ps_5_0",0,0,&code,&errors);
            if(errors)errors->Release();
            check(SUCCEEDED(ok)&&code,"separate raster / display lenses compile");
            const auto pair=reflect(code->GetBufferPointer(),code->GetBufferSize());code->Release();
            check(pair && pair->has_unjittered && !pair->unjittered_row_major && pair->projection_row_major,
                "both lens offsets and independent storage conventions reflected");
            auto raw=bytes;
            std::fill(raw.begin(),raw.end(),std::byte{});
            for(auto index=0u;index<static_cast<unsigned>(field::projection);++index)
                std::memcpy(raw.data()+pair->offsets[index],bytes.data()+layout->offsets[index],16);
            std::memcpy(raw.data()+pair->offsets[static_cast<unsigned>(field::projection)],projection.data(),64);
            std::array<float,16> display{};
            for(unsigned r=0;r<4;++r)for(unsigned c=0;c<4;++c)display[4*c+r]=projection[r*4+c];
            display[8]=.0015f;display[9]=-.0027f;
            const auto read=[&](sample &dst){
                std::memcpy(raw.data()+pair->offsets[static_cast<unsigned>(field::unjittered)],display.data(),64);
                return parse(*pair,raw.data(),pair->size,dst);
            };
            sample paired_view{};
            check(read(paired_view)&&paired_view.resolved_centre&&(*paired_view.resolved_centre)[0]==display[8]&&
                (*paired_view.resolved_centre)[1]==display[9],"resolved off-axis centre decoded separately");
            auto different=paired_view;
            display[8]=0;
            check(read(different)&&!same_native_view(different,paired_view),"conflicting display centres cannot share a depth proof");
            display[0]*=2;
            check(read(different)&&!different.resolved_centre,"unrelated lens never supplies a correction");
            display[8]=std::numeric_limits<float>::quiet_NaN();
            check(!read(different),"nonfinite resolved matrix rejected");
            check(parse(*layout,bytes.data(),layout->size,paired_view)&&!paired_view.resolved_centre,
                "next view with no display matrix clears the last centre");
        }
        wrong=s;wrong.position[0]+=2;
        check(validate_native(wrong,1920,1080,2000),"current native view need not match old guest position");
        wrong.front={0,0,0,0};check(!validate_native(wrong,1920,1080,2000),"native intrinsic validation rejects invalid basis");
        {
            api::descriptor_range ranges[2]{};
            ranges[0].type=api::descriptor_type::shader_resource_view;ranges[0].count=8;
            ranges[0].visibility=api::shader_stage::all_graphics;
            ranges[1].type=api::descriptor_type::constant_buffer;ranges[1].count=2;
            ranges[1].binding=8;ranges[1].dx_register_index=3;ranges[1].dx_register_space=1;
            ranges[1].visibility=api::shader_stage::all_graphics;
            api::descriptor_range_with_flags flagged{};
            static_cast<api::descriptor_range &>(flagged)=ranges[1];flagged.binding=12;flagged.dx_register_space=2;
            api::pipeline_layout_param parameters[]={api::pipeline_layout_param{2,ranges},api::pipeline_layout_param{1,&flagged},api::pipeline_layout_param{ranges[1]}};
            const auto bindings=constant_bindings(3,parameters);
            check(bindings.size()==3&&bindings[0].parameter==0&&bindings[0].binding==8&&bindings[0].register_index==3&&bindings[0].register_space==1&&bindings[0].count==2,
                "real descriptor_table CBV range remains addressable after SRV range");
            check(bindings[1].parameter==1&&bindings[1].binding==12&&bindings[1].register_space==2&&bindings[2].parameter==2,
                "descriptor_table_with_flags and root CBV preserve distinct binding spaces");
            check(descriptor_bindings(3,parameters,api::descriptor_type::shader_resource_view).size()==1,
                "actual SRV table range retained for exact shader copy source lookup");
            api::descriptor_range split_srvs[2]{ranges[0],ranges[0]};split_srvs[0].visibility=api::shader_stage::vertex;split_srvs[1].visibility=api::shader_stage::pixel;
            api::pipeline_layout_param split_parameters[]{api::pipeline_layout_param{1,&split_srvs[0]},api::pipeline_layout_param{1,&split_srvs[1]}};
            check(descriptor_bindings(1,split_parameters,api::descriptor_type::shader_resource_view,api::shader_stage::pixel).empty(),
                "vertex-only t0 cannot certify pixel depth-copy source");
            const auto pixel_binding=descriptor_bindings(2,split_parameters,api::descriptor_type::shader_resource_view,api::shader_stage::pixel);
            check(pixel_binding.size()==1&&pixel_binding[0].parameter==1,"distinct VS and PS t0 select only the pixel-visible descriptor");
            check(descriptor_bindings(3,parameters,api::descriptor_type::shader_resource_view,api::shader_stage::pixel).size()==1,
                "all-graphics t0 remains a valid pixel descriptor");
            ranges[1].visibility=api::shader_stage::compute;
            check(constant_bindings(3,parameters).size()==2,"compute-only table cannot supply graphics view");
            api::sampler_desc point;point.filter=api::filter_mode::min_mag_mip_point;point.mip_lod_bias=0;
            flagged.type=api::descriptor_type::sampler;flagged.dx_register_index=1;flagged.dx_register_space=0;flagged.count=1;flagged.static_samplers=&point;
            check(static_copy_sampler(3,parameters),"actual immutable point sampler s1 certifies known depth copy");
            point.filter=api::filter_mode::min_mag_mip_linear;
            check(!static_copy_sampler(3,parameters),"linear depth-copy sampler is not inferred from shader name");
            flagged.static_samplers=nullptr;
            check(!static_copy_sampler(3,parameters),"unobserved dynamic sampler cannot certify exact depth copy");
        }
        {
            descriptor_buffers descriptors;
            const api::descriptor_heap cpu{71},gpu{72};
            const api::buffer_range a_range{{81},256,1024},b_range{{82},512,2048};
            {
                descriptor_buffers indexed;
                indexed.update(cpu,3,a_range);
                const auto version=[&]{return indexed.version(cpu,3);};
                auto before=version();
                for(unsigned i=4;i<900;++i)indexed.copy(gpu,i,cpu,i,1);
                check(before==version(),"unrelated texture copies leave the camera table valid");
                auto changed=a_range;changed.offset+=256;
                indexed.update(cpu,3,changed);
                check(before!=version(),"same resource at a new offset invalidates the camera");
                // Deliberately collide both occupancy and version buckets.
                indexed.update(cpu,3+16384,b_range);
                before=version();
                indexed.erase_resource(b_range.buffer);
                check(version()!=before && indexed.find(cpu,3)->offset==changed.offset &&
                    !indexed.find(cpu,3+16384),"collision only forces a new lookup, never stale or missing proof");
                before=version();
                indexed.copy(gpu,50,cpu,3,1);
                check(before!=version()&&!indexed.find(cpu,3),"untracked overwrite invalidates camera CBV");
                indexed.update(cpu,3,b_range);before=version();indexed.erase_heap(cpu);
                check(before!=version()&&!indexed.find(cpu,3),"heap removal invalidates camera CBV");
                indexed.update(cpu,3,a_range);before=version();indexed.clear();
                check(before!=version()&&!indexed.find(cpu,3),"clearing the registry invalidates the last camera");
                for(unsigned i=0;i<65536;++i)indexed.update(cpu,3+i,a_range);
                before=version();indexed.update(cpu,3+65536,b_range);
                check(before!=version()&&!indexed.find(cpu,3)&&!indexed.find(cpu,3+65536),"capacity reset invalidates prior cached slots");
                indexed.update(cpu,3,b_range);
                check(indexed.find(cpu,3)->buffer==b_range.buffer,"slot can be reused after capacity reset");
            }
            constant_selection selected;selected.observe(a_range,cpu,3);selected.observe(a_range,gpu,20);selected.observe(a_range,cpu,3);
            check(!selected.ambiguous&&selected.table_count==2,"identical CBV aliases share one camera and retain every distinct descriptor slot");
            auto ambiguous=selected;ambiguous.observe(b_range);
            check(ambiguous.ambiguous,"two distinct bound CBVs cannot select the first convenient camera");
            ambiguous=selected;auto shifted=a_range;shifted.offset+=256;ambiguous.observe(shifted);
            check(ambiguous.ambiguous,"same buffer at different offsets remains ambiguous");
            ambiguous=selected;shifted=a_range;shifted.size*=2;ambiguous.observe(shifted);
            check(ambiguous.ambiguous,"different visible CBV ranges fail closed");
            descriptors.update(cpu,3,a_range);descriptors.update(cpu,4,b_range);
            descriptors.copy(cpu,3,gpu,20,2);
            check(constant_aliases_current(descriptors,{selected.tables.data(),selected.table_count},a_range.buffer,a_range.offset,1024),
                "all aliased CBVs revalidate at submission");
            descriptors.update(gpu,20,b_range);
            check(!constant_aliases_current(descriptors,{selected.tables.data(),selected.table_count},a_range.buffer,a_range.offset,1024),
                "changing the second alias invalidates proof even while the first remains intact");
            descriptors.update(gpu,20,a_range);
            check(descriptors.find(gpu,20)->buffer==a_range.buffer&&descriptors.find(gpu,21)->offset==512,
                "CBV copies preserve resource and offset across CPU and GPU tables");
            descriptors.update(gpu,20,std::nullopt);
            check(!descriptors.find(gpu,20)&&descriptors.find(gpu,21).has_value(),"SRV/null overwrite removes only old CBV slot");
            descriptors.copy(cpu,99,gpu,21,1);
            check(!descriptors.find(gpu,21),"unknown descriptor source erases destination proof");
            descriptors.copy(cpu,3,cpu,4,2);
            check(descriptors.find(cpu,4)->buffer==a_range.buffer&&descriptors.find(cpu,5)->buffer==b_range.buffer,
                "overlapping table copy snapshots all original source descriptors");
            descriptors.erase_resource(a_range.buffer);
            check(!descriptors.find(cpu,3)&&!descriptors.find(cpu,4)&&descriptors.find(cpu,5).has_value(),
                "destroyed constant buffer cannot remain in any copied descriptor");
            descriptors.copy(cpu,5,gpu,10,1);descriptors.copy(cpu,0,gpu,0,4097);
            check(!descriptors.find(gpu,10),"oversized descriptor copy invalidates destination heap metadata");
            const descriptor_buffers::texture_view depth_view{{93},api::resource_view_desc{api::format::r32_float}};
            check(raw_depth_view_format(api::format::r32_float)&&raw_depth_view_format(api::format::r24_unorm_x8_uint)&&
                !raw_depth_view_format(api::format::r32_uint)&&!raw_depth_view_format(api::format::r8g8b8a8_unorm),
                "copy provenance only accepts native normalized/float depth views");
            descriptors.update_view(cpu,20,depth_view);descriptors.copy(cpu,20,gpu,32,1);
            check(descriptors.find_view(gpu,32)->resource==depth_view.resource&&!descriptors.find(gpu,32),
                "copied SRV preserves actual depth resource without masquerading as CBV");
            descriptors.copy(cpu,20,cpu,20,1);
            check(descriptors.find_view(cpu,20)->resource==depth_view.resource,"single-slot SRV self-copy retains source before overwrite");
            descriptors.copy(cpu,99,gpu,32,1);
            check(!descriptors.find_view(gpu,32)&&!descriptors.find(gpu,32),"single-slot unknown source clears old SRV and CBV proof");
            descriptors.copy(cpu,20,gpu,32,1);
            descriptors.update(cpu,20,a_range);
            descriptors.copy(cpu,20,cpu,20,1);
            check(descriptors.find(cpu,20)->buffer==a_range.buffer&&!descriptors.find_view(cpu,20),"single-slot CBV self-copy retains source before overwrite");
            check(!descriptors.find_view(cpu,20)&&descriptors.find_view(gpu,32).has_value(),"CPU descriptor reuse does not rewrite captured GPU SRV copy");
            descriptors.erase_resource(depth_view.resource);
            check(!descriptors.find_view(gpu,32),"destroyed depth resource invalidates copied SRV proof");
            descriptors.clear();
            for(unsigned i=0;i<100;++i)descriptors.update(cpu,i,a_range);
            descriptors.copy(cpu,0,gpu,100,100);
            for(unsigned i=0;i<100;i+=2)descriptors.update(gpu,100+i,b_range);
            descriptors.erase_heap(cpu);
            descriptors.erase_resource(a_range.buffer);
            for(unsigned i=0;i<100;++i){
                check(!descriptors.find(cpu,i),"removed heap retains no indexed slots");
                auto range=descriptors.find(gpu,100+i);
                check(i%2?!range:range && range->buffer==b_range.buffer,"overwritten slots survive prior resource release");
            }
            descriptors.update(cpu,4,a_range);
            descriptors.erase_resource(b_range.buffer);
            check(descriptors.find(cpu,4)&&!descriptors.find(gpu,100),"reused resource handle has independent aliases");
            api::depth_stencil_desc depth_state;
            check(classify_depth(depth_state)==depth_access::writing,"enabled writable depth is a writer");
            depth_state.depth_func=api::compare_op::never;
            check(classify_depth(depth_state)==depth_access::read_only,"NEVER depth comparison cannot modify depth");
            depth_state.depth_func=api::compare_op::always;depth_state.depth_write_mask=false;
            check(classify_depth(depth_state)==depth_access::read_only,"depth read-only pass is excluded from writer proof");
        }
        // Regression: both resources use a valid main-view camera, but only A
        // is bound as DEPTH. Submission of B must not disable A's occlusion.
        submitted_samples samples;
        {
            native_submission_guard guard;
            check(guard.submit(1)&&guard.submit(2),"read-only command lists do not poison native epochs");
            guard.observe(2);check(guard.submit(2),"fresh native depth work submits once in its own epoch");
            check(!guard.submit(2),"replaying consumed native commands cannot silently reuse camera proof");
            guard={};guard.observe(3);check(!guard.submit(4),"late submission of depth work invalidates the receiving epoch");
            guard={};guard.observe(3);guard.observe(4);check(!guard.submit(4),"recording new draws cannot hide earlier depth writes across a present");
            guard={};guard.observe(5);check(guard.submit(5),"Reset creates a fresh eligible native command recording");
        }
        auto main_depth=s;main_depth.device=reinterpret_cast<api::device *>(1);main_depth.source_depth={11};main_depth.captured_unix_ms=1000;
        auto auxiliary=main_depth;auxiliary.source_depth={22};auxiliary.captured_unix_ms=1001;
        samples.publish(main_depth);samples.publish(auxiliary);
        check(samples.take(main_depth.device,main_depth.source_depth)->source_depth==main_depth.source_depth,"auxiliary target does not replace selected depth proof");
        check(samples.take(auxiliary.device,auxiliary.source_depth).has_value(),"other selected resource retains its own proof");
        samples.publish(main_depth);main_depth.captured_unix_ms=1002;samples.publish(main_depth);
        auto older=main_depth;older.captured_unix_ms=999;samples.publish(older);
        check(samples.take(main_depth.device,main_depth.source_depth)->captured_unix_ms==1002,"older submission cannot replace newer camera proof");
        samples.publish(main_depth);samples.erase(main_depth.device,main_depth.source_depth);
        check(!samples.take(main_depth.device,main_depth.source_depth),"destroyed depth proof removed");
        samples.publish(main_depth);samples.clear();
        check(!samples.take(main_depth.device,main_depth.source_depth),"disarm invalidates submitted proof");
        samples.publish(main_depth);
        check(!samples.take(reinterpret_cast<api::device *>(2),main_depth.source_depth),"depth proof cannot cross device identity");
        {
            presentation_samples frames;
            const auto device=main_depth.device;auto *window=reinterpret_cast<void *>(7);const api::resource back_buffer{50};
            auto current=main_depth;current.captured_unix_ms=1000;current.submitted_unix_ms=1010;
            unique_views views;views.observe(current);views.observe(current);frames.submit(views);frames.seal(device,window,back_buffer,1020);
            {
                unique_views no_local;
                check(copy_source_proof(no_local,device,current.source_depth,presentation_failure::missing,{},current).has_value(),
                    "depth copy accepts source observed in prior current-epoch submission");
                const auto copy_view=copy_source_proof(views,device,current.source_depth,presentation_failure::none,current,{});
                check(copy_view&&copy_view->captured_unix_ms==current.captured_unix_ms,"same-command source proof preserves original capture time");
                auto future_local=current;future_local.position[0]+=.05f;no_local.observe(future_local);
                check(!copy_source_proof(no_local,device,current.source_depth,presentation_failure::missing,{},current),
                    "a view written after the copy cannot authorize its earlier source contents");
                unique_views poisoned=views;poisoned.invalidate(device,current.source_depth);
                check(!copy_source_proof(poisoned,device,current.source_depth,presentation_failure::none,current,current),
                    "submission-time changed source buffer poisons captured copy prefix");
                presentation_samples copies;copies.submit(views);
                check(copies.pending(device,current.source_depth).has_value(),"current epoch source visible to submitted copies");
                copies.seal(device,window,back_buffer,1020);
                check(!copies.pending(device,current.source_depth),"copy provenance cannot borrow last presentation source");
            }
            check(!frames.take(device,window,{51},current.source_depth,1040),"wrong backbuffer cannot consume presentation proof");
            check(!frames.take(device,reinterpret_cast<void *>(8),back_buffer,current.source_depth,1040),"wrong window cannot consume presentation proof");
            check(!frames.take(reinterpret_cast<api::device *>(2),window,back_buffer,current.source_depth,1040),"presentation proof cannot cross devices");
            const auto first=frames.take(device,window,back_buffer,current.source_depth,1040);
            check(first&&first->epoch>0&&first->view.captured_unix_ms==1000&&first->presented_unix_ms==1020,"current submitted view sealed without timestamp renewal");
            check(!frames.take(device,window,back_buffer,current.source_depth,1040),"proof consumed once per presentation");
            frames.submit(views);frames.seal(device,window,back_buffer,1045,false);
            presentation_failure incomplete_reason=presentation_failure::none;
            check(!frames.take(device,window,back_buffer,current.source_depth,1045,&incomplete_reason)&&incomplete_reason==presentation_failure::unknown,
                "dropped recording callback poisons entire presentation despite later matching draws");
            frames.submit(views);frames.seal(device,window,back_buffer,1046);
            check(frames.take(device,window,back_buffer,current.source_depth,1046).has_value(),"only next complete epoch can recover recording proof");
            frames.submit(views);frames.seal(device,window,back_buffer,1050);frames.seal(device,window,back_buffer,1060);
            check(!frames.take(device,window,back_buffer,current.source_depth,1060),"duplicate present has no prior-epoch fallback");
            frames.submit(views);frames.seal(device,window,back_buffer,1100);
            check(!frames.take(device,window,back_buffer,current.source_depth,1251),"recent presentation cannot renew stale native sample");
            views.clear();auto conflict=current;conflict.position[0]+=.01f;views.observe(current);views.observe(conflict);
            frames.submit(views);frames.seal(device,window,back_buffer,1100);
            check(!frames.take(device,window,back_buffer,current.source_depth,1100),"two camera views on selected DSV are ambiguous");
            views.clear();conflict=current;conflict.projection[2]+=.001f;views.observe(current);views.observe(conflict);
            frames.submit(views);frames.seal(device,window,back_buffer,1100);
            check(!frames.take(device,window,back_buffer,current.source_depth,1100),"different jitter projections cannot share a presentation proof");
            views.clear();views.observe(current);views.invalidate(device,current.source_depth);views.observe(current);
            frames.submit(views);frames.seal(device,window,back_buffer,1100);
            check(!frames.take(device,window,back_buffer,current.source_depth,1100),"unknown view poisons resource despite later matching view");
            views.clear();observe_native_draw(views,depth_access::writing,device,current.source_depth,&current);
            observe_native_draw(views,depth_access::read_only,device,current.source_depth,nullptr);
            check(views.status(device,current.source_depth)==presentation_failure::none,"unreflected read-only HUD pass does not poison depth writer proof");
            observe_native_draw(views,depth_access::unknown,device,current.source_depth,&current);
            check(views.status(device,current.source_depth)==presentation_failure::unknown,"unknown PSO cannot authorize a depth writing view");
            views.clear();observe_native_draw(views,depth_access::writing,device,current.source_depth,nullptr);
            check(views.status(device,current.source_depth)==presentation_failure::unknown,"known depth writer without reflected view fails closed");
            views.clear();observe_native_draw(views,depth_access::writing,device,current.source_depth,&current);
            conflict=current;conflict.front[1]=1;observe_native_draw(views,depth_access::writing,device,current.source_depth,&conflict);
            check(views.status(device,current.source_depth)==presentation_failure::ambiguous,"writer ambiguity distinguished from unknown view diagnostic");
            views.clear();views.observe(current);frames.submit(views);frames.seal(device,window,back_buffer,1100);frames.erase(device,current.source_depth);
            check(!frames.take(device,window,back_buffer,current.source_depth,1100),"destroyed source invalidates sealed proof");
            frames.submit(views);frames.seal(device,window,back_buffer,1100);frames.clear();
            check(!frames.take(device,window,back_buffer,current.source_depth,1100),"disarm clears presentation proof");
            views.clear();views.observe(current);auto other=current;other.source_depth={22};other.position[0]+=10;views.observe(other);
            frames.submit(views);frames.seal(device,window,back_buffer,1100);
            check(frames.take(device,window,back_buffer,current.source_depth,1100).has_value(),"auxiliary DSV view does not contaminate selected source");
            views.clear();for(unsigned i=0;i<9;++i){other=current;other.source_depth={100+i};views.observe(other);}
            frames.submit(views);frames.seal(device,window,back_buffer,1100);
            check(!frames.take(device,window,back_buffer,{100},1100),"bounded proof overflow fails closed");
            views.clear();current.captured_unix_ms=1110;current.submitted_unix_ms=1120;views.observe(current);
            frames.submit(views);frames.seal(device,window,back_buffer,1100);
            check(!frames.take(device,window,back_buffer,current.source_depth,1130),"future command sample cannot prove an earlier presentation");
            check(presentation_preserve_mode_supported(0)&&!presentation_preserve_mode_supported(1)&&!presentation_preserve_mode_supported(2),
                "only nonpreserved GenericDepth copies admit current-presentation proof");
        }
        s.ratio={-near_plane/(far_plane-near_plane),-b,0,0}; s.nearest={s.ratio[0],s.ratio[1],1,0};
        check(validate(s,expected,1100) && s.reversed,"reversed projection detected");
        const float reversed_ten=s.ratio[0]+s.ratio[1]*far_plane/10.0f;
        check(std::abs(linear_metres(s,reversed_ten)-10.0f)<.001f,"reversed metric depth");
        check(std::isinf(linear_metres(s,0.0f)),"reversed sky ignored");
        s.nearest={s.ratio[0],2.0f*s.ratio[1],.001f,0};
        check(std::abs(linear_metres(s,reversed_ten)-20.0f)<.002f,"nearest-camera remap follows engine formula");
        s.ratio[0]=NAN; check(!validate(s,expected,1100),"malformed projection rejected");
        if (argc==3 || argc==4) {
            // Optional local-only installed cache fixture. The invoking receipt
            // verifies the supplied game DLL hash before this test is run.
            const std::filesystem::path shader_path(argv[1]),compiler_path(argv[2]);
            check(shader_path.is_absolute() && compiler_path.is_absolute(),"fixture paths must be absolute");
            std::ifstream file(shader_path,std::ios::binary);
            std::vector<char> installed_shader((std::istreambuf_iterator<char>(file)),std::istreambuf_iterator<char>());
            check(!installed_shader.empty(),"installed fixture readable");
            const auto module=LoadLibraryExW(compiler_path.c_str(),nullptr,LOAD_LIBRARY_SEARCH_DLL_LOAD_DIR|LOAD_LIBRARY_SEARCH_DEFAULT_DIRS);
            check(module!=nullptr,"verified game DXC loads");
            const auto factory=reinterpret_cast<DxcCreateInstanceProc>(GetProcAddress(module,"DxcCreateInstance"));
            check(factory!=nullptr,"game DXC factory exported");
            const auto game_layout=reflect(installed_shader.data(),installed_shader.size(),factory);
            check(game_layout.has_value(),"actual installed DXIL reflects");
            const unsigned long expected_space=argc==4 ? std::stoul(argv[3]) : 1;
            check(game_layout->register_index==0 && game_layout->register_space==expected_space,"installed DXIL register/space matches independent dump");
            check(game_layout->size==1136,"installed reflected CB size matches independent dxc dump");
            check(game_layout->offsets[static_cast<std::size_t>(field::ratio)]==640 &&
                game_layout->offsets[static_cast<std::size_t>(field::projection)]==1008,
                "installed reflected offsets match independent dxc dump");
            FreeLibrary(module);
            std::cout << "host_depth_actual_installed_dxil_reflection PASS register=0 space=" << expected_space << " size=1136\n";
        } else check(argc==1,"expected no args, --upload-timing, --descriptor-timing, or shader+compiler fixture paths and optional expected register space");
        std::cout << "host_depth_reflection_and_projection PASS\n";
        return 0;
    } catch (const std::exception &error) {
        std::cerr << error.what() << '\n'; return 1;
    }
}
