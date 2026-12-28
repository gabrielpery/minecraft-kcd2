# SPDX-License-Identifier: GPL-3.0-or-later
# The receipt pins the reviewed build. The loader must still verify the
# live DLL bytes before accessing private Generic Depth metadata.
function(minecome_verified_proxy profile output)
    string(JSON kind GET "${profile}" kind)
    string(JSON revision GET "${profile}" selective_revision)
    string(JSON upstream GET "${profile}" upstream_commit)
    string(JSON count LENGTH "${profile}" files)
    set(proxy "")
    math(EXPR last "${count}-1")
    foreach(index RANGE 0 ${last})
        string(JSON path GET "${profile}" files ${index} path)
        string(TOLOWER "${path}" path)
        if(path STREQUAL "dxgi.dll")
            if(DEFINED seen_proxy)
                message(FATAL_ERROR "Duplicate Play proxy")
            endif()
            set(seen_proxy TRUE)
            string(JSON proxy GET "${profile}" files ${index} sha256)
        endif()
    endforeach()
    if(NOT kind STREQUAL "minecome_gameplay_chat_hud_profile_v5" OR
       NOT revision STREQUAL "6" OR
       NOT upstream STREQUAL "18deaa52de0c425a78b329e9cb3c497281cd00ec" OR
       NOT proxy STREQUAL "f146df6e8c7e1c3eee082c1c97bcf54087a45d1959a175f8b6eb49d76aef9fff")
        message(FATAL_ERROR "Unreviewed Play proxy. Verify Generic Depth and selective input ownership before updating the profile.")
    endif()
    set(${output} "${proxy}" PARENT_SCOPE)
endfunction()
