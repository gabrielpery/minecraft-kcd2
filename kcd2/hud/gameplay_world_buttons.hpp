#pragma once
#include "mouse_forwarding.hpp"

namespace minecome::hud::input {
// Held world actions use the ordinary bounded input mailbox, never the old
// sixteen-click diagnostic log. Two neutral captured frames precede each entry.
class GameplayWorldButtons {
public:
    explicit GameplayWorldButtons(Profile profile=Profile::gameplay_blocks) noexcept : count_(world_button_count(profile)) {}
    // ReShade 18deaa52 source/runtime_api.cpp:28-30, input.cpp:78-82 and
    // input.hpp:20-22 skip VK_CANCEL. The runtime order is left, right, middle
    // despite the swapped right/middle labels in include/reshade_api.hpp:131.
    template<class Runtime> unsigned sample(Runtime &runtime) const noexcept {
        unsigned buttons=0;
        for(unsigned b=0;b<count_;++b)if(runtime.is_mouse_button_down(b))buttons|=1u<<b;
        return buttons;
    }
    PointerBatch update(bool ready,unsigned buttons,std::uint64_t utc) noexcept {
        PointerBatch batch;
        if(!ready||(buttons>>count_)){close(utc,batch);return batch;}
        if(!active_){
            if(buttons){neutral_=0;return batch;}
            if(++neutral_<2)return batch;
            active_=true;
        }
        const auto changed=held_^buttons;
        for(unsigned b=0;b<count_;++b)if(changed&(1u<<b))
            batch.add({utc,buttons&(1u<<b)?Kind::world_button_down:Kind::world_button_up,b,0,0,0});
        held_=buttons;return batch;
    }
    void close(std::uint64_t utc,PointerBatch &batch) noexcept {
        for(unsigned b=0;b<count_;++b)if(held_&(1u<<b))batch.add({utc,Kind::world_button_up,b,0,0,0});
        held_=neutral_=0;active_=false;
    }
    unsigned held()const noexcept{return held_;}
    bool active()const noexcept{return active_;}
private:
    unsigned count_;
    unsigned held_=0,neutral_=0;bool active_=false;
};
}
