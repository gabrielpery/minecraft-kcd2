// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once
#include "selective_capture_api.hpp"

namespace minecome::selective {
// A frame may contain less than WHEEL_DELTA. Preserve only the signed
// fraction, under the same mouse owner and capture generation. Never
// transfer an unfinished detent from an inventory to the hotbar.
class WheelSteps {
public:
    static constexpr int detent=120;
    short consume(short units,const Snapshot &owner,std::uint64_t now) noexcept {
        if((owner.flags&(active|draining))!=active||!owner.token||
           (owner.mode!=Mode::buttons&&owner.mode!=Mode::full)){
            remaining_=0;
            return static_cast<short>(units/detent);
        }
        if(owner.generation!=generation_||owner.token!=token_||owner.mode!=mode_||
           now<at_||now-at_>250)remaining_=0;
        generation_=owner.generation;
        token_=owner.token;
        mode_=owner.mode;
        at_=now;
        // A full click must still work immediately when changing direction.
        if((units>=detent&&remaining_<0)||(units<=-detent&&remaining_>0))remaining_=0;
        int value=remaining_+units;
        remaining_=value%detent;
        return static_cast<short>(value/detent);
    }
private:
    int remaining_=0;
    std::uint64_t generation_=0,token_=0,at_=0;
    Mode mode_=Mode::none;
};
}
