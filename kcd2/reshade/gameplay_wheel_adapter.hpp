// SPDX-License-Identifier: GPL-3.0-or-later
// Only included in the pinned dinput8.cpp after the selective capture adapter.
// ReShade 18deaa52, input_windows.cpp: WM_INPUT ignores mouse packets when
// legacy input is enabled. Both remaining paths feed exactly one accumulator.
#pragma once
#include "gameplay_wheel.hpp"

short MineComeWheelSteps(HWND window,short units) {
    namespace a=minecome::selective::adapter;
    namespace m=minecome::selective;
    static_assert(WHEEL_DELTA==m::WheelSteps::detent);
    static m::WheelSteps steps;
    // Window messages can run inside ReShade's own input mutex. Never wait
    // for DirectInput, and preserve its existing whole-notch fallback.
    if(!TryAcquireSRWLockExclusive(&a::mutex))return static_cast<short>(units/WHEEL_DELTA);
    const auto key=reinterpret_cast<std::uintptr_t>(window);
    const auto now=GetTickCount64();
    m::Snapshot owner{};
    if(a::policy.window()==key&&!a::revoke_pending.load()&&a::owned_window(key,true))
        owner=a::policy.snapshot(key,now,true);
    const auto result=steps.consume(units,owner,now);
    ReleaseSRWLockExclusive(&a::mutex);
    return result;
}
