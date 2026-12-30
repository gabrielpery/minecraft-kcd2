#include "gameplay_chat.hpp"
#include "gameplay_wheel.hpp"
#include "movement_forwarding.hpp"
#include "gameplay_world_buttons.hpp"
#include "selective_forwarding.hpp"
#include <cstring>
#include <iostream>
#include <stdexcept>
#include <vector>

namespace ui=minecome::hud::input;
namespace {
unsigned checks=0;
void check(bool value,const char *label){++checks;if(!value)throw std::runtime_error(label);}
void put32(std::span<std::uint8_t> b,std::size_t at,std::uint32_t value){for(unsigned i=0;i<4;++i)b[at+i]=static_cast<std::uint8_t>(value>>(i*8));}
void put64(std::span<std::uint8_t> b,std::size_t at,std::uint64_t value){for(unsigned i=0;i<8;++i)b[at+i]=static_cast<std::uint8_t>(value>>(i*8));}
void wheel_resolution(){
    namespace s=minecome::selective;
    s::Snapshot frame{};
    frame.flags=s::active;frame.mode=s::Mode::buttons;frame.generation=1;frame.token=19;
    s::WheelSteps steps;
    for(int sign:{1,-1}){
        for(int i=1;i<=4;i++)check(steps.consume(static_cast<short>(sign*30),frame,10*i)==(i==4?sign:0),"four partial wheel messages");
        check(steps.consume(static_cast<short>(sign*300),frame,50)==2*sign,"whole part of a fast turn");
        check(steps.consume(static_cast<short>(sign*60),frame,60)==sign,"carry across frames");
    }
    for(int change=0;change<8;change++){
        auto other=frame;
        std::uint64_t second=200;
        check(steps.consume(60,frame,100)==0,"start a partial detent");
        switch(change){
        case 0: other.token++;break;
        case 1: other.mode=s::Mode::full;break;
        case 2: other.generation++;break;
        case 3: other.flags|=s::draining;break;
        case 4: other.flags=0;break;
        case 5: second=351;break;
        case 6: second=99;break;
        case 7: other.mode=s::Mode::none;break;
        }
        check(steps.consume(60,other,second)==0,"no fractional leakage across owners, screens or pauses");
        steps={};
    }
    check(steps.consume(60,frame,100)==0&&steps.consume(-60,frame,120)==0&&steps.consume(60,frame,130)==0,"opposite partial steps cancel");
    check(steps.consume(-120,frame,140)==-1,"a full detent reverses immediately");
    check(steps.consume(-60,frame,150)==0&&steps.consume(120,frame,160)==1,"positive reversal");
    frame.flags=0;
    check(steps.consume(-310,frame,161)==-2&&steps.consume(-50,frame,162)==0,"unowned ReShade wheel behavior unchanged");
}
void pick_block(){
    constexpr auto profile=ui::Profile::gameplay_chat;
    for(auto kind:{ui::Kind::world_button_down,ui::Kind::world_button_up}){
        const ui::Event edge{1000,kind,2};
        check(ui::valid_event(edge,1250,profile)&&!ui::valid_event(edge,1251,profile),"middle world edge freshness");
        for(unsigned i=1;i<=5;++i)check(!ui::valid_event(edge,1000,static_cast<ui::Profile>(i)),"middle is Play only");
        check(!ui::valid_event({1000,kind,3},1000,profile)&&!ui::valid_event({1000,kind,2,.2f},1000,profile)&&
              !ui::valid_event({1000,kind,2,0,.2f},1000,profile)&&!ui::valid_event({1000,kind,2,0,0,1},1000,profile),
              "world edges reject extra buttons, pointer coordinates and wheel data");
    }
    for(auto kind:{ui::Kind::button_down,ui::Kind::button_up})
        check(!ui::valid_event({1000,kind,2},1000,profile),"middle cannot enter inventory");
    struct Mouse {
        unsigned queried=0;
        bool is_mouse_button_down(unsigned button){queried|=1u<<button;return button==2;}
    } mouse;
    ui::GameplayWorldButtons world{profile},legacy;
    check(!legacy.sample(mouse)&&mouse.queried==3,"blocks profile polls only left and right");
    mouse.queried=0;
    check(world.sample(mouse)==4&&mouse.queried==7,"Play polls actual middle button index");
    world.update(true,0,1000);
    check(!world.update(true,4,1001).count&&!world.update(true,0,1002).count&&!world.active(),"held middle resets neutral entry");
    world.update(true,0,1003);
    check(world.update(true,7,1004).count==3,"all three can start together");
    auto release=world.update(false,7,1005);
    check(release.count==3&&!world.held()&&!world.active(),"screen transition releases all three");
    for(unsigned b=0;b<3;++b)check(release.events[b].kind==ui::Kind::world_button_up&&release.events[b].code==b,
                                    "ordered transition releases");
    release.add({1005,ui::Kind::key_down,'E'});
    check(release.count==4&&release.events[3].code=='E',"all three releases fit before the inventory toggle");
    check(!world.update(false,4,1006).count&&!world.update(true,4,1007).count&&!world.update(true,0,1008).count&&
          !world.active(),"held middle cannot leak across re-entry");
    world.update(true,0,1009);
    check(world.update(true,4,1010).count==1&&!world.update(true,4,1011).count,"one fresh pick per press");
    release=world.update(true,8,1012);
    check(release.count==1&&release.events[0].code==2&&release.events[0].kind==ui::Kind::world_button_up&&
          !world.active()&&!world.held(),"unknown mask drains middle and disarms");
    minecome::selective::ModeGate mode;
    using Mode=minecome::selective::Mode;
    check(mode.update(true,false,0,0,false,0,false)==Mode::full&&mode.update(true,false,0,0,false,4,false)==Mode::full&&
          mode.update(true,false,0,0,false,0,false)==Mode::full&&mode.update(true,false,0,0,false,0,false)==Mode::buttons&&
          mode.update(true,false,0,0,false,4,true)==Mode::buttons,"held middle delays world re-entry but preserves an active lease");
    for(unsigned from=0;from<8;++from)for(unsigned to=0;to<8;++to){
        ui::GameplayWorldButtons combo{profile};
        combo.update(true,0,1100);combo.update(true,0,1101);combo.update(true,from,1102);
        const auto batch=combo.update(true,to,1103);
        unsigned expected=0;
        for(unsigned b=0;b<3;++b)if((from^to)&(1u<<b)){
            const auto &edge=batch.events[expected++];
            check(edge.code==b&&edge.kind==((to&(1u<<b))?ui::Kind::world_button_down:ui::Kind::world_button_up)&&
                  edge.captured==1103&&ui::valid_event(edge,1103,profile),"button deltas arrive in index order");
        }
        check(batch.count==expected&&combo.held()==to&&!combo.update(true,to,1104).count,"bounded batch without repeated holds");
    }
}
void contract(){
    wheel_resolution();
    pick_block();
    constexpr auto profile=ui::Profile::gameplay_chat;
    for(int n=-18;n<=18;++n){
        auto delta=ui::hotbar_scroll(true,n);
        check(delta==(n < -16?-16:n>16?16:n)&&ui::hotbar_scroll(false,n)==0,"wheel bounded to the acknowledged world");
        check(ui::valid_event({1000,ui::Kind::wheel,1,0,0,n},1000,profile)==(n!=0&&n>=-16&&n<=16),"hotbar notch range");
    }
    check(!ui::valid_event({1000,ui::Kind::wheel,1,.2f,0,1},1000,profile),"inventory coordinates cannot enter hotbar");
    check(!ui::valid_event({1000,ui::Kind::wheel,2,0,0,1},1000,profile),"wheel code range");
    for(unsigned i=1;i<=5;++i){
        const auto old=static_cast<ui::Profile>(i);
        check(!ui::valid_event({1000,ui::Kind::wheel,1,0,0,-1},1000,old),"old profiles reject hotbar wheel");
        check(ui::valid_event({1000,ui::Kind::wheel,0,.4f,.6f,1},1000,old),"existing inventory wheel remains supported");
        check(!ui::valid_event({1000,ui::Kind::text,'a'},1000,old),"old profile rejects text");
        check(!ui::valid_event({1000,ui::Kind::edit_down,8},1000,old),"old profile rejects edits");
        check(!ui::valid_key('T',old)&&!ui::valid_key(0xbf,old),"old opener allowlists remain frozen");
        check(!ui::valid_key(0x10,old)&&!ui::valid_key(0x11,old),"old flight modifier allowlists remain frozen");
        check(!ui::valid_key(0x74,old),"old profiles cannot switch perspective");
        check(!ui::valid_key(0x70,old),"older profiles cannot toggle HUD");
        check(!ui::valid_key('F',old)&&!ui::valid_key('Q',old),"old profiles cannot swap or drop");
    }
    check(ui::valid_key('T',profile)&&ui::valid_key(0xbf,profile),"explicit chat openers");
    check(ui::valid_key(0x10,profile)&&ui::valid_key(0x11,profile),"input6 flight modifiers");
    for(auto kind:{ui::Kind::key_down,ui::Kind::key_up})check(ui::valid_event({1000,kind,0x74},1000,profile),"input6 F5 paired edge");
    for(auto kind:{ui::Kind::key_down,ui::Kind::key_up})check(ui::valid_event({1000,kind,0x70},1000,profile),"F1 paired edge");
    check(!ui::valid_event({1000,ui::Kind::key_down,0x70},1251,profile),"F1 age limit");
    check(!ui::valid_event({1000,ui::Kind::key_down,0x74},1251,profile),"F5 retains input freshness bound");
    for(auto key:ui::movement_keys)check(ui::valid_key(key,profile),"chat retains physical movement");
    for(auto kind:{ui::Kind::world_button_down,ui::Kind::world_button_up})check(ui::valid_event({1000,kind,1},1000,profile),"chat retains world actions");
    for(unsigned scalar:{32u,126u,160u,0x263au,0x10000u,0x1f600u,0x10ffffu})check(ui::valid_event({1000,ui::Kind::text,scalar},1000,profile),"valid Unicode scalar");
    for(unsigned scalar:{0u,31u,127u,159u,0xd800u,0xdbffu,0xdc00u,0xdfffu,0x110000u,0xffffffffu})check(!ui::valid_event({1000,ui::Kind::text,scalar},1000,profile),"reject controls and malformed scalar");
    check(!ui::valid_event({1000,ui::Kind::text,'a',.1f,0,0},1000,profile),"text coordinates prohibited");
    check(!ui::valid_event({1000,ui::Kind::text,'a',0,0,1},1000,profile),"text modifiers prohibited");
    check(!ui::valid_event({1000,ui::Kind::text,'a'},1251,profile),"stale text rejected");
    for(unsigned key=0;key<256;++key){
        const bool allowed=key==8||key==9||key==13||key==27||(key>=35&&key<=40)||key==46;
        check(ui::valid_event({1000,ui::Kind::edit_down,key},1000,profile)==allowed,"edit allowlist");
        check(ui::valid_event({1000,ui::Kind::edit_up,key},1000,profile)==allowed,"edit release allowlist");
    }
    ui::Identity id{"0123456789abcdef0123456789abcdef",17,19,100,200,110000,3};
    std::array<std::uint8_t,128> host{};ui::encode_host(host,id,0,1000,1,profile);
    check(std::memcmp(host.data(),"MCHUDI06",8)==0&&host[8]==6,"new input identity");
    std::array<std::uint8_t,128> bytes{};put64(bytes,0,1);put64(bytes,8,1000);put32(bytes,16,1);put32(bytes,20,2);
    ui::Ack ack;std::string reason;
    check(ui::decode_ack(bytes,1,1000,{},ack,reason,true,profile)&&ack.screen==2,"chat ACK accepted only by profile6");
    check(!ui::decode_ack(bytes,1,1000,{},ack,reason),"old ACK parser rejects chat screen");
    put32(bytes,20,3);check(!ui::decode_ack(bytes,1,1000,{},ack,reason,true,profile),"unknown screen rejected");
    put32(bytes,20,2);bytes[30]=1;check(!ui::decode_ack(bytes,1,1000,{},ack,reason,true,profile),"reserved chat ACK rejected");
    check(ui::chat_render_screen(2)==1&&ui::chat_render_screen(0)==0&&ui::chat_render_screen(1)==1,"chat uses frozen UI rendering screen");
}
void keyboard(){
    ui::ChatKeyboard keyboard;ui::ChatKeyState keys{};
    keys['T']=0x80;keyboard.update(false,keys,1000);
    check(!keyboard.update(true,keys,1001).down['T'],"held opener not typed on entry");
    check(!keyboard.update(true,keys,1600).down['T'],"opener cannot become repeat");
    keys['T']=0;keyboard.update(true,keys,1601);keys['T']=0x80;
    check(keyboard.update(true,keys,1602).down['T'],"new text edge after release");
    check(!keyboard.update(true,keys,2001).down['T'],"repeat waits400ms");
    check(keyboard.update(true,keys,2002).down['T'],"text repeats at400ms");
    check(!keyboard.update(true,keys,2051).down['T']&&keyboard.update(true,keys,2052).down['T'],"repeat50ms cadence");
    check(keyboard.update(true,keys,6000).down['T']&&!keyboard.update(true,keys,6000).down['T'],"stall generates no repeat backlog");
    keys={};keyboard.update(true,keys,6001);keys[8]=0x80;
    check(keyboard.update(true,keys,6002).down[8]&&keyboard.update(true,keys,6402).down[8],"backspace supports repeat");keyboard.forwarded_edit(8);
    check(keyboard.update(false,keys,6403).up[8],"screen or lease loss releases editor");
    check(!keyboard.update(true,keys,7000).down[8],"held edit not replayed after recovery");
    keys={};keyboard.update(true,keys,7001);keys[13]=0x80;
    check(keyboard.update(true,keys,7002).down[13]&&!keyboard.update(true,keys,8000).down[13],"Enter never repeats");
    keys[46]=0x80;check(keyboard.update(true,keys,8001).down[46],"simultaneous closing batch may sample another editor key");
    check(!keyboard.update(false,keys,8002).up[46],"unsent edit never acquires a release");
    keys={};keyboard.update(false,keys,8001);keys[0x11]=0x80;keys['V']=0x80;
    check(!keyboard.update(true,keys,8002).down['V'],"Ctrl chord not forwarded");
    keys[0x11]=0;check(!keyboard.update(true,keys,8500).down['V'],"modifier release cannot replay chord");
    keys={};keyboard.update(true,keys,8501);keys[0xa5]=0x80;keys['Q']=0x80;
    check(!keyboard.update(true,keys,8502).down['Q'],"AltGr chord not forwarded");
    keys={};keyboard.update(false,keys,8503);keys['W']=0x80;keyboard.update(false,keys,8504);
    check(!keyboard.update(true,keys,9000).down['W'],"key pressed during transition not replayed");
}
void perspective_controls(){
    check(ui::gameplay_capture_keys[ui::gameplay_ui_key_count-1]==0x74,"F5 is final UI key");
    check(ui::gameplay_capture_keys.size()==ui::gameplay_ui_key_count+ui::flight_movement_keys.size(),"movement partition size");
    check(!ui::chat_opener(0x74)&&ui::world_one_shot(0x74),"F5 pairs its release without entering chat");
    check(ui::gameplay_capture_keys[ui::gameplay_ui_key_count-2]==0x70&&ui::hud_toggle_key(0x70)&&
          !ui::perspective_key(0x70)&&ui::world_one_shot(0x70),"F1 is a single world toggle outside movement and perspective");
    check(ui::chat_opener('T')&&ui::chat_opener(0xbf),"only actual openers initiate chat");
    for(unsigned key=0;key<256;++key)check(ui::chat_opener(key)==(key=='T'||key==0xbf),"explicit chat key allowlist");
    for(unsigned format=0;format<4;++format)for(unsigned screen=0;screen<4;++screen)
        check(ui::perspective_allowed(format,screen)==(format==2&&screen==0),"perspective requires WorldBlocks without inventory/chat");
    for(unsigned key:{0x46u,0x51u}){
        check(ui::world_one_shot(key)&&ui::item_key(key)&&!ui::chat_opener(key),"item actions are world-only pulses");
        for(auto kind:{ui::Kind::key_down,ui::Kind::key_up}){
            check(ui::valid_event({1000,kind,key},1000,ui::Profile::gameplay_chat),"valid hand action");
            check(!ui::valid_event({1000,kind,key},1251,ui::Profile::gameplay_chat),"reject expired hand action");
            check(!ui::valid_event({1000,kind,key,0,0,1},1000,ui::Profile::gameplay_chat),"no hand count in key field");
        }
        unsigned count=0;
        for(std::size_t i=0;i<ui::gameplay_ui_key_count;++i)if(ui::gameplay_capture_keys[i]==key)++count;
        check(count==1,"each item key appears once in the UI partition");
    }
    for(unsigned format=0;format<4;++format)for(bool ready:{false,true})
        for(bool alt:{false,true})for(bool both:{false,true})
            check(ui::item_allowed(format,ready,alt,both)==(format==2&&ready&&!alt&&!both),"block unsafe item actions");
    const auto perspective_bit=1u<<(ui::gameplay_ui_key_count-1);
    check((perspective_bit>>ui::gameplay_ui_key_count)==0,"F5 never becomes movement");
    for(std::size_t i=0;i<ui::flight_movement_keys.size();++i){
        check(ui::gameplay_capture_keys[ui::gameplay_ui_key_count+i]==ui::flight_movement_keys[i],"all movement controls retain their order");
        check(((perspective_bit|(1u<<(ui::gameplay_ui_key_count+i)))>>ui::gameplay_ui_key_count)==(1u<<i),"F5 chord preserves movement bit");
    }
}
void unicode(){
    std::vector<std::uint32_t> out;
    const std::array<std::uint16_t,9> input{'A',0xd83d,0xde00,0xd800,'B',0xdc00,0x7f,0x1f,0xe9};
    check(ui::chat_utf16(input,[&](auto scalar){out.push_back(scalar);return true;}),"UTF16 conversion succeeds");
    check(out==std::vector<std::uint32_t>{'A',0x1f600,'B',0xe9},"UTF16 scalar decoding filters controls and isolated surrogates");
    check(!ui::chat_utf16(input,[](auto){return false;}),"bounded sink failure propagates");
}
void released_taps(){
    ui::ReleasedTapGate gate;ui::ChatKeyboard keyboard;ui::ChatKeyState down{},released{};
    check(!gate.update(true,down,released).ui['T'],"first sample only establishes baseline");
    for(unsigned key:{static_cast<unsigned>('T'),0xbfu,0x70u,0x74u,0x46u,0x51u,static_cast<unsigned>('2'),static_cast<unsigned>('A'),8u,13u,27u}){
        released={};gate.update(true,down,released);released[key]=1;
        auto taps=gate.update(true,down,released).ui;
        check(taps[key]!=0,"fresh release between up samples recovers one short tap");
        check(!gate.update(true,down,released).ui[key],"same release observation cannot replay");
        keyboard.update(true,down,1000);
        const auto event=keyboard.update(true,down,1001,taps);
        check(event.down[key]&&event.pulse[key]&&!event.up[key],"tap is explicit one-shot down requiring immediate paired edit up");
        check(!keyboard.update(true,down,2000).down[key],"tap arms no held repeat");
        check(!keyboard.update(false,down,2001).up[key],"paired pulse leaves no editor release debt");
    }
    released={};gate.update(true,down,released);down['A']=0x80;
    check(!gate.update(true,down,released).ui['A'],"ordinary held edge is not a tap");
    down['A']=0;released['A']=1;
    check(!gate.update(true,down,released).ui['A'],"normal held release cannot duplicate a character");
    released={};gate.update(true,down,released);released['A']=1;
    check(!gate.update(false,down,released).ui['A'],"transition consumes short tap without dispatch");
    check(!gate.update(true,down,released).ui['A'],"transition tap cannot replay after reopening");
    released={};gate.update(true,down,released);released['A']=1;
    check(gate.update(true,down,released).ui['A']!=0,"later distinct tap works after recovery");
    for(unsigned modifier:{0x10u,0x11u,0x12u,0xa0u,0xa1u,0xa2u,0xa3u,0xa4u,0xa5u}){
        down={};released={};gate.update(true,down,released);gate.update(true,down,released);
        released[modifier]=released['V']=1;
        check(!gate.update(true,down,released).ui['V'],"vanished modifier chord cannot become a plain text tap");
        released={};released['V']=1;
        check(!gate.update(true,down,released).ui['V'],"modifier uncertainty requires a new clean observation");
    }
    for(unsigned key:{0x46u,0x51u}){
        ui::ReleasedTapGate items;down={};released={};
        items.update(true,down,released,true,false);
        down[0x11]=1;released[key]=1;
        check(!items.update(true,down,released,true,false).ui[key],"ambiguous Ctrl chord cannot drop or swap");
        released={};items.update(true,down,released,true,false);
        released[key]=1;
        check(items.update(true,down,released,true,false).ui[key],"steady modifier key pulse in world");
        check(!items.update(true,down,released,true,false).ui[key],"item pulse cannot repeat");
    }
    down={};released={};gate.update(true,down,released);gate.update(true,down,released);
    down['W']=0x80;gate.update(false,down,released);down['W']=0;released['W']=1;
    check(!gate.update(true,down,released).ui['W'],"held release across disabled interval never becomes a pulse");
}
void world_keys(){
    struct Probe {
        ui::ChatKeyState down{},up{};
        unsigned reads=0;
        bool is_key_down(unsigned key){++reads;return down[key]!=0;}
        bool is_key_released(unsigned key){++reads;return up[key]!=0;}
    };
    Probe source;
    const ui::GameplayKeySample unfocused(source,false,true);
    check(!source.reads&&!unfocused.held&&!unfocused.complete,"background cannot read gameplay keys");
    const ui::GameplayKeySample idle(source,true,false);
    check(source.reads==64&&!idle.complete,"normal world uses only 32 key pairs");
    for(unsigned key=0;key<256;++key)for(unsigned variant=0;variant<2;++variant){
        source={};
        (variant?source.up:source.down)[key]=1;
        const ui::GameplayKeySample world(source,true,false);
        const bool opener=key=='T'||key=='E'||key==0xbf;
        check(world.complete==opener&&source.reads==(opener?512u:64u),"observe opener on either edge without double sampling");
        source.reads=0;
        const ui::GameplayKeySample full(source,true,true);
        check(full.complete&&source.reads==512&&world.held==full.held,"compact and full masks match");
        for(unsigned observed=0;observed<256;++observed)if(ui::world_key_mask[observed]||opener)
            check(world.down[observed]==full.down[observed]&&world.released[observed]==full.released[observed],
                  "the compact read preserves all needed edges");
    }
    // Held unrelated letters must never be synthesized as new key presses,
    // including when a text screen appears without a chat opener.
    ui::ChatKeyboard editor;ui::ChatKeyState keys{};
    editor.update(false,keys,1000,{},false);
    keys['Q']=0x80;
    check(!editor.update(true,keys,1001).down['Q']&&!editor.update(true,keys,1002).down['Q'],
          "unexpected editor entry takes baseline");
    keys['Q']=0;editor.update(true,keys,1003);
    keys['Q']=0x80;check(editor.update(true,keys,1004).down['Q'],"release rearms editor");
    keys={};keys[8]=0x80;editor.update(true,keys,1005);editor.forwarded_edit(8);
    check(editor.update(false,{},1006,{},false).up[8]&&!editor.update(false,{},1007,{},false).up[8],
          "compact mode drains editor exactly once");
    source={};source.down['Q']=1;source.down['T']=1;source.down[0xa1]=1;source.down[0xa2]=1;
    const ui::GameplayKeySample opener(source,true,false);
    check(opener.complete&&opener.down['Q']&&opener.down[0x10]&&opener.down[0x11]&&
          (opener.held>>ui::gameplay_ui_key_count)==96,"baseline preserves letters and side modifiers");
    editor.update(false,opener.down,1100,{},opener.complete);
    source.down={};source.down['Q']=1;source.down['B']=1;
    const ui::GameplayKeySample typing(source,true,true);
    const auto edges=editor.update(true,typing.down,1101,{},typing.complete);
    check(!edges.down['Q']&&edges.down['B'],"only a fresh letter types after the opener");
}
void automatic_start(){
    namespace s=minecome::selective;
    // The first two captured neutral observations must be consecutive. Press
    // every key and mouse combination during each half of the handoff.
    for(unsigned key=0;key<ui::gameplay_capture_keys.size();++key)for(unsigned buttons=0;buttons<8;++buttons){
        ui::MovementGate movement{127u,true};ui::GameplayWorldButtons world{ui::Profile::gameplay_chat};
        auto ready=[&](bool valid,unsigned keys=0,unsigned mouse=0){
            return ui::prime_gameplay_controls(movement,world,valid,keys,mouse,1000);
        };
        check(!ready(true,1u<<key,buttons)&&!ready(true),"held input blocks first sample");
        check(!ready(true,1u<<key,buttons)&&!ready(true),"early press resets both gates");
        check(!ready(false)&&!ready(true),"pending lease resets both gates");
        check(!ready(true,0,1)&&!ready(true),"mouse release needs new neutral observations");
        check(!movement.held()&&!world.held()&&!movement.armed()&&!world.active(),"no stale movement or click");
        check(ready(true)&&movement.armed()&&world.active(),"guest can now be told that controls are ready");
        const auto first=movement.update(true,1,16);
        const auto click=world.update(true,1,1010);
        check(first.down==1&&first.pulse==16&&click.count==1&&click.events[0].kind==ui::Kind::world_button_down,
              "first W, jump and click work on first post-activation frame");
        check(!movement.update(true,1).down&&!world.update(true,1,1020).count,"holds are not repeated");
        check(movement.update(false,1).up==1&&world.update(false,1,1030).count==1,"ownership loss drains both");
    }
    // A saved death screen must be clickable before the first world frame.
    // Every mismatched or unobserved interval restarts neutral settling.
    {
        ui::GameplayStartup startup;
        ui::MovementGate motion{127u,true};ui::GameplayWorldButtons clicks{ui::Profile::gameplay_chat};
        auto pointer=[&](bool captured=true,unsigned ack=1,unsigned pixels=1,bool key=false,unsigned buttons=0,int wheel=0){
            check(!ui::prime_gameplay_controls(motion,clicks,false,key,buttons,1000),"UI cannot pre-arm world controls");
            return startup.pointer_ready(captured,ack,pixels,key,buttons,wheel);
        };
        check(!pointer()&&!pointer(false)&&!pointer(),"pending capture requires resettling");
        check(!pointer(true,1,0)&&!pointer()&&!pointer(true,0,1)&&!pointer(),"stale UI or world pixels reset startup");
        check(!pointer(true,2,1)&&!pointer()&&!pointer(true,0,0)&&!pointer(),"neither chat nor world can arm pointer");
        check(!pointer(true,1,1,true)&&!pointer()&&!pointer(true,1,1,false,1)&&!pointer(),"held key or click blocks startup");
        check(!pointer(true,1,1,false,0,-1)&&!pointer()&&pointer(),"wheel must settle before UI admission");
        check(!motion.armed()&&!clicks.active(),"pointer admission leaves both world gates disarmed");
        check(!motion.update(true,1).down&&!clicks.update(true,1,1001).count,"held click and step cannot leak from death UI");
        check(!ui::prime_gameplay_controls(motion,clicks,true,0,0,1002)&&
               ui::prime_gameplay_controls(motion,clicks,true,0,0,1003),"fresh world requires separate neutral samples");
    }
    s::ModeGate mode;
    ui::MovementGate movement{127u,true};ui::GameplayWorldButtons world{ui::Profile::gameplay_chat};
    for(unsigned i=0;i<5;++i){
        const auto next=mode.update(i>0,false,0,0,false,0,i>=3);
        const bool ready=ui::prime_gameplay_controls(movement,world,i>=3&&next==s::Mode::buttons,0,0,1100+i);
        check(ready==(i==4),"pending buttons lease cannot publish premature activation");
    }
}
void ownership(){
    ui::GameplayStartup startup;
    ui::KeyboardGate session(true);
    auto frame=[&](bool eligible,unsigned keys,bool f8,std::uint64_t generation,std::uint64_t now){
        bool ready=session.consumed()?eligible:startup.ready(eligible&&!keys&&!f8,generation,now);
        return session.update(ready,f8,keys,now);
    };
    using Step=ui::KeyboardGate::Step;
    check(frame(false,0,false,17,900)==Step::idle,"background waits");
    check(frame(true,0,false,18,1000)==Step::idle&&frame(false,0,false,20,1016)==Step::idle,
          "observed 16ms device reset must not consume the session");
    for(unsigned i=0;i<=3;++i)check(frame(true,0,false,20,1100+50*i)==Step::idle,"short interval");
    check(frame(true,0,false,21,1300)==Step::idle,"changed generation resets neutral dwell");
    for(unsigned i=1;i<=3;++i)check(frame(true,0,false,21,1300+50*i)==Step::idle,"new device settling");
    check(frame(true,1,false,21,1500)==Step::idle&&frame(true,0,true,21,1550)==Step::idle,"controls reset startup");
    for(unsigned i=0;i<=3;++i)check(frame(true,0,false,21,1600+50*i)==Step::idle,"neutral after controls");
    check(frame(true,0,false,21,1900)==Step::idle,"a frame stall cannot satisfy startup");
    check(frame(true,0,false,21,1899)==Step::idle,"clock regression resets startup");
    check(frame(true,0,false,21,1999)==Step::idle&&frame(true,0,false,21,2099)==Step::starting,"stable focus starts automatically");
    check(frame(false,0,false,22,2115)==Step::closed&&frame(true,0,false,22,2200)==Step::closed,
          "ownership loss after activation still closes immediately and permanently");
    ui::MovementGate movement;ui::GameplayWorldButtons world{ui::Profile::gameplay_chat};
    movement.update(true,0);movement.update(true,0);world.update(true,0,1000);world.update(true,0,1001);
    check(movement.update(true,1).down==1,"world movement begins");
    check(world.update(true,1,1002).count==1,"world action begins");
    check(movement.update(false,1).up==1,"chat transition releases movement");
    const auto release=world.update(false,1,1003);
    check(release.count==1&&release.events[0].kind==ui::Kind::world_button_up,"chat transition releases mining");
    check(movement.update(true,1).down==0&&world.update(true,1,1004).count==0,"held controls cannot leak out of chat");
    minecome::selective::ModeGate mode;
    check(mode.update(true,false,2,1,false,0,true)==minecome::selective::Mode::full,"chat requires full mouse capture");
    check(mode.update(true,true,0,1,false,0,true)==minecome::selective::Mode::full,"closing chat retains full capture until pixels agree");
    for(unsigned ack=0;ack<4;++ack)for(unsigned uploaded=0;uploaded<3;++uploaded){
        check(ui::screen_transition_complete(ui::return_from_text,ack,uploaded)==(ack<2&&ack==uploaded),
              "Enter ends text entry only on confirmed world or inventory pixels");
        check(ui::screen_transition_complete(ui::escape_from_text,ack,uploaded)==(ack<=2&&uploaded==(ack?1u:0u)),
              "Escape can dismiss suggestions while keeping the acknowledged chat screen");
        check(ui::screen_transition_complete(2,ack,uploaded)==((ack==2||ack==1)&&uploaded==1),
              "chat opener yields only to confirmed text or a server-opened screen");
        check(ui::screen_transition_complete(0,ack,uploaded)==(ack==0&&uploaded==0),"inventory exit still requires actual world pixels");
        check(ui::screen_transition_complete(ui::inventory_toggle,ack,uploaded)==(ack<=2&&uploaded==(ack?1u:0u)),
              "toggle overlapping field activation or server closure follows the acknowledged pixels");
    }
    for(bool delayed:{false,true}){
        ui::ChatKeyboard editor;ui::ChatKeyState down{};
        down[27]=0x80;
        check(editor.update(true,down,1000).down[27],"first Escape reaches the open suggestions");
        editor.forwarded_edit(27);
        check(ui::text_owns_controls(0,true,ui::escape_from_text),"waiting for Escape ACK suppresses world controls");
        if(delayed)check(editor.update(false,down,1001).up[27],"pending handoff releases Escape once");
        check(ui::text_owns_controls(2,false,ui::escape_from_text),"remaining in chat keeps controls in the editor");
        auto held=editor.update(true,down,1500);
        check(!held.down[27]&&!held.up[27],"holding Escape cannot dismiss chat after closing suggestions");
        down={};
        check(editor.update(true,down,1501).up[27]==!delayed,"exactly one release on either ACK schedule");
        down['W']=0x80;
        check(editor.update(true,down,1502).down['W'],"typing resumes after the popup closes");
        down={};ui::ChatKeyState pulse{};pulse[27]=1;
        const auto again=editor.update(true,down,1503,pulse);
        check(again.down[27]&&again.pulse[27]&&!again.up[27],"fresh second Escape can close chat");
        check(!editor.update(false,down,1504).up[27],"immediately paired Escape pulse has no late release");
        check(!ui::text_owns_controls(0,false,ui::escape_from_text),"confirmed chat closure relinquishes keys");
    }
    std::uint32_t held=(1u<<0)|(1u<<9);
    std::vector<unsigned> ups;
    auto forward=[&](unsigned key){ups.push_back(key);return true;};
    check(ui::release_ui_keys(held,forward)&&!held&&ups==std::vector<unsigned>{'1','E'},"name click releases held keys");
    check(ui::release_ui_keys(held,forward)&&ups.size()==2,"no repeated releases during text entry");
    held=3;
    check(!ui::release_ui_keys(held,[](unsigned key){return key=='1';})&&held==2,"mailbox failure leaves unsent edge held");
    ui::PointerForwarder pointer;
    ui::PointerPoint p{.6f,.4f,true,true};
    pointer.update(true,true,0,p,0,1010);pointer.update(true,true,0,p,0,1011);
    auto take=pointer.update(true,true,1,p,0,1012);
    check(take.count==1&&take.events[0].kind==ui::Kind::button_down,"take result starts in UI");
    ui::PointerBatch autoClose;pointer.close(1013,autoClose);
    check(autoClose.count==1&&autoClose.events[0].kind==ui::Kind::button_up&&pointer.held()==0,
          "server close balances the held inventory click");
    pointer.close(1014,autoClose);
    check(autoClose.count==1,"no repeated release on a later world frame");
    check(!world.update(true,1,1015).count&&!world.update(true,0,1016).count&&!world.update(true,0,1017).count,
          "held anvil output cannot turn into a mining action");
    check(world.update(true,1,1018).count==1,"fresh world press resumes after neutral");
}
void flight_movement(){
    for(std::uint32_t mask=1;mask<128;++mask){
        ui::MovementGate gate{127u};
        check(!gate.update(true,mask).down&&!gate.armed(),"flight keys already held cannot acquire ownership");
        gate.update(true,0);gate.update(true,0);
        auto press=gate.update(true,mask);
        check(press.down==mask&&!press.up&&!press.pulse,"all flight chord combinations forward once");
        auto still=gate.update(true,mask);check(!still.down&&!still.up&&!still.pulse,"flight hold never fabricates repeats");
        auto lost=gate.update(false,mask,16);check(lost.up==mask&&!lost.down&&!lost.pulse,"UI or lease loss releases modifiers and drops jump pulse");
        check(!gate.update(true,mask).down&&!gate.armed(),"flight held across UI must release before reuse");
        gate.update(true,0);gate.update(true,0);
        check(gate.update(true,mask).down==mask,"flight controls resume after neutral");
    }
    {
        minecome::selective::ObservationRecovery recovery;
        ui::MovementGate gate{127u,true};
        const unsigned held=65u; // Ctrl + W
        const unsigned packed=held<<ui::gameplay_ui_key_count;
        gate.update(true,0);gate.update(true,0);
        check(gate.update(true,held).down==held,"initial sprint");
        recovery.defer();
        check(gate.update(false,held).up==held&&!gate.update(false,held).up,"one balancing release after busy observation");
        check(!recovery.update(ui::recovery_ui_keys(packed|1u),0,0)&&
              !recovery.update(ui::recovery_ui_keys(packed),1,0)&&
              !recovery.update(ui::recovery_ui_keys(packed),0,1),"UI, buttons and wheel still require neutral");
        check(!recovery.update(ui::recovery_ui_keys(packed),0,0)&&
               recovery.update(ui::recovery_ui_keys(packed),0,0),"stale sprint cannot deadlock observation recovery");
        gate.update(true,held);gate.update(true,held);
        check(gate.update(true,held|2u).down==2u,"fresh strafe works while existing sprint stays suppressed");
    }
    for(unsigned stuck=1;stuck<127;++stuck) {
        ui::MovementGate gate{127u,true};
        gate.update(true,0);gate.update(true,0);
        check(gate.update(true,stuck).down==stuck,"first world acquired");
        check(gate.update(false,stuck).up==stuck,"menu releases each previously held key");
        gate.update(true,stuck);gate.update(true,stuck);
        check(gate.update(true,127u).down==(127u&~stuck),"new movement works independently of held keys");
        check(gate.update(true,stuck).up==(127u&~stuck),"only the newly owned keys release");
        check(gate.update(true,stuck,stuck).pulse==0,"a key held across a menu cannot pulse");
        gate.update(true,0);gate.update(true,0);
        check(gate.update(true,stuck).down==stuck,"the other keys rearm after their own neutral frames");
    }
    for(unsigned modifiers=0;modifiers<4;++modifiers)for(unsigned mask=0;mask<32;++mask){
        ui::ReleasedTapGate taps;ui::ChatKeyState down{},released{};
        ui::MovementGate world{127u,true};
        world.update(true,0);world.update(true,0);
        const auto held=modifiers<<5;
        if(modifiers&1u)down[0x10]=down[0xa0]=0x80;
        if(modifiers&2u)down[0x11]=down[0xa3]=0x80;
        taps.update(true,down,released,true);
        world.update(true,held);
        for(unsigned i=0;i<5;++i)released[ui::flight_movement_keys[i]]=(mask>>i)&1u;
        released['T']=released['1']=released[27]=1;
        const auto recovered=taps.update(true,down,released,true);
        check(recovered.movement==mask,"steady sprint or sneak preserves only WASD and Space pulses");
        if(modifiers)check(recovered.ui==ui::ChatKeyState{},"modified movement cannot become text or a UI action");
        const auto edge=world.update(true,held,recovered.movement);
        check(edge.pulse==mask&&!edge.down&&!edge.up&&world.held()==held,"tap never changes the held sprint/sneak chord");
        check(!taps.update(true,down,released,true).movement,"same release cannot replay modified movement");
    }
    for(unsigned modifier:{0x10u,0x11u,0xa0u,0xa1u,0xa2u,0xa3u,0x12u,0xa4u,0xa5u}){
        ui::ReleasedTapGate taps;ui::ChatKeyState down{},released{};
        taps.update(true,down,released,true);
        down[modifier]=0x80;released[0x20]=1;
        check(!taps.update(true,down,released,true).movement,"modifier press makes a simultaneous jump ambiguous");
        released={};taps.update(true,down,released,true);released['W']=1;
        const bool alt=modifier==0x12||modifier==0xa4||modifier==0xa5;
        check(taps.update(true,down,released,true).movement==(alt?0u:1u),"Alt and AltGr never authorize movement taps");
        down={};released={};released[modifier]=released['D']=1;
        check(!taps.update(true,down,released,true).movement,"modifier release cannot invent a movement chord");
        released={};released['A']=1;
        check(!taps.update(true,down,released,true).movement,"previous modifier release still needs a clean sample");
    }
    {
        ui::ReleasedTapGate taps;ui::ChatKeyState down{},released{};down[0x11]=0x80;
        taps.update(true,down,released,true);released[0x20]=1;
        check(!taps.update(true,down,released,false).movement,"screen entry consumes a sprint jump");
        released={};taps.update(true,down,released,false);released['W']=1;
        check(!taps.update(true,down,released,true).movement,"screen exit needs a world baseline");
        released={};taps.update(false,down,released,true);released['D']=1;
        check(!taps.update(true,down,released,true).movement,"capture recovery needs a fresh baseline");
        released={};down['W']=0x80;taps.update(true,down,released,true);
        down['W']=0;released['W']=1;
        check(!taps.update(true,down,released,true).movement,"an ordinary sprint release is not a tap");
    }
    ui::MovementGate pulse{127u};
    check(!pulse.update(true,0,16).pulse&&!pulse.armed(),"jump pulse suppressed before ownership");
    pulse.update(true,0);
    auto first=pulse.update(true,0,16);
    check(first.pulse==16&&!first.down&&!first.up&&!pulse.held(),"short jump yields one balanced pulse without held debt");
    check(!pulse.update(true,0).pulse,"jump pulse does not repeat in next sample");
    check(pulse.update(true,0,16).pulse==16,"second distinct jump pulse reaches vanilla double tap queue");
    auto held=pulse.update(true,16,16);check(held.down==16&&!held.pulse,"held jump and release pulse cannot duplicate");
    auto release=pulse.update(true,0,16);check(release.up==16&&!release.pulse,"held release cannot become second jump tap");
    check(!pulse.update(false,0,16).pulse,"jump pulse cannot cross screen transition");
    check(!pulse.update(true,0,16).pulse,"jump pulse cannot replay while ownership rearms");
    ui::MovementGate legacy;legacy.update(true,0);legacy.update(true,0);
    check(!legacy.update(true,96).down&&!legacy.held(),"legacy gate still masks flight modifiers");
}
}
int main(){try{contract();keyboard();perspective_controls();unicode();released_taps();world_keys();automatic_start();ownership();flight_movement();std::cout<<"HUD_GAMEPLAY_CHAT_TESTS checks="<<checks<<" PASS\n";return 0;}catch(const std::exception&e){std::cerr<<e.what()<<'\n';return 1;}}
