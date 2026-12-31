#pragma once
// XGetXCBConnection resolved from the guest's libX11-xcb at load time, like the xcb calls beside it.
#include <xcb/xcb.h>
#include <X11/Xlib.h>
#include <dlfcn.h>
#include <mutex>

namespace displayx_xcb {
typedef xcb_connection_t *(*get_connection_fn)(Display *);
inline get_connection_fn get_connection = nullptr;
inline void ensure_xlib() {
    static std::once_flag once;
    std::call_once(once, [] {
        const char *names[] = {"libX11-xcb.so.6", "libX11-xcb.so", "libX11.so.6", "libX11.so"};
        for (const char *name : names) {
            void *handle = dlopen(name, RTLD_NOW | RTLD_GLOBAL);
            if (!handle) continue;
            get_connection = reinterpret_cast<get_connection_fn>(dlsym(handle, "XGetXCBConnection"));
            if (get_connection) break;
        }
    });
}
} // namespace displayx_xcb

static inline xcb_connection_t *XGetXCBConnection(Display *display) {
    displayx_xcb::ensure_xlib();
    return displayx_xcb::get_connection ? displayx_xcb::get_connection(display) : nullptr;
}
