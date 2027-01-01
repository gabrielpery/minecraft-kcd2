// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "input_contract.hpp"
#include "input_diagnostics.hpp"
#include "selective_forwarding.hpp"

namespace minecome::hud::input {
// A missing/foreign window, runtime replacement or expired transport is
// terminal. Only absence from the same owned HWND is a background pause.
inline bool background_window(const WindowSnapshot &w) noexcept {
    constexpr auto identity=static_cast<unsigned>(WindowCheck::runtime_handle)
        |static_cast<unsigned>(WindowCheck::valid_handle)|static_cast<unsigned>(WindowCheck::owned_process);
    constexpr auto background=static_cast<unsigned>(WindowCheck::not_minimized)
        |static_cast<unsigned>(WindowCheck::visible)|static_cast<unsigned>(WindowCheck::foreground);
    return (w.checked&identity)==identity&&(w.failed&identity)==0&&(w.failed&background)!=0;
}

// An expired device lease has already stopped suppressing input. Never renew
// it, or infer that a missing device means a slow frame. The pinned adapter
// (selective_capture_adapter.hpp:163-174, selective_capture_policy.hpp:31-32,
// 62-69) retains the old token and advances exactly one generation on expiry.
// The keyboard's expired token is cleared by gameplay_keyboard_policy.hpp:11.
// Both failures must be isolated from window, transport and composition faults.
inline bool expired_controls(std::uint32_t failures,const selective::ForwardingLease &lease,
        selective::Result query,const selective::Snapshot &s,std::uint64_t token,
        std::uint64_t last_render,std::uint64_t now) noexcept {
    constexpr auto devices=1024u|2048u;
    return failures==devices&&query==selective::Result::ok&&lease.owned()&&!lease.pending()&&
        token&&s.token==token&&s.generation&&s.generation==lease.generation()+1&&
        s.reason==static_cast<unsigned>(selective::Reason::lease_expired)&&
        (s.flags==selective::draining||s.flags==selective::eligible)&&
        s.mode==selective::Mode::none&&!s.lease_remaining_ms&&
        s.device_count&&s.device_count==s.eligible_devices&&
        last_render&&now>=last_render&&now-last_render>=selective::max_lease_ms&&
        now-last_render<=fresh_ms&&now>=lease.deadline();
}

// ReShade 6.8.0, source/input.cpp is_key_down / is_key_released and
// source/runtime_api.cpp. Press + release between render callbacks leaves
// only the 0x08 release bit. Accept it once, after an observed, owned,
// neutral sample. The ordinary down edge is still handled by KeyboardGate.
class GameplayStopTap {
public:
    bool update(bool owned,bool down,bool released) noexcept {
        const bool tap=neutral_&&owned&&!down&&released;
        neutral_=owned&&!down&&!released;
        return tap;
    }
private:
    bool neutral_=false;
};

// A handoff starts on R or I *release*, never while the native game could
// inherit a held key. A clean baseline also admits a single sub-frame tap.
class GameplayDialogueTap {
public:
    // The normal world sample excludes printable keys. Only check the
    // remaining chords on a potential handoff, never every render frame.
    template<class Source> bool sample(Source &source,bool eligible,unsigned trigger='R') noexcept {
        if(!eligible)return update(false,false,false);
        const bool down=source.is_key_down(trigger),released=source.is_key_released(trigger);
        if(released&&armed_){
            for(unsigned key=1;key<256;++key)if(key!=trigger&&(source.is_key_down(key)||source.is_key_released(key)))
                return update(false,false,false);
            std::uint32_t x=0,y=0;std::int16_t wheel=0;
            source.get_mouse_cursor_position(&x,&y,&wheel);
            if(wheel)return update(false,false,false);
        }
        return update(true,down,released);
    }
    bool update(bool eligible,bool down,bool released) noexcept {
        const bool tap=armed_&&eligible&&!down&&released;
        if(!eligible||released)armed_=false;
        else if(!down)armed_=true;
        return tap;
    }
private:
    bool armed_=false;
};

// The worker owns the named handles and all phase changes. Render publishes
// only tickets. A late callback cannot grant a second conversation permission
// to interact or replay a key from before a hold or Play session restart.
class GameplayDialogue {
public:
    enum Phase : std::uint64_t { disabled,play,held,returning };
    using Ticket=std::uint64_t;
    static constexpr Phase phase(Ticket value) noexcept {return static_cast<Phase>(value&3);}
    Ticket snapshot() const noexcept {return state_.load(std::memory_order_acquire);}
    void open() noexcept {advance(play);}
    void close() noexcept {advance(disabled);}
    void hold(bool requested) noexcept {
        const auto p=phase(snapshot());
        if(p==disabled)return;
        if(requested&&p!=held)advance(held);
        if(!requested&&p==held)advance(returning);
    }
    void resumed() noexcept {if(phase(snapshot())==returning)advance(play);}
    enum Request : unsigned { no_request, talk, inventory };
    // Keep the action and its generation in one publication. State uses the
    // low bits for phase. The request latch uses those bits for the action.
    void ask(Ticket t,Request action=talk) noexcept {
        if(phase(t)==play&&t==snapshot()&&(action==talk||action==inventory))
            asked_.store((t&~Ticket{3})|action,std::memory_order_release);
    }
    Request take_request() noexcept {
        const auto t=asked_.exchange(0,std::memory_order_acq_rel);
        if(!t||((t&~Ticket{3})|play)!=snapshot())return no_request;
        return static_cast<Request>(t&3);
    }
    void detached(Ticket t) noexcept {if(phase(t)==held)detached_.store(t,std::memory_order_release);}
    bool ready(bool acknowledged) const noexcept {
        const auto t=snapshot();
        return acknowledged&&phase(t)==held&&detached_.load(std::memory_order_acquire)==t;
    }
private:
    void advance(Phase p) noexcept {state_.store((snapshot()&~Ticket{3})+4+p,std::memory_order_release);}
    std::atomic<Ticket> state_{disabled},asked_{0},detached_{0};
};

// Render and transport can both observe a loss. Only the transport thread
// writes the ring, even when the minimized renderer stops running. Never
// reset the ring, clock, ACK cursor or session deadline across Alt-Tab.
class GameplayFocus {
public:
    enum Phase : std::uint64_t { active, lost, reacquiring, ready };
    using Ticket=std::uint64_t;
    static constexpr Phase phase(Ticket value) noexcept {return static_cast<Phase>(value&3);}
    static constexpr Ticket generation(Ticket value) noexcept {return value&~Ticket{3};}
    Ticket snapshot() const noexcept {return state_.load(std::memory_order_acquire);}
    // Called by the worker between streams, under the render lifetime lock.
    // A delayed resume from the retired ring must never match a new ticket.
    void reset_after_retirement() noexcept {
        pause_sequence_=foreground_since_=0;
        composed_.store(0,std::memory_order_release);
        resumed_.store(0,std::memory_order_release);
        state_.store(generation(snapshot())+4+active,std::memory_order_release);
    }
    bool interrupt() noexcept {
        Ticket old=snapshot();
        while(phase(old)!=lost)
            if(state_.compare_exchange_weak(old,generation(old)+4+lost,std::memory_order_acq_rel))return true;
        return false;
    }
    // Render thread only. A late callback cannot reuse a previous generation.
    bool request_resume(Ticket ticket) noexcept {
        return phase(ticket)==reacquiring&&state_.compare_exchange_strong(ticket,generation(ticket)+ready,std::memory_order_acq_rel);
    }
    void composed(std::uint64_t now) noexcept {composed_.store(now,std::memory_order_release);}
    std::uint64_t resume_sequence() const noexcept {return resumed_.load(std::memory_order_acquire);}

    // Worker only. Keep the short active lease. A foreground return has
    // a bounded interval to actually render again. Waiting for neutral
    // input does not refresh a lease, and a dead renderer cannot resume.
    bool render_ok(bool foreground,std::uint64_t now,std::uint64_t last) noexcept {
        if(!foreground){
            interrupt();foreground_since_=0;return true;
        }
        const auto p=phase(snapshot());
        if(p==active)return last&&now>=last&&now-last<=fresh_ms;
        // Approval belongs to the 100 ms keyboard and mouse leases that
        // produced it. A delayed worker must request a fresh handoff.
        if(p==ready&&(!last||now<last||now-last>100))interrupt();
        if(!foreground_since_)foreground_since_=now;
        const auto view=composed_.load(std::memory_order_acquire);
        const auto observed=view>foreground_since_?view:foreground_since_;
        return now<observed||now-observed<=3000;
    }
    enum class Action { forward,beat,pause,resume };
    struct Plan { Ticket ticket;Action action; };
    bool pause_acknowledged(std::uint64_t acknowledged) const noexcept {
        return phase(snapshot())==lost&&pause_sequence_&&acknowledged>=pause_sequence_;
    }
    Plan plan(bool foreground,std::uint64_t acknowledged) noexcept {
        if(!foreground)interrupt();
        auto t=snapshot();
        if(phase(t)==active)return {t,Action::forward};
        if(!pause_sequence_)return {t,Action::pause};
        if(foreground&&acknowledged>=pause_sequence_){
            if(phase(t)==lost){
                const auto next=generation(t)+reacquiring;
                state_.compare_exchange_strong(t,next,std::memory_order_acq_rel);
            }else if(phase(t)==ready)return {t,Action::resume};
        }
        return {t,Action::beat};
    }
    // A busy writer retains the decision for a retry. If a second loss
    // raced a committed resume, the next plan emits an ordered new pause.
    void committed(Plan plan,std::uint64_t sequence) noexcept {
        if(plan.action==Action::pause)pause_sequence_=sequence;
        if(plan.action!=Action::resume)return;
        pause_sequence_=0;foreground_since_=0;
        resumed_.store(sequence,std::memory_order_release);
        const auto next=generation(plan.ticket)+active;
        state_.compare_exchange_strong(plan.ticket,next,std::memory_order_acq_rel);
    }
private:
    std::atomic<Ticket> state_{active};
    std::atomic<std::uint64_t> composed_{0},resumed_{0};
    std::uint64_t pause_sequence_=0,foreground_since_=0;
};
} // namespace minecome::hud::input
