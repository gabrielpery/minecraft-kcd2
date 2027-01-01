#include "stream_contract.hpp"
#include "input_contract.hpp"
#include "gameplay_focus.hpp"
#include "rearm_native.hpp"
#include "gameplay_keyboard_policy.hpp"
#include "movement_forwarding.hpp"
#include "selective_forwarding.hpp"
#include "selective_capture_policy.hpp"
#include "gameplay_world_buttons.hpp"
#include <cstring>
#include <iostream>
#include <stdexcept>

namespace st=minecome::hud::stream;
namespace ui=minecome::hud::input;
namespace {
unsigned checks=0;
void check(bool value,const char *label){++checks;if(!value)throw std::runtime_error(label);}
void put32(std::span<std::uint8_t> b,std::size_t at,std::uint32_t value){for(unsigned i=0;i<4;++i)b[at+i]=static_cast<std::uint8_t>(value>>(i*8));}
void put64(std::span<std::uint8_t> b,std::size_t at,std::uint64_t value){for(unsigned i=0;i<8;++i)b[at+i]=static_cast<std::uint8_t>(value>>(i*8));}
std::string arm(const st::Identity &id){
    return "[HudStream]\nSchema="+std::to_string(id.schema)+"\nRun="+id.run+"\nTargetPid=19\nTargetStart=200\nProducerPid=17\nProducerStart=100\nExpiresUtcMs="+std::to_string(id.expires_utc_ms)+"\n";
}
std::array<std::uint8_t,256> header(const st::Identity &id){
    std::array<std::uint8_t,256> b{};std::memcpy(b.data(),id.schema==3?"MCHUDS03":"MCHUDS01",8);
    put32(b,8,id.schema);put32(b,12,256);std::memcpy(b.data()+16,id.run.data(),32);
    put32(b,48,id.producer_pid);put32(b,52,id.target_pid);put64(b,56,id.producer_start);put64(b,64,id.target_start);put64(b,72,id.expires_utc_ms);
    put64(b,80,1);put64(b,88,100000);put32(b,96,2);put32(b,100,1);put32(b,104,8);put32(b,108,8);put32(b,112,1);put32(b,116,1);return b;
}
void stream_tests(){
    st::Identity id{"0123456789abcdef0123456789abcdef",17,19,100,200,100000+st::gameplay_max_lease_ms,3},parsed;
    std::string error;check(st::parse_arm(arm(id),19,200,100000,parsed,error,3)&&parsed.schema==3,"explicit gameplay arm");
    check(!st::parse_arm(arm(id),19,200,100000,parsed,error),"legacy addon rejects gameplay arm");
    auto legacy=id;legacy.schema=1;legacy.expires_utc_ms=120000;
    check(!st::parse_arm(arm(legacy),19,200,100000,parsed,error,3),"gameplay addon rejects legacy arm");
    check(st::parse_arm(arm(legacy),19,200,100000,parsed,error),"legacy arm still accepted");
    auto too_long=id;++too_long.expires_utc_ms;
    check(!st::parse_arm(arm(too_long),19,200,100000,parsed,error,3),"24 hour outer bound remains finite");
    auto invalid=id;invalid.schema=2;check(!st::valid_identity(invalid),"unknown stream profile rejected");
    st::Validator v;st::Header out;check(v.start(id,100000,5000),"gameplay session starts");
    auto b=header(id);check(v.accept(b,100000,5000,out)==st::Result::frame,"gameplay first frame");
    check(v.live(131000,36000)&&!v.fresh(131000,36000),"past 30s lifetime does not grant freshness");
    put64(b,80,2);put64(b,88,131000);
    check(v.accept(b,131000,36000,out)==st::Result::frame&&v.fresh(131000,36000),"fresh frame beyond old cutoff");
    check(v.fresh(131500,36500)&&!v.fresh(131501,36501),"unchanged 500ms frame lease");
    put32(b,116,2);check(v.accept(b,132000,37000,out)==st::Result::closed&&!v.live(132000,37000),"explicit producer stop terminal");
    check(!v.start(id,132000,37000),"stopped identity cannot restart");
    for(bool reverse:{false,true}){
        auto selected=reverse?legacy:id;st::Validator cross;check(cross.start(selected,100000,5000),"cross profile validator starts");
        auto wrong=header(reverse?id:legacy);check(cross.accept(wrong,100000,5000,out)==st::Result::invalid,"stream profiles cannot cross");
    }
    st::Validator expiry;check(expiry.start(id,100000,5000)&&!expiry.live(id.expires_utc_ms,5000+st::gameplay_max_lease_ms),"outer cap exact boundary");
}
void gameplay_focus_tests(){
    using Focus=ui::GameplayFocus;
    using Action=Focus::Action;
    using Check=ui::WindowCheck;
    for(auto failure:{Check::runtime_handle,Check::valid_handle,Check::owned_process,Check::not_minimized,Check::visible,Check::foreground}){
        ui::WindowSnapshot w;
        for(auto item:{Check::runtime_handle,Check::valid_handle,Check::owned_process,Check::not_minimized,Check::visible,Check::foreground})
            if(!w.record(item,item!=failure))break;
        check(ui::background_window(w)==(static_cast<unsigned>(failure)>=8),"only visibility on an owned window can pause");
    }
    check(!ui::background_window({})&&!ui::background_window({32,32}),"no recovery on unknown window identity");
    for(unsigned state:{0u,1u}){
        ui::Event e{1000,ui::Kind::focus,state};
        for(auto profile:{ui::Profile::ui,ui::Profile::movement,ui::Profile::gameplay,ui::Profile::gameplay_movement,ui::Profile::gameplay_blocks})
            check(!ui::valid_event(e,1000,profile),"other profiles reject focus changes");
        check(ui::valid_event(e,1250,ui::Profile::gameplay_chat)&&!ui::valid_event(e,1251,ui::Profile::gameplay_chat),"focus records retain normal age limits");
    }
    for(auto e:{ui::Event{1000,ui::Kind::focus,2},ui::Event{1000,ui::Kind::focus,0,.25f},
                ui::Event{1000,ui::Kind::focus,1,0,.2f},ui::Event{1000,ui::Kind::focus,0,0,0,1}})
        check(!ui::valid_event(e,1000,ui::Profile::gameplay_chat),"malformed focus payload");
    Focus f;
    check(f.plan(true,0).action==Action::forward&&f.render_ok(true,1250,1000)&&!f.render_ok(true,1251,1000),"active renderer stays strict");
    check(f.render_ok(false,1350,1000)&&f.plan(false,2).action==Action::pause,"minimized worker can cancel held controls");
    auto pending=f.plan(false,2);
    check(pending.action==Action::pause,"busy pause must be retried");
    f.committed(pending,3);f.interrupt();
    check(f.plan(false,3).action==Action::beat&&f.render_ok(false,95000,1000),"no duplicate pause or dependency on a background render callback");
    check(f.plan(true,2).action==Action::beat&&!f.request_resume(f.snapshot()),"must acknowledge release before recovery");
    check(f.render_ok(true,96000,1000)&&!f.render_ok(true,99001,1000),"no indefinite grace for a dead foreground renderer");
    f.composed(99001);
    check(f.render_ok(true,99031,1000)&&f.plan(true,3).action==Action::beat,"fresh composition on return");
    const auto stale=f.snapshot();f.interrupt();f.plan(true,3);
    check(!f.request_resume(stale)&&f.request_resume(f.snapshot()),"old generation cannot reattach");
    check(f.plan(true,3).action==Action::resume,"ready after neutral acquisition");
    check(f.render_ok(true,99301,99200)&&f.plan(true,3).action==Action::beat,"expired capture cannot restore control");
    check(f.request_resume(f.snapshot()),"new neutral capture after expired approval");
    auto retry=f.plan(true,3);f.interrupt();f.committed(retry,4);
    const auto loss=f.plan(false,3);
    check(loss.action==Action::pause,"lost focus during resume commit");
    f.committed(loss,5);f.plan(true,5);
    check(f.request_resume(f.snapshot()),"second return");
    auto resume=f.plan(true,5);f.committed(resume,6);
    check(f.plan(true,6).action==Action::forward&&f.resume_sequence()==6,"preserve previous cursor and both focus pairs");
    check(!f.request_resume(f.snapshot())&&!f.render_ok(true,101000,100500),"active session never inherits grace");
    const auto paused=f.plan(false,6);
    f.committed(paused,7);f.plan(true,7);
    const auto previous=f.snapshot();
    f.composed(120000);f.render_ok(true,120001,120000);
    f.reset_after_retirement();
    check(f.plan(true,0).action==Action::forward&&f.resume_sequence()==0,"fresh ring starts at zero");
    check(f.plan(false,0).action==Action::pause,"old unpaired pause discarded");
    f.committed(f.plan(false,0),1);f.plan(true,1);
    check(!f.request_resume(previous)&&f.request_resume(f.snapshot()),"previous session cannot resume the new stream");
    check(f.render_ok(true,1000,1000)&&!f.render_ok(true,4001,4001),"new session cannot inherit a future composition");
    using Cause=ui::CloseCause;
    using minecome::hud::rearm::normal_gameplay_close;
    check(normal_gameplay_close(Cause::second_f8,"ownership_closed")&&normal_gameplay_close(Cause::worker_terminal,"guest_closed"),
          "explicit stops agree with the input channel");
    for(const auto cause:{Cause::eligibility_lost,Cause::activation_expired,Cause::session_end,Cause::runtime_destroy,Cause::mouse_transition})
        check(!normal_gameplay_close(cause,"ownership_closed")&&!normal_gameplay_close(cause,"guest_closed"),"fault cannot rearm Play");
    check(!normal_gameplay_close(Cause::second_f8,"guest_closed")&&!normal_gameplay_close(Cause::worker_terminal,"ownership_closed")&&
          !normal_gameplay_close(Cause::worker_terminal,"image_channel_closed"),"mismatched close pair rejected");
}
void dialogue_tests(){
    using D=ui::GameplayDialogue;
    using Focus=ui::GameplayFocus;
    namespace m=minecome::selective;
    namespace k=minecome::gameplay_keyboard;
    using minecome::hud::rearm::capture_released;
    struct Keys {
        std::array<bool,256> down{},released{};
        std::int16_t wheel=0;
        bool is_key_down(unsigned key)const{return down.at(key);}
        bool is_key_released(unsigned key)const{return released.at(key);}
        void get_mouse_cursor_position(std::uint32_t *,std::uint32_t *,std::int16_t *z)const{*z=wheel;}
    }keys;
    ui::GameplayDialogueTap tap;
    keys.down['R']=true;
    check(!tap.sample(keys,true),"held R on entry cannot ask");
    keys.down['R']=false;keys.released['R']=true;
    check(!tap.sample(keys,true),"entry release ignored");
    keys={};check(!tap.sample(keys,true),"clean world baseline");
    keys.down['R']=true;
    check(!tap.sample(keys,true)&&!tap.sample(keys,true),"no repeat or handoff while R held");
    keys.down['R']=false;keys.released['R']=true;
    check(tap.sample(keys,true)&&!tap.sample(keys,true),"one request on release");
    keys={};tap.sample(keys,true);keys.released['R']=true;
    check(tap.sample(keys,true),"sub-frame R accepted");
    keys={};tap.sample(keys,true);keys.down['R']=true;tap.sample(keys,false);
    keys.down['R']=false;keys.released['R']=true;
    check(!tap.sample(keys,true),"chat or focus loss cancels in-flight R");
    keys={};tap.sample(keys,true);keys.down[13]=true;keys.released['R']=true;
    check(!tap.sample(keys,true),"dialogue selection cannot trigger another handoff");
    keys={};tap.sample(keys,true);keys.wheel=1;keys.released['R']=true;
    check(!tap.sample(keys,true),"scroll takes precedence over talk");

    D d;Focus focus;
    ui::GameplayDialogueTap menu;
    keys={};menu.sample(keys,true,'I');
    keys.down['I']=true;
    check(!menu.sample(keys,true,'I')&&!menu.sample(keys,true,'I'),"inventory held is not a request");
    keys={};keys.released['I']=true;
    check(menu.sample(keys,true,'I')&&!menu.sample(keys,true,'I'),"inventory release opens once");
    keys={};menu.sample(keys,true,'I');tap.sample(keys,true);
    keys.released['R']=keys.released['I']=true;
    check(!tap.sample(keys,true)&&!menu.sample(keys,true,'I'),"simultaneous shortcuts cannot transfer control");
    keys={};menu.sample(keys,true,'I');keys.down['I']=true;menu.sample(keys,false,'I');
    keys={};keys.released['I']=true;check(!menu.sample(keys,true,'I'),"lost focus disarms I");
    keys={};menu.sample(keys,true,'I');keys.released['I']=true;keys.down['W']=true;
    check(!menu.sample(keys,true,'I'),"walking disarms I");

    d.hold(true);d.ask(d.snapshot());
    check(D::phase(d.snapshot())==D::disabled&&!d.take_request()&&!d.ready(true),"absent event set has no effect");
    d.open();const auto playing=d.snapshot();d.ask(playing);
    check(d.take_request()==D::talk&&!d.take_request(),"worker takes talk request once");
    d.ask(playing,D::inventory);
    check(d.take_request()==D::inventory&&!d.take_request(),"distinct native inventory request");
    d.ask(playing,D::inventory);d.hold(true);
    check(!d.take_request(),"held native request cannot replay");
    d.hold(false);d.resumed();
    d.ask(d.snapshot(),D::inventory);d.ask(playing,D::talk);
    check(d.take_request()==D::inventory,"old talk cannot replace fresh inventory");
    d.ask(d.snapshot());d.hold(true);const auto held=d.snapshot();
    check(!d.take_request()&&D::phase(held)==D::held,"hold invalidates outstanding R");
    auto pause=focus.plan(false,7);
    check(pause.action==Focus::Action::pause&&!focus.pause_acknowledged(7),"busy writer has no ordered pause");
    focus.committed(pause,8);
    check(!d.ready(focus.pause_acknowledged(8)),"guest ACK alone cannot grant native input");
    constexpr std::uintptr_t window=1,token=2;
    k::Policy keyboard;m::Policy mouse;
    mouse.add(1,true);mouse.format(1,16,true);mouse.cooperative(1,window);
    check(keyboard.request(window,token,100,k::Mode::full,100,true)&&
          mouse.request(window,token,100,m::Mode::buttons,100,true)==m::Result::ok,"Play owns both devices");
    const auto generation=mouse.snapshot(window,100,true).generation;
    check(keyboard.release(window,token)&&!keyboard.blocks('E',101,true),"native interact key released");
    auto result=mouse.release(window,token);
    check(!capture_released(result,mouse.snapshot(window,101,true),token,generation),"pending mouse drain holds permission");
    auto drain=mouse.begin(1,102,true);mouse.finish(drain,true,true,false,true);
    result=mouse.release(window,token);
    check(capture_released(result,mouse.snapshot(window,103,true),token,generation),"drain proven by exact owner");
    d.detached(held);
    check(!d.ready(focus.pause_acknowledged(7))&&d.ready(focus.pause_acknowledged(8)),"both releases and matching ACK required");
    d.hold(false);
    check(!d.ready(true)&&D::phase(d.snapshot())==D::returning,"hold lifted withdraws permission before returning");
    check(focus.plan(false,8).action==Focus::Action::beat,"real Alt-Tab keeps guest paused");
    focus.plan(true,8);const auto restore=focus.snapshot();
    check(focus.plan(true,8).action==Focus::Action::beat&&focus.request_resume(restore),"neutral approval needed");
    auto resume=focus.plan(true,8);check(resume.action==Focus::Action::resume,"ordered resume");
    focus.committed(resume,9);d.resumed();d.ask(playing);
    check(!d.take_request()&&D::phase(d.snapshot())==D::play,"prior R cannot replay on resume");
    d.hold(true);d.detached(held);
    check(!d.ready(true),"prior release proof cannot grant a new conversation");
    d.close();d.open();d.ask(playing);
    check(!d.take_request()&&!d.ready(true),"repeat Play forgets retired dialogue");
}
void input_tests(){
    ui::KeyboardGate gate(true);
    check(gate.update(false,false,0,99)==ui::KeyboardGate::Step::idle,"ineligible cannot autostart");
    check(gate.update(true,false,1,100)==ui::KeyboardGate::Step::idle,"held control cannot autostart");
    check(gate.update(true,true,0,101)==ui::KeyboardGate::Step::idle,"held F8 cannot autostart");
    check(gate.update(true,false,0,102)==ui::KeyboardGate::Step::starting,"eligible released controls autostart");
    check(gate.update(true,false,0,103)==ui::KeyboardGate::Step::starting,"neutral settling first frame");
    check(gate.update(true,false,0,104)==ui::KeyboardGate::Step::starting,"neutral settling second frame");
    check(gate.update(true,false,1,105)==ui::KeyboardGate::Step::active,"later controls forwarded");
    check(gate.update(true,false,1,60105)==ui::KeyboardGate::Step::active,"gameplay persists beyond30s");
    check(gate.update(true,true,0,60106)==ui::KeyboardGate::Step::closed,"F8 explicitly stops gameplay");
    check(gate.update(true,false,0,60107)==ui::KeyboardGate::Step::closed,"stopped gate cannot autostart again");
    ui::KeyboardGate lost(true);lost.update(true,false,0,100);lost.update(true,false,0,101);lost.update(true,false,0,102);
    check(lost.update(false,false,0,103)==ui::KeyboardGate::Step::closed&&lost.close_reason()==ui::KeyboardGate::Close::ineligible,"peer or owner loss still closes");
    ui::KeyboardGate early(true);early.update(true,false,0,100);
    check(early.update(true,false,1,101)==ui::KeyboardGate::Step::starting,"early control waits instead of closing Play");
    check(early.update(true,false,1,150)==ui::KeyboardGate::Step::starting,"held control still unavailable");
    check(early.update(true,false,0,160)==ui::KeyboardGate::Step::starting,"neutral starts again after release");
    check(early.update(true,false,2,170)==ui::KeyboardGate::Step::starting,"different key interrupts settling too");
    check(early.update(true,false,0,180)==ui::KeyboardGate::Step::starting&&
          early.update(true,false,0,190)==ui::KeyboardGate::Step::starting&&
          early.update(true,false,0,200)==ui::KeyboardGate::Step::active,"release resumes automatic takeover once");
    ui::KeyboardGate interrupted(true);interrupted.update(true,false,0,101);
    interrupted.update(true,false,1,110);
    check(interrupted.update(false,false,1,111)==ui::KeyboardGate::Step::closed,"focus loss still closes during settle");
    ui::KeyboardGate stop(true);stop.update(true,false,0,101);
    check(stop.update(true,true,1,102)==ui::KeyboardGate::Step::closed&&stop.close_reason()==ui::KeyboardGate::Close::second_f8,
          "explicit stop wins over settle retry");
    ui::GameplayStopTap tap;
    check(!tap.update(true,false,true),"a release on the first owned sample cannot stop Play");
    check(!tap.update(true,false,false)&&tap.update(true,false,true)&&!tap.update(true,false,true),
          "one pulse from a short stop press and no repeat from a latched release");
    check(!tap.update(true,false,false)&&!tap.update(true,true,false)&&!tap.update(true,false,true),
          "ordinary F8 down and release are not a second stop");
    check(!tap.update(true,false,false)&&!tap.update(false,false,false)&&!tap.update(true,false,true),
          "no release inferred across focus or keyboard lease loss");
    check(!tap.update(true,false,false)&&!tap.update(false,false,true)&&!tap.update(true,false,true),
          "release during startup or focus recovery stays suppressed");
    ui::KeyboardGate quick(true);
    quick.update(true,false,0,10);quick.update(true,false,0,20);quick.update(true,false,0,30);
    check(quick.update(true,tap.update(true,false,false),0,40)==ui::KeyboardGate::Step::active&&
          quick.update(true,tap.update(true,false,true),0,50)==ui::KeyboardGate::Step::closed&&
          quick.close_reason()==ui::KeyboardGate::Close::second_f8,"short F8 takes the normal Play save path");
    ui::KeyboardGate legacy;legacy.update(true,false,0,100);legacy.update(true,true,0,101);
    check(legacy.update(true,false,0,30101)==ui::KeyboardGate::Step::closed&&legacy.close_reason()==ui::KeyboardGate::Close::expired,"legacy30s bound unchanged");
    const st::Identity id{"0123456789abcdef0123456789abcdef",17,19,100,200,100000+st::gameplay_max_lease_ms,3};
    std::array<std::uint8_t,128> encoded{};ui::encode_host(encoded,id,0,0,0,ui::Profile::gameplay);
    check(std::memcmp(encoded.data(),"MCHUDI03",8)==0&&encoded[8]==3,"explicit input v3 header");
    const ui::Event e{1000,ui::Kind::key_down,0x45};
    check(ui::valid_event(e,1250,ui::Profile::gameplay)&&!ui::valid_event(e,1251,ui::Profile::gameplay),"gameplay retains250ms input lease");
    const ui::Event walk{1000,ui::Kind::key_down,0x57};
    check(!ui::valid_event(walk,1000)&&ui::valid_event(walk,1000,ui::Profile::movement)&&!ui::valid_event(walk,1000,ui::Profile::gameplay),"movement is not part of the initial gameplay UI contract");
    ui::encode_host(encoded,id,0,0,0,ui::Profile::gameplay_movement);
    check(std::memcmp(encoded.data(),"MCHUDI04",8)==0&&encoded[8]==4,"explicit sustained movement header");
    for(auto code:ui::movement_keys){
        const ui::Event down{1000,ui::Kind::key_down,code},up{1000,ui::Kind::key_up,code};
        check(ui::valid_event(down,1250,ui::Profile::gameplay_movement)&&ui::valid_event(up,1250,ui::Profile::gameplay_movement),"sustained movement edges accepted");
        check(!ui::valid_event(down,1251,ui::Profile::gameplay_movement)&&!ui::valid_event(down,1000,ui::Profile::gameplay),"v4 age and v3 isolation retained");
    }
    check(ui::valid_event(e,1000,ui::Profile::gameplay_movement),"v4 retains ordinary UI events");
    check(!ui::valid_event({1000,ui::Kind::key_down,0x10},1000,ui::Profile::gameplay_movement),"unimplemented sprint or modifier not silently forwarded");
    ui::MovementGate movement;
    movement.update(true,0);movement.update(true,0);
    check(movement.update(true,1).down==1,"physical forward edge starts after neutral ownership");
    check(movement.update(false,1).up==1&&movement.held()==0,"inventory transition releases forward before UI toggle");
    movement.update(true,1);check(!movement.armed(),"held key cannot leak out of inventory");
    movement.update(true,0);movement.update(true,0);
    check(movement.update(true,1).down==1,"fresh press resumes after inventory neutral frames");
    namespace mouse=minecome::selective;
    mouse::ModeGate world_mouse;
    check(world_mouse.update(true,false,0,0,false,0,false)==mouse::Mode::full,"world mouse starts at neutral boundary");
    check(world_mouse.update(true,false,0,0,false,0,false)==mouse::Mode::buttons,"neutral world mode releases mouse ownership");
    check(world_mouse.update(true,false,0,0,false,1,true)==mouse::Mode::buttons,"native world click preserves mouse passthrough");
    check(world_mouse.update(true,true,0,0,true,0,true)==mouse::Mode::full,"UI toggle captures mouse before inventory");
    check(world_mouse.update(true,false,1,1,false,1,false)==mouse::Mode::full,"inventory owns dragging button");
    check(world_mouse.update(true,false,0,0,false,1,false)==mouse::Mode::full,"closing inventory retains held-button drain");
    check(world_mouse.update(true,false,0,0,false,0,false)==mouse::Mode::full,"inventory exit first neutral frame");
    check(world_mouse.update(true,false,0,0,false,0,false)==mouse::Mode::buttons,"inventory exit restores native mouse after neutral");
}
void stalled_frame_tests(){
    namespace m=minecome::selective;
    namespace k=minecome::gameplay_keyboard;
    constexpr std::uint64_t token=123,window=7,now=1110,prior=1000;
    constexpr unsigned both=1024u|2048u;
    m::Policy mouse;
    mouse.add(1,true);mouse.format(1,16,true);mouse.cooperative(1,window);
    k::Policy keyboard;
    m::ForwardingLease lease;
    auto result=mouse.request(window,token,100,m::Mode::buttons,prior,true);
    const auto start=mouse.snapshot(window,prior,true);
    check(lease.accept(result,start,m::Mode::buttons,token,prior)==m::ForwardingLease::Step::ready&&
        keyboard.request(window,token,100,k::Mode::full,prior,true),"acquired before stall");
    const auto expired=mouse.snapshot(window,now,true);
    auto allow=[&](const m::Snapshot &s){return ui::expired_controls(both,lease,m::Result::ok,s,token,prior,now);};
    check(!keyboard.query(window,token,now,true)&&keyboard.query(window,0,now,true)&&
        !lease.observe(m::Result::ok,expired,token,now)&&allow(expired),"both expired while devices remain available");
    check(!allow(start)&&!(expired.flags&m::active)&&!keyboard.blocks('W',now,true),"expired controls never suppress or renew");
    for(unsigned bit=1;bit<=2048;bit<<=1)
        check(!ui::expired_controls(both^bit,lease,m::Result::ok,expired,token,prior,now),"only simultaneous expiry without other faults");
    for(auto at:{prior-1,prior+99,prior+ui::fresh_ms+1})
        check(!ui::expired_controls(both,lease,m::Result::ok,expired,token,prior,at),"no early, stale or reversed-time pause");
    check(!ui::expired_controls(both,lease,m::Result::busy,expired,token,prior,now),"busy is not proof of expiry");
    for(int c=0;c<9;c++){
        auto bad=expired;
        switch(c){
        case 0:++bad.token;break;
        case 1:--bad.generation;break;
        case 2:++bad.generation;break;
        case 3:bad.reason=static_cast<unsigned>(m::Reason::device_removed);break;
        case 4:bad.reason=static_cast<unsigned>(m::Reason::foreground);break;
        case 5:bad.flags|=m::active;break;
        case 6:bad.mode=m::Mode::full;break;
        case 7:bad.lease_remaining_ms=1;break;
        case 8:bad.eligible_devices=0;break;
        }
        check(!allow(bad),"bad expiry observation");
    }
    auto drain=mouse.begin(1,now,true);
    mouse.finish(drain,true,true,false,true);
    check(allow(mouse.snapshot(window,now,true)),"drain can finish before the frame arrives");
    lease.released();
    check(!allow(expired),"timeout cannot pause a second time");
    ui::GameplayFocus focus;
    check(focus.interrupt(),"start pause");
    auto pause=focus.plan(true,3);
    check(pause.action==ui::GameplayFocus::Action::pause,"no replay of held controls");
    focus.committed(pause,4);
    check(focus.plan(true,3).action==ui::GameplayFocus::Action::beat&&!focus.request_resume(focus.snapshot()),"wait for pause ack");
    focus.plan(true,4);
    result=mouse.request(window,token,100,m::Mode::buttons,now+20,true);
    const auto resumed=mouse.snapshot(window,now+20,true);
    check(resumed.generation>expired.generation&&
        lease.accept(result,resumed,m::Mode::buttons,token,now+20)==m::ForwardingLease::Step::ready&&
        keyboard.request(window,token,100,k::Mode::full,now+20,true)&&focus.request_resume(focus.snapshot()),"new handoff");
    const auto resume=focus.plan(true,4);
    check(resume.action==ui::GameplayFocus::Action::resume,"resume after reacquisition");
    focus.committed(resume,5);
    check(focus.plan(true,5).action==ui::GameplayFocus::Action::forward&&focus.resume_sequence()==5,"continuous input cursor");
}
void world_button_tests(){
    ui::GameplayWorldButtons buttons;
    check(buttons.update(true,1,1000).count==0&&!buttons.active(),"held entry cannot attack");
    check(buttons.update(true,0,1001).count==0&&!buttons.active(),"world needs first neutral frame");
    check(buttons.update(true,0,1002).count==0&&buttons.active(),"world armed after two neutral frames");
    auto batch=buttons.update(true,1,1003);
    check(batch.count==1&&batch.events[0].kind==ui::Kind::world_button_down&&batch.events[0].code==0,"left world press emitted");
    check(buttons.update(true,1,61003).count==0&&buttons.held()==1,"sustained held button neither repeats nor expires after thirty seconds");
    batch=buttons.update(true,3,61004);
    check(batch.count==1&&batch.events[0].code==1&&batch.events[0].kind==ui::Kind::world_button_down,"right press retains held left");
    batch=buttons.update(false,3,61005);
    check(batch.count==2&&batch.events[0].kind==ui::Kind::world_button_up&&batch.events[1].kind==ui::Kind::world_button_up&&!buttons.held(),"inventory or lost capture releases both world buttons");
    batch.add({61005,ui::Kind::key_down,0x45});
    check(batch.count==3&&batch.events[2].code==0x45,"world releases precede inventory toggle in ordered mailbox");
    buttons.update(true,3,61006);check(!buttons.active(),"held inventory exit cannot start new world attack");
    buttons.update(true,0,61007);buttons.update(true,0,61008);
    for(unsigned click=0;click<100;++click){
        batch=buttons.update(true,1u<<(click%2),62000+click*2);
        check(batch.count==1&&batch.events[0].kind==ui::Kind::world_button_down,"world actions continue past diagnostic sixteen click limit");
        batch=buttons.update(true,0,62001+click*2);
        check(batch.count==1&&batch.events[0].kind==ui::Kind::world_button_up,"physical release emits only once");
    }
    buttons.update(true,1,63000);batch=buttons.update(true,4,63001);
    check(batch.count==1&&!buttons.active()&&batch.events[0].kind==ui::Kind::world_button_up,"invalid observed buttons release and require neutral reacquisition");
    const st::Identity id{"0123456789abcdef0123456789abcdef",17,19,100,200,100000+st::gameplay_max_lease_ms,3};
    std::array<std::uint8_t,128> encoded{};ui::encode_host(encoded,id,0,0,0,ui::Profile::gameplay_blocks);
    check(!std::memcmp(encoded.data(),"MCHUDI05",8)&&encoded[8]==5,"world profile has separate v5 mapping");
    for(const auto kind:{ui::Kind::world_button_down,ui::Kind::world_button_up})for(unsigned code=0;code<2;++code){
        const ui::Event e{1000,kind,code,0,0,0};
        check(ui::valid_event(e,1250,ui::Profile::gameplay_blocks)&&!ui::valid_event(e,1251,ui::Profile::gameplay_blocks),"world edges retain strict250ms freshness");
        for(const auto profile:{ui::Profile::ui,ui::Profile::movement,ui::Profile::gameplay,ui::Profile::gameplay_movement})
            check(!ui::valid_event(e,1000,profile),"old profiles cannot accept world buttons");
    }
    for(const auto e:{ui::Event{1000,ui::Kind::world_button_down,2},ui::Event{1000,ui::Kind::world_button_down,0,.5f,0,0},ui::Event{1000,ui::Kind::world_button_up,1,0,0,1}})
        check(!ui::valid_event(e,1000,ui::Profile::gameplay_blocks),"world button code position and wheel cannot smuggle UI data");
    check(ui::valid_event({1000,ui::Kind::button_down,0,.5f,.6f,0},1000,ui::Profile::gameplay_blocks),"inventory pointer contract unchanged in world profile");
    for(auto code:ui::movement_keys)check(ui::valid_event({1000,ui::Kind::key_down,code},1000,ui::Profile::gameplay_blocks),"world profile retains physical walking");
}
void keyboard_mask_tests(){
    namespace gk=minecome::gameplay_keyboard;
    gk::Policy p;
    check(!p.request(1,2,101,gk::Mode::ui,1000,true),"keyboard lease cannot exceed100ms");
    check(!p.request(1,2,100,gk::Mode::ui,1000,false),"keyboard requires foreground ownership");
    check(p.request(1,2,100,gk::Mode::ui,1000,true),"UI mask acquired");
    for(unsigned key='1';key<='9';++key)check(p.blocks(key,1000,true),"hotbar key suppressed for host");
    check(p.blocks('E',1000,true)&&p.blocks(0x1b,1000,true),"inventory toggles suppressed for host");
    for(unsigned key: std::array<unsigned,6>{'W','A','S','D',0x20,0x77})check(!p.blocks(key,1000,true),"native movement and stop key preserved outside inventory");
    check(!p.request(1,3,100,gk::Mode::full,1001,true),"foreign token cannot replace keyboard owner");
    check(!p.release(1,3)&&p.query(1,2,1002,true),"foreign release cannot end lease");
    check(p.blocks('E',1099,true)&&!p.blocks('E',1100,true),"keyboard freshness expires exactly100ms");
    check(!p.query(1,2,1100,true),"expired lease is not renewable proof");
    check(p.request(1,2,100,gk::Mode::full,1200,true)&&p.blocks('W',1201,true),"inventory captures movement");
    check(p.request(1,2,100,gk::Mode::ui,1202,true)&&!p.blocks('W',1203,true),"leaving inventory restores movement");
    check(!p.blocks('E',1204,false)&&!p.query(1,2,1205,true),"focus loss revokes lease irreversibly");
    check(p.request(1,2,100,gk::Mode::ui,1300,true)&&!p.blocks('E',1299,true),"clock regression revokes keyboard");
    check(p.request(1,2,100,gk::Mode::ui,1400,true)&&p.release(1,2)&&!p.blocks('E',1401,true),"explicit stop releases keys");
    check(gk::ui_scan(1)&&gk::ui_scan(2)&&gk::ui_scan(10)&&gk::ui_scan(0x12)&&!gk::ui_scan(0x11),"DirectInput scan mask matches UI keys only");
}
}
int main(){try{stream_tests();gameplay_focus_tests();dialogue_tests();stalled_frame_tests();input_tests();world_button_tests();keyboard_mask_tests();std::cout<<"HUD_GAMEPLAY_SESSION_TESTS checks="<<checks<<" PASS\n";return 0;}catch(const std::exception&e){std::cerr<<e.what()<<'\n';return 1;}}
