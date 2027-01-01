// Separate keyboard UI experiment derived from the verified stream compositor.
// The installed/default hud_stream_addon.cpp remains byte-for-byte untouched.
// Input APIs: pinned ReShade include/reshade_api.hpp:114-152,721;
// source/runtime_api.cpp:16-63 and runtime_gui.cpp:843-845,1502-1508.
// EldenCraft compositor/src/addon.cpp:350-389 uses the same public key/block APIs.
// Play activates automatically and F8 stops it. Labs use F8 to start.
// The default target forwards only
// 1-9/E/Esc; the separate mouse target requires the original strict-capture API.
// Exact inspected upstreams for unchanged rendering:
// ReShade v6.8.0 18deaa52de0c425a78b329e9cb3c497281cd00ec,
// include/reshade_api_device.hpp; source/d3d12/d3d12_impl_command_queue.cpp:130-134;
// source/d3d12/d3d12_impl_command_list_immediate.cpp:169-172;
// source/runtime.cpp reset ordering and runtime_api.cpp semantic cache.
// EldenCraft ba7591cdde9fb16e17552cfe53546f44d0fd856e,
// compositor/src/addon.cpp:171-190,250-297: persistent texture, aligned upload
// buffers, copy barriers and fences. This original transport uses a Win32 mutex,
// not EldenCraft's mapping protocol. No engine offsets or game API calls.
// Public ReShade signal/semantic APIs may internally flush/wait; our frame path
// never waits for a free staging slot or performs mapping/file IO.
#include "stream_channel.hpp"
#include "input_channel.hpp"
#include "input_diagnostics.hpp"
#ifdef MINECOME_HUD_REPEAT_SESSION
#include "rearm_receipt.hpp"
#include "rearm_native.hpp"
#if !defined(MINECOME_HUD_WALKING_AIMED) && !defined(MINECOME_HUD_GAMEPLAY_CHAT)
#error Repeat sessions require walking aimed or the full Play input profile.
#endif
#endif
#if defined(MINECOME_HUD_WALKING_AIMED) && (!defined(MINECOME_HUD_PHYSICAL_MOVEMENT) || !defined(MINECOME_HUD_WORLD_CLICKS) || !defined(MINECOME_HUD_SELECTIVE_MOUSE))
#error Walking aimed input requires its explicit movement, world-click and selective capture definitions.
#endif
#if defined(MINECOME_HUD_PHYSICAL_MOVEMENT) && defined(MINECOME_HUD_WORLD_CLICKS) && !defined(MINECOME_HUD_WALKING_AIMED)
#error Movement and world-click profiles may only be combined by the explicit walking aimed target.
#endif
#if defined(MINECOME_HUD_GAMEPLAY_MOVEMENT) && (!defined(MINECOME_HUD_GAMEPLAY) || !defined(MINECOME_HUD_PHYSICAL_MOVEMENT) || !defined(MINECOME_HUD_SELECTIVE_MOUSE) || defined(MINECOME_HUD_WORLD_CLICKS))
#error Gameplay movement requires its explicit gameplay, physical movement and selective inventory profile without world clicks.
#endif
#if defined(MINECOME_HUD_GAMEPLAY_BLOCKS) && !defined(MINECOME_HUD_GAMEPLAY_MOVEMENT)
#error Gameplay world buttons require the sustained movement profile.
#endif
#ifdef MINECOME_HUD_GAMEPLAY_BLOCKS
#include "gameplay_world_buttons.hpp"
#endif
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
#include "gameplay_chat.hpp"
#include "gameplay_focus.hpp"
#if !defined(MINECOME_HUD_GAMEPLAY_BLOCKS)
#error Gameplay chat requires sustained movement and world-button ownership.
#endif
#endif
#ifdef MINECOME_HUD_PHYSICAL_MOVEMENT
#include "movement_forwarding.hpp"
#endif
#ifdef MINECOME_HUD_MOTION_FILTER
#include "motion_diagnostics_api.hpp"
#endif
#ifdef MINECOME_HUD_RAW_OWNER_FILTER
#include "raw_motion_diagnostics_api.hpp"
#endif
#ifdef MINECOME_HUD_LIVE_MOUSE
#ifdef MINECOME_HUD_SELECTIVE_MOUSE
#include "selective_capture_api.hpp"
#include "selective_diagnostics.hpp"
#include "selective_forwarding.hpp"
#else
#include "mouse_capture_api.hpp"
#include "mouse_diagnostics.hpp"
#endif
#include "mouse_forwarding.hpp"
#endif
#ifdef MINECOME_HUD_WORLD_CLICKS
#include "world_click.hpp"
#endif
#include "hud_contract.hpp"
#ifdef MINECOME_HUD_GAMEPLAY
#include "gameplay_keyboard_api.hpp"
#endif
#include <reshade.hpp>
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
#include "host_depth.hpp"
#include "frame_profile.hpp"
#include "worker_upload.hpp"
#include "world_reprojection.hpp"
#include "gameplay_portrait.hpp"
#endif
#include <algorithm>
#include <array>
#include <atomic>
#include <cstring>
#include <filesystem>
#include <mutex>
#include <sstream>
#include <stdexcept>
#include <thread>
#include <unordered_map>

namespace {
namespace api = reshade::api;
namespace hud = minecome::hud;
namespace st = minecome::hud::stream;
namespace ui = minecome::hud::input;
#if defined(MINECOME_HUD_GAMEPLAY_CHAT)
constexpr auto world_input_profile=ui::Profile::gameplay_chat;
#elif defined(MINECOME_HUD_GAMEPLAY_BLOCKS)
constexpr auto world_input_profile=ui::Profile::gameplay_blocks;
#endif
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
namespace depth = minecome::host_depth;
namespace fp = minecome::frame_profile;
bool frame_profile_enabled=false;
std::atomic<std::uint64_t> depth_frames{0};
std::atomic<std::uint64_t> depth_considered{0},depth_no_sample{0},depth_bad_view{0},depth_bad_source{0},depth_ready_changes{0};
std::atomic<std::uint64_t> depth_sample_age{0},depth_camera_age{0},depth_position{0},depth_basis{0},depth_projection{0},depth_other{0};
std::atomic<std::uint64_t> depth_reprojected{0},depth_warp_rejected{0},depth_strict_fallback{0};
std::atomic<std::uint64_t> depth_surround{0},depth_reverse{0};
std::atomic<std::uint64_t> depth_rotation{0},depth_adaptive{0},depth_full_height{0};
std::atomic<std::uint64_t> depth_compact{0},depth_empty{0};
std::atomic<std::uint64_t> depth_half_rows{0},depth_wide_rows{0};
std::atomic<std::uint64_t> depth_offscreen_strip{0};
// Five-second evidence must describe completed frames, not an atomic counter
// read midway through one frame's considered/outcome/readiness updates.
std::mutex depth_counters_mutex;
struct LensCoverage {
    std::uint64_t matched{}, shifted{};
    std::array<float,2> low{},high{};
    void observe(const minecome::world_reprojection::transform &warp,std::uint32_t width,std::uint32_t height){
        if(!warp.paired_lens)return;
        const std::array<float,2> delta{warp.depth_uv[0]*width,warp.depth_uv[1]*height};
        for(unsigned i=0;i<2;++i){
            low[i]=matched?std::min(low[i],delta[i]):delta[i];
            high[i]=matched?std::max(high[i],delta[i]):delta[i];
        }
        ++matched;
        if(delta[0]!=0 || delta[1]!=0)++shifted;
    }
} lens_coverage; // protected by depth_counters_mutex
struct WarpRejection {
    depth::sample native;
    depth::expected_view guest;
    std::uint32_t width=0,height=0;
    std::uint64_t image_utc=0,now=0;
};
std::optional<WarpRejection> first_warp_rejection;
bool warp_rejection_reported=false;
constexpr const char *warp_uniform_names[]={"McWarpSourceOrigin","McWarpSourceForward","McWarpSourceUp","McWarpSourceTanHalf",
    "McWarpTargetOrigin","McWarpTargetRight","McWarpTargetForward","McWarpTargetUp","McWarpClipX","McWarpClipY","McWarpClipZ","McWarpClipW","McWarpSurround",
    "McWarpRotation","McPanelFaces","McPanel0","McPanel1","McPanel2","McPanel3","McPanel4","McWarpTop","McWarpBottom","McWarpDepthOffset"};
#endif
#ifdef MINECOME_HUD_GAMEPLAY
constexpr std::uint32_t stream_schema = 3;
namespace gameplay_keyboard=minecome::gameplay_keyboard;
const gameplay_keyboard::Api *gameplay_keyboard_api=nullptr;
#else
constexpr std::uint32_t stream_schema = 1;
#endif
#ifdef MINECOME_HUD_MOTION_FILTER
namespace motion = minecome::motion;
motion::ReadDiagnostics motion_diagnostics=nullptr;
#endif
#ifdef MINECOME_HUD_RAW_OWNER_FILTER
namespace raw_motion = minecome::raw_motion;
raw_motion::ReadDiagnostics raw_motion_diagnostics=nullptr;
#endif
#ifdef MINECOME_HUD_WORLD_CLICKS
namespace world = minecome::hud::world;
#endif
#ifdef MINECOME_HUD_LIVE_MOUSE
#ifdef MINECOME_HUD_SELECTIVE_MOUSE
namespace mouse = minecome::selective;
#else
namespace mouse = minecome::mouse;
#endif
const mouse::Api *mouse_api=nullptr;
mouse::Notices mouse_notices;
void mouse_receipt(const char *event,mouse::Result result,const mouse::Snapshot &snapshot) noexcept {
    mouse_notices.push({event,result,snapshot});
}
void write_mouse_receipt(const mouse::Notice &notice,std::string_view run) {
    const auto &snapshot=notice.snapshot;
    std::ostringstream line;
    line<<"[MineComeHudInput] {\"schema\":1,\"event\":\""<<notice.event<<"\",\"run\":\""<<run<<"\",\"result\":"<<static_cast<unsigned>(notice.result)
        <<",\"flags\":"<<snapshot.flags<<",\"reason\":"<<snapshot.reason<<",\"generation\":"<<snapshot.generation
        <<",\"device_count\":"<<snapshot.device_count<<",\"eligible_devices\":"<<snapshot.eligible_devices
        <<",\"state_suppressions\":"<<snapshot.state_suppressions<<",\"data_suppressions\":"<<snapshot.data_suppressions
        <<",\"peek_suppressions\":"<<snapshot.peek_suppressions<<",\"queue_drains\":"<<snapshot.queue_drains
        <<",\"drain_failures\":"<<snapshot.drain_failures
#ifdef MINECOME_HUD_SELECTIVE_MOUSE
        <<",\"mode\":"<<static_cast<unsigned>(snapshot.mode)<<",\"axis_records_delivered\":"<<snapshot.axis_records_delivered
        <<",\"button_records_filtered\":"<<snapshot.button_records_filtered<<",\"buffer_overflows\":"<<snapshot.buffer_overflows
#endif
        ;
#ifdef MINECOME_HUD_MOTION_FILTER
    motion::Snapshot routes;
    const bool sampled=motion_diagnostics&&motion_diagnostics(&routes);
    line<<",\"motion_routes_sampled\":"<<(sampled?"true":"false");
    if(sampled)line<<",\"state_xy_observed\":"<<routes.state_xy_observed<<",\"state_xy_passed\":"<<routes.state_xy_passed
        <<",\"window_moves_passed\":"<<routes.window_moves_passed<<",\"raw_moves_passed\":"<<routes.raw_moves_passed
        <<",\"raw_mixed_blocked\":"<<routes.raw_mixed_blocked<<",\"raw_buffer_blocked\":"<<routes.raw_buffer_blocked
        <<",\"hook_motion_blocked\":"<<routes.hook_motion_blocked;
#endif
#ifdef MINECOME_HUD_RAW_OWNER_FILTER
    raw_motion::Snapshot raw_routes;
    const bool raw_sampled=raw_motion_diagnostics&&raw_motion_diagnostics(&raw_routes);
    line<<",\"raw_routes_sampled\":"<<(raw_sampled?"true":"false");
    if(raw_sampled)line<<",\"mouse_raw_packets_seen\":"<<raw_routes.mouse_raw_packets_seen
        <<",\"registered_helper_candidates\":"<<raw_routes.registered_helper_candidates
        <<",\"helper_moves_passed\":"<<raw_routes.helper_moves_passed
        <<",\"route_owner_rejected\":"<<raw_routes.route_owner_rejected
        <<",\"packet_rejected\":"<<raw_routes.packet_rejected;
#endif
    line<<",\"live_verified\":false}";
    reshade::log::message(reshade::log::level::info,line.str().c_str());
}
void drain_mouse_receipts(std::string_view run) {
    mouse::Notice notice;
    // Bound each worker iteration even if a producer continually refills.
    for(unsigned i=0;i<32&&mouse_notices.pop(notice);++i)write_mouse_receipt(notice,run);
    if(const auto dropped=mouse_notices.take_dropped()){
        const auto line="[MineComeHudInput] {\"schema\":1,\"event\":\"mouse_diagnostics_lost\",\"run\":\""+std::string(run)+"\",\"dropped\":"+std::to_string(dropped)+",\"live_verified\":false}";
        reshade::log::message(reshade::log::level::warning,line.c_str());
    }
}
#endif
constexpr char exe_sha[] = "a32d077e6b54e5cd0c5a5f3194f473779706ff266a711e4745ccdb598843340a";
constexpr char effect_name[] = "MineComeHud.fx", semantic[] = "MINECOME_HUD_1";
// Stable until module unload; fallback callbacks must never dereference Service
// without the runtime lifetime lock while AddonUninit can delete it.
std::atomic<bool> has_armed{false};
struct InputSignals {
    std::atomic<bool> input_has_started{false},input_force_close{false};
    ui::FirstClose first_close;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    // One per session. Neither the frame callback nor the transport worker
    // waits for the other. A missed update retains only the original UTC.
    std::atomic_flag copying=ATOMIC_FLAG_INIT;
    ui::Orientation view;
    void publish_view(const ui::Orientation &next) noexcept {
        if(copying.test_and_set(std::memory_order_acquire))return;
        view=next;
        copying.clear(std::memory_order_release);
    }
    void read_view(ui::Writer &writer) noexcept {
        if(copying.test_and_set(std::memory_order_acquire))return;
        writer.orientation(view);
        copying.clear(std::memory_order_release);
    }
#endif
};
// A contended callback retains its original signals, never the next run's.
std::atomic<std::shared_ptr<InputSignals>> input_signals{std::make_shared<InputSignals>()};
void record_close(ui::CloseCause cause) noexcept {
    ui::CloseSnapshot snapshot;snapshot.cause=cause;snapshot.utc=st::utc_ms();input_signals.load()->first_close.publish(snapshot);
}
bool close_receipt(std::string_view run) {
    ui::CloseSnapshot value;if(!input_signals.load()->first_close.read(value))return false;
    auto predicate=[&](unsigned mask){return !value.eligibility_sampled?"null":(value.eligibility_failures&mask)?"false":"true";};
    std::ostringstream line;
    line << "[MineComeHudInput] {\"schema\":1,\"event\":\"first_input_close\",\"run\":\"" << run
         << "\",\"cause\":\"" << ui::close_name(value.cause) << "\",\"closed_utc_ms\":" << value.utc
         << ",\"ack_utc_ms\":" << value.ack_utc << ",\"ack_observation_age_ms\":" << value.ack_observed_age
         << ",\"publication_age_ms\":" << value.publication_age << ",\"resident_age_ms\":" << value.resident_age
         << ",\"eligibility_failures\":" << value.eligibility_failures << ",\"composition_stage\":" << value.composition_stage
         << ",\"eligibility_sampled\":" << (value.eligibility_sampled?"true":"false")
         << ",\"composed\":" << predicate(1) << ",\"overlay_closed\":" << predicate(2)
         << ",\"focus_visible\":" << predicate(4) << ",\"ack_fresh\":" << predicate(32)
         << ",\"ack_snapshot_fresh\":" << predicate(64)
         << ",\"authorized_keys_held\":" << value.held_keys << ",\"f8_held\":" << (value.f8?"true":"false")
         << ",\"window_checks_sampled\":" << value.window.checked << ",\"window_checks_failed\":" << value.window.failed
         << ",\"runtime_window_matches\":" << value.window.value(ui::WindowCheck::runtime_handle)
         << ",\"window_handle_valid\":" << value.window.value(ui::WindowCheck::valid_handle)
         << ",\"window_process_owned\":" << value.window.value(ui::WindowCheck::owned_process)
         << ",\"window_not_minimized\":" << value.window.value(ui::WindowCheck::not_minimized)
         << ",\"window_visible\":" << value.window.value(ui::WindowCheck::visible)
         << ",\"window_is_foreground\":" << value.window.value(ui::WindowCheck::foreground)
         << ",\"foreground_pid\":";
    if(value.window.foreground_pid_sampled)line << value.window.foreground_pid;else line << "null";
    line << ",\"activation_elapsed_ms\":";
    if(value.activation_age_valid)line << value.activation_age_ms;else line << "null";
    line << '}';
    reshade::log::message(reshade::log::level::info,line.str().c_str());
    return true;
}
void receipt(std::string_view event, std::string_view result, std::string_view run = {}) {
    const std::string message = "[MineComeHudInput] {\"schema\":1,\"event\":\""+std::string(event)+
        "\",\"result\":\""+std::string(result)+"\",\"run\":\""+std::string(run)+"\",\"visual_verified\":false}";
    reshade::log::message(reshade::log::level::info,message.c_str());
}
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
// Optional developer capture: the test launcher supplies a fresh ignored
// runtime/evidence directory. No default disk writes, no draw-thread I/O and no
// shader assets in source control. Never overwrite a previous observation.
void save_rejected_depth_writer(std::string_view run) noexcept {
    try {
        std::array<wchar_t,4096> configured{};
        const auto size=GetEnvironmentVariableW(L"MINECOME_DEPTH_DIAGNOSTIC_DIR",configured.data(),static_cast<DWORD>(configured.size()));
        if(!size||size>=configured.size()||run.size()!=32||run.find_first_not_of("0123456789abcdef")!=std::string_view::npos)return;
        const std::filesystem::path directory(configured.data());if(!directory.is_absolute())return;
        for(auto cursor=directory;!cursor.empty();){
            const auto attributes=GetFileAttributesW(cursor.c_str());
            if(attributes==INVALID_FILE_ATTRIBUTES||(attributes&FILE_ATTRIBUTE_REPARSE_POINT)||!(attributes&FILE_ATTRIBUTE_DIRECTORY))return;
            auto parent=cursor.parent_path();if(parent==cursor)break;cursor=std::move(parent);
        }
        const auto snapshot=depth::instance().take_rejected_pipeline();if(!snapshot)return;
        const auto prefix="native-depth-rejected-"+std::string(run);
        const auto write=[&](const std::string &suffix,const void *data,std::size_t bytes){
            if(bytes>2u*1024u*1024u)return false;
            const auto path=directory/(prefix+suffix);
            st::Handle file(CreateFileW(path.c_str(),GENERIC_WRITE,0,nullptr,CREATE_NEW,FILE_ATTRIBUTE_NORMAL|FILE_FLAG_OPEN_REPARSE_POINT,nullptr));
            DWORD written=0;return file&&WriteFile(file.value,data,static_cast<DWORD>(bytes),&written,nullptr)&&written==bytes;
        };
        bool saved=true;
        if(!snapshot->vertex.empty())saved=write("-vs.dxil",snapshot->vertex.data(),snapshot->vertex.size())&&saved;
        if(!snapshot->pixel.empty())saved=write("-ps.dxil",snapshot->pixel.data(),snapshot->pixel.size())&&saved;
        std::ostringstream metadata;
        metadata<<"{\"schema\":1,\"run\":\""<<run<<"\",\"pipeline\":"<<snapshot->pipeline
            <<",\"source_depth\":"<<snapshot->source_depth<<",\"vertex_bytes\":"<<snapshot->vertex.size()
            <<",\"pixel_bytes\":"<<snapshot->pixel.size()<<",\"width\":"<<snapshot->width<<",\"height\":"<<snapshot->height
            <<",\"depth_compare\":"<<snapshot->depth_compare<<",\"depth_enabled\":"<<(snapshot->depth_enabled?"true":"false")
            <<",\"depth_write\":"<<(snapshot->depth_write?"true":"false")<<",\"saved\":"<<(saved?"true":"false")<<"}";
        const auto text=metadata.str();saved=write(".json",text.data(),text.size())&&saved;
        receipt("depth_writer_snapshot",saved?"saved":"write_failed",run);
    }catch(...){receipt("depth_writer_snapshot","capture_failed",run);}
}
#endif
void input_receipt(std::string_view event,const ui::Writer &inputs,std::string_view run,std::uint64_t closed_wait=0) {
    const auto &status=inputs.status();
    std::ostringstream line;
    line << "[MineComeHudInput] {\"schema\":1,\"event\":\"" << event << "\",\"run\":\"" << run
         << "\",\"reason\":\"" << inputs.reason() << "\",\"host_state\":" << status.state
         << ",\"guest_state\":" << status.ack.state << ",\"events_sent\":" << status.sequence
         << ",\"events_acknowledged\":" << status.ack.sequence
         << ",\"max_prearm_ack_age_ms\":" << status.max_prearm_ack_age_ms
         << ",\"prearm_stale_observations\":" << status.prearm_stale_observations
         << ",\"prearm_recoveries\":" << status.prearm_recoveries
         << ",\"rejected_at_utc_ms\":" << status.rejected_at_utc_ms
         << ",\"rejected_ack_utc_ms\":" << status.rejected_ack_utc_ms
         << ",\"rejected_host_state\":" << status.rejected_host_state
         << ",\"closed_ack_wait_ms\":" << closed_wait << ",\"visual_verified\":false}";
    reshade::log::message(reshade::log::level::info,line.str().c_str());
}
struct Session {
    st::Identity identity;
    std::uint64_t begun = 0, deadline = 0;
    bool live(std::uint64_t utc, std::uint64_t steady) const {
        return utc < identity.expires_utc_ms && steady >= begun && steady < deadline;
    }
};
#ifdef MINECOME_HUD_REPEAT_SESSION
namespace rearm = minecome::hud::rearm;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
constexpr auto repeat_profile=rearm::Profile::gameplay;
#else
constexpr auto repeat_profile=rearm::Profile::lab;
#endif
bool prepare_repeat_generation(const st::Header &header);
bool repeat_render_retired();
#endif
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
// Optional full Play handoff. Only the worker touches the per-run events.
// A host without the complete set keeps the existing Play input path.
using Dialogue=ui::GameplayDialogue;
constexpr std::uint32_t dialogue_hidden=12,dialogue_recovering=13;
class DialogueEvents {
public:
    explicit DialogueEvents(Dialogue &state,hud::PortraitSignals &signals):state_(state),portrait_(signals){}
    ~DialogueEvents(){close();}
    void open(const std::string &run){
        const auto prefix=L"Local\\MineComeDialogue_"+std::wstring(run.begin(),run.end());
        ask_.reset(OpenEventW(EVENT_MODIFY_STATE,FALSE,(prefix+L"_ask").c_str()));
        inventory_.reset(OpenEventW(EVENT_MODIFY_STATE,FALSE,(prefix+L"_inventory").c_str()));
        hold_.reset(OpenEventW(SYNCHRONIZE,FALSE,(prefix+L"_hold").c_str()));
        ready_.reset(OpenEventW(EVENT_MODIFY_STATE,FALSE,(prefix+L"_ready").c_str()));
        available_.reset(OpenEventW(EVENT_MODIFY_STATE,FALSE,(prefix+L"_available").c_str()));
        if(ask_&&hold_&&ready_&&available_&&ResetEvent(ready_.value)&&SetEvent(available_.value)){
            portrait_.open(run);
            state_.open();enabled_=true;
        }
    }
    void close() noexcept {
        if(!enabled_)return;
        state_.close();enabled_=false;
        ResetEvent(ready_.value);ResetEvent(available_.value);
        portrait_.close();
    }
    bool holding(){
        if(!enabled_)return false;
        const auto wait=WaitForSingleObject(hold_.value,0);
        if(wait!=WAIT_TIMEOUT&&wait!=WAIT_OBJECT_0)throw std::runtime_error("dialogue_hold_failed");
        const bool held=wait==WAIT_OBJECT_0;
        if(!held&&signalled_){
            if(!ResetEvent(ready_.value))throw std::runtime_error("dialogue_reset_failed");
            signalled_=false;
        }
        state_.hold(held);
        return held;
    }
    void update_portrait(bool allowed,std::uint64_t now) noexcept {
        if(enabled_)portrait_.update(allowed&&signalled_,now);
    }
    void publish(const ui::Status &input,const ui::GameplayFocus &focus,bool foreground){
        if(!enabled_)return;
        if(input.state==2){close();return;}
        const auto request=state_.take_request();
        const bool grant=!signalled_&&state_.ready(focus.pause_acknowledged(input.ack.sequence));
        if(!request&&!grant)return;
        if(input.state!=1||!foreground||!input.live||input.ack.state!=1||input.ack.screen!=0||
           !ui::fresh(input.ack.utc,st::utc_ms()))return;
        if(request&&ui::GameplayFocus::phase(focus.snapshot())==ui::GameplayFocus::active){
            if(request==Dialogue::talk)SetEvent(ask_.value);
            else if(request==Dialogue::inventory&&inventory_)SetEvent(inventory_.value);
        }
        if(grant)signalled_=SetEvent(ready_.value)!=FALSE;
    }
private:
    Dialogue &state_;
    hud::PortraitChannel portrait_;
    st::Handle ask_,inventory_,hold_,ready_,available_;
    bool enabled_=false,signalled_=false;
};
#endif
std::mutex runtimes_mutex;
bool owned_window(HWND window);
struct Service {
    st::Handle stop{CreateEventW(nullptr,TRUE,FALSE,nullptr)};
    std::thread worker;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    HMODULE renderer_module=nullptr,shader_compiler_module=nullptr;
    ui::GameplayFocus focus;
    Dialogue dialogue;
    hud::PortraitSignals portrait;
    std::atomic<HWND> input_window{nullptr};
    fp::totals frame_totals;
    std::atomic<std::shared_ptr<st::WorkerUpload>> worker_pool;
    std::atomic<std::uint64_t> worker_copies{0};
    // A coalescing wake only. The worker still owns all mapping I/O and
    // validates the same original timestamps and channel identities.
    st::Handle work_ready{CreateEventW(nullptr,FALSE,FALSE,nullptr)};
#endif
    std::wstring config;
    std::atomic<bool> compatible{false}, terminal{false}, busy_request_preserves_lease{false};
    std::atomic<std::shared_ptr<const Session>> session;
    std::atomic<std::shared_ptr<const st::Frame>> publication;
    std::atomic<std::shared_ptr<const ui::Status>> input_status;
    std::unique_ptr<ui::Mailbox> input_mailbox=std::make_unique<ui::Mailbox>();
#ifdef MINECOME_HUD_WORLD_CLICKS
    std::unique_ptr<world::Queue> world_clicks=std::make_unique<world::Queue>();
    world::Click pending_click;
#endif
    std::atomic<unsigned> input_request{0}; // 0 waiting, 1 arm, 2 close.
    std::atomic<std::uint64_t> last_input_render{0};
    std::atomic<api::effect_runtime *> input_owner{nullptr};
    std::atomic<std::uint64_t> uploaded{0}, dropped{0}, submitted{0}, busy_renewals_deferred{0};
    std::atomic<std::uint64_t> payload_bytes{0},copied_bytes{0},metadata_only{0};
    std::uint64_t frame_wakes=0,frames_on_wake=0; // Worker thread only.
    std::array<std::atomic<std::uint32_t>,252> upload_age{};
    unsigned upload_percentile(unsigned percentile)const{
        const auto total=uploaded.load();
        if(!total)return 0;
        std::uint64_t sum=0;
        for(unsigned ms=0;ms<upload_age.size();++ms){
            sum+=upload_age[ms].load(std::memory_order_relaxed);
            if(sum*100>=total*percentile)return ms;
        }
        return 251;
    }
    std::atomic<unsigned> renderer_error{0};
    // Latest preactivation observation only; worker logs it at the existing
    // five-second cadence. Independent diagnostic fields may span two adjacent
    // frames and never authorize capture or refresh any ownership/freshness.
    std::atomic<std::uint64_t> prearm_samples{0},prearm_observed{0};
    std::atomic<std::uint32_t> prearm_failures{0},prearm_keys{0},prearm_f8{0},prearm_stage{0};
#ifdef MINECOME_HUD_LIVE_MOUSE
    std::atomic<std::uint32_t> prearm_mouse_result{0},prearm_mouse_flags{0},prearm_mouse_reason{0};
    std::atomic<std::uint32_t> prearm_mouse_buttons{0},prearm_mouse_devices{0},prearm_mouse_eligible{0};
#endif
#ifdef MINECOME_HUD_REPEAT_SESSION
    rearm::Policy rearm_policy{repeat_profile};
    std::atomic<bool> retiring{false};
    st::Handle producer;
#endif
    explicit Service(HMODULE module) {
        const auto path = st::module_path(module); const auto slash = path.find_last_of(L"/\\");
        if (slash != path.npos) config = path.substr(0,slash+1)+
#ifdef MINECOME_HUD_GAMEPLAY_BLOCKS
            #ifdef MINECOME_HUD_GAMEPLAY_CHAT
            L"MineComeHudGameplayChat.ini";
            #else
            L"MineComeHudGameplayBlocks.ini";
            #endif
#elif defined(MINECOME_HUD_GAMEPLAY_MOVEMENT)
            L"MineComeHudGameplayMovement.ini";
#elif defined(MINECOME_HUD_GAMEPLAY)
            L"MineComeHudGameplay.ini";
#elif defined(MINECOME_HUD_REPEAT_SESSION)
            L"MineComeHudWalkingRepeat.ini";
#elif defined(MINECOME_HUD_WALKING_AIMED)
            L"MineComeHudWalkingAimed.ini";
#elif defined(MINECOME_HUD_PHYSICAL_MOVEMENT)
            L"MineComeHudMovement.ini";
#elif defined(MINECOME_HUD_SELECTIVE_MOUSE)
            L"MineComeHudSelective.ini";
#elif defined(MINECOME_HUD_WORLD_CLICKS)
            L"MineComeHudWorld.ini";
#elif defined(MINECOME_HUD_LIVE_MOUSE)
            L"MineComeHudMouse.ini";
#else
            L"MineComeHudInput.ini";
#endif
    }
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    ~Service(){depth::instance().set_dxc_factory(nullptr);if(shader_compiler_module)FreeLibrary(shader_compiler_module);}
#endif
    bool stopping() const { return !stop || WaitForSingleObject(stop.value,0) != WAIT_TIMEOUT; }
#ifdef MINECOME_HUD_WORLD_CLICKS
    void drain_world_clicks(const Session &accepted,ui::Writer &inputs) {
        // Worker-only formatting/log IO. No record may outlive the current
        // activation, image, ACK or original physical capture freshness.
        for(unsigned i=0;i<world::max_clicks;++i){
            if(!pending_click.sequence&&!world_clicks->pop(pending_click))return;
            const auto now=st::steady_ms(),utc=st::utc_ms();const auto &peer=inputs.status();
            const auto frame=publication.load(std::memory_order_acquire);
            const auto rendered=last_input_render.load(std::memory_order_acquire);
            const bool closed=stopping()||terminal.load(std::memory_order_acquire)||input_signals.load()->input_force_close.load(std::memory_order_acquire)||
                input_request.load(std::memory_order_acquire)==2||peer.state!=1;
            // HUD freshness is 250 ms, but strict mouse ownership expires at
            // 100 ms. Re-query its exact captured owner/generation here; a
            // render stall must not emit after that shorter lease has expired.
            mouse::Snapshot capture;
            const auto capture_result=closed?mouse::Result::unavailable:mouse_api->query(pending_click.window,pending_click.token,&capture);
            const bool captured=world::capture_matches(pending_click,capture_result==mouse::Result::ok&&(capture.flags&mouse::active)
#ifdef MINECOME_HUD_SELECTIVE_MOUSE
                &&!(capture.flags&mouse::draining)&&capture.mode==mouse::Mode::buttons
#endif
                ,capture.token,capture.generation);
            const bool session_live=accepted.live(utc,now),ack_fresh=ui::fresh(peer.ack.utc,utc),
                observation_fresh=now>=peer.observed&&now-peer.observed<=ui::fresh_ms,
                render_fresh=rendered&&now>=rendered&&now-rendered<=ui::fresh_ms,
                image_fresh=frame&&st::uploaded_fresh(frame->observation,now),overflow=world_clicks->overflowed();
            const bool live=!closed&&session_live&&peer.live&&peer.ack.state==1&&ack_fresh&&
                observation_fresh&&render_fresh&&image_fresh&&!overflow;
            const auto decision=world::delivery_with_capture(pending_click,live,utc,now,peer.ack.sequence,peer.ack.screen,
                captured?world::Capture::matched:capture_result==mouse::Result::busy?world::Capture::busy:world::Capture::unavailable);
            if(decision.outcome==world::Delivery::wait)return;
            if(decision.outcome==world::Delivery::drop){
                // Never silently skip an in-session sequence and emit later
                // clicks. Closed-session records are discarded without IO.
                if(!closed){
                    std::ostringstream details;
                    details<<"[MineComeWorldInputDiagnostic] {\"schema\":1,\"run\":\""<<accepted.identity.run
                        <<"\",\"event\":\"delivery_dropped\",\"reason\":\""<<world::name(decision.reason)
                        <<"\",\"sequence\":"<<pending_click.sequence<<",\"utc_ms\":"<<utc<<",\"click_utc_ms\":"<<pending_click.utc
                        <<",\"lease_deadline_ms\":"<<pending_click.lease_deadline<<",\"steady_ms\":"<<now
                        <<",\"session_live\":"<<session_live<<",\"peer_live\":"<<peer.live<<",\"ack_state\":"<<peer.ack.state
                        <<",\"ack_sequence\":"<<peer.ack.sequence<<",\"required_ack_sequence\":"<<pending_click.ui_sequence
                        <<",\"ack_screen\":"<<peer.ack.screen<<",\"ack_fresh\":"<<ack_fresh
                        <<",\"ack_observation_fresh\":"<<observation_fresh<<",\"render_fresh\":"<<render_fresh
                        <<",\"image_fresh\":"<<image_fresh<<",\"queue_overflow\":"<<overflow
                        <<",\"capture_result\":"<<static_cast<unsigned>(capture_result)<<",\"capture_reason\":"<<capture.reason
                        <<",\"capture_flags\":"<<capture.flags<<",\"capture_generation\":"<<capture.generation
                        <<",\"required_capture_generation\":"<<pending_click.generation
                        <<",\"capture_owner_matches\":"<<(capture.token==pending_click.token)
                        <<",\"capture_lease_remaining_ms\":"<<capture.lease_remaining_ms<<'}';
                    reshade::log::message(reshade::log::level::info,details.str().c_str());
                    record_close(ui::CloseCause::mouse_transition);input_signals.load()->input_force_close.store(true,std::memory_order_release);
                    inputs.finish("world_click_delivery_failed");
                    receipt("world_click","delivery_failed",accepted.identity.run);
                }
                pending_click={};
                continue;
            }
            std::ostringstream line;
            line<<"[MineComeWorldInput] {\"schema\":1,\"run\":\""<<accepted.identity.run<<"\",\"sequence\":"<<pending_click.sequence
                <<",\"utc_ms\":"<<pending_click.utc<<",\"action\":"<<pending_click.action<<'}';
            // Re-check asynchronous closure immediately before publication.
            if(!input_signals.load()->input_force_close.load(std::memory_order_acquire)&&!terminal.load(std::memory_order_acquire)&&!stopping())
                reshade::log::message(reshade::log::level::info,line.str().c_str());
            pending_click={};
        }
    }
#endif
    void end(std::string_view why, std::string_view run) {
        if(input_signals.load()->input_has_started.load(std::memory_order_acquire))record_close(ui::CloseCause::session_end);
        input_signals.load()->input_force_close.store(true,std::memory_order_release);
        terminal.store(true,std::memory_order_release);
        publication.store({},std::memory_order_release);
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        // Wait for any in-progress update_layers before disarming. No
        // render callback can publish an old camera after this boundary.
        {std::lock_guard lock(runtimes_mutex);depth::instance().arm(false,{});}
#endif
        receipt("session_end",why,run);
        std::ostringstream counters;
        counters << "[MineComeHudInput] {\"schema\":1,\"event\":\"final_counters\",\"run\":\"" << run
                 << "\",\"uploaded\":" << uploaded.load() << ",\"dropped\":" << dropped.load()
                 << ",\"payload_bytes\":" << payload_bytes.load() << ",\"copied_bytes\":" << copied_bytes.load()
                 << ",\"metadata_only\":" << metadata_only.load()
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
                 << ",\"worker_copies\":" << worker_copies.load()
#endif
                 << ",\"frame_wakes\":" << frame_wakes << ",\"frames_on_wake\":" << frames_on_wake
                 << ",\"upload_age_p50_ms\":" << upload_percentile(50) << ",\"upload_age_p95_ms\":" << upload_percentile(95)
                 << ",\"submitted\":" << submitted.load()
                 << ",\"busy_renewals_deferred\":" << busy_renewals_deferred.load()
                 << ",\"visual_verified\":false}";
        reshade::log::message(reshade::log::level::info,counters.str().c_str());
    }
#ifdef MINECOME_HUD_REPEAT_SESSION
    bool retire_session(const ui::Status &closed,std::string_view reason,std::vector<ui::Event> &pending) {
        const auto owner=rearm_policy.current();
        ui::CloseSnapshot closure;
        if(!input_signals.load()->first_close.read(closure)||
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
           !rearm::normal_gameplay_close(closure.cause,reason)||
#else
           !rearm::normal_input_close(closure.cause,reason)||world_clicks->overflowed()||
#endif
           closed.state!=2||closed.ack.state!=2||closed.sequence!=closed.ack.sequence||renderer_error.load()||
           input_mailbox->overflowed()) {
            rearm_policy.fail(owner);receipt("rearm","unclean_native_close",owner.arm.identity.run);return false;
        }
        if(rearm_policy.begin_retirement(owner,rearm::Outcome::completed,st::steady_ms())!=rearm::Result::accepted)return false;
        // Render callbacks hide and relinquish capture on their own thread.
        // The worker only observes their receipts under the lifetime lock.
        retiring.store(true,std::memory_order_release);
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        receipt("rearm","retiring",owner.arm.identity.run);
#endif
        const auto prefix=config+L"."+std::wstring(owner.arm.identity.run.begin(),owner.arm.identity.run.end());
        const auto until=st::steady_ms()+60000;
        while(!stopping()&&st::steady_ms()<until) {
            if(!repeat_render_retired()||WaitForSingleObject(producer.value,0)!=WAIT_OBJECT_0) {
                WaitForSingleObject(stop.value,25);continue;
            }
            std::vector<std::uint8_t> bytes;
            rearm::ControllerCleanup cleanup;std::string error,digest;
            if(!st::read_file(prefix+L".cleanup.ini",4096,stop.value,&bytes,nullptr)) {
                WaitForSingleObject(stop.value,25);continue;
            }
            if(!rearm::parse_cleanup(std::string_view(reinterpret_cast<const char *>(bytes.data()),bytes.size()),owner,cleanup,error,repeat_profile)||
               !st::read_file(prefix+L".verification.json",1024u*1024u,stop.value,nullptr,&digest)||digest!=cleanup.verification_sha256) {
                receipt("rearm","controller_proof_rejected",owner.arm.identity.run);rearm_policy.fail(owner);return false;
            }
            // With callbacks retired, discard only this closed generation's
            // undelivered records. Fresh queues are allocated before next arm.
            pending.clear();ui::Event ignored;while(input_mailbox->pop(ignored)){}
#ifdef MINECOME_HUD_WORLD_CLICKS
            world::Click click;while(world_clicks->pop(click)){}pending_click={};
#endif
            drain_mouse_receipts(owner.arm.identity.run);
            const auto now=st::steady_ms();rearm::Retirement proof;
            proof.input={owner,now,{true,true,closed.sequence,closed.ack.sequence}};
            proof.queues={owner,now,{true,0,0,false}};
            proof.renderer={owner,now,{true,true,true,true}};
            proof.capture={owner,now,{true,true,false}};
            proof.producer={owner,now,{true}};
            proof.controller={owner,now,cleanup};
            if(rearm_policy.retire(proof,now)!=rearm::Result::accepted)return false;
            const auto text=rearm::format_retired(owner,cleanup,rearm_policy.phase(),repeat_profile);
            const auto temporary=prefix+L".retired.ini.tmp",destination=prefix+L".retired.ini";
            st::Handle file(CreateFileW(temporary.c_str(),GENERIC_WRITE,0,nullptr,CREATE_NEW,FILE_ATTRIBUTE_NORMAL,nullptr));
            DWORD written=0;
            if(text.empty()||!file||!WriteFile(file.value,text.data(),static_cast<DWORD>(text.size()),&written,nullptr)||
               written!=text.size()||!FlushFileBuffers(file.value))return false;
            file.reset();
            if(!MoveFileExW(temporary.c_str(),destination.c_str(),MOVEFILE_WRITE_THROUGH))return false;
            receipt("rearm",rearm_policy.phase()==rearm::Phase::idle?"idle":"exhausted",owner.arm.identity.run);
            return rearm_policy.phase()==rearm::Phase::idle;
        }
        rearm_policy.fail(owner);receipt("rearm","cleanup_timeout",owner.arm.identity.run);return false;
    }
#endif
    bool verify_startup() {
        std::string digest;
        if (!st::read_file(st::module_path(),512u*1024u*1024u,stop.value,nullptr,&digest) || digest != exe_sha) {
            receipt("compatibility","exe_rejected"); return false;
        }
        const auto start=st::process_start();
        if (!start || config.empty()) { receipt("compatibility","process_identity_failed"); return false; }
        compatible.store(true,std::memory_order_release); receipt("compatibility","exact_tools_exe");
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        // ReShade 18deaa52de0c425a78b329e9cb3c497281cd00ec,
        // examples/09-depth/generic_depth_addon.cpp:158-171. The reviewed
        // selective-r6 patch leaves that source and UUID unchanged.
        const bool proxy_read=renderer_module && st::read_file(st::module_path(renderer_module),16u*1024u*1024u,stop.value,nullptr,&digest);
        const bool depth_compatible=proxy_read && digest==MINECOME_PLAY_PROXY_SHA256;
        // kcd2/reshade/selective_capture_adapter.hpp:161-172 preserves
        // the previously proven lease on BUSY without renewing it.
        // Enable bounded renewal deferral only for the rebuilt exact proxy;
        // this identity is independent of optional DXIL reflection support.
        busy_request_preserves_lease.store(depth_compatible,std::memory_order_release);
        if(depth_compatible){
            const auto existing=GetModuleHandleW(L"dxcompiler.dll");
            const auto compiler_path=existing?std::filesystem::path(st::module_path(existing)):
                std::filesystem::path(st::module_path()).parent_path().parent_path()/L"Win64Shared"/L"dxcompiler.dll";
            if(st::read_file(compiler_path.wstring(),64u*1024u*1024u,stop.value,nullptr,&digest) &&
                digest=="570a1a7357893615417edf5ab356625b5b6b721a131bc7331bf17289d4928ed7"){
                shader_compiler_module=LoadLibraryExW(compiler_path.c_str(),nullptr,LOAD_LIBRARY_SEARCH_DLL_LOAD_DIR|LOAD_LIBRARY_SEARCH_DEFAULT_DIRS);
                if(shader_compiler_module)depth::instance().set_dxc_factory(reinterpret_cast<DxcCreateInstanceProc>(GetProcAddress(shader_compiler_module,"DxcCreateInstance")));
            }
            receipt("host_depth",shader_compiler_module?"exact_dxil_compiler":"dxil_compiler_unavailable");
        }
        depth::instance().set_compatible(depth_compatible);
        receipt("host_depth",depth_compatible?"exact_proxy":"proxy_unavailable");
#endif
        return true;
    }
    void run() noexcept {
        try {
#ifndef MINECOME_HUD_GAMEPLAY_CHAT
            if(!verify_startup())return;
#endif
            const auto pid=GetCurrentProcessId(); const auto start=st::process_start();
            if(!start)return;
#ifdef MINECOME_HUD_REPEAT_SESSION
            for(unsigned attempt=0;attempt<rearm::session_limit(repeat_profile)&&!stopping();++attempt) {
            bool repeat_ready=false;
            std::string arm_digest;
#endif
            st::Identity identity;
            std::string last_error;
            while (!stopping()) {
                std::vector<std::uint8_t> bytes;
                if (st::read_file(config,st::max_arm_bytes,stop.value,&bytes,
#ifdef MINECOME_HUD_REPEAT_SESSION
                                  &arm_digest
#else
                                  nullptr
#endif
                                  )) {
                    std::string error;
                    if (st::parse_arm(std::string_view(reinterpret_cast<const char *>(bytes.data()),bytes.size()),
                                      pid,start,st::utc_ms(),identity,error,stream_schema)) {
#ifdef MINECOME_HUD_REPEAT_SESSION
                        // Leave the retired arm untouched until the explicit
                        // controller archives it; never auto-replay that arm.
                        if(attempt&&identity.run==rearm_policy.current().arm.identity.run) {
                            WaitForSingleObject(stop.value,100);continue;
                        }
#endif
                        break;
                    }
                    if (error != last_error) { receipt("arm",error); last_error=error; }
                }
                WaitForSingleObject(stop.value,100);
            }
            if (stopping()) return;
            // One immutable arm per generation. No runtime reload, bad
            // producer or replacement config can reopen or renew this session.
            auto accepted=std::make_shared<Session>(); accepted->identity=identity;
            const auto utc=st::utc_ms(); accepted->begun=st::steady_ms();
            if (identity.expires_utc_ms <= utc || identity.expires_utc_ms-utc > st::maximum_lease(identity)) {
                end("arm_expired",identity.run); return;
            }
            accepted->deadline=accepted->begun+(identity.expires_utc_ms-utc);
            st::Channel channel;
            if (!channel.open(identity)) { end(channel.reason(),identity.run); return; }
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
            // The Java producer creates a per-run auto-reset event before
            // signalling readiness. A wake never authorizes a frame. The
            // normal poll below still validates identity, age and sequence.
            const std::wstring frame_name=L"Local\\MineComeHudFrameReady_"+std::wstring(identity.run.begin(),identity.run.end());
            st::Handle frame_ready(OpenEventW(SYNCHRONIZE,FALSE,frame_name.c_str()));
            bool frame_woke=false,skip_frame_wait=false;
            frame_wakes=frames_on_wake=0;
#endif
#ifdef MINECOME_HUD_REPEAT_SESSION
            producer.reset(OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION|SYNCHRONIZE,FALSE,identity.producer_pid));
            if(!producer||st::process_start(producer.value)!=identity.producer_start){end("producer_identity",identity.run);return;}
            std::shared_ptr<const st::Frame> initial;
            while(!stopping()&&!initial) {
                const auto result=channel.poll(initial);
                if(result==st::Poll::closed||result==st::Poll::failed){end("initial_frame_failed",identity.run);return;}
                if(!initial)WaitForSingleObject(stop.value,5);
            }
            if(stopping())return;
            rearm::Arm arm{{identity.run,arm_digest,identity.target_pid,identity.producer_pid,identity.target_start,identity.producer_start},
                {initial->header.width,initial->header.height,initial->header.pitch},identity.expires_utc_ms};
            if(rearm_policy.admit(arm,true,st::utc_ms(),st::steady_ms())!=rearm::Result::accepted||!prepare_repeat_generation(initial->header)) {
                end("rearm_admission_failed",identity.run);return;
            }
            publication.store(initial,std::memory_order_release);
#endif
            session.store(accepted,std::memory_order_release); has_armed.store(true,std::memory_order_release);
            receipt("arm","accepted",identity.run);
#if defined(MINECOME_HUD_REPEAT_SESSION) && defined(MINECOME_HUD_GAMEPLAY_CHAT)
            receipt("play_generation",std::to_string(rearm_policy.admitted_count())+"."+std::to_string(pid)+"."+std::to_string(start),identity.run);
#endif
            ui::Writer inputs;
            bool input_created=inputs.create(identity
#ifdef MINECOME_HUD_GAMEPLAY_BLOCKS
                ,world_input_profile
#elif defined(MINECOME_HUD_GAMEPLAY_MOVEMENT)
                ,ui::Profile::gameplay_movement
#elif defined(MINECOME_HUD_GAMEPLAY)
                ,ui::Profile::gameplay
#elif defined(MINECOME_HUD_PHYSICAL_MOVEMENT)
                ,ui::Profile::movement
#endif
                ),input_closed_logged=false,first_close_logged=false;
            if(!input_created) receipt("input",inputs.reason(),identity.run);
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
            DialogueEvents dialogue_events(dialogue,portrait);
#ifdef MINECOME_HUD_REPEAT_SESSION
            if(input_created)dialogue_events.open(identity.run);
#endif
#endif
            input_status.store(std::make_shared<ui::Status>(inputs.status()),std::memory_order_release);
            std::vector<ui::Event> pending_input;pending_input.reserve(ui::ring_count);
            auto reported=st::steady_ms(); bool first=false; unsigned last_renderer_error=0;
            while (!stopping()) {
                if(input_created) {
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
                    input_signals.load()->read_view(inputs);
#endif
#ifdef MINECOME_HUD_LIVE_MOUSE
                    drain_mouse_receipts(identity.run);
#endif
                    const auto last_render=last_input_render.load(std::memory_order_acquire);
                    const auto now=st::steady_ms();
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
                    // Rendering may stop completely when the player minimizes
                    // the window. This worker observes ownership, never keys.
                    const auto window=input_window.load(std::memory_order_acquire);
                    const bool valid=inputs.status().state!=1||owned_window(window);
                    const bool window_foreground=valid&&window&&GetForegroundWindow()==window&&
                        !IsIconic(window)&&IsWindowVisible(window);
                    const bool holding=inputs.status().state==1&&dialogue_events.holding();
                    const bool foreground=window_foreground&&!holding;
                    const bool render_ok=inputs.status().state!=1||(valid&&focus.render_ok(foreground,now,last_render));
#else
                    const bool render_ok=inputs.status().state!=1||(last_render&&now>=last_render&&now-last_render<=ui::fresh_ms);
#endif
                    if(input_signals.load()->input_force_close.load(std::memory_order_acquire)||input_request.load(std::memory_order_acquire)==2||input_mailbox->overflowed()
#ifdef MINECOME_HUD_WORLD_CLICKS
                        ||world_clicks->overflowed()
#endif
                        ) {
                        if(input_mailbox->overflowed())record_close(ui::CloseCause::mailbox_overflow);
                        inputs.finish("ownership_closed");
                    } else if(!render_ok) {
                        record_close(ui::CloseCause::render_stale);
                        inputs.finish("render_stale");
                    } else {
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
                        // Once armed, sample the header and commit any waiting
                        // edges under one lock. A separate poll could wake the
                        // reader with new axes but without the queued keys.
                        const bool streaming=inputs.status().state==1;
                        if(!streaming)inputs.poll();
#else
                        inputs.poll();
#endif
                        if(inputs.status().state==0&&input_request.load(std::memory_order_acquire)==1) {
                            if(!inputs.arm())inputs.finish("arm_not_ready");
                            else {receipt("input","keyboard_armed",identity.run);input_receipt("input_armed",inputs,identity.run);}
                        }
                        if(inputs.status().state==1) {
                            ui::Event event;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
                            using Action=ui::GameplayFocus::Action;
                            const auto plan=streaming?focus.plan(foreground,inputs.status().ack.sequence):
                                ui::GameplayFocus::Plan{focus.snapshot(),Action::forward};
                            if(plan.action!=Action::forward){
                                // Uncommitted edges belong to the old window
                                // lease. A pause marker cancels committed downs.
                                pending_input.clear();
                                while(input_mailbox->pop(event)){}
                                inputs.orientation({});
                                if(plan.action==Action::beat)inputs.publish_armed({});
                                else {
                                    const bool restore=plan.action==Action::resume;
                                    const ui::Event marker{st::utc_ms(),ui::Kind::focus,restore?1u:0u};
                                    if(inputs.publish_armed(std::span{&marker,1})){
                                        focus.committed(plan,inputs.status().sequence);
                                        if(restore&&ui::GameplayFocus::phase(focus.snapshot())==ui::GameplayFocus::active)
                                            dialogue.resumed();
                                        input_receipt(restore?"focus_resumed":"focus_suspended",inputs,identity.run);
                                    }
                                }
                            }else{
                                while(pending_input.size()<ui::ring_count&&input_mailbox->pop(event))pending_input.push_back(event);
                                if(streaming){
                                    if(inputs.publish_armed(pending_input))pending_input.clear();
                                }else if(!pending_input.empty()&&inputs.append(pending_input))pending_input.clear();
                            }
#else
                            while(pending_input.size()<ui::ring_count&&input_mailbox->pop(event))pending_input.push_back(event);
                            if(!pending_input.empty()&&inputs.append(pending_input))pending_input.clear();
#endif
                        }
                    }
                    // A contended mutex may defer the terminal header. Retry
                    // that bounded write and observe the guest's close ACK.
                    if(inputs.status().state==2)inputs.poll();
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
                    dialogue_events.update_portrait(window_foreground&&holding&&inputs.status().state==1,st::steady_ms());
                    dialogue_events.publish(inputs.status(),focus,window_foreground);
#endif
                    input_status.store(std::make_shared<ui::Status>(inputs.status()),std::memory_order_release);
                    if(inputs.status().state==2&&!input_closed_logged) {
                        record_close(ui::CloseCause::worker_terminal);
                        receipt("input",inputs.reason(),identity.run);input_receipt("input_closed",inputs,identity.run);input_closed_logged=true;
                    }
                    if(inputs.status().state==2&&!first_close_logged)first_close_logged=close_receipt(identity.run);
                }
                std::shared_ptr<const st::Frame> next;
                const auto result=channel.poll(next);
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
                if(frame_woke){
                    ++frame_wakes;
                    if(next)++frames_on_wake;
                    // The orientation wake or fallback poll may have won
                    // the race and already consumed this exact frame. Back
                    // off for one normal wait, never the rest of the run.
                    else skip_frame_wait=true;
                    frame_woke=false;
                }
#endif
                if (result == st::Poll::closed || result == st::Poll::failed) {
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
                    dialogue_events.close();
#endif
                    // Withdraw rendered ownership immediately. Keep only the
                    // closed input mapping briefly so the real client tick can
                    // acknowledge its control release before handles vanish.
                    end(channel.reason(),identity.run);
                    if(input_created) {
                        inputs.finish("image_channel_closed");
                        record_close(ui::CloseCause::worker_terminal);
                        const auto close_started=st::steady_ms();
                        while(!stopping()&&(inputs.status().ack.state!=2||!first_close_logged)&&st::steady_ms()-close_started<1500) {
#ifdef MINECOME_HUD_LIVE_MOUSE
                            drain_mouse_receipts(identity.run);
#endif
                            inputs.poll();
                            input_status.store(std::make_shared<ui::Status>(inputs.status()),std::memory_order_release);
                            if(!first_close_logged)first_close_logged=close_receipt(identity.run);
                            WaitForSingleObject(stop.value,5);
                        }
                        input_receipt("input_final",inputs,identity.run,st::steady_ms()-close_started);
                        if(!first_close_logged)first_close_logged=close_receipt(identity.run);
                    }
#ifdef MINECOME_HUD_REPEAT_SESSION
                    if(result==st::Poll::closed&&input_created&&retire_session(inputs.status(),inputs.reason(),pending_input)) {
                        repeat_ready=true;break;
                    }
#endif
                    return;
                }
                if (next) {
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
                    if(auto pool=worker_pool.load())pool->prepare(*next);
#endif
                    publication.store(std::move(next),std::memory_order_release);
                    if (!first) { receipt("frame","first_received",identity.run); first=true; }
                }
#ifdef MINECOME_HUD_WORLD_CLICKS
                if(input_created)drain_world_clicks(*accepted,inputs);
#endif
                const auto renderer=renderer_error.load(std::memory_order_relaxed);
                if (renderer && renderer != last_renderer_error) {
                    receipt("renderer","failure_"+std::to_string(renderer),identity.run); last_renderer_error=renderer;
                }
                const auto now=st::steady_ms();
                if (now-reported >= 5000) {
                    std::ostringstream line;
                    line << "[MineComeHudInput] {\"schema\":1,\"event\":\"counters\",\"run\":\"" << identity.run
                         << "\",\"uploaded\":" << uploaded.load() << ",\"dropped\":" << dropped.load()
                         << ",\"payload_bytes\":" << payload_bytes.load() << ",\"copied_bytes\":" << copied_bytes.load()
                         << ",\"metadata_only\":" << metadata_only.load()
                         << ",\"submitted\":" << submitted.load()
                         << ",\"busy_renewals_deferred\":" << busy_renewals_deferred.load();
                    if(input_created&&inputs.status().state==0) {
                        const auto observed=prearm_observed.load(std::memory_order_relaxed);
                        line << ",\"prearm_samples\":" << prearm_samples.load(std::memory_order_relaxed)
                             << ",\"prearm_observation_age_ms\":" << (observed&&now>=observed?now-observed:~std::uint64_t{0})
                             << ",\"prearm_failures\":" << prearm_failures.load(std::memory_order_relaxed)
                             << ",\"prearm_keys\":" << prearm_keys.load(std::memory_order_relaxed)
                             << ",\"prearm_f8\":" << prearm_f8.load(std::memory_order_relaxed)
                             << ",\"prearm_composition_stage\":" << prearm_stage.load(std::memory_order_relaxed);
#ifdef MINECOME_HUD_LIVE_MOUSE
                        line << ",\"prearm_mouse_result\":" << prearm_mouse_result.load(std::memory_order_relaxed)
                             << ",\"prearm_mouse_flags\":" << prearm_mouse_flags.load(std::memory_order_relaxed)
                             << ",\"prearm_mouse_reason\":" << prearm_mouse_reason.load(std::memory_order_relaxed)
                             << ",\"prearm_mouse_buttons\":" << prearm_mouse_buttons.load(std::memory_order_relaxed)
                             << ",\"prearm_mouse_devices\":" << prearm_mouse_devices.load(std::memory_order_relaxed)
                             << ",\"prearm_mouse_eligible_devices\":" << prearm_mouse_eligible.load(std::memory_order_relaxed);
#endif
                    }
                    line << ",\"visual_verified\":false}";
                    reshade::log::message(reshade::log::level::info,line.str().c_str()); reported=now;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
                    const auto depth_stats=depth::instance().counters();
                    std::unique_lock depth_count_lock(depth_counters_mutex);
                    std::ostringstream depth_line;
                    depth_line << "[MineComeHudInput] {\"event\":\"host_depth\",\"run\":\"" << identity.run
                        << "\",\"reflected\":" << depth_stats.shaders_reflected << ",\"reflection_rejected\":" << depth_stats.reflection_rejected
                        << ",\"mapped\":" << depth_stats.map_attempts << ",\"map_failed\":" << depth_stats.map_failed
                        << ",\"non_upload\":" << depth_stats.non_upload_rejected << ",\"view_rejected\":" << depth_stats.view_rejected
                        << ",\"accepted\":" << depth_stats.accepted << ",\"submitted\":" << depth_stats.submitted
                        << ",\"composited\":" << depth_frames.load() << ",\"considered\":" << depth_considered.load()
                        << ",\"no_sample\":" << depth_no_sample.load() << ",\"bad_view\":" << depth_bad_view.load()
                        << ",\"bad_source\":" << depth_bad_source.load() << ",\"ready_changes\":" << depth_ready_changes.load()
                        << ",\"sample_age\":" << depth_sample_age.load() << ",\"camera_age\":" << depth_camera_age.load()
                        << ",\"position\":" << depth_position.load() << ",\"basis\":" << depth_basis.load()
                        << ",\"projection\":" << depth_projection.load() << ",\"other_view\":" << depth_other.load()
                        << ",\"reprojected\":" << depth_reprojected.load() << ",\"warp_rejected\":" << depth_warp_rejected.load()
                        << ",\"strict_fallback\":" << depth_strict_fallback.load()
                        << ",\"surround_frames\":" << depth_surround.load() << ",\"reverse_frames\":" << depth_reverse.load()
                        << ",\"rotation_frames\":" << depth_rotation.load() << ",\"adaptive_frames\":" << depth_adaptive.load()
                        << ",\"compact_frames\":" << depth_compact.load() << ",\"empty_frames\":" << depth_empty.load()
                        << ",\"half_row_frames\":" << depth_half_rows.load() << ",\"wide_row_frames\":" << depth_wide_rows.load()
                        << ",\"offscreen_strips\":" << depth_offscreen_strip.load()
                        << ",\"full_height_frames\":" << depth_full_height.load()
                        << ",\"paired_lens_frames\":" << lens_coverage.matched << ",\"jitter_corrected_frames\":" << lens_coverage.shifted
                        << ",\"raster_offset_px_min\":[" << lens_coverage.low[0] << ',' << lens_coverage.low[1] << ']'
                        << ",\"raster_offset_px_max\":[" << lens_coverage.high[0] << ',' << lens_coverage.high[1] << ']'
                        << ",\"presentation_seals\":" << depth_stats.presentation_seals << ",\"presentation_accepted\":" << depth_stats.presentation_accepted
                        << ",\"presentation_identity\":" << depth_stats.presentation_identity << ",\"presentation_missing\":" << depth_stats.presentation_missing
                        << ",\"presentation_ambiguous\":" << depth_stats.presentation_ambiguous << ",\"presentation_unknown\":" << depth_stats.presentation_unknown
                        << ",\"presentation_overflow\":" << depth_stats.presentation_overflow << ",\"presentation_age\":" << depth_stats.presentation_age
                        << ",\"native_reads\":" << depth_stats.native_reads << ",\"native_nonwriters\":" << depth_stats.native_nonwriters
                        << ",\"native_unknown_draws\":" << depth_stats.native_unknown_draws << ",\"native_budget_rejected\":" << depth_stats.native_budget_rejected
                        << ",\"recording_contention\":" << depth_stats.recording_contention << ",\"recording_waits\":" << depth_stats.recording_waits
                        << ",\"native_incomplete_epochs\":" << depth_stats.native_incomplete_epochs << ",\"native_unknown_access\":" << depth_stats.native_unknown_access
                        << ",\"native_viewport_rejected\":" << depth_stats.native_viewport_rejected << ",\"native_pipeline_missing\":" << depth_stats.native_pipeline_missing
                        << ",\"native_layout_missing\":" << depth_stats.native_layout_missing << ",\"native_binding_missing\":" << depth_stats.native_binding_missing
                        << ",\"native_binding_ambiguous\":" << depth_stats.native_binding_ambiguous
                        << ",\"native_resource_rejected\":" << depth_stats.native_resource_rejected << ",\"native_map_failed\":" << depth_stats.native_map_failed
                        << ",\"native_incoherent\":" << depth_stats.native_incoherent << ",\"native_invalid_view\":" << depth_stats.native_invalid_view
                        << ",\"native_submission_changed\":" << depth_stats.native_submission_changed
                        << ",\"native_copy_draws\":" << depth_stats.native_copy_draws << ",\"native_copy_accepted\":" << depth_stats.native_copy_accepted
                        << ",\"native_copy_source_missing\":" << depth_stats.native_copy_source_missing << ",\"native_copy_rejected\":" << depth_stats.native_copy_rejected
                        << ",\"native_descriptor_updates\":" << depth_stats.native_descriptor_updates
                        << ",\"native_descriptor_copies\":" << depth_stats.native_descriptor_copies
                        << ",\"secondary_hits\":" << depth_stats.secondary_hits << "}";
                    const auto warp_rejection=warp_rejection_reported?std::optional<WarpRejection>{}:first_warp_rejection;
                    if(warp_rejection)warp_rejection_reported=true;
                    depth_count_lock.unlock();
                    reshade::log::message(reshade::log::level::info,depth_line.str().c_str());
                    const auto profile=depth::instance().profile_counters();
                    if(profile.enabled){
                        std::ostringstream timing;
                        timing << "[MineComeHudInput] {\"event\":\"native_depth_profile\",\"run\":\"" << identity.run
                            << "\",\"sample_interval\":" << profile.sample_interval << ",\"categories\":{";
                        for(std::size_t i=0;i<profile.categories.size();++i){
                            if(i)timing << ',';
                            const auto &p=profile.categories[i];
                            timing << '"' << depth::profile_category_names[i] << "\":{\"calls\":" << p.calls
                                << ",\"samples\":" << p.samples << ",\"wait_ns\":" << p.wait_ns
                                << ",\"hold_ns\":" << p.hold_ns << ",\"max_wait_ns\":" << p.max_wait_ns
                                << ",\"max_hold_ns\":" << p.max_hold_ns << '}';
                        }
                        timing << "},\"descriptor_copy_counts\":[";
                        for(std::size_t i=0;i<profile.descriptor_copy_counts.size();++i){if(i)timing << ',';timing << profile.descriptor_copy_counts[i];}
                        timing << "],\"frame_timing\":";
                        frame_totals.write(timing);
                        timing << "}";
                        reshade::log::message(reshade::log::level::info,timing.str().c_str());
                    }
                    if(warp_rejection){
                        const auto &r=*warp_rejection;
                        std::ostringstream detail;
                        detail<<"[MineComeHudInput] {\"event\":\"world_warp_rejected\",\"run\":\""<<identity.run
                            <<"\",\"width\":"<<r.width<<",\"height\":"<<r.height<<",\"now\":"<<r.now
                            <<",\"image_utc\":"<<r.image_utc<<",\"camera_utc\":"<<r.guest.captured_unix_ms
                            <<",\"native_utc\":"<<r.native.captured_unix_ms;
                        const auto array=[&](const char *name,const auto &values){detail<<",\""<<name<<"\":[";bool first=true;
                            for(const auto value:values){if(!first)detail<<',';first=false;if(std::isfinite(value))detail<<value;else detail<<"null";}detail<<']';};
                        array("source_position",r.guest.position);array("source_forward",r.guest.forward);array("source_up",r.guest.up);
                        array("target_position",r.native.position);array("target_right",r.native.right);array("target_front",r.native.front);array("target_up",r.native.up);
                        array("ratio",r.native.ratio);array("far_and_fov",std::array<float,2>{r.native.far_metres,r.guest.vertical_fov});
                        for(unsigned row=0;row<4;++row){depth::vec4 values{};for(unsigned col=0;col<4;++col)values[col]=r.native.projection_element(row,col);
                            array(("projection_row"+std::to_string(row)).c_str(),values);}
                        detail<<'}';reshade::log::message(reshade::log::level::info,detail.str().c_str());
                    }
                    save_rejected_depth_writer(identity.run);
                    if(const auto copy=depth::instance().take_copy_diagnostic()){
                        std::ostringstream detail;
                        detail<<"[MineComeHudInput] {\"event\":\"native_depth_copy\",\"run\":\""<<identity.run
                            <<"\",\"stage\":"<<copy->stage<<",\"proof_status\":"<<copy->proof_status
                            <<",\"source\":"<<copy->source<<",\"destination\":"<<copy->destination
                            <<",\"source_width\":"<<copy->source_width<<",\"source_height\":"<<copy->source_height
                            <<",\"destination_width\":"<<copy->destination_width<<",\"destination_height\":"<<copy->destination_height
                            <<",\"source_format\":"<<copy->source_format<<",\"view_format\":"<<copy->view_format
                            <<",\"source_samples\":"<<copy->source_samples<<",\"source_levels\":"<<copy->source_levels<<'}';
                        reshade::log::message(reshade::log::level::info,detail.str().c_str());
                    }
#endif
                }
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
                if(work_ready && input_created && inputs.status().state==1){
                    const HANDLE events[]={stop.value,work_ready.value,frame_ready.value};
                    const auto wake=WaitForMultipleObjects(frame_ready&&!skip_frame_wait?3:2,events,FALSE,5);
                    skip_frame_wait=false;
                    frame_woke=wake==WAIT_OBJECT_0+2;
                    if(wake!=WAIT_FAILED)continue;
                    frame_ready.reset();
                }
#endif
                WaitForSingleObject(stop.value,5);
            }
#ifdef MINECOME_HUD_REPEAT_SESSION
            if(repeat_ready)continue;
#endif
            end("stopped",identity.run);
#ifdef MINECOME_HUD_REPEAT_SESSION
            return;
            }
#endif
        } catch (...) {
            terminal.store(true,std::memory_order_release); publication.store({},std::memory_order_release);
            try { end("worker_exception",{}); } catch (...) { /* Already hidden; no exception may leave the worker. */ }
        }
    }
    void shutdown() {
        if (stop) SetEvent(stop.value);
        if (worker.joinable()) worker.join(); // AddonUninit, never DllMain/render.
    }
};
Service *service=nullptr;
struct Upload { api::resource buffer{}; std::uint64_t completion=0; };
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
struct FrameTiming {
    api::query_heap heap{};
    std::uint64_t hz=0;
    fp::ring slots;
    api::command_list *writing=nullptr;
    fp::stage mode=fp::gpu_empty;
    fp::clock::time_point start{};
    unsigned uploads=0,frames=0;
    bool tried=false;
    bool begin(api::effect_runtime *runtime,api::command_list *cmd){
        auto *device=runtime->get_device();
        if(!tried){
            tried=true;
            hz=runtime->get_command_queue()->get_timestamp_frequency();
            if(!hz||!device->create_query_heap(api::query_type::timestamp,2*slots.size,&heap)){
                ++service->frame_totals.unavailable;heap={};
            }
        }
        if(heap==0||writing||!slots.available(service->frame_totals,hz,[&](auto index,auto *pair){
            return device->get_query_heap_results(heap,api::query_type::timestamp,index,2,pair,sizeof(std::uint64_t));
        }))return false;
        cmd->end_query(heap,api::query_type::timestamp,slots.next*2);
        writing=cmd;
        return true;
    }
    void end(api::command_list *cmd,fp::stage which){
        if(cmd&&writing==cmd){
            cmd->end_query(heap,api::query_type::timestamp,slots.next*2+1);
            slots.complete(which);writing=nullptr;
        }
    }
};
#endif
struct RuntimeState {
#ifdef MINECOME_HUD_REPEAT_SESSION
    bool repeat_retired=false;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    bool keyboard_released=false;
    std::uint64_t retirement_fence=0;
#endif
#endif
    HWND window=nullptr;
    api::resource texture{};
    api::resource_view view{};
    api::fence fence{};
    std::array<Upload,3> uploads{};
    api::effect_uniform_variable active{},frame{},rect{};
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    api::effect_uniform_variable portrait{},layers{},depth_ready{},depth_projection{},depth_nearest{},guest_projection{};
    api::effect_texture_variable host_depth{};
    api::effect_uniform_variable warp_ready{};
    std::array<api::effect_uniform_variable,std::size(warp_uniform_names)> warp_uniforms{};
    api::effect_technique warp_technique{};
    api::effect_technique compact_technique{};
    api::effect_technique half_rows{},wide_rows{};
    hud::WorldBounds uploaded_bounds{};
    FrameTiming timing;
    std::shared_ptr<st::WorkerUpload> worker_pool;
    std::array<Upload,st::WorkerUpload::size> local_uploads{};
    st::Header uploaded_header{};
    bool depth_armed=false;
    bool previous_depth_ready=false;
    std::uint64_t depth_sequence=0;
#endif
    api::effect_technique technique{};
    bool bound=false, failed=false;
    bool reshade_overlay=false;
#ifdef MINECOME_HUD_GAMEPLAY
    ui::KeyboardGate keyboard{true};
    bool gameplay_keyboard_leased=false;
#else
    ui::KeyboardGate keyboard;
#endif
    std::uint32_t previous_keys=0;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    ui::GameplayStartup startup;
    ui::GameplayFocus::Ticket focus_generation=0;
    bool align_input_sequence=false;
    ui::ChatKeyboard chat_keyboard;
    ui::ReleasedTapGate chat_taps;
    ui::GameplayStopTap stop_tap;
    ui::GameplayDialogueTap dialogue_tap,inventory_tap;
    Dialogue::Ticket dialogue_detached=0;
    std::uint32_t chat_world_held=0;
    bool chat_caps=false,chat_caps_initialized=false,chat_caps_down=false;
#endif
#ifdef MINECOME_HUD_PHYSICAL_MOVEMENT
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    ui::MovementGate movement{127u,true};
#else
    ui::MovementGate movement;
#endif
#endif
    std::uint32_t width=0,height=0,pitch=0,texture_height=0,format=1;
    std::uint64_t next_fence=0,uploaded_sequence=0,uploaded_observation=0;
#ifdef MINECOME_HUD_LIVE_MOUSE
    api::effect_uniform_variable cursor_visible{},cursor{};
    ui::PointerForwarder pointer;
#ifdef MINECOME_HUD_GAMEPLAY_BLOCKS
    ui::GameplayWorldButtons world_buttons{world_input_profile};
#endif
    hud::Rect rectangle;
    std::uint32_t target_width=0,target_height=0,uploaded_screen=0;
    std::uint64_t forwarded_events=0,transition_sequence=0,mouse_generation=0;
    std::uint32_t transition_screen=0;
    bool transition=false,mouse_leased=false,mouse_capability_reported=false;
#ifdef MINECOME_HUD_SELECTIVE_MOUSE
    mouse::ForwardingLease selective_lease;
    mouse::ModeGate selective_mode;
    mouse::ObservationRecovery observation_recovery;
#endif
#ifdef MINECOME_HUD_WORLD_CLICKS
    world::Gate world_click;
#endif
#endif
};
// Guards runtime resources, input owner and the generation transition.
std::unordered_map<api::effect_runtime *,RuntimeState> runtimes;
bool owned_window(HWND window) {
    DWORD pid=0;
    return window && IsWindow(window) && GetWindowThreadProcessId(window,&pid) && pid == GetCurrentProcessId();
}
bool visible(api::effect_runtime *runtime, const RuntimeState &state,ui::WindowSnapshot *details=nullptr,HWND *observed_foreground=nullptr) {
    ui::WindowSnapshot discarded;
    auto &snapshot=details?*details:discarded;
    // Same predicates and short-circuit order as the previous visibility gate.
    // PID lookup for a different foreground window is diagnostic-only, and is
    // performed below only when the gate closes. No app titles are collected.
    if(!snapshot.record(ui::WindowCheck::runtime_handle,reinterpret_cast<HWND>(runtime->get_hwnd())==state.window))return false;
    if(!snapshot.record(ui::WindowCheck::valid_handle,state.window&&IsWindow(state.window)))return false;
    DWORD pid=0;
    if(!snapshot.record(ui::WindowCheck::owned_process,GetWindowThreadProcessId(state.window,&pid)&&pid==GetCurrentProcessId()))return false;
    if(!snapshot.record(ui::WindowCheck::not_minimized,!IsIconic(state.window)))return false;
    if(!snapshot.record(ui::WindowCheck::visible,IsWindowVisible(state.window)!=FALSE))return false;
    const HWND foreground=GetForegroundWindow();
    if(observed_foreground)*observed_foreground=foreground;
    return snapshot.record(ui::WindowCheck::foreground,foreground==state.window);
}
bool visible_for_frame(api::effect_runtime *runtime,const RuntimeState &state){
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    ui::WindowSnapshot w;
    if(visible(runtime,state,&w))return true;
    // Visibility may change again before the input frame destructor.
    if(ui::background_window(w)&&service->input_owner.load(std::memory_order_acquire)==runtime&&
        service->input_request.load(std::memory_order_acquire)==1&&service->focus.interrupt()&&service->work_ready.value)
        SetEvent(service->work_ready.value);
    return false;
#else
    return visible(runtime,state);
#endif
}
#ifdef MINECOME_HUD_LIVE_MOUSE
void release_mouse(api::effect_runtime *runtime,RuntimeState &state) {
    if(!state.mouse_leased||!mouse_api)return;
    mouse::Snapshot snapshot;
    auto result=mouse_api->release(reinterpret_cast<std::uintptr_t>(state.window),reinterpret_cast<std::uintptr_t>(runtime),&snapshot);
    state.mouse_leased=false;mouse_receipt("mouse_release",result,snapshot);
#ifdef MINECOME_HUD_SELECTIVE_MOUSE
    state.selective_lease.released();
#endif
}
bool queue_input(RuntimeState &state,const ui::Event &event) {
    if(!service->input_mailbox->push(event))return false;
    ++state.forwarded_events;return true;
}
bool queue_pointer(RuntimeState &state,const ui::PointerBatch &batch) {
    for(std::size_t i=0;i<batch.count;++i)if(!queue_input(state,batch.events[i]))return false;
    return true;
}
#ifdef MINECOME_HUD_PHYSICAL_MOVEMENT
bool queue_movement(RuntimeState &state,const ui::MovementEdges &edges,std::uint64_t utc) {
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    constexpr auto &movement_keys=ui::flight_movement_keys;
#else
    constexpr auto &movement_keys=ui::movement_keys;
#endif
    // Releases precede any new presses, including before E/Esc reaches Java.
    for(std::size_t i=0;i<movement_keys.size();++i)if(edges.up&(1u<<i))
        if(!queue_input(state,{utc,ui::Kind::key_up,movement_keys[i],0,0,0}))return false;
    for(std::size_t i=0;i<movement_keys.size();++i)if(edges.down&(1u<<i))
        if(!queue_input(state,{utc,ui::Kind::key_down,movement_keys[i],0,0,0}))return false;
    for(std::size_t i=0;i<movement_keys.size();++i)if(edges.pulse&(1u<<i)){
        if(!queue_input(state,{utc,ui::Kind::key_down,movement_keys[i],0,0,0})||
           !queue_input(state,{utc,ui::Kind::key_up,movement_keys[i],0,0,0}))return false;
    }
    return true;
}
#endif
#endif
#if defined(MINECOME_HUD_REPEAT_SESSION) && defined(MINECOME_HUD_GAMEPLAY_CHAT)
// gameplay_keyboard_adapter.hpp:28-30 and gameplay_keyboard_policy.hpp:21.
// release succeeds only for the exact lease, and only once. Preserve that
// proof if F8 releases the lease several frames before the guest finishes.
void release_play_keyboard(api::effect_runtime *runtime,RuntimeState &state) noexcept {
    if(!state.gameplay_keyboard_leased||!gameplay_keyboard_api)return;
    if(gameplay_keyboard_api->release(reinterpret_cast<std::uintptr_t>(state.window),reinterpret_cast<std::uintptr_t>(runtime))) {
        state.gameplay_keyboard_leased=false;state.keyboard_released=true;
    }
}
#endif
void close_keyboard(api::effect_runtime *runtime,ui::CloseCause cause,const ui::CloseSnapshot *snapshot=nullptr) noexcept {
#if defined(MINECOME_HUD_REPEAT_SESSION) && defined(MINECOME_HUD_GAMEPLAY_CHAT)
    if(const auto it=runtimes.find(runtime);it!=runtimes.end())release_play_keyboard(runtime,it->second);
#elif defined(MINECOME_HUD_GAMEPLAY)
    if(gameplay_keyboard_api)gameplay_keyboard_api->release(reinterpret_cast<std::uintptr_t>(runtime->get_hwnd()),reinterpret_cast<std::uintptr_t>(runtime));
#endif
    if(service&&service->input_owner.load(std::memory_order_acquire)==runtime) {
        if(snapshot)input_signals.load()->first_close.publish(*snapshot);else record_close(cause);
        service->input_request.store(2,std::memory_order_release);
        input_signals.load()->input_force_close.store(true,std::memory_order_release);
    }
}
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
// Forget the old physical generation without dispatching its key-ups to
// a different screen. GPU handles and the live stream belong to the session.
void detach_controls(api::effect_runtime *runtime,RuntimeState &state){
    if(state.gameplay_keyboard_leased){
#ifdef MINECOME_HUD_REPEAT_SESSION
        release_play_keyboard(runtime,state);
#else
        gameplay_keyboard_api->release(reinterpret_cast<std::uintptr_t>(state.window),reinterpret_cast<std::uintptr_t>(runtime));
#endif
        state.gameplay_keyboard_leased=false;
    }
    release_mouse(runtime,state);
    state.keyboard=ui::KeyboardGate{true};state.startup={};state.previous_keys=0;
    state.chat_keyboard={};state.chat_taps={};state.stop_tap={};state.chat_world_held=0;
    state.dialogue_tap={};
    state.inventory_tap={};
    state.chat_caps=state.chat_caps_initialized=state.chat_caps_down=false;
    state.movement=ui::MovementGate{127u,true};state.pointer={};
    state.world_buttons=ui::GameplayWorldButtons{world_input_profile};
    state.transition=false;state.transition_sequence=0;state.transition_screen=0;
    state.selective_lease={};state.selective_mode={};state.observation_recovery={};
    // A hold can arrive between reading the dialogue and focus tickets.
    // Keep the generation needed to prove the drain or retire on F8 even
    // when the ordinary lost-focus branch wins that race.
    if(Dialogue::phase(service->dialogue.snapshot())!=Dialogue::held)state.mouse_generation=0;
}
#ifdef MINECOME_HUD_REPEAT_SESSION
// Like retirement, require API2 release to prove the exact owner, including
// the DirectInput drain. An expired lease or a busy request is not proof.
void detach_for_dialogue(api::effect_runtime *runtime,RuntimeState &state,Dialogue::Ticket t){
    if(state.dialogue_detached==t)return;
    release_play_keyboard(runtime,state);
    mouse::Snapshot capture;
    const auto token=reinterpret_cast<std::uintptr_t>(runtime);
    const auto result=mouse_api->release(reinterpret_cast<std::uintptr_t>(state.window),token,&capture);
    if(!state.keyboard_released||!rearm::capture_released(result,capture,token,state.mouse_generation))return;
    state.mouse_leased=false;
    const auto generation=state.mouse_generation;
    detach_controls(runtime,state);
    state.mouse_generation=generation; // F8 can retire Play while still detached.
    state.dialogue_detached=t;
    state.focus_generation=ui::GameplayFocus::generation(service->focus.snapshot());
    state.align_input_sequence=true;
}
#endif
#endif
void capture_keyboard(api::effect_runtime *runtime,RuntimeState &state,bool composed,std::uint32_t composition_stage) {
    if(!service)return;
    const auto peer=service->input_status.load(std::memory_order_acquire);
    if(!peer)return;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    constexpr auto ui_key_count=ui::gameplay_ui_key_count;
    constexpr auto keys=ui::gameplay_capture_keys;
#else
    constexpr std::size_t ui_key_count=11;
#ifdef MINECOME_HUD_PHYSICAL_MOVEMENT
    constexpr std::array<std::uint32_t,16> keys{0x31,0x32,0x33,0x34,0x35,0x36,0x37,0x38,0x39,0x45,0x1b,0x57,0x41,0x53,0x44,0x20};
#else
    constexpr std::array<std::uint32_t,11> keys{0x31,0x32,0x33,0x34,0x35,0x36,0x37,0x38,0x39,0x45,0x1b};
#endif
#endif
    std::uint32_t held=0;
#ifndef MINECOME_HUD_GAMEPLAY_CHAT
    for(std::size_t i=0;i<keys.size();++i)if(runtime->is_key_down(keys[i]))held|=1u<<i;
#endif
    const auto now=st::steady_ms();
    ui::WindowSnapshot window;HWND observed_foreground=nullptr;
    const bool window_eligible=visible(runtime,state,&window,&observed_foreground);
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    using Focus=ui::GameplayFocus;
    const auto owner=service->input_owner.load(std::memory_order_acquire);
    if(owner&&owner!=runtime)return;
    const auto dialogue_ticket=service->dialogue.snapshot();
    const auto dialogue_phase=Dialogue::phase(dialogue_ticket);
#ifdef MINECOME_HUD_REPEAT_SESSION
    if(owner==runtime&&peer->state==1&&(dialogue_phase==Dialogue::held||dialogue_phase==Dialogue::returning)){
        if(window_eligible&&(runtime->is_key_down(VK_F8)||runtime->is_key_released(VK_F8))){
            close_keyboard(runtime,ui::CloseCause::second_f8);release_mouse(runtime,state);return;
        }
        if(dialogue_phase==Dialogue::held&&(window_eligible||ui::background_window(window))){
            detach_for_dialogue(runtime,state,dialogue_ticket);
            if(window_eligible&&composition_stage==dialogue_hidden&&state.dialogue_detached==dialogue_ticket)
                service->dialogue.detached(dialogue_ticket);
            return;
        }
    }
#endif
    const auto drop_background=[&](const ui::WindowSnapshot &sample){
        if(!ui::background_window(sample))return false;
        if((peer->state==1||service->input_request.load(std::memory_order_acquire)==1)&&
            service->focus.interrupt()&&service->work_ready.value)SetEvent(service->work_ready.value);
        if(state.keyboard.consumed()||state.mouse_leased||state.gameplay_keyboard_leased)detach_controls(runtime,state);
        else state.startup={};
        return true;
    };
    if(!window_eligible){
        if(!drop_background(window)){
            close_keyboard(runtime,ui::CloseCause::eligibility_lost);release_mouse(runtime,state);
        }
        return;
    }
    // The proxy also validates the HWND. Focus can leave between our
    // observation and the device call. Confirm the actual loss before
    // treating a denied renewal as recoverable.
    const auto lost_during_capture=[&]{
        ui::WindowSnapshot changed;
        return !visible(runtime,state,&changed)&&drop_background(changed);
    };
    const auto ticket=service->focus.snapshot();
    const bool recovering=Focus::phase(ticket)!=Focus::active;
    // If resume committed during this hidden callback, let the next real
    // composition own input. Never forward from the last native frame.
    if(composition_stage==dialogue_hidden)return;
    if(composition_stage==dialogue_recovering){
        if(!recovering)return;
        composed=true; // Normal fresh texture and focus checks already passed.
    }
    if(recovering){
        if(state.focus_generation!=Focus::generation(ticket)){
            detach_controls(runtime,state);
            state.focus_generation=Focus::generation(ticket);
            state.align_input_sequence=true;
        }
        if(composed)service->focus.composed(now);
        if(Focus::phase(ticket)==Focus::lost||peer->state!=1)return;
    }else if(state.align_input_sequence){
        // Focus markers advance the same sequence as UI transitions.
        // Dropped mailbox entries never made it into that sequence.
        state.forwarded_events=service->focus.resume_sequence();
        state.align_input_sequence=false;
    }
#endif
    const auto utc=st::utc_ms();const bool f8=runtime->is_key_down(VK_F8);
#ifdef MINECOME_HUD_LIVE_MOUSE
#ifdef MINECOME_HUD_GAMEPLAY_BLOCKS
    const auto mouse_buttons=state.world_buttons.sample(*runtime);
#else
    unsigned mouse_buttons=0;
    for(unsigned i=0;i<2;++i)if(runtime->is_mouse_button_down(i))mouse_buttons|=1u<<i;
#endif
    mouse::Snapshot mouse_status;
    const auto mouse_query=mouse_api->query(reinterpret_cast<std::uintptr_t>(state.window),0,&mouse_status);
    const bool mouse_capable=mouse_query==mouse::Result::ok&&(mouse_status.flags&mouse::eligible)!=0;
    if(!state.mouse_capability_reported&&f8){mouse_receipt("mouse_capability",mouse_query,mouse_status);state.mouse_capability_reported=true;}
#endif
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    ui::GameplayKeySample sample(*runtime,window_eligible,recovering||state.transition||peer->ack.screen!=0||state.uploaded_screen!=0);
    auto &chat_keys=sample.down;
    const auto &chat_released=sample.released;
    held=sample.held;
    if(window_eligible){
        // GetKeyState is suppressed by the existing v5 full keyboard lease.
        // Bootstrap Caps Lock only before acquiring it, then track physical
        // ReShade edges instead of asking a deliberately filtered game API.
        if(!state.chat_caps_initialized&&!state.gameplay_keyboard_leased){
            state.chat_caps=(GetKeyState(VK_CAPITAL)&1)!=0;state.chat_caps_initialized=true;
            state.chat_caps_down=chat_keys[VK_CAPITAL]!=0;
        } else if(chat_keys[VK_CAPITAL]&&!state.chat_caps_down)state.chat_caps=!state.chat_caps;
        state.chat_caps_down=chat_keys[VK_CAPITAL]!=0;
    }
#endif
    // Diagnostic bits mirror the existing eligibility predicates, with no
    // added grace or refresh: composed/overlay/focus/peer/ACK/observation/end.
    std::uint32_t failures=(!composed?1u:0u)|(state.reshade_overlay?2u:0u)|(!window_eligible?4u:0u)|
        ((!peer->live||peer->state>=2)?8u:0u)|(peer->ack.state!=1?16u:0u)|(!ui::fresh(peer->ack.utc,utc)?32u:0u)|
        ((now<peer->observed||now-peer->observed>ui::fresh_ms)?64u:0u)|
        (input_signals.load()->input_force_close.load(std::memory_order_acquire)?128u:0u)|(service->terminal.load(std::memory_order_acquire)?256u:0u);
#ifdef MINECOME_HUD_GAMEPLAY
    if(!gameplay_keyboard_api->query(reinterpret_cast<std::uintptr_t>(state.window),state.gameplay_keyboard_leased?reinterpret_cast<std::uintptr_t>(runtime):0))failures|=2048u;
#endif
#ifdef MINECOME_HUD_LIVE_MOUSE
    if(!state.keyboard.consumed()&&(!mouse_capable||mouse_buttons))failures|=512u;
#ifdef MINECOME_HUD_SELECTIVE_MOUSE
    const bool defer_mouse_query=state.mouse_leased&&state.selective_lease.defer_busy(mouse_query,now);
    if(state.mouse_leased&&!defer_mouse_query&&!state.selective_lease.observe(mouse_query,mouse_status,reinterpret_cast<std::uintptr_t>(runtime),now))failures|=1024u;
#else
    if(state.mouse_leased&&(!mouse_capable||!(mouse_status.flags&mouse::active)||mouse_status.generation!=state.mouse_generation))failures|=1024u;
#endif
#endif
    auto gate_controls=held;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    if(held>>ui_key_count)gate_controls|=1u<<31;
#elif defined(MINECOME_HUD_GAMEPLAY)
    // No movement, modifier or jump control may be held during takeover.
    for(const auto key:std::array<std::uint32_t,7>{'W','A','S','D',VK_SPACE,VK_SHIFT,VK_CONTROL})
        if(runtime->is_key_down(key))gate_controls|=1u<<31;
#endif
    if(peer->state==0) {
        service->prearm_failures.store(failures,std::memory_order_relaxed);
        service->prearm_keys.store(gate_controls,std::memory_order_relaxed);
        service->prearm_f8.store(f8?1u:0u,std::memory_order_relaxed);
        service->prearm_stage.store(composition_stage,std::memory_order_relaxed);
#ifdef MINECOME_HUD_LIVE_MOUSE
        service->prearm_mouse_result.store(static_cast<std::uint32_t>(mouse_query),std::memory_order_relaxed);
        service->prearm_mouse_flags.store(mouse_status.flags,std::memory_order_relaxed);
        service->prearm_mouse_reason.store(mouse_status.reason,std::memory_order_relaxed);
        service->prearm_mouse_buttons.store(mouse_buttons,std::memory_order_relaxed);
        service->prearm_mouse_devices.store(mouse_status.device_count,std::memory_order_relaxed);
        service->prearm_mouse_eligible.store(mouse_status.eligible_devices,std::memory_order_relaxed);
#endif
        service->prearm_observed.store(now,std::memory_order_relaxed);
        service->prearm_samples.fetch_add(1,std::memory_order_relaxed);
    }
    bool eligible=failures==0;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    // A foreground frame hitch can expire both 100 ms device leases even
    // while Minecraft and the GPU are current. Discard the entire input
    // generation, including tap edges. The usual acknowledged pause and
    // neutral handoff below must finish before any new key is forwarded.
    if(!recovering&&owner==runtime&&peer->state==1&&state.keyboard.consumed()&&
       state.mouse_leased&&state.gameplay_keyboard_leased&&failures&&!f8&&
       !runtime->is_key_released(VK_F8)&&
       ui::expired_controls(failures,state.selective_lease,mouse_query,mouse_status,
           reinterpret_cast<std::uintptr_t>(runtime),service->last_input_render.load(std::memory_order_acquire),st::steady_ms())&&
       service->input_request.load(std::memory_order_acquire)==1&&
       gameplay_keyboard_api->query(reinterpret_cast<std::uintptr_t>(state.window),0)){
        if(service->focus.interrupt()&&service->work_ready.value)SetEvent(service->work_ready.value);
        mouse_receipt("input_lease_expired",mouse_query,mouse_status);
        detach_controls(runtime,state);
        return;
    }
    // Reacquire from a fresh screen and released controls, including text
    // keys and Alt/Tab. Never infer a tap from the foreground transition.
    const bool recovery_held=recovering&&std::any_of(chat_keys.begin(),chat_keys.end(),[](auto down){return down!=0;});
    if(recovering&&(failures||recovery_held||mouse_buttons||f8)){
        if(Focus::phase(ticket)==Focus::ready)service->focus.interrupt();
        if(state.keyboard.consumed())detach_controls(runtime,state);
        else state.startup={};
        return;
    }
    if(!state.keyboard.consumed())
        eligible=state.startup.ready(eligible&&!gate_controls&&!f8,mouse_status.generation,now);
    const bool short_stop=state.stop_tap.update(eligible&&!recovering&&state.keyboard.consumed()&&
        state.gameplay_keyboard_leased&&peer->state==1,f8,runtime->is_key_released(VK_F8));
#else
    constexpr bool short_stop=false;
#endif
    const auto step=state.keyboard.update(eligible,f8||short_stop,gate_controls,now);
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    const auto taps=state.chat_taps.update(!recovering&&step==ui::KeyboardGate::Step::active&&peer->state==1&&failures==0&&
        !state.transition&&!state.observation_recovery.pending()&&!defer_mouse_query&&
        state.selective_lease.owned()&&!state.selective_lease.pending(),chat_keys,chat_released,
        peer->state==1&&peer->ack.screen==0&&state.uploaded_screen==0&&state.selective_lease.allows(mouse::Mode::buttons),sample.complete);
    std::uint32_t ui_pulses=0;
    for(std::size_t i=0;i<ui_key_count;++i)if(taps.ui[keys[i]])ui_pulses|=1u<<i;
    auto dialogue_press=Dialogue::no_request;
    if(dialogue_phase==Dialogue::play){
        const bool clean=owner==runtime&&peer->state==1&&!recovering&&step==ui::KeyboardGate::Step::active&&
            !failures&&!defer_mouse_query&&!state.transition&&!state.observation_recovery.pending()&&
            !peer->ack.screen&&!state.uploaded_screen&&state.gameplay_keyboard_leased&&
            state.selective_lease.allows(mouse::Mode::buttons)&&!gate_controls&&!ui_pulses&&!taps.movement&&
            !state.chat_world_held&&!mouse_buttons&&!state.world_buttons.held()&&!chat_keys[VK_MENU];
        const bool talk=state.dialogue_tap.sample(*runtime,clean);
        const bool inventory=state.inventory_tap.sample(*runtime,clean,'I');
        if(talk!=inventory)dialogue_press=talk?Dialogue::talk:Dialogue::inventory;
    }
#endif
    if(step==ui::KeyboardGate::Step::closed) {
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        if(state.keyboard.close_reason()==ui::KeyboardGate::Close::ineligible&&lost_during_capture())return;
#endif
#ifdef MINECOME_HUD_LIVE_MOUSE
        release_mouse(runtime,state);
#endif
        auto cause=ui::CloseCause::eligibility_lost;
        switch(state.keyboard.close_reason()) {
        case ui::KeyboardGate::Close::second_f8:cause=ui::CloseCause::second_f8;break;
        case ui::KeyboardGate::Close::clock_regressed:cause=ui::CloseCause::clock_regressed;break;
        case ui::KeyboardGate::Close::expired:cause=ui::CloseCause::activation_expired;break;
        case ui::KeyboardGate::Close::key_during_settle:cause=ui::CloseCause::key_during_settle;break;
        default:break;
        }
        auto age=[&](std::uint64_t observed){return observed&&now>=observed?now-observed:~std::uint64_t{0};};
        const auto pub=service->publication.load(std::memory_order_acquire);
        ui::CloseSnapshot snapshot{cause,failures,composition_stage,held,f8,utc,peer->ack.utc,
            age(peer->observed),pub?age(pub->observation):~std::uint64_t{0},age(state.uploaded_observation),true};
        snapshot.window=window;
        // Resolve only the HWND from this gate's actual foreground query. A
        // disappeared window leaves the PID unknown; no replacement is queried.
        DWORD foreground_pid=0;
        if(observed_foreground&&GetWindowThreadProcessId(observed_foreground,&foreground_pid)) {
            snapshot.window.foreground_pid=foreground_pid;snapshot.window.foreground_pid_sampled=true;
        }
        snapshot.activation_age_valid=state.keyboard.activation_age(now,snapshot.activation_age_ms);
        close_keyboard(runtime,cause,&snapshot);return;
    }
    if(step==ui::KeyboardGate::Step::idle)return;
    api::effect_runtime *empty=nullptr;
    if(service->input_owner.load(std::memory_order_acquire)!=runtime&&
        !service->input_owner.compare_exchange_strong(empty,runtime,std::memory_order_acq_rel))return;
    input_signals.load()->input_has_started.store(true,std::memory_order_release);
    service->last_input_render.store(now,std::memory_order_release);
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    if(!owner)service->input_window.store(state.window,std::memory_order_release);
#else
    unsigned request=0;
    service->input_request.compare_exchange_strong(request,1,std::memory_order_acq_rel);
#endif
    // Public ReShade request affects the following frame. The gate waits two
    // fully neutral frames before forwarding UI edges. F8 itself may reach KCD.
#ifndef MINECOME_HUD_GAMEPLAY
    runtime->block_input_next_frame();
#endif
#ifdef MINECOME_HUD_SELECTIVE_MOUSE
    if(defer_mouse_query){
        // Preserve only the already-owned bounded lease. No capture renewal or
        // keyboard/pointer/world edge is authorized by a busy observation.
        // A button held across this uncertainty must release before rearming.
#ifdef MINECOME_HUD_WORLD_CLICKS
        state.world_click.suspend();
#endif
#ifdef MINECOME_HUD_GAMEPLAY_BLOCKS
        if(!queue_pointer(state,state.world_buttons.update(false,0,utc))){close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;}
#endif
        state.observation_recovery.defer();
        return;
    }
    // Enter full capture before forwarding E/Esc. The native device callbacks
    // drain old state on a mode change; no world/pointer edge crosses that drain.
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    const auto new_keys=(held&~state.previous_keys)|ui_pulses;
    const bool chat_open=peer->ack.screen==0&&(new_keys&((1u<<11)|(1u<<12)))!=0;
    const bool toggle_edge=!state.observation_recovery.pending()&&
        (chat_open||(peer->ack.screen!=2&&(new_keys&((1u<<9)|(1u<<10)))!=0));
#else
    const bool toggle_edge=!state.observation_recovery.pending()&&((held&~state.previous_keys)&((1u<<9)|(1u<<10)))!=0;
#endif
    // Play has to finish the full -> buttons drain before telling the guest
    // it can move. Other profiles still wait for the original channel ACK.
    bool active=step==ui::KeyboardGate::Step::active;
#ifndef MINECOME_HUD_GAMEPLAY_CHAT
    active=active&&peer->state==1;
#endif
    const auto desired=state.selective_mode.update(active,
        state.transition,peer->ack.screen,state.uploaded_screen,toggle_edge,mouse_buttons,
#if defined(MINECOME_HUD_GAMEPLAY_MOVEMENT) && !defined(MINECOME_HUD_GAMEPLAY_BLOCKS)
        // Once neutral world passthrough is established, ordinary native clicks
        // must not reacquire full mouse capture or interrupt walking. Inventory
        // still owns a mouse lease until held buttons drain on screen close.
        state.gameplay_keyboard_leased&&!state.mouse_leased);
#elif defined(MINECOME_HUD_GAMEPLAY_CHAT)
        state.selective_lease.allows(mouse::Mode::buttons),(peer->state==0||recovering)&&state.selective_lease.starting_buttons());
#else
        state.selective_lease.allows(mouse::Mode::buttons));
#endif
#ifdef MINECOME_HUD_GAMEPLAY
    // UI-only gameplay preserves native walking. The separate movement profile
    // captures the keyboard in-world too; neither captures native camera axes.
    const bool full_capture=desired==mouse::Mode::full;
#ifdef MINECOME_HUD_GAMEPLAY_MOVEMENT
    constexpr auto keyboard_mode=gameplay_keyboard::Mode::full;
#else
    const auto keyboard_mode=full_capture?gameplay_keyboard::Mode::full:gameplay_keyboard::Mode::ui;
#endif
    if(!gameplay_keyboard_api->request(reinterpret_cast<std::uintptr_t>(state.window),reinterpret_cast<std::uintptr_t>(runtime),100,
        keyboard_mode)){
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        if(lost_during_capture())return;
#endif
        close_keyboard(runtime,ui::CloseCause::eligibility_lost);release_mouse(runtime,state);return;
    }
    state.gameplay_keyboard_leased=true;
#if defined(MINECOME_HUD_REPEAT_SESSION) && defined(MINECOME_HUD_GAMEPLAY_CHAT)
    state.keyboard_released=false;
#endif
#ifdef MINECOME_HUD_GAMEPLAY_BLOCKS
    // World capture absorbs buttons, not camera motion. Inventory still uses
    // the established full capture and device drain before any UI dispatch.
    if(full_capture)runtime->block_input_next_frame();
#else
    if(!full_capture)release_mouse(runtime,state);
    else {
        runtime->block_input_next_frame();
#endif
#endif
    const auto requested=state.selective_lease.request_mode(desired);
    mouse::Snapshot world_capture;
    const bool previously_owned=state.selective_lease.owned(),previously_pending=state.selective_lease.pending();
    const auto old_generation=state.selective_lease.generation();
    const auto capture_result=mouse_api->request(reinterpret_cast<std::uintptr_t>(state.window),
        reinterpret_cast<std::uintptr_t>(runtime),100,requested,&world_capture);
    if(service->busy_request_preserves_lease.load(std::memory_order_acquire)&&
       state.selective_lease.defer_renewal(capture_result,requested,st::steady_ms())){
        // Requires the coordinated proxy: an unapplied BUSY request preserves
        // only the last proven lease. No deadline, generation, mode or control
        // edge is accepted here. A subsequent fresh query/request must succeed
        // before existing neutral recovery can resume forwarding.
#ifdef MINECOME_HUD_WORLD_CLICKS
        state.world_click.suspend();
#endif
#ifdef MINECOME_HUD_GAMEPLAY_BLOCKS
        if(!queue_pointer(state,state.world_buttons.update(false,0,utc))){close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;}
#endif
        state.observation_recovery.defer();
        service->busy_renewals_deferred.fetch_add(1,std::memory_order_relaxed);
        return;
    }
    const auto capture_step=state.selective_lease.accept(capture_result,world_capture,requested,
        reinterpret_cast<std::uintptr_t>(runtime),now);
    // A contradictory screen edge while a buttons-mode drain is pending ends
    // this bounded session, rather than opening inventory with camera passthrough.
    if(capture_step==mouse::ForwardingLease::Step::failed||(desired==mouse::Mode::full&&requested==mouse::Mode::buttons)){
        if((world_capture.flags&mouse::active)&&world_capture.token==reinterpret_cast<std::uintptr_t>(runtime))state.mouse_leased=true;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        if(lost_during_capture())return;
#endif
        mouse_receipt("selective_mouse_request_failed",capture_result,world_capture);
        close_keyboard(runtime,ui::CloseCause::mouse_capture);release_mouse(runtime,state);return;
    }
    state.mouse_leased=state.selective_lease.owned();state.mouse_generation=state.selective_lease.generation();
    if(!previously_owned||old_generation!=state.mouse_generation||previously_pending!=state.selective_lease.pending())
        mouse_receipt(state.selective_lease.pending()?"selective_mouse_pending":"selective_mouse_ready",capture_result,world_capture);
#if defined(MINECOME_HUD_GAMEPLAY) && !defined(MINECOME_HUD_GAMEPLAY_BLOCKS)
    }
#endif
#elif defined(MINECOME_HUD_WORLD_CLICKS)
    // Deliberate bounded-lab policy: strict v1 capture freezes the complete
    // KCD mouse while world clicks or inventory own input. It is acquired
    // during neutral settling and kept across screen transitions.
    mouse::Snapshot world_capture;
    const auto capture_result=mouse_api->request(reinterpret_cast<std::uintptr_t>(state.window),reinterpret_cast<std::uintptr_t>(runtime),100,&world_capture);
    if(capture_result==mouse::Result::draining&&!state.mouse_leased)return;
    if(capture_result!=mouse::Result::ok||!(world_capture.flags&mouse::active)||
        (state.mouse_leased&&world_capture.generation!=state.mouse_generation)){
        mouse_receipt("world_mouse_request_failed",capture_result,world_capture);close_keyboard(runtime,ui::CloseCause::mouse_capture);release_mouse(runtime,state);return;
    }
    if(!state.mouse_leased){state.mouse_generation=world_capture.generation;state.mouse_leased=true;mouse_receipt("world_mouse_acquired",capture_result,world_capture);}
#endif
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    if(ticket!=service->focus.snapshot())return;
    if(recovering){
        if(step!=ui::KeyboardGate::Step::active||!state.gameplay_keyboard_leased||
            state.uploaded_screen!=ui::chat_render_screen(peer->ack.screen))return;
        const bool world=peer->ack.screen==0;
        if(!state.selective_lease.allows(world?mouse::Mode::buttons:mouse::Mode::full))return;
        std::uint32_t x=0,y=0;std::int16_t wheel=0;
        runtime->get_mouse_cursor_position(&x,&y,&wheel);
        if(wheel||gate_controls||mouse_buttons)return;
        if(world&&!ui::prime_gameplay_controls(state.movement,state.world_buttons,true,0,0,utc))return;
        if(service->focus.request_resume(ticket)){
            state.observation_recovery.defer();
            if(service->work_ready.value)SetEvent(service->work_ready.value);
        }
        return;
    }
    if(peer->state==0){
        if(service->input_request.load(std::memory_order_acquire)!=0)return;
        // Nothing has been forwarded yet. A missed observation still has to
        // drain, but cannot generate a synthetic movement, release or click.
        bool captured=step==ui::KeyboardGate::Step::active&&!state.transition&&state.gameplay_keyboard_leased;
        std::int16_t wheel=0;
        if(state.observation_recovery.pending()||peer->ack.screen==1){
            std::uint32_t x=0,y=0;
            runtime->get_mouse_cursor_position(&x,&y,&wheel);
        }
        if(state.observation_recovery.pending()){
            state.observation_recovery.update(gate_controls,mouse_buttons,wheel);
            captured=false;
        }
        const bool pointer=state.startup.pointer_ready(
            captured&&sample.complete&&state.selective_lease.allows(mouse::Mode::full),
            peer->ack.screen,state.uploaded_screen,
            gate_controls||(peer->ack.screen==1&&std::any_of(chat_keys.begin(),chat_keys.end(),[](auto key){return key!=0;})),
            mouse_buttons,wheel);
        const bool world=captured&&peer->ack.screen==0&&state.uploaded_screen==0&&
            state.selective_lease.allows(mouse::Mode::buttons);
        if(ui::prime_gameplay_controls(state.movement,state.world_buttons,world,gate_controls,mouse_buttons,utc)||pointer){
            unsigned request=0;
            service->input_request.compare_exchange_strong(request,1,std::memory_order_acq_rel);
        }
        return;
    }
#endif
    if(step!=ui::KeyboardGate::Step::active||peer->state!=1)return;
#ifdef MINECOME_HUD_SELECTIVE_MOUSE
    if(state.observation_recovery.pending()){
        // Successful query/request has restored observation of the same lease.
        // Release only previously forwarded controls, never replay input from
        // the unavailable interval. New input requires two neutral frames.
#ifdef MINECOME_HUD_PHYSICAL_MOVEMENT
        if(!queue_movement(state,state.movement.update(false,held>>ui_key_count),utc)){
            close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;
        }
#endif
        for(std::size_t i=0;i<ui_key_count;++i)if(
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
            state.chat_world_held
#else
            state.previous_keys
#endif
            &(1u<<i)){
            if(!queue_input(state,{utc,ui::Kind::key_up,keys[i],0,0,0})){
                close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;
            }
        }
        state.previous_keys=0;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        state.chat_world_held=0;
        const auto recovered_chat=state.chat_keyboard.update(false,chat_keys,now,{},sample.complete);
        for(unsigned key=0;key<chat_keys.size();++key)if(recovered_chat.up[key]){
            if(!queue_input(state,{utc,ui::Kind::edit_up,key,0,0,0})){close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;}
        }
#endif
        ui::PointerBatch releases;state.pointer.close(utc,releases);
        if(!queue_pointer(state,releases)){close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;}
        std::uint32_t recovery_x=0,recovery_y=0;std::int16_t recovery_wheel=0;
        runtime->get_mouse_cursor_position(&recovery_x,&recovery_y,&recovery_wheel);
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        if(!state.observation_recovery.update(ui::recovery_ui_keys(held),mouse_buttons,recovery_wheel))return;
#else
        if(!state.observation_recovery.update(held,mouse_buttons,recovery_wheel))return;
#endif
    }
#endif
#ifdef MINECOME_HUD_LIVE_MOUSE
    if(state.transition&&peer->ack.sequence>=state.transition_sequence&&
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        ui::screen_transition_complete(state.transition_screen,peer->ack.screen,state.uploaded_screen))
#else
        peer->ack.screen==state.transition_screen&&state.uploaded_screen==peer->ack.screen)
#endif
        state.transition=false;
#if !defined(MINECOME_HUD_WORLD_CLICKS) && !defined(MINECOME_HUD_SELECTIVE_MOUSE)
    if(state.mouse_leased){ // Also covers the bounded close-screen ACK interval.
        mouse::Snapshot renewed;
        const auto result=mouse_api->request(reinterpret_cast<std::uintptr_t>(state.window),reinterpret_cast<std::uintptr_t>(runtime),100,&renewed);
        if(result!=mouse::Result::ok||!(renewed.flags&mouse::active)||renewed.generation!=state.mouse_generation){
            mouse_receipt("mouse_renew_failed",result,renewed);close_keyboard(runtime,ui::CloseCause::mouse_capture);release_mouse(runtime,state);return;
        }
    }
#endif
#endif
#ifdef MINECOME_HUD_PHYSICAL_MOVEMENT
    // Movement must release before the UI toggle, including simultaneous W+E.
    // Wait for both actual guest screen and its composed pixels to agree.
    const bool movement_ready=!state.transition&&!toggle_edge&&peer->ack.screen==0&&state.uploaded_screen==0&&
#if defined(MINECOME_HUD_GAMEPLAY_MOVEMENT) && !defined(MINECOME_HUD_GAMEPLAY_BLOCKS)
        state.gameplay_keyboard_leased&&!full_capture;
#else
        state.selective_lease.allows(mouse::Mode::buttons);
#endif
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    if(dialogue_press&&movement_ready&&ticket==service->focus.snapshot()){
        service->dialogue.ask(dialogue_ticket,dialogue_press);
        if(service->work_ready.value)SetEvent(service->work_ready.value);
    }
#endif
    if(!queue_movement(state,state.movement.update(movement_ready,held>>ui_key_count
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        // source/input.hpp is_key_released preserves one sub-frame release;
        // ReleasedTapGate has already rejected transitions/modifier ambiguity.
        ,taps.movement
#endif
        ),utc)){
        close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;
    }
#endif
#ifdef MINECOME_HUD_GAMEPLAY_BLOCKS
    // Release held world actions before E/Esc is put into the same ordered ring.
    if(state.transition||toggle_edge||peer->ack.screen!=0||state.uploaded_screen!=0||!state.selective_lease.allows(mouse::Mode::buttons)){
        if(!queue_pointer(state,state.world_buttons.update(false,0,utc))){close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;}
    }
#endif
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    const auto release_ui=[&]{
        return ui::release_ui_keys(state.chat_world_held,[&](std::uint32_t key){
            return queue_input(state,{utc,ui::Kind::key_up,key,0,0,0});
        });
    };
    // The anvil field enters this mode by mouse, with no chat opener to
    // drain old edges. A key-up swallowed here would poison the next down.
    if(peer->ack.screen==2){
        ui::PointerBatch releases;state.pointer.close(utc,releases);
        if(!release_ui()||!queue_pointer(state,releases)){
            close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;
        }
    }
    const bool chat_ready=peer->ack.screen==2&&!state.transition&&state.uploaded_screen==1&&state.selective_lease.allows(mouse::Mode::full)&&!state.observation_recovery.pending();
    const auto chat_edges=state.chat_keyboard.update(chat_ready,chat_keys,now,taps.ui,sample.complete);
    for(unsigned key=0;key<chat_keys.size();++key)if(chat_edges.up[key]){
        if(!queue_input(state,{utc,ui::Kind::edit_up,key,0,0,0})){close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;}
    }
    if(chat_ready){
        // ReShade v6.8.0 publicly exposes key state, not its private WM_CHAR
        // buffer (source/input.hpp). Use the foreground owning thread's layout
        // and ToUnicodeEx flag 4: Win10 1607+ leaves kernel dead-key state intact.
        // https://learn.microsoft.com/windows/win32/api/winuser/nf-winuser-tounicodeex
        // No hooks, IME, clipboard or Ctrl/Alt shortcuts are synthesized.
        const auto layout=GetKeyboardLayout(GetWindowThreadProcessId(state.window,nullptr));
        chat_keys[VK_CAPITAL]|=state.chat_caps?1:0;
        for(unsigned key=0;key<chat_keys.size();++key)if(chat_edges.down[key]){
            if(ui::valid_edit(key)){
                if(!queue_input(state,{utc,ui::Kind::edit_down,key,0,0,0})){close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;}
                if(chat_edges.pulse[key]){
                    if(!queue_input(state,{utc,ui::Kind::edit_up,key,0,0,0})){close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;}
                } else state.chat_keyboard.forwarded_edit(key);
                if(key==VK_RETURN||key==VK_ESCAPE){
                    ui::PointerBatch releases;state.pointer.close(utc,releases);
                    if(!queue_pointer(state,releases)){close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;}
                    state.transition=true;state.transition_screen=key==VK_ESCAPE?ui::escape_from_text:ui::return_from_text;
                    state.transition_sequence=state.forwarded_events;
                    break; // Do not type later same-frame keys into a closing chat.
                }
            } else {
                std::array<wchar_t,8> text{};
                const int count=ToUnicodeEx(key,MapVirtualKeyExW(key,MAPVK_VK_TO_VSC,layout),chat_keys.data(),text.data(),static_cast<int>(text.size()),4,layout);
                if(count>0&&count<=static_cast<int>(text.size())&&!ui::chat_utf16(
                    std::span<const std::uint16_t>(reinterpret_cast<const std::uint16_t *>(text.data()),static_cast<std::size_t>(count)),
                    [&](std::uint32_t scalar){return queue_input(state,{utc,ui::Kind::text,scalar,0,0,0});})){
                    close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;
                }
            }
        }
    }
    // Acknowledged chat owns every printable key, including E and digits.
    // During either handoff keep a baseline but dispatch no world UI toggles.
    const bool chat_owned=ui::text_owns_controls(peer->ack.screen,state.transition,state.transition_screen);
#endif
    const auto changed=(held^state.previous_keys)
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        |ui_pulses
#endif
        ;
    for(std::size_t i=0;i<ui_key_count;++i)if(changed&(1u<<i)) {
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        const bool pulse=(ui_pulses&(1u<<i))!=0;
        const bool down=pulse||(held&(1u<<i))!=0;
        if(chat_owned)continue;
        if(ui::world_one_shot(keys[i])&&(peer->ack.screen!=0||!down))continue;
        if(ui::perspective_key(keys[i])&&!ui::perspective_allowed(state.format,peer->ack.screen))continue;
        if(ui::hud_toggle_key(keys[i])&&(state.format!=2||!movement_ready||
            chat_keys[0x12]||chat_keys[0xa4]||chat_keys[0xa5]))continue;
        if(ui::item_key(keys[i])){
            // Do not let a swap/drop chord discard the wrong hand. Require
            // both the composed and acknowledged world after a screen change.
            const bool alt=chat_keys[0x12]||chat_keys[0xa4]||chat_keys[0xa5];
            const bool both=(chat_keys['F']||taps.ui['F'])&&(chat_keys['Q']||taps.ui['Q']);
            if(!ui::item_allowed(state.format,movement_ready,alt,both))continue;
        }
        if(!down&&!(state.chat_world_held&(1u<<i)))continue;
        if(state.transition&&down)continue;
#else
        const bool down=(held&(1u<<i))!=0;
#endif
        const ui::Event event{st::utc_ms(),down?ui::Kind::key_down:ui::Kind::key_up,keys[i],0,0,0};
#ifdef MINECOME_HUD_LIVE_MOUSE
        const bool toggle=event.kind==ui::Kind::key_down&&(keys[i]==0x45||keys[i]==0x1b
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
            ||ui::chat_opener(keys[i])
#endif
            );
        if(toggle){
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
            if(ui::chat_opener(keys[i])&&!release_ui()){
                close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;
            }
#endif
#ifdef MINECOME_HUD_WORLD_CLICKS
            state.world_click.suspend();
#endif
            if(state.transition){close_keyboard(runtime,ui::CloseCause::mouse_transition);release_mouse(runtime,state);return;}
            ui::PointerBatch releases;state.pointer.close(utc,releases);
            if(!queue_pointer(state,releases)){close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;}
        }
        if(!queue_input(state,event)){close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;}
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        if(!ui::world_one_shot(keys[i])&&!pulse){
            if(event.kind==ui::Kind::key_down)state.chat_world_held|=1u<<i;
            else state.chat_world_held&=~(1u<<i);
        }
        // Pair one-shot releases now so F1/F5 do not leave a held key
        // or begin a screen transition.
        if((ui::world_one_shot(keys[i])||pulse)&&!queue_input(state,{utc,ui::Kind::key_up,keys[i],0,0,0})){
            close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;
        }
#endif
        if(toggle){state.transition=true;state.transition_sequence=state.forwarded_events;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
            // The server can open/close a menu while E or Escape is in flight.
            // Do not force a predicted screen after this event is acknowledged.
            state.transition_screen=ui::chat_opener(keys[i])?2u:ui::inventory_toggle;
#else
            state.transition_screen=keys[i]==0x45&&peer->ack.screen==0;
#endif
        }
#else
        if(!service->input_mailbox->push(event)) {close_keyboard(runtime,ui::CloseCause::mailbox_overflow);return;}
#endif
    }
    state.previous_keys=held&((1u<<ui_key_count)-1);
#ifdef MINECOME_HUD_LIVE_MOUSE
    if(state.transition){
#ifdef MINECOME_HUD_WORLD_CLICKS
        state.world_click.suspend();
#endif
        return;
    }
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    // Chat editing is keyboard-only. Keep the full native mouse lease to stop
    // camera/attacks, but never send inventory pointer edges to ChatScreen.
    if(peer->ack.screen==2)return;
#endif
    if(peer->ack.screen==0){
        ui::PointerBatch releases;state.pointer.close(utc,releases);
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        // A broken anvil or removed workstation can close its server handler
        // during mouse-down. Balance those UI edges just as for E/Escape.
        // GameplayWorldButtons still requires two neutral frames before use.
        if(!queue_pointer(state,releases)){close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;}
#else
        if(releases.count){close_keyboard(runtime,ui::CloseCause::mouse_transition);release_mouse(runtime,state);return;}
#endif
        // Closing inventory while dragging releases the guest first. Keep the
        // bounded native lease until the physical buttons are neutral so a
        // still-held click cannot become a KCD attack on screen close.
#ifdef MINECOME_HUD_GAMEPLAY_BLOCKS
        const bool buttons_ready=state.uploaded_screen==0&&state.mouse_leased&&state.selective_lease.allows(mouse::Mode::buttons);
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        // Keep relative steps ordered with number keys and world clicks. The
        // Minecraft client owns the selected slot, so a delayed ACK cannot
        // overwrite successive wheel events captured in separate frames.
        std::uint32_t unused_x=0,unused_y=0;std::int16_t notches=0;
        runtime->get_mouse_cursor_position(&unused_x,&unused_y,&notches);
        const int scroll=ui::hotbar_scroll(buttons_ready&&movement_ready,notches);
        if(scroll&&!queue_input(state,{utc,ui::Kind::wheel,1,0,0,scroll})){
            close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;
        }
#endif
        if(!queue_pointer(state,state.world_buttons.update(buttons_ready,mouse_buttons,utc))){close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;}
#elif defined(MINECOME_HUD_WORLD_CLICKS)
        auto click=state.world_click.update(state.uploaded_screen==0&&state.mouse_leased
#ifdef MINECOME_HUD_SELECTIVE_MOUSE
            &&state.selective_lease.allows(mouse::Mode::buttons)
#endif
            ,mouse_buttons,utc,now,state.forwarded_events);
        if(state.world_click.failure()!=world::Gate::Failure::none){close_keyboard(runtime,ui::CloseCause::mouse_transition);release_mouse(runtime,state);return;}
        click.window=reinterpret_cast<std::uintptr_t>(state.window);click.token=reinterpret_cast<std::uintptr_t>(runtime);click.generation=state.mouse_generation;
        click.lease_deadline=now+world_capture.lease_remaining_ms;
        if(click.sequence&&!service->world_clicks->push(click)){close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;}
#elif !defined(MINECOME_HUD_PHYSICAL_MOVEMENT)
        if(!mouse_buttons)release_mouse(runtime,state);
#endif
        return;
    }
#ifdef MINECOME_HUD_WORLD_CLICKS
    state.world_click.suspend();
#endif
    if(state.uploaded_screen!=1)return;
#ifdef MINECOME_HUD_SELECTIVE_MOUSE
    if(!state.selective_lease.allows(mouse::Mode::full))return;
#else
    if(!state.mouse_leased){
        mouse::Snapshot capture;
        const auto result=mouse_api->request(reinterpret_cast<std::uintptr_t>(state.window),reinterpret_cast<std::uintptr_t>(runtime),100,&capture);
        if(result==mouse::Result::draining)return;
        if(result!=mouse::Result::ok||!(capture.flags&mouse::active)){
            mouse_receipt("mouse_request_failed",result,capture);close_keyboard(runtime,ui::CloseCause::mouse_capture);release_mouse(runtime,state);return;
        }
        state.mouse_generation=capture.generation;state.mouse_leased=true;mouse_receipt("mouse_acquired",result,capture);
    }
#endif
    RECT client{};std::uint32_t x=0,y=0;std::int16_t wheel=0;
    runtime->get_mouse_cursor_position(&x,&y,&wheel);
    if(!GetClientRect(state.window,&client)){close_keyboard(runtime,ui::CloseCause::mouse_capture);release_mouse(runtime,state);return;}
    const auto point=ui::pointer_point(static_cast<float>(static_cast<std::int32_t>(x)),static_cast<float>(static_cast<std::int32_t>(y)),
        static_cast<float>(client.right-client.left),static_cast<float>(client.bottom-client.top),state.rectangle);
    if(!point.valid){close_keyboard(runtime,ui::CloseCause::mouse_capture);release_mouse(runtime,state);return;}
    // Inventory still accepts only left and right, including its neutral gate.
    const auto batch=state.pointer.update(true,true,mouse_buttons&3u,point,wheel,utc);
    if(!queue_pointer(state,batch)){close_keyboard(runtime,ui::CloseCause::mailbox_overflow);release_mouse(runtime,state);return;}
    if(state.pointer.active()&&point.inside){
        runtime->set_uniform_value_float(state.cursor,(state.rectangle.x+point.x*state.rectangle.width)*state.target_width,
            (state.rectangle.y+point.y*state.rectangle.height)*state.target_height,std::max(1.0f,state.target_height/720.0f),0.0f);
        runtime->set_uniform_value_bool(state.cursor_visible,true);
    }
#endif
}
struct InputFrame {
    api::effect_runtime *runtime;
    RuntimeState &state;
    bool composed=false;
    std::uint32_t composition_stage=0;
    ~InputFrame() {
        try {
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
            const auto before=state.forwarded_events;
#endif
            capture_keyboard(runtime,state,composed,composition_stage);
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
            ui::wake_after_input(service->work_ready.value,before,state.forwarded_events);
#endif
        }
        catch(...) {
            close_keyboard(runtime,ui::CloseCause::callback_exception);
#ifdef MINECOME_HUD_LIVE_MOUSE
            try {release_mouse(runtime,state);} catch(...) { /* Internal lease still expires after 100 ms. */ }
#endif
        }
    }
};
bool sdr(api::format format) {
    return format == api::format::r8g8b8a8_unorm || format == api::format::r8g8b8a8_unorm_srgb ||
        format == api::format::b8g8r8a8_unorm || format == api::format::b8g8r8a8_unorm_srgb;
}
void hide(api::effect_runtime *runtime, RuntimeState &state) {
    if (state.active != 0) runtime->set_uniform_value_bool(state.active,false);
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    if(state.portrait!=0)runtime->set_uniform_value_bool(state.portrait,false);
    if(state.warp_ready!=0)runtime->set_uniform_value_bool(state.warp_ready,false);
    if(state.warp_technique!=0)runtime->set_technique_state(state.warp_technique,false);
    if(state.compact_technique!=0)runtime->set_technique_state(state.compact_technique,false);
    if(state.half_rows!=0)runtime->set_technique_state(state.half_rows,false);
    if(state.wide_rows!=0)runtime->set_technique_state(state.wide_rows,false);
#endif
#ifdef MINECOME_HUD_LIVE_MOUSE
    if(state.cursor_visible!=0)runtime->set_uniform_value_bool(state.cursor_visible,false);
#endif
}
void forget(RuntimeState &state) { state.active={}; state.frame={}; state.rect={}; state.technique={}; state.bound=false;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    state.portrait={};state.layers={};state.depth_ready={};state.depth_projection={};state.depth_nearest={};state.guest_projection={};state.host_depth={};
    state.warp_ready={};state.warp_uniforms={};state.warp_technique={};state.compact_technique={};
    state.half_rows={};state.wide_rows={};
#endif
#ifdef MINECOME_HUD_LIVE_MOUSE
    state.cursor_visible={};state.cursor={};
#endif
}
bool handles(api::effect_runtime *runtime, RuntimeState &state) {
    if (state.active == 0) {
        state.active=runtime->find_uniform_variable(effect_name,"McHudActive");
        state.frame=runtime->find_uniform_variable(effect_name,"McHudFrame");
        state.rect=runtime->find_uniform_variable(effect_name,"McHudRect");
        state.technique=runtime->find_technique(effect_name,"MineComeHud");
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        state.layers=runtime->find_uniform_variable(effect_name,"McHudLayers");
        state.portrait=runtime->find_uniform_variable(effect_name,"McDialoguePortrait");
        state.depth_ready=runtime->find_uniform_variable(effect_name,"McHostDepthReady");
        state.depth_projection=runtime->find_uniform_variable(effect_name,"McHostProjection");
        state.depth_nearest=runtime->find_uniform_variable(effect_name,"McHostNearest");
        state.guest_projection=runtime->find_uniform_variable(effect_name,"McGuestProjection");
        state.host_depth=runtime->find_texture_variable(effect_name,"McHostDepth");
        state.warp_ready=runtime->find_uniform_variable(effect_name,"McWorldWarpReady");
        state.warp_technique=runtime->find_technique(effect_name,"MineComeWorldWarp");
        state.compact_technique=runtime->find_technique(effect_name,"MineComeCompactWarp");
        state.half_rows=runtime->find_technique(effect_name,"MineComeHalfRows");
        state.wide_rows=runtime->find_technique(effect_name,"MineComeWideRows");
        for(std::size_t i=0;i<state.warp_uniforms.size();++i)state.warp_uniforms[i]=runtime->find_uniform_variable(effect_name,warp_uniform_names[i]);
#endif
#ifdef MINECOME_HUD_LIVE_MOUSE
        state.cursor_visible=runtime->find_uniform_variable(effect_name,"McHudCursorVisible");
        state.cursor=runtime->find_uniform_variable(effect_name,"McHudCursor");
#endif
    }
    if (state.active == 0 || state.frame == 0 || state.rect == 0 || state.technique == 0) { forget(state); return false; }
#ifdef MINECOME_HUD_LIVE_MOUSE
    if(state.cursor_visible==0||state.cursor==0){forget(state);return false;}
#endif
    return true;
}
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
void release_local_uploads(api::device *device,RuntimeState &state){
    auto &pool=state.worker_pool;
    if(!pool)return;
    auto expected=pool;
    if(service)service->worker_pool.compare_exchange_strong(expected,{});
    pool->retire();
    for(unsigned i=0;i<pool->size;++i){
        auto &slot=state.local_uploads[i];
        if(pool->slots[i].mapped)device->unmap_buffer_region(slot.buffer);
        if(slot.buffer!=0)device->destroy_resource(slot.buffer);
        slot={};
    }
    pool.reset();
}
// ReShade 6.8.0 checks OPTIONS16 before exposing a CPU-writable local
// heap. The ordinary fenced ring remains usable on every device, including
// for a missed base, a busy mapping or a partial allocation failure.
void allocate_local_uploads(api::device *device,RuntimeState &state){
    if(state.format!=2||!device->check_capability(api::device_caps::gpu_upload_heap))return;
    auto pool=std::make_shared<st::WorkerUpload>();
    state.worker_pool=pool;
    pool->width=state.width;pool->height=state.height;pool->pitch=state.pitch;
    const auto bytes=std::uint64_t(state.pitch)*state.texture_height;
    for(unsigned i=0;i<pool->size;++i){
        auto &slot=state.local_uploads[i];
        void *mapped=nullptr;
        if(!device->create_resource(api::resource_desc(bytes,api::memory_heap::gpu_upload,api::resource_usage::copy_source),
                nullptr,api::resource_usage::cpu_access,&slot.buffer)||
           !device->map_buffer_region(slot.buffer,0,bytes,api::map_access::write_only,&mapped)||!mapped){
            release_local_uploads(device,state);
            return;
        }
        pool->slots[i].mapped=static_cast<std::uint8_t *>(mapped);
    }
    service->worker_pool.store(pool);
}
#endif
void release(api::effect_runtime *runtime, RuntimeState &state, bool after_reset) {
#ifdef MINECOME_HUD_LIVE_MOUSE
    release_mouse(runtime,state);
#endif
    // ReShade invalidates effect handles before destroy_effect_runtime. Never
    // write a cached uniform then; clearing the external semantic cache is safe.
    if (after_reset) forget(state); else hide(runtime,state);
    if (state.view != 0) runtime->update_texture_bindings(semantic,{},{});
    if (state.texture != 0 || state.fence != 0 || state.uploads[0].buffer != 0) {
        // Lifecycle only. The staging fence precedes later effect draws and
        // cannot protect texture retirement; queue idle protects all of them.
        runtime->get_command_queue()->wait_idle();
        auto *device=runtime->get_device();
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        release_local_uploads(device,state);
        if(state.timing.heap!=0)device->destroy_query_heap(state.timing.heap);
        state.timing={};
#endif
        for (auto &slot : state.uploads) { if (slot.buffer != 0) device->destroy_resource(slot.buffer); slot={}; }
        if (state.view != 0) device->destroy_resource_view(state.view);
        if (state.texture != 0) device->destroy_resource(state.texture);
        if (state.fence != 0) device->destroy_fence(state.fence);
    }
    state.texture={}; state.view={}; state.fence={}; forget(state);
}
bool fail(RuntimeState &state, unsigned code) {
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    if(state.worker_pool)state.worker_pool->stop();
#endif
    state.failed=true;
    if (service) service->renderer_error.store(code,std::memory_order_relaxed);
    return false;
}
bool allocate(api::effect_runtime *runtime, RuntimeState &state, const st::Frame &frame) {
    if (state.failed) return false;
    if (state.texture != 0) return state.width == frame.header.width && state.height == frame.header.height && state.format == frame.header.format;
#ifndef MINECOME_HUD_GAMEPLAY_CHAT
    if (frame.header.format != 1) return fail(state,7);
#endif
    auto *device=runtime->get_device();
    state.width=frame.header.width; state.height=frame.header.height; state.pitch=(state.width*4+255u)&~255u;
    state.format=frame.header.format;state.texture_height=state.height*(state.format==2?3u:1u);
    if (!device->create_resource(api::resource_desc(state.width,state.texture_height,1,1,api::format::r8g8b8a8_unorm,1,
            api::memory_heap::default_,api::resource_usage::shader_resource|api::resource_usage::copy_dest),
            nullptr,api::resource_usage::shader_resource,&state.texture) ||
        !device->create_resource_view(state.texture,api::resource_usage::shader_resource,
            api::resource_view_desc(api::format::r8g8b8a8_unorm),&state.view) ||
        !device->create_fence(0,api::fence_flags::none,&state.fence)) return fail(state,1);
    for (auto &slot : state.uploads) {
        if (!device->create_resource(api::resource_desc(std::uint64_t(state.pitch)*state.texture_height,api::memory_heap::upload,
            api::resource_usage::copy_source),nullptr,api::resource_usage::cpu_access,&slot.buffer)) return fail(state,2);
    }
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    allocate_local_uploads(device,state);
#endif
    return true;
}
bool copy_rows(api::effect_runtime *runtime,api::command_list *commands,RuntimeState &state,const st::Frame &frame,
               std::span<const st::RowBand> rows) {
    auto *device=runtime->get_device(); auto *queue=runtime->get_command_queue();
    const auto completed=device->get_completed_fence_value(state.fence);
    // D3D12 reports device removal with UINT64_MAX. No slot is reusable.
    if(completed==UINT64_MAX)return fail(state,4);
    Upload *slot=nullptr;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    const bool sample=frame_profile_enabled && ++state.timing.uploads%5==0;
    auto stamp=sample?fp::clock::now():fp::clock::time_point{};
    if(auto &pool=state.worker_pool){
        const auto base=frame.changes.applies(state.uploaded_sequence)?state.uploaded_sequence:0;
        for(unsigned i=0;i<pool->size;++i){
            auto &local=state.local_uploads[i];
            pool->recycle(i,local.completion,completed);
            if(!slot&&pool->claim(i,frame.header.sequence,base))slot=&local;
        }
    }
    const bool local_copy=slot!=nullptr;
#endif
    if(!slot){
        for(auto &item:state.uploads)if(item.completion<=completed){slot=&item;break;}
        void *mapped=nullptr;
        if (!slot||!device->map_buffer_region(slot->buffer,0,std::uint64_t(state.pitch)*state.texture_height,api::map_access::write_only,&mapped)) {
            ++service->dropped; return false;
        }
        for(const auto band:rows)
            band.stage(static_cast<std::uint8_t *>(mapped)+std::size_t(band.top)*state.pitch,
                frame.premultiplied.data(),frame.header.pitch);
        device->unmap_buffer_region(slot->buffer);
    }
    std::uint64_t copied=0;
    for(const auto band:rows)copied+=band.pixels()*4;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    if(sample){
        service->frame_totals.cpu(fp::stage_upload,stamp);
        state.timing.begin(runtime,commands);
        stamp=fp::clock::now();
    }
#endif
    commands->barrier(state.texture,api::resource_usage::shader_resource,api::resource_usage::copy_dest);
    // ReShade 6.8.0 d3d12_impl_command_list.cpp:711-740 uses the box's
    // extents for the footprint and its origin for the destination. Partial
    // copies require 512-byte aligned source offsets, guarded on the worker.
    for(const auto band:rows){
        const api::subresource_box box{band.left,band.top,0,band.right,band.bottom,1};
        commands->copy_buffer_to_texture(slot->buffer,std::uint64_t(band.top)*state.pitch,
            band.upload_pitch()/4,band.bottom-band.top,state.texture,0,&box);
    }
    commands->barrier(state.texture,api::resource_usage::copy_dest,api::resource_usage::shader_resource);
    // Pinned ReShade signal flushes its immediate command list before Signal.
    // This fences staging reads only; later effects and next uploads share the
    // same ordered queue. No explicit wait or busy-slot retry loop here.
    slot->completion=++state.next_fence;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    if(sample){
        service->frame_totals.cpu(fp::record_copy,stamp);
        state.timing.end(commands,fp::gpu_copy);
        stamp=fp::clock::now();
    }
#endif
    if (!queue->signal(state.fence,slot->completion)) return fail(state,4);
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    if(local_copy)++service->worker_copies;
    if(sample)service->frame_totals.cpu(fp::signal_copy,stamp);
#endif
    service->copied_bytes.fetch_add(copied,std::memory_order_relaxed);
    return true;
}
bool upload(api::effect_runtime *runtime, api::command_list *commands, RuntimeState &state, const st::Frame &frame) {
    const bool resident=state.texture!=0&&state.uploaded_sequence!=0;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    // KCD2 often presents twice between guest frames. Return finished
    // mappings on those intervening frames so the worker can fill the next
    // one before a new publication. No waiting and no extra video memory.
    const bool unchanged=frame.header.sequence==state.uploaded_sequence||
        (frame.changes.applies(state.uploaded_sequence)&&!frame.changes.count);
    if(resident&&unchanged&&state.worker_pool){
        const auto completed=runtime->get_device()->get_completed_fence_value(state.fence);
        if(completed==UINT64_MAX)return fail(state,4);
        for(unsigned i=0;i<state.worker_pool->size;++i)
            state.worker_pool->recycle(i,state.local_uploads[i].completion,completed);
    }
#endif
    if (resident && frame.header.sequence == state.uploaded_sequence) return true;
    if (commands != runtime->get_command_queue()->get_immediate_command_list()) return fail(state,3);
    if (!allocate(runtime,state,frame)) return false;
    // A dropped frame, a new runtime or a new session always starts with a
    // complete copy. Identical payloads need no GPU command or staging slot.
    const st::RowBand full{0,state.texture_height,0,state.width};
    std::span<const st::RowBand> rows(&full,1);
    if(resident&&frame.changes.applies(state.uploaded_sequence))
        rows=std::span(frame.changes.bands).first(frame.changes.count);
    if(rows.empty())++service->metadata_only;
    else if(!copy_rows(runtime,commands,state,frame,rows))return false;
    service->payload_bytes.fetch_add(frame.header.bytes,std::memory_order_relaxed);
    state.uploaded_sequence=frame.header.sequence;
    state.uploaded_observation=frame.observation; // Never use latest pub age instead.
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    state.uploaded_header=frame.header;
    state.uploaded_bounds=frame.bounds;
#endif
#ifdef MINECOME_HUD_LIVE_MOUSE
    state.uploaded_screen=frame.header.screen;
#endif
    const auto now=st::utc_ms();
    const auto age=now>frame.header.capture_utc_ms?now-frame.header.capture_utc_ms:0;
    ++service->upload_age[std::min<std::uint64_t>(age,251)];
    ++service->uploaded; return true;
}
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
void update_layers(api::effect_runtime *runtime, RuntimeState &state) {
    std::lock_guard depth_count_lock(depth_counters_mutex);
    struct Readiness {
        RuntimeState &state; bool ready=false;
        ~Readiness(){if(state.previous_depth_ready!=ready)++depth_ready_changes;state.previous_depth_ready=ready;}
    } readiness{state};
    const bool layered=state.format==2;
    runtime->set_uniform_value_bool(state.layers,layered);
    runtime->set_uniform_value_bool(state.depth_ready,false);
    if(!layered)return;
    ++depth_considered;
    if(!depth::instance().metadata_available()){++depth_bad_source;return;}
    const auto &h=state.uploaded_header;
    runtime->set_uniform_value_float(state.guest_projection,h.near_plane,h.far_plane);
    depth::expected_view expected;
    expected.width=state.target_width;expected.height=state.target_height;
    expected.position=h.camera_position;expected.forward=h.camera_direction;expected.up=h.camera_up;
    expected.vertical_fov=h.vertical_fov;expected.captured_unix_ms=h.camera_utc_ms;
    expected.position_tolerance=0.03f;expected.direction_cosine=0.99995f;expected.fov_tolerance=0.005f;
    if(!state.depth_armed){depth::instance().set_presented_sampling(true);depth::instance().arm(true,expected);state.depth_armed=true;}
    else if(state.depth_sequence!=state.uploaded_sequence)depth::instance().update_expected(expected);
    state.depth_sequence=state.uploaded_sequence;
    // DEPTH is maintained by ReShade's public generic-depth addon. Never assume
    // a semantic name itself is a handle or that a dummy depth texture is valid.
    api::resource_view view{},srgb{};
    runtime->get_texture_binding(state.host_depth,&view,&srgb);
    auto *device=runtime->get_device();
    const auto selected=depth::selected_depth(runtime,view);
    if(selected==0){++depth_bad_source;return;}
    // Reprojection requires a unique current presentation; a matching resource
    // handle or an older strict sample is not sufficient to authorize it.
    const auto presented=depth::take_current_presentation(runtime,view);
    if(!presented){++depth_no_sample;return;}
    auto selected_sample=presented->view;
    // Use the same clock as capture and take_current_presentation. A coarse
    // FILETIME read here can trail a just-accepted sample by one or more ms.
    const auto depth_now=depth::unix_milliseconds();
    if(depth_now<selected_sample.captured_unix_ms || depth_now-selected_sample.captured_unix_ms>250){++depth_bad_view;++depth_sample_age;return;}
    const auto warp=minecome::world_reprojection::make(presented->view,expected,state.width,state.height,h.capture_utc_ms,depth_now,h.surround);
    if(!warp){
        ++depth_warp_rejected;
        if(!first_warp_rejection)first_warp_rejection=WarpRejection{presented->view,expected,state.width,state.height,h.capture_utc_ms,depth_now};
        const auto rejection=depth::validate_reason(selected_sample,expected,depth_now);
        ++depth_bad_view;
        switch(rejection){
        case depth::view_rejection::age:++depth_camera_age;break;
        case depth::view_rejection::position:++depth_position;break;
        case depth::view_rejection::basis:++depth_basis;break;
        case depth::view_rejection::projection:++depth_projection;break;
        default:++depth_other;break;
        }
        return;
    }
    const auto resource=device->get_resource_from_view(view);
    if(resource==0){++depth_bad_source;return;}
    const auto desc=device->get_resource_desc(resource);
    const auto format=device->get_resource_view_desc(view).format;
    if(desc.type!=api::resource_type::texture_2d || desc.texture.samples!=1 ||
       (format!=api::format::r32_float && format!=api::format::r24_unorm_x8_uint &&
        format!=api::format::r32_float_x8_uint && format!=api::format::r16_unorm)){++depth_bad_source;return;}
    const auto &s=selected_sample;
    if(!depth::matches_depth(runtime,view,s)){++depth_bad_source;return;}
    if(std::abs(static_cast<float>(desc.texture.width)-s.viewport.width)>1 ||
       std::abs(static_cast<float>(desc.texture.height)-s.viewport.height)>1){++depth_bad_source;return;}
    // Letterboxing would compare different camera rays. Keep only the overlay.
    if(std::abs(state.rectangle.width-1.0f)>0.001f || std::abs(state.rectangle.height-1.0f)>0.001f){++depth_bad_source;return;}
    // Only a current verified depth presentation for a capable guest can
    // supply draw axes. The original game-thread pose and aim remain separate.
    if(h.orientation_echo){
        input_signals.load()->publish_view({s.captured_unix_ms,warp->target_forward,warp->target_up});
        if(service->work_ready)SetEvent(service->work_ready.value);
    }
    runtime->set_uniform_value_float(state.depth_projection,s.ratio[0],s.ratio[1],s.far_metres,s.reversed?1.0f:0.0f);
    runtime->set_uniform_value_float(state.depth_nearest,s.nearest[0],s.nearest[1],s.nearest[2],s.nearest[3]);
    {
        const auto set3=[&](std::size_t index,const depth::vec3 &value){runtime->set_uniform_value_float(state.warp_uniforms[index],value.data(),3);};
        set3(0,warp->source_position);set3(1,warp->source_forward);set3(2,warp->source_up);
        runtime->set_uniform_value_float(state.warp_uniforms[3],warp->source_tan_half.data(),2);
        set3(4,warp->target_position);set3(5,warp->target_right);set3(6,warp->target_forward);set3(7,warp->target_up);
        for(unsigned i=0;i<4;++i)runtime->set_uniform_value_float(state.warp_uniforms[8+i],warp->clip[i].data(),4);
        runtime->set_uniform_value_float(state.warp_uniforms[22],warp->depth_uv.data(),2);
        lens_coverage.observe(*warp,state.target_width,state.target_height);
        runtime->set_uniform_value_bool(state.warp_uniforms[12],h.surround);
        runtime->set_uniform_value_bool(state.warp_uniforms[13],warp->rotation_only);
        runtime->set_uniform_value_int(state.warp_uniforms[14],static_cast<int>(h.panels));
        if(h.panels){
            ++depth_adaptive;
            if(h.panels==32768)++depth_full_height;
            for(unsigned i=0;i<h.crops.size();++i)
                runtime->set_uniform_value_float(state.warp_uniforms[15+i],h.crops[i].data(),4);
        }
        if(h.surround){
            ++depth_surround;
            if(depth::dot(warp->source_forward,warp->target_forward)<0)++depth_reverse;
        }
        auto bounds=state.uploaded_bounds;
        if(bounds.bottom[2] && bounds.top[2]<=hud::WorldBounds::compact_limit &&
           minecome::world_reprojection::strip_outside(*warp,h.panels,h.crops,h.near_plane)){
            bounds.bottom={0,1,0};
            ++depth_offscreen_strip;
        }
        runtime->set_uniform_value_bool(state.warp_ready,bounds.count()!=0);
        if(frame_profile_enabled&&bounds.count())state.timing.mode=warp->rotation_only?fp::gpu_rotation:fp::gpu_translation;
        // hide() disables every geometry technique before this callback.
        // Only read bounds from the exact resident publication.
        if(!bounds.count()){if(!state.uploaded_bounds.count())++depth_empty;}
        else if(warp->rotation_only)++depth_rotation;
        else if(bounds.compact()){
            runtime->set_uniform_value_int(state.warp_uniforms[20],bounds.top.data(),3);
            runtime->set_uniform_value_int(state.warp_uniforms[21],bounds.bottom.data(),3);
            runtime->set_technique_state(state.compact_technique,true);
            ++depth_compact;
        }else if(const int batch=bounds.row_batch()){
            const auto rows=bounds.row_bounds();
            runtime->set_uniform_value_int(state.warp_uniforms[20],rows.top.data(),3);
            runtime->set_uniform_value_int(state.warp_uniforms[21],rows.bottom.data(),3);
            runtime->set_technique_state(batch==1?state.half_rows:state.wide_rows,true);
            if(batch==1)++depth_half_rows;else ++depth_wide_rows;
        }else runtime->set_technique_state(state.warp_technique,true);
        ++depth_reprojected;
    }
    runtime->set_uniform_value_bool(state.depth_ready,true);++depth_frames;readiness.ready=true;
}
#endif
#ifdef MINECOME_HUD_REPEAT_SESSION
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
bool play_owner_present() {
    const auto it=runtimes.find(service->input_owner.load());
    return it!=runtimes.end()&&owned_window(it->second.window)&&it->second.window==service->input_window.load()&&
        it->second.keyboard_released&&!it->second.gameplay_keyboard_leased&&it->second.retirement_fence;
}
#endif
bool prepare_repeat_generation(const st::Header &header) {
    std::lock_guard lock(runtimes_mutex);
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    if(service->rearm_policy.admitted_count()>1&&!play_owner_present())return false;
#endif
    for(const auto &[runtime,state]:runtimes) {
        if(state.failed||(service->rearm_policy.admitted_count()>1&&!state.repeat_retired))return false;
        if(state.texture!=0&&(state.width!=header.width||state.height!=header.height||state.format!=header.format))return false;
    }
    // New input gates and sequence state; keep same-sized GPU storage and its
    // fences. Same-queue ordering protects reuse without a render-thread wait.
    for(auto &[runtime,state]:runtimes) {
        RuntimeState next;
        next.window=state.window;next.reshade_overlay=state.reshade_overlay;
        next.texture=state.texture;next.view=state.view;next.fence=state.fence;next.uploads=state.uploads;
        next.width=state.width;next.height=state.height;next.pitch=state.pitch;next.next_fence=state.next_fence;
        next.texture_height=state.texture_height;next.format=state.format;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        next.timing.heap=state.timing.heap;next.timing.hz=state.timing.hz;next.timing.tried=state.timing.tried;
        next.worker_pool=state.worker_pool;next.local_uploads=state.local_uploads;
        if(next.worker_pool)next.worker_pool->discard_offers();
#endif
        state=std::move(next);
    }
    service->session.store({});service->publication.store({});service->input_status.store({});
    service->input_mailbox=std::make_unique<ui::Mailbox>();
#ifdef MINECOME_HUD_WORLD_CLICKS
    service->world_clicks=std::make_unique<world::Queue>();service->pending_click={};
#endif
    service->input_request.store(0);service->input_owner.store(nullptr);service->last_input_render.store(0);
    service->uploaded.store(0);service->dropped.store(0);service->submitted.store(0);
    service->payload_bytes.store(0);service->copied_bytes.store(0);service->metadata_only.store(0);
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    service->focus.reset_after_retirement();service->input_window=nullptr;
    service->busy_renewals_deferred=0;
    service->prearm_samples=0;service->prearm_observed=0;
    service->prearm_failures=0;service->prearm_keys=0;service->prearm_f8=0;service->prearm_stage=0;
    service->prearm_mouse_result=0;service->prearm_mouse_flags=0;service->prearm_mouse_reason=0;
    service->prearm_mouse_buttons=0;service->prearm_mouse_devices=0;service->prearm_mouse_eligible=0;
    {
        std::lock_guard counters(depth_counters_mutex);
        depth_frames=0;depth_considered=0;depth_no_sample=0;depth_bad_view=0;depth_bad_source=0;depth_ready_changes=0;
        depth_sample_age=0;depth_camera_age=0;depth_position=0;depth_basis=0;depth_projection=0;depth_other=0;
        depth_reprojected=0;depth_warp_rejected=0;depth_strict_fallback=0;
        depth_surround=0;depth_reverse=0;depth_rotation=0;depth_adaptive=0;depth_full_height=0;
        lens_coverage={};
        depth_compact=0;depth_empty=0;depth_half_rows=0;depth_wide_rows=0;depth_offscreen_strip=0;
        first_warp_rejection.reset();warp_rejection_reported=false;
    }
    service->frame_totals.reset();
    service->worker_copies=0;
#endif
    for(auto &count:service->upload_age)count.store(0);
    input_signals.store(std::make_shared<InputSignals>(),std::memory_order_release);
    service->terminal.store(false,std::memory_order_release);service->retiring.store(false,std::memory_order_release);
    return true;
}
bool repeat_render_retired() {
    std::unique_lock lock(runtimes_mutex,std::try_to_lock);
    if(!lock.owns_lock()||runtimes.empty()||service->publication.load())return false;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    if(!play_owner_present())return false;
#endif
    for(const auto &[runtime,state]:runtimes)if(!state.repeat_retired||state.failed)return false;
    return true;
}
void retire_render_generation(api::effect_runtime *runtime,RuntimeState &state) {
    if(state.repeat_retired||state.failed)return;
    hide(runtime,state);
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    if(!owned_window(state.window)||state.window!=reinterpret_cast<HWND>(runtime->get_hwnd()))return;
    if(service->input_owner.load()==runtime) {
        release_play_keyboard(runtime,state);
        if(!state.keyboard_released)return;
    } else if(state.gameplay_keyboard_leased)return;
#endif
    if(service->input_owner.load(std::memory_order_acquire)==runtime) {
        mouse::Snapshot capture;
        // query alone does not assert token ownership in API2. Release checks
        // the real window/token even if an earlier release already succeeded.
        const auto token=reinterpret_cast<std::uintptr_t>(runtime);
        const auto result=mouse_api->release(reinterpret_cast<std::uintptr_t>(state.window),token,&capture);
        if(!rearm::capture_released(result,capture,token,state.mouse_generation))return;
        state.mouse_leased=false;state.selective_lease.released();
    } else if(state.mouse_leased) return;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    // ReShade 6.8.0 D3D12 signal (see source references above) also flushes
    // the immediate list. Observe the boundary on a later frame, without a
    // render-thread wait, before recycling textures, timestamps or mappings.
    if(state.texture!=0) {
        if(!state.retirement_fence) {
            if(state.fence==0||state.next_fence>=UINT64_MAX-1||
               !runtime->get_command_queue()->signal(state.fence,++state.next_fence)){fail(state,4);return;}
            state.retirement_fence=state.next_fence;
            return;
        }
        const auto completed=runtime->get_device()->get_completed_fence_value(state.fence);
        if(completed==UINT64_MAX){fail(state,4);return;}
        if(completed<state.retirement_fence)return;
    }
#endif
    state.uploaded_sequence=0;state.uploaded_observation=0;state.uploaded_screen=0;
    state.repeat_retired=true;
}
#endif
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
// selective-r5 runtime.cpp:4020-4060 encloses the enabled techniques in
// this begin/finish pair. Never stall for a lock or an unfinished result.
struct ProfileScope { api::effect_runtime *runtime{}; api::command_list *cmd{}; };
thread_local ProfileScope active_profile;
void on_finish_profile(api::effect_runtime *runtime,api::command_list *cmd,api::resource_view,api::resource_view){
    // The immediate command list can be reused next frame. A missed finish
    // discards this measurement, even if the next begin returns early.
    const auto scope=active_profile;
    active_profile={};
    if(!cmd||scope.cmd!=cmd||scope.runtime!=runtime)return;
    std::unique_lock lock(runtimes_mutex,std::try_to_lock);
    if(!lock.owns_lock()||!service)return;
    auto it=runtimes.find(runtime);
    if(it==runtimes.end())return;
    auto &timing=it->second.timing;
    if(!cmd||timing.writing!=cmd)return;
    service->frame_totals.cpu(fp::record_effects,timing.start);
    timing.end(cmd,timing.mode);
}
#endif
void on_init(api::effect_runtime *runtime) {
    if (runtime->get_device()->get_api() != api::device_api::d3d12) return;
    std::lock_guard lock(runtimes_mutex);
    RuntimeState state; state.window=reinterpret_cast<HWND>(runtime->get_hwnd());
    if (owned_window(state.window)) runtimes.try_emplace(runtime,std::move(state));
}
void on_destroy(api::effect_runtime *runtime) {
    std::lock_guard lock(runtimes_mutex);
    const auto it=runtimes.find(runtime); if (it == runtimes.end()) return;
    close_keyboard(runtime,ui::CloseCause::runtime_destroy);release(runtime,it->second,true); runtimes.erase(it); receipt("cleanup","runtime_owned_resources_released");
}
void on_reload(api::effect_runtime *runtime) {
    std::lock_guard lock(runtimes_mutex);
    const auto it=runtimes.find(runtime); if (it != runtimes.end()) {close_keyboard(runtime,ui::CloseCause::runtime_reload);
#ifdef MINECOME_HUD_LIVE_MOUSE
        release_mouse(runtime,it->second);
#endif
        forget(it->second);}
}
bool on_overlay(api::effect_runtime *runtime,bool open,api::input_source) {
    std::lock_guard lock(runtimes_mutex);
    const auto it=runtimes.find(runtime);
    if(it!=runtimes.end()) {it->second.reshade_overlay=open;if(open){
        close_keyboard(runtime,ui::CloseCause::overlay_open);
#ifdef MINECOME_HUD_LIVE_MOUSE
        release_mouse(runtime,it->second);
#endif
    }}
    return false; // Observe ReShade's UI; never prevent it opening.
}
void on_begin(api::effect_runtime *runtime, api::command_list *commands, api::resource_view rtv, api::resource_view) {
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    if(frame_profile_enabled)active_profile={};
#endif
    const auto callback_signals=input_signals.load(std::memory_order_acquire);
    std::unique_lock lock(runtimes_mutex,std::try_to_lock);
    if (!lock.owns_lock()) {
        if(callback_signals->input_has_started.load(std::memory_order_acquire)) {
            ui::CloseSnapshot snapshot;snapshot.cause=ui::CloseCause::runtime_lock_contention;snapshot.utc=st::utc_ms();
            callback_signals->first_close.publish(snapshot);callback_signals->input_force_close.store(true,std::memory_order_release);
        }
        // Another runtime may be in a lifecycle callback. Do not wait, and do
        // not leave this runtime's previous layer enabled. Only a fresh handle
        // obtained inside this live effects callback is usable without access
        // to the guarded cache. Unarmed sessions still make no effect calls.
        try {
            if (has_armed.load(std::memory_order_acquire)) {
                const auto active=runtime->find_uniform_variable(effect_name,"McHudActive");
                if (active != 0) runtime->set_uniform_value_bool(active,false);
            }
        } catch (...) { /* No cached handles or Service access on the contended path. */ }
        return;
    }
    const auto it=runtimes.find(runtime);
    if (it == runtimes.end() || !service || !service->compatible.load(std::memory_order_acquire)) return;
    auto &state=it->second;
#ifdef MINECOME_HUD_REPEAT_SESSION
    if(callback_signals!=input_signals.load(std::memory_order_acquire))return;
    if(service->retiring.load(std::memory_order_acquire)) {
        try {retire_render_generation(runtime,state);} catch(...) {fail(state,6);}
        return;
    }
#endif
    InputFrame input_frame{runtime,state};
    try {
        // A withdrawn/expired publication must hide previously enabled effects.
        // Unarmed runtime has zero handles, so this makes no effect API call.
        hide(runtime,state);
        input_frame.composition_stage=1; // Renderer or whole session unavailable.
        if (state.failed || service->terminal.load(std::memory_order_acquire)) return;
        const auto session=service->session.load(std::memory_order_acquire);
        const auto frame=service->publication.load(std::memory_order_acquire);
        auto now=st::steady_ms();
        input_frame.composition_stage=2; // Session/publication freshness.
        if (!session || !frame || !session->live(st::utc_ms(),now) || !st::uploaded_fresh(frame->observation,now)) return;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        if(Dialogue::phase(service->dialogue.snapshot())==Dialogue::held){
            input_frame.composition_stage=dialogue_hidden;
            if(!service->portrait.accepts(frame->header,st::utc_ms()))return;
        }else if(frame->header.portrait){
            input_frame.composition_stage=dialogue_recovering;return;
        }
#endif
        input_frame.composition_stage=3; // Foreground, command list, effects, SDR.
        if (!visible_for_frame(runtime,state) || !commands || rtv == 0 || !handles(runtime,state) ||
            !sdr(runtime->get_device()->get_resource_view_desc(rtv).format)) return;
        input_frame.composition_stage=4;
        const auto target=runtime->get_device()->get_resource_from_view(rtv);
        if (target == 0) return;
        input_frame.composition_stage=5;
        const auto desc=runtime->get_device()->get_resource_desc(target);
        if (desc.type != api::resource_type::texture_2d || !sdr(desc.texture.format)) return;
        input_frame.composition_stage=6;
        const auto rectangle=hud::fit_rect(frame->header.width,frame->header.height,desc.texture.width,desc.texture.height);
#ifdef MINECOME_HUD_LIVE_MOUSE
        state.rectangle=rectangle;state.target_width=desc.texture.width;state.target_height=desc.texture.height;
#endif
        if (rectangle.width <= 0 || rectangle.height <= 0) return;
        input_frame.composition_stage=7;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        // If the preceding finish callback missed the lock, discard its
        // incomplete pair. No game timestamp or publication depends on it.
        if(frame_profile_enabled)state.timing.writing=nullptr;
#endif
        upload(runtime,commands,state,*frame);
        if (state.failed || state.uploaded_sequence == 0 || state.view == 0) return;
        input_frame.composition_stage=8;
        if (!state.bound) {
            runtime->update_texture_bindings(semantic,state.view,state.view);
            runtime->set_uniform_value_int(state.frame,0);
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
            if(state.warp_technique==0 || state.compact_technique==0 || state.half_rows==0 || state.wide_rows==0 || state.warp_ready==0 ||
               std::any_of(state.warp_uniforms.begin(),state.warp_uniforms.end(),[](auto value){return value==0;})){fail(state,9);return;}
            // ReShade preset sorting can override declaration order. Each
            // geometry technique must run before foreground composition.
            // This precedes runtime.cpp's technique iteration in begin-effects.
            const api::effect_technique order[]={state.warp_technique,state.compact_technique,state.half_rows,state.wide_rows,state.technique};
            runtime->reorder_techniques(std::size(order),order);
#endif
            runtime->set_technique_state(state.technique,true);
            state.bound=true;
        }
        now=st::steady_ms();
        input_frame.composition_stage=9; // Resident texture/lease/focus recheck.
        // Recheck after ReShade resource/semantic APIs; their implementation can
        // take time. A stream of dropped new frames never refreshes resident age.
        if (service->terminal.load(std::memory_order_acquire) || !session->live(st::utc_ms(),now) ||
            !st::uploaded_fresh(state.uploaded_observation,now) || !visible_for_frame(runtime,state)) return;
        input_frame.composition_stage=10;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        if(state.layers==0 || state.depth_ready==0 || state.depth_projection==0 || state.depth_nearest==0 || state.guest_projection==0 || state.host_depth==0){fail(state,8);return;}
        const auto dialogue_phase=Dialogue::phase(service->dialogue.snapshot());
        if(dialogue_phase==Dialogue::held||dialogue_phase==Dialogue::returning){
            input_frame.composition_stage=dialogue_phase==Dialogue::held?dialogue_hidden:dialogue_recovering;
            // Keep native inputs and subtitles. Only the current actor plane
            // may appear, and only after its own upload has actually landed.
            if(dialogue_phase==Dialogue::held&&state.portrait!=0&&
               service->input_owner.load(std::memory_order_acquire)==runtime&&
               state.dialogue_detached==service->dialogue.snapshot()&&
               service->portrait.accepts(state.uploaded_header,st::utc_ms())&&
               state.uploaded_bounds.count()!=0){
                runtime->set_uniform_value_float(state.rect,rectangle.x,rectangle.y,rectangle.width,rectangle.height);
                runtime->set_uniform_value_bool(state.layers,true);
                runtime->set_uniform_value_bool(state.portrait,true);
                runtime->set_uniform_value_bool(state.active,true);
                service->portrait.rendered(state.uploaded_header.portrait,now);
            }
            return;
        }
        if(state.uploaded_header.portrait){input_frame.composition_stage=dialogue_recovering;return;}
        const bool sample=frame_profile_enabled&&++state.timing.frames%5==0;
        if(sample){state.timing.mode=fp::gpu_empty;state.timing.start=fp::clock::now();}
        update_layers(runtime,state);
        if(sample)service->frame_totals.cpu(fp::set_view,state.timing.start);
#endif
        runtime->set_uniform_value_float(state.rect,rectangle.x,rectangle.y,rectangle.width,rectangle.height);
        runtime->set_uniform_value_bool(state.active,true); ++service->submitted;
        input_frame.composition_stage=11;
        input_frame.composed=true;
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        if(sample&&commands==runtime->get_command_queue()->get_immediate_command_list()&&state.timing.begin(runtime,commands)){
            active_profile={runtime,commands};
            state.timing.start=fp::clock::now();
        }
#endif
    } catch (...) { fail(state,5); hide(runtime,state); }
}
} // namespace
#if defined(MINECOME_HUD_GAMEPLAY_CHAT)
extern "C" __declspec(dllexport) const char *NAME="MineCome continuous Minecraft HUD, walking, blocks and chat";
extern "C" __declspec(dllexport) const char *DESCRIPTION="Gameplay input v6: world buttons, WASD/Space/Shift/Ctrl, inventory, T/slash vanilla chat and commands. Foreground layout text/edit keys only; no clipboard, IME or editor Ctrl/Alt chords. F8 stops.";
#elif defined(MINECOME_HUD_GAMEPLAY_BLOCKS)
extern "C" __declspec(dllexport) const char *NAME="MineCome continuous Minecraft HUD walking and blocks";
extern "C" __declspec(dllexport) const char *DESCRIPTION="Gameplay input v5 with held world buttons, WASD/Space and inventory, automatic neutral activation and F8 stop. Native camera passes outside inventory; no diagnostic click or duration cap.";
#elif defined(MINECOME_HUD_GAMEPLAY_MOVEMENT)
extern "C" __declspec(dllexport) const char *NAME="MineCome continuous Minecraft HUD and walking";
extern "C" __declspec(dllexport) const char *DESCRIPTION="Opt-in gameplay input v4 with v5 keyboard capture; neutral activation, F8 stop, WASD/Space and inventory forwarding. KCD camera and world mouse remain native; no world-click bridge or demo timer.";
#elif defined(MINECOME_HUD_GAMEPLAY)
extern "C" __declspec(dllexport) const char *NAME="MineCome continuous Minecraft HUD and inventory";
extern "C" __declspec(dllexport) const char *DESCRIPTION="Opt-in gameplay v3 with v5 per-key capture; neutral activation, F8 stop and short peer leases. KCD owns world movement and mouse outside inventory; no demo timer.";
#elif defined(MINECOME_HUD_REPEAT_SESSION)
extern "C" __declspec(dllexport) const char *NAME="MineCome repeatable walking aimed lab";
extern "C" __declspec(dllexport) const char *DESCRIPTION="Opt-in two-session profile; each session retains its original 30-second input limit. A new producer and verified native/controller cleanup are required before explicit rearm.";
#elif defined(MINECOME_HUD_WALKING_AIMED)
extern "C" __declspec(dllexport) const char *NAME="MineCome bounded walking aimed lab";
extern "C" __declspec(dllexport) const char *DESCRIPTION="Exact KCD2 tools/D3D12 genuine HUD; explicit input v2 walking and UI keys, selective inventory capture and original physical world-click edges; one F8 activation at most30 seconds and sixteen clicks. Guest/controller settled proof is required for aimed actions.";
#elif defined(MINECOME_HUD_PHYSICAL_MOVEMENT)
extern "C" __declspec(dllexport) const char *NAME="MineCome bounded physical movement lab";
extern "C" __declspec(dllexport) const char *DESCRIPTION="Exact KCD2 tools/D3D12 genuine HUD; explicit input v2 WASD/Space and UI keys, host camera look, full inventory capture; one F8 activation at most30 seconds, no stone click publication.";
#elif defined(MINECOME_HUD_RAW_OWNER_FILTER)
extern "C" __declspec(dllexport) const char *NAME="MineCome bounded Minecraft raw owner lab";
extern "C" __declspec(dllexport) const char *DESCRIPTION="Exact KCD2 tools/D3D12 genuine HUD; registered helper motion follows the resolved capture owner; full inventory capture, one F8 activation, at most 30 seconds and sixteen clicks. Fixed-cell stone target.";
#elif defined(MINECOME_HUD_MOTION_FILTER)
extern "C" __declspec(dllexport) const char *NAME="MineCome bounded Minecraft motion filter lab";
extern "C" __declspec(dllexport) const char *DESCRIPTION="Exact KCD2 tools/D3D12 genuine HUD; selective DI capture and button-free movement messages; full inventory capture, one F8 activation, at most 30 seconds and sixteen clicks. Fixed-cell stone target.";
#elif defined(MINECOME_HUD_SELECTIVE_MOUSE)
extern "C" __declspec(dllexport) const char *NAME="MineCome bounded Minecraft selective mouse lab";
extern "C" __declspec(dllexport) const char *DESCRIPTION="Exact KCD2 tools/D3D12 genuine HUD; world clicks with KCD camera look, full inventory capture; one F8 activation, at most 30 seconds and sixteen clicks. Fixed-cell stone target.";
#elif defined(MINECOME_HUD_WORLD_CLICKS)
extern "C" __declspec(dllexport) const char *NAME="MineCome bounded Minecraft world click lab";
extern "C" __declspec(dllexport) const char *DESCRIPTION="Exact KCD2 tools/D3D12 genuine HUD; left break/right place intents and inventory mouse; strict capture freezes KCD look, one F8 activation, at most 30 seconds and sixteen clicks.";
#elif defined(MINECOME_HUD_LIVE_MOUSE)
extern "C" __declspec(dllexport) const char *NAME="MineCome bounded Minecraft mouse UI lab";
extern "C" __declspec(dllexport) const char *DESCRIPTION="Exact KCD2 tools/D3D12 genuine UI stream; inventory cursor, left/right clicks, drag and wheel with strict capture; one F8 activation, at most 30 seconds.";
#else
extern "C" __declspec(dllexport) const char *NAME="MineCome bounded Minecraft keyboard UI lab";
extern "C" __declspec(dllexport) const char *DESCRIPTION="Exact KCD2 tools/D3D12 genuine UI stream; one F8 activation, keys 1-9/E/Esc only, at most 30 seconds.";
#endif
extern "C" __declspec(dllexport) bool AddonInit(HMODULE addon, HMODULE reshade_module) {
    if (!reshade::register_addon(addon,reshade_module)) return false;
    try {
#ifdef MINECOME_HUD_GAMEPLAY
        const auto get_keyboard_api=reinterpret_cast<gameplay_keyboard::GetApi>(GetProcAddress(reshade_module,"MineComeGetGameplayKeyboardApi"));
        gameplay_keyboard_api=get_keyboard_api?get_keyboard_api(gameplay_keyboard::api_version,sizeof(gameplay_keyboard::Api)):nullptr;
        if(!gameplay_keyboard_api||gameplay_keyboard_api->size!=sizeof(gameplay_keyboard::Api)||gameplay_keyboard_api->version!=gameplay_keyboard::api_version||
            !gameplay_keyboard_api->query||!gameplay_keyboard_api->request||!gameplay_keyboard_api->release)
            throw std::runtime_error("gameplay_keyboard_v5_runtime_required");
#endif
#ifdef MINECOME_HUD_LIVE_MOUSE
        const auto get_api=reinterpret_cast<mouse::GetApi>(GetProcAddress(reshade_module,
#ifdef MINECOME_HUD_SELECTIVE_MOUSE
            "MineComeGetSelectiveMouseCaptureApi"
#else
            "MineComeGetMouseCaptureApi"
#endif
        ));
        mouse_api=get_api?get_api(mouse::api_version,sizeof(mouse::Api)):nullptr;
        if(!mouse_api||mouse_api->version!=mouse::api_version||mouse_api->size!=sizeof(mouse::Api)||!mouse_api->query||!mouse_api->request||!mouse_api->release)
            throw std::runtime_error("custom_mouse_runtime_required");
#endif
#ifdef MINECOME_HUD_MOTION_FILTER
        motion_diagnostics=reinterpret_cast<motion::ReadDiagnostics>(GetProcAddress(reshade_module,"MineComeReadMotionDiagnostics"));
        motion::Snapshot routes;
        if(!motion_diagnostics||!motion_diagnostics(&routes)||routes.version!=motion::api_version||routes.size!=sizeof(routes))
            throw std::runtime_error("motion_diagnostics_runtime_required");
#endif
#ifdef MINECOME_HUD_RAW_OWNER_FILTER
        raw_motion_diagnostics=reinterpret_cast<raw_motion::ReadDiagnostics>(GetProcAddress(reshade_module,"MineComeReadRawMotionDiagnostics"));
        raw_motion::Snapshot raw_routes;
        if(!raw_motion_diagnostics||!raw_motion_diagnostics(&raw_routes)||raw_routes.version!=raw_motion::api_version||raw_routes.size!=sizeof(raw_routes))
            throw std::runtime_error("raw_motion_diagnostics_runtime_required");
#endif
        service=new Service(addon);
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        service->renderer_module=reshade_module;
#endif
        if (!service->stop || service->config.empty()) throw std::runtime_error("service_init");
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        // ReShade selective-r5 addon_manager.cpp:295-297 runs AddonInit outside
        // DllMain. d3d12_device.cpp:37-39,3317-3329 loads add-ons before device
        // init and only announces a root layout at creation. Finish the pinned
        // checks here so layout events cannot race the background DXC load.
        if(!service->verify_startup())throw std::runtime_error("tools_identity");
#endif
        service->worker=std::thread([] { service->run(); });
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
        depth::register_callbacks();
        frame_profile_enabled=depth::profile_environment_enabled();
        if(frame_profile_enabled)reshade::register_event<reshade::addon_event::reshade_finish_effects>(on_finish_profile);
#endif
        reshade::register_event<reshade::addon_event::init_effect_runtime>(on_init);
        reshade::register_event<reshade::addon_event::destroy_effect_runtime>(on_destroy);
        reshade::register_event<reshade::addon_event::reshade_reloaded_effects>(on_reload);
        reshade::register_event<reshade::addon_event::reshade_begin_effects>(on_begin);
        reshade::register_event<reshade::addon_event::reshade_open_overlay>(on_overlay);
        receipt("addon","disarmed"); return true;
    } catch (...) {
        if (service) { service->shutdown(); delete service; service=nullptr; }
        reshade::unregister_addon(addon,reshade_module); return false;
    }
}
extern "C" __declspec(dllexport) void AddonUninit(HMODULE addon, HMODULE reshade_module) {
#ifdef MINECOME_HUD_GAMEPLAY_CHAT
    if(frame_profile_enabled)reshade::unregister_event<reshade::addon_event::reshade_finish_effects>(on_finish_profile);
    depth::unregister_callbacks();
#endif
    reshade::unregister_event<reshade::addon_event::init_effect_runtime>(on_init);
    reshade::unregister_event<reshade::addon_event::destroy_effect_runtime>(on_destroy);
    reshade::unregister_event<reshade::addon_event::reshade_reloaded_effects>(on_reload);
    reshade::unregister_event<reshade::addon_event::reshade_begin_effects>(on_begin);
    reshade::unregister_event<reshade::addon_event::reshade_open_overlay>(on_overlay);
    if (service) service->shutdown();
    {
        std::lock_guard lock(runtimes_mutex);
        for (auto &[runtime,state] : runtimes) release(runtime,state,false);
#ifdef MINECOME_HUD_LIVE_MOUSE
        const auto session=service?service->session.load(std::memory_order_acquire):nullptr;
        drain_mouse_receipts(session?session->identity.run:std::string{});
#endif
        runtimes.clear(); delete service; service=nullptr;
    }
    receipt("addon","worker_joined_resources_released"); reshade::unregister_addon(addon,reshade_module);
}
BOOL WINAPI DllMain(HINSTANCE instance, DWORD reason, LPVOID) {
    if (reason == DLL_PROCESS_ATTACH) DisableThreadLibraryCalls(instance);
    return TRUE;
}
