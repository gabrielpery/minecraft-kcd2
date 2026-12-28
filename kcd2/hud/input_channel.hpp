#pragma once
#include "input_contract.hpp"
#include "stream_channel.hpp"

namespace minecome::hud::input {
// The render thread can publish view axes before it samples the keys.
// If the worker already drained that wake, queued input needs one of its own.
// Compare producer counts (not the worker's read index); never wait or map here.
inline void wake_after_input(HANDLE ready,std::uint64_t before,std::uint64_t after) noexcept {
    if(ready&&before!=after)SetEvent(ready);
}

struct Status {
    Ack ack;
    std::uint64_t sequence=0,observed=0;
    std::uint32_t state=0;
    bool live=false;
    std::uint64_t max_prearm_ack_age_ms=0,prearm_stale_observations=0,prearm_recoveries=0;
    std::uint64_t rejected_at_utc_ms=0,rejected_ack_utc_ms=0;
    std::uint32_t rejected_host_state=0;
};
// All methods called by one worker. The host header and guest acknowledgement
// bytes have separate owners and are preserved under the common mutex.
class Writer {
public:
    ~Writer();
    bool create(const Identity &identity,Profile profile=Profile::ui);
    bool poll();
    bool arm();
    void orientation(const Orientation &v) noexcept { orientation_=v; }
    bool append(std::span<const Event> events);
    // An armed worker can drain its local mailbox before taking the
    // shared mutex. transact validates the current guest ACK, lease,
    // capacity and every edge before committing axes and keys together.
    // An empty batch is the normal heartbeat. Retain the batch on timeout.
    bool publish_armed(std::span<const Event> events) {
        if(status_.state!=1||!status_.live)return false;
        return transact(events);
    }
    void finish(std::string_view reason="closed");
    const Status &status() const { return status_; }
    const std::string &reason() const { return reason_; }
    bool ready() const;
private:
    bool transact(std::span<const Event> events,bool closing=false);
    void dispose();
    Identity identity_;
    Orientation orientation_;
    Profile profile_=Profile::ui;
    stream::Handle mapping_,mutex_,producer_,ready_;
    std::uint8_t *mapped_=nullptr;
    std::array<std::uint8_t,128> owned_{};
    Status status_;
    bool consumed_=false;
    bool prearm_was_old_=false;
    std::uint64_t begun_=0,deadline_=0;
    std::string reason_;
};
} // namespace minecome::hud::input
