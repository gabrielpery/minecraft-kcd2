#pragma once
#include "input_contract.hpp"
#include "movement_forwarding.hpp"
#include "gameplay_world_buttons.hpp"
#include <array>

namespace minecome::hud::input {
// KCD can rebuild its DirectInput devices just AFTER regaining foreground
// (selective::Reason::configuration_changed). Do not spend the only Play
// activation on the first eligible frame. Before taking ownership require
// a short continuous neutral interval on one device generation. There is
// deliberately no grace period or restart for an existing lease.
class GameplayStartup {
public:
    bool ready(bool neutral,std::uint64_t generation,std::uint64_t now) noexcept {
        if(!neutral||!generation){generation_=0;return false;}
        if(generation_!=generation||now<last_||now-last_>100){
            generation_=generation;since_=now;
        }
        last_=now;
        return now-since_>=200;
    }
    // An existing Survival save can publish DeathScreen before the first
    // world frame. Admit only a matching pointer UI under full capture.
    // Never prime the movement or world-click gates from these samples.
    bool pointer_ready(bool captured,std::uint32_t ack,std::uint32_t uploaded,
                       bool held,unsigned buttons,int wheel) noexcept {
        const bool neutral=captured&&ack==1&&uploaded==1&&!held&&!buttons&&!wheel;
        const bool settled=neutral&&pointer_neutral_;
        pointer_neutral_=neutral;
        return settled;
    }
private:
    std::uint64_t generation_=0,since_=0,last_=0;
    bool pointer_neutral_=false;
};
// Until the first arm request, neither forwarder has sent a down edge.
// Observe actual neutral frames under the same confirmed buttons lease the
// world will use. A pending capture, key, click, or stale view resets both.
// Once the worker has been asked to arm, only the normal forwarders run.
inline bool prime_gameplay_controls(MovementGate &movement,GameplayWorldButtons &world,
                                    bool world_ready,std::uint32_t held,unsigned buttons,std::uint64_t utc) noexcept {
    const bool neutral=world_ready&&!held&&!buttons;
    movement.update(neutral,0);
    world.update(neutral,0,utc);
    return movement.armed()&&world.active();
}
// Chat uses a distinct ACK screen; the frozen HUD schema still renders any
// actual Minecraft screen as 1. No invented third texture screen is accepted.
constexpr std::uint32_t chat_render_screen(std::uint32_t screen) noexcept { return screen==2?1:screen; }
// Internal transition only. ACK 2 owns text input both for chat and an
// edited anvil name. Return to the world or the live inventory respectively,
// only after the terminating key was consumed and the matching frame uploaded.
inline constexpr std::uint32_t return_from_text=3;
// An E/Esc sampled with a name click can reach Java after the click started
// editing. The server can also close a menu before the toggle arrives. Trust
// the actual screen only after this event's sequence and pixels both match.
inline constexpr std::uint32_t inventory_toggle=4;
// Yarn 1.21.1+build.3 ChatScreen.keyPressed consults ChatInputSuggestor
// first. SuggestionWindow.keyPressed consumes Escape to hide the popup and
// leaves the chat editor open. Enter still requires an exit from text mode.
inline constexpr std::uint32_t escape_from_text=5;
constexpr bool text_owns_controls(std::uint32_t ack,bool transition,std::uint32_t expected) noexcept {
    return ack==2||(transition&&(expected==2||expected==return_from_text||expected==escape_from_text));
}
constexpr bool screen_transition_complete(std::uint32_t expected,std::uint32_t ack,std::uint32_t uploaded) noexcept {
    if(ack>2||uploaded!=chat_render_screen(ack))return false;
    if(expected==inventory_toggle||expected==escape_from_text)return true;
    // A workstation or death screen can arrive before the guest handles
    // T or slash. The attempted opener is then consumed by an existing UI.
    if(expected==2)return ack==1||ack==2;
    return expected==return_from_text ? ack==0||ack==1 : expected==ack;
}
// Keep world UI controls before movement controls. Chat openers are identified
// by their virtual keys, never by an index range that would swallow F5.
inline constexpr std::size_t gameplay_ui_key_count=17;
// MovementGate releases on a missed observation, then independently
// requires two neutral observations of each movement key. Only UI controls
// share the pointer's all-neutral barrier in the Play profile.
constexpr std::uint32_t recovery_ui_keys(std::uint32_t held) noexcept {
    return held&((1u<<gameplay_ui_key_count)-1u);
}
inline constexpr std::array<std::uint32_t,24> gameplay_capture_keys{
    0x31,0x32,0x33,0x34,0x35,0x36,0x37,0x38,0x39,0x45,0x1b,0x54,0xbf,'F','Q',0x70,0x74,
    0x57,0x41,0x53,0x44,0x20,0x10,0x11};
// ReShade input_windows.cpp reports accumulated WHEEL_DELTA notches.
constexpr int hotbar_scroll(bool world_ready,int delta) noexcept {
    return !world_ready?0:delta>16?16:delta< -16?-16:delta;
}
constexpr bool chat_opener(std::uint32_t key) noexcept {return key==0x54||key==0xbf;}
constexpr bool perspective_key(std::uint32_t key) noexcept {return key==0x74;}
constexpr bool hud_toggle_key(std::uint32_t key) noexcept {return key==0x70;}
constexpr bool item_key(std::uint32_t key) noexcept {return key=='F'||key=='Q';}
constexpr bool item_allowed(std::uint32_t format,bool world_ready,bool alt,bool chord) noexcept {
    return format==2&&world_ready&&!alt&&!chord;
}
constexpr bool world_one_shot(std::uint32_t key) noexcept {return chat_opener(key)||perspective_key(key)||hud_toggle_key(key)||item_key(key);}
constexpr bool perspective_allowed(std::uint32_t format,std::uint32_t screen) noexcept {return format==2&&screen==0;}
template<class Sink> bool release_ui_keys(std::uint32_t &mask,Sink sink) {
    for(std::size_t i=0;i<gameplay_ui_key_count;++i)if(mask&(1u<<i)){
        if(!sink(gameplay_capture_keys[i]))return false;
        mask&=~(1u<<i);
    }
    return true;
}
using ChatKeyState=std::array<std::uint8_t,256>;
// ReShade 6.8.0 source/runtime_api.cpp:16-26 and input.cpp:14-38 expose
// side-effect-free state queries. Read the world bindings and modifiers once.
// An opener takes a full baseline on the same frame, before a chat/anvil
// handoff, so a previously held printable key cannot appear as new text.
inline constexpr std::array<unsigned,8> world_extra_keys{0x12u,0x14u,0xa0u,0xa1u,0xa2u,0xa3u,0xa4u,0xa5u};
inline constexpr auto world_key_mask=[]{
    std::array<bool,256> used{};
    for(auto key:gameplay_capture_keys)used[key]=true;
    for(auto key:world_extra_keys)used[key]=true;
    return used;
}();
struct GameplayKeySample {
    ChatKeyState down{},released{};
    std::uint32_t held=0;
    bool complete=false;
    template<class Source> explicit GameplayKeySample(Source &source,bool eligible,bool text_possible) noexcept {
        if(!eligible)return;
        const auto sample=[&](unsigned key){
            down[key]=source.is_key_down(key)?0x80:0;
            released[key]=source.is_key_released(key)?1:0;
        };
        if(text_possible){
            for(unsigned key=0;key<down.size();++key)sample(key);
            complete=true;
        }else{
            for(auto key:gameplay_capture_keys)sample(key);
            for(auto key:world_extra_keys)sample(key);
            if(down['T']||released['T']||down[0xbf]||released[0xbf]||down['E']||released['E']){
                for(unsigned key=0;key<down.size();++key)if(!world_key_mask[key])sample(key);
                complete=true;
            }
        }
        // Generic and side-specific modifiers are one movement control.
        down[0x10]|=down[0xa0]|down[0xa1];
        down[0x11]|=down[0xa2]|down[0xa3];
        for(std::size_t i=0;i<gameplay_capture_keys.size();++i)
            if(down[gameplay_capture_keys[i]])held|=1u<<i;
    }
};
struct ReleasedTaps { ChatKeyState ui{};std::uint32_t movement=0; };
// ReShade v6.8.0 overwrites down 0x88 with released 0x08. A fresh release
// between two continuously eligible up samples proves a missed short press.
// Text and UI require plain keys. World movement can also use a steady
// sprint or sneak modifier, but never infer changes in modifier order.
class ReleasedTapGate {
public:
    ReleasedTaps update(bool ready,const ChatKeyState &down,const ChatKeyState &released,bool world=false,bool complete=true) noexcept {
        ReleasedTaps taps;
        if(ready&&ready_){
            bool plain=true,steady=true;
            for(unsigned key:{0x10u,0x11u,0x12u,0xa0u,0xa1u,0xa2u,0xa3u,0xa4u,0xa5u}){
                if(!down[key]&&!released[key]&&!previous_down_[key]&&!previous_released_[key])continue;
                plain=false;
                const bool alt=key==0x12||key==0xa4||key==0xa5;
                if(alt||!down[key]||!previous_down_[key]||released[key]||previous_released_[key])steady=false;
            }
            const auto tapped=[&](unsigned key){
                return !down[key]&&!previous_down_[key]&&released[key]&&!previous_released_[key];
            };
            if(plain){
                if(complete){for(unsigned key=0;key<256;++key)if(tapped(key))taps.ui[key]=1;}
                else for(auto key:gameplay_capture_keys)if(tapped(key))taps.ui[key]=1;
            }
            if(world&&world_&&steady){
                // Steady sneak/sprint modifiers also work with a short F/Q.
                // Never infer whether a transient Ctrl preceded a drop.
                if(tapped('Q'))taps.ui['Q']=1;
                if(tapped('F'))taps.ui['F']=1;
                for(std::size_t i=0;i<5;++i)
                    if(tapped(gameplay_capture_keys[gameplay_ui_key_count+i]))taps.movement|=1u<<i;
            }
        }
        previous_down_=down;previous_released_=released;ready_=ready;world_=world;
        return taps;
    }
private:
    ChatKeyState previous_down_{},previous_released_{};
    bool ready_=false,world_=false;
};
struct ChatEdges { std::array<bool,256> down{},up{},pulse{}; };
class ChatKeyboard {
public:
    // Observe even while disabled: an opener or key held during a screen/lease
    // handoff must release before it can be interpreted as newly typed text.
    ChatEdges update(bool ready,const ChatKeyState &keys,std::uint64_t now,const ChatKeyState &pulses={},bool complete=true) noexcept {
        ChatEdges edges;
        // Drain once on exit. On any unanticipated entry from the world,
        // take a complete baseline before allowing editor input.
        if(!complete&&!complete_)return edges;
        ready=ready&&complete&&complete_;
        complete_=complete;
        const bool chord=keys[0x11]||keys[0x12]||keys[0xa2]||keys[0xa3]||keys[0xa4]||keys[0xa5];
        for(unsigned key=0;key<256;++key){
            const bool held=keys[key]!=0;
            if(!ready||chord){next_[key]=0;}
            else if(!held&&!previous_[key]&&pulses[key]){edges.down[key]=edges.pulse[key]=true;next_[key]=0;}
            else if(held&&!previous_[key]){edges.down[key]=true;next_[key]=now+400;}
            else if(held&&next_[key]&&now>=next_[key]&&key!=13&&key!=27){
                edges.down[key]=true;next_[key]=now+50; // No backlog after stalls.
            }
            if(!held){edges.up[key]=forwarded_[key];forwarded_[key]=false;next_[key]=0;}
            // Disabling always releases the chat editor without replay later.
            if(!ready&&forwarded_[key]){edges.up[key]=true;forwarded_[key]=false;}
            previous_[key]=held;
        }
        return edges;
    }
    // Only dispatched downs own a release. A closing Enter/Esc can truncate a
    // sampled batch before its later keys ever reach the ordered ring.
    void forwarded_edit(unsigned key) noexcept { if(key<256&&valid_edit(key))forwarded_[key]=true; }
private:
    bool complete_=true;
    std::array<bool,256> previous_{},forwarded_{};
    std::array<std::uint64_t,256> next_{};
};
// Translate only the returned UTF-16 count, rejecting isolated surrogates and
// C0/C1 controls. ToUnicodeEx may place additional non-result units in its buffer.
template<class Sink>
bool chat_utf16(std::span<const std::uint16_t> units,Sink sink) {
    for(std::size_t i=0;i<units.size();++i){
        std::uint32_t scalar=units[i];
        if(scalar>=0xd800&&scalar<=0xdbff){
            if(i+1==units.size()||units[i+1]<0xdc00||units[i+1]>0xdfff)continue;
            scalar=0x10000+((scalar-0xd800)<<10)+(units[++i]-0xdc00);
        }
        if(valid_text(scalar)&&!sink(scalar))return false;
    }
    return true;
}
} // namespace minecome::hud::input
