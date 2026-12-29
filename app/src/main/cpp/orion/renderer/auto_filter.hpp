#pragma once

// How the compositor puts the windows on the screen, with nothing for the player to set: it follows from how large they are shown, and from nothing else. No Android or GL here, so
// that the rule can be tested anywhere.
//
//   shown larger than it is (more than 1.05x)   Upscale: the chosen upscaler (Snapdragon GSR 1, NVIDIA NIS, AMD FSR 1, or plain when Off)
//   shown about as large as it is (0.95..1.05)  Sharpen: a light FSR 1 RCAS (unless Off or auto sharpen is off)
//   shown smaller                               Linear: the plain filter
//   (a mode already chosen is kept 0.03 past its line)

#include <algorithm>

namespace AutoFilter {
    enum class Kind {
        Linear = 0,
        Upscale = 1,
        Sharpen = 2
    };

    struct Choice {
        Kind kind;
        float edgeSharpness;            // Upscale only: 1.4 at 1.05x to 2.0 from 2x on
    };

    // scale: screen pixels per pixel of the X screen; previous: what was chosen last time. A mode is kept until the scale is 0.03 past the
    // line it was entered at, so that a scale that sits on a line (a window being resized, a phone being turned) does not flip back and forth.
    inline Choice choose(float scale, Kind previous = Kind::Sharpen) {
        Choice choice;
        choice.kind = scale > 1.05f ? Kind::Upscale : scale >= 0.95f ? Kind::Sharpen : Kind::Linear;
        if (previous == Kind::Upscale && scale >= 1.02f)
            choice.kind = Kind::Upscale;
        else if (previous == Kind::Linear && scale <= 0.98f)
            choice.kind = Kind::Linear;
        choice.edgeSharpness = 1.4f + 0.6f * std::min(std::max((scale - 1.05f) / 0.95f, 0.0f), 1.0f);
        return choice;
    }
}
