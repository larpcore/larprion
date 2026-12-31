#pragma once
// Minimal xcb surface for the DisplayX layer: the real reply layouts libxcb writes, with the six
// calls it makes resolved from the guest's own libxcb at load time instead of linked at build time.
#include <cstdint>
#include <cstddef>
#include <dlfcn.h>
#include <mutex>

typedef struct xcb_connection_t xcb_connection_t;
typedef uint32_t xcb_window_t;
typedef uint32_t xcb_drawable_t;
typedef uint32_t xcb_atom_t;
typedef uint32_t xcb_visualid_t;
typedef struct xcb_generic_error_t xcb_generic_error_t;

typedef struct xcb_intern_atom_cookie_t {
    unsigned int sequence;
} xcb_intern_atom_cookie_t;

typedef struct xcb_intern_atom_reply_t {
    uint8_t response_type;
    uint8_t pad0;
    uint16_t sequence;
    uint32_t length;
    xcb_atom_t atom;
} xcb_intern_atom_reply_t;

typedef struct xcb_get_geometry_cookie_t {
    unsigned int sequence;
} xcb_get_geometry_cookie_t;

typedef struct xcb_get_geometry_reply_t {
    uint8_t response_type;
    uint8_t depth;
    uint16_t sequence;
    uint32_t length;
    xcb_window_t root;
    int16_t x;
    int16_t y;
    uint16_t width;
    uint16_t height;
    uint16_t border_width;
    uint8_t pad0[2];
} xcb_get_geometry_reply_t;

#define XCB_PROP_MODE_REPLACE 0
#define XCB_ATOM_STRING 31

namespace displayx_xcb {
typedef void (*change_property_fn)(xcb_connection_t *, uint8_t, xcb_window_t, xcb_atom_t, xcb_atom_t, uint8_t, uint32_t, const void *);
typedef xcb_intern_atom_cookie_t (*intern_atom_fn)(xcb_connection_t *, uint8_t, uint16_t, const char *);
typedef xcb_intern_atom_reply_t *(*intern_atom_reply_fn)(xcb_connection_t *, xcb_intern_atom_cookie_t, xcb_generic_error_t **);
typedef xcb_get_geometry_cookie_t (*get_geometry_fn)(xcb_connection_t *, xcb_drawable_t);
typedef xcb_get_geometry_reply_t *(*get_geometry_reply_fn)(xcb_connection_t *, xcb_get_geometry_cookie_t, xcb_generic_error_t **);
typedef int (*flush_fn)(xcb_connection_t *);

inline change_property_fn change_property = nullptr;
inline intern_atom_fn intern_atom = nullptr;
inline intern_atom_reply_fn intern_atom_reply = nullptr;
inline get_geometry_fn get_geometry = nullptr;
inline get_geometry_reply_fn get_geometry_reply = nullptr;
inline flush_fn flush = nullptr;

inline void ensure() {
    static std::once_flag once;
    std::call_once(once, [] {
        void *handle = dlopen("libxcb.so.1", RTLD_NOW | RTLD_GLOBAL);
        if (!handle) handle = dlopen("libxcb.so", RTLD_NOW | RTLD_GLOBAL);
        if (!handle) return;
        change_property = reinterpret_cast<change_property_fn>(dlsym(handle, "xcb_change_property"));
        intern_atom = reinterpret_cast<intern_atom_fn>(dlsym(handle, "xcb_intern_atom"));
        intern_atom_reply = reinterpret_cast<intern_atom_reply_fn>(dlsym(handle, "xcb_intern_atom_reply"));
        get_geometry = reinterpret_cast<get_geometry_fn>(dlsym(handle, "xcb_get_geometry"));
        get_geometry_reply = reinterpret_cast<get_geometry_reply_fn>(dlsym(handle, "xcb_get_geometry_reply"));
        flush = reinterpret_cast<flush_fn>(dlsym(handle, "xcb_flush"));
    });
}
} // namespace displayx_xcb

static inline void xcb_change_property(xcb_connection_t *c, uint8_t mode, xcb_window_t window, xcb_atom_t property, xcb_atom_t type, uint8_t format, uint32_t data_len, const void *data) {
    displayx_xcb::ensure();
    if (displayx_xcb::change_property) displayx_xcb::change_property(c, mode, window, property, type, format, data_len, data);
}

static inline xcb_intern_atom_cookie_t xcb_intern_atom(xcb_connection_t *c, uint8_t only_if_exists, uint16_t name_len, const char *name) {
    displayx_xcb::ensure();
    xcb_intern_atom_cookie_t cookie{0};
    if (displayx_xcb::intern_atom) cookie = displayx_xcb::intern_atom(c, only_if_exists, name_len, name);
    return cookie;
}

static inline xcb_intern_atom_reply_t *xcb_intern_atom_reply(xcb_connection_t *c, xcb_intern_atom_cookie_t cookie, xcb_generic_error_t **e) {
    displayx_xcb::ensure();
    return displayx_xcb::intern_atom_reply ? displayx_xcb::intern_atom_reply(c, cookie, e) : nullptr;
}

static inline xcb_get_geometry_cookie_t xcb_get_geometry(xcb_connection_t *c, xcb_drawable_t drawable) {
    displayx_xcb::ensure();
    xcb_get_geometry_cookie_t cookie{0};
    if (displayx_xcb::get_geometry) cookie = displayx_xcb::get_geometry(c, drawable);
    return cookie;
}

static inline xcb_get_geometry_reply_t *xcb_get_geometry_reply(xcb_connection_t *c, xcb_get_geometry_cookie_t cookie, xcb_generic_error_t **e) {
    displayx_xcb::ensure();
    return displayx_xcb::get_geometry_reply ? displayx_xcb::get_geometry_reply(c, cookie, e) : nullptr;
}

static inline int xcb_flush(xcb_connection_t *c) {
    displayx_xcb::ensure();
    return displayx_xcb::flush ? displayx_xcb::flush(c) : -1;
}
