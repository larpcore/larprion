#pragma once

// The pacing decisions of frame generation, apart from any GL or Vulkan so that a desktop simulator (tools/fgrig/pacesim.cpp) runs the very
// code the renderer runs: how many frames to show per game frame, which points of the pair they stand for, when each one is due, and the cost
// guard that holds the ratio to what the GPU can finish in time. Times are seconds on any steady clock; the caller supplies `now`.

#include <algorithm>
#include <atomic>
#include <cstdlib>
#include <cstring>

namespace fgpace {

// The tier a GPU starts at, from malioc's numbers for the Balanced engine's final pass (the pass that takes three quarters of a generated
// frame; tools/fgrig/audit.py): the older Mali cores keep it at 64 work registers with half precision no help, and need 20 to 60 cycles
// against 9 on a Mali-G615; the fast tier (2: the lite final pass, kDfFast) needs far fewer. The guard measures and moves the tier either way: this only
// saves the first seconds of overload on a GPU known to be slow. Returns 0 for every GPU not listed.
inline int startTier(const char *deviceName) {
    if (!deviceName)
        return 0;
    // Adreno ("Adreno (TM) 619", also behind Turnip's prefix): AOC 7.1.0 shows no register cliff on any of them (final pass 13 to 19 registers, 1110
    // instructions, 1/3 fewer with the plain colour), so there is no measured reason; the numbers are the GPUs' unit counts: the smallest 6xx
    // and 7xx parts start at the cheaper tiers. The guard moves the tier from there either way.
    if (const char *a = std::strstr(deviceName, "Adreno")) {
        while (*a && !(*a >= '0' && *a <= '9')) ++a;
        switch (std::atoi(a)) {
            case 610: case 612: case 613: case 615: case 702: return 2;
            case 616: case 618: case 619: case 620: case 710: case 720: return 1;
            default: return 0;
        }
    }
    const char *g = std::strstr(deviceName, "Mali-G");
    if (!g)
        return 0;
    const int n = std::atoi(g + 6);
    switch (n) {
        case 31: case 51: case 52: case 71: case 72: return 2;      // Bifrost, 40 to 60 cycles for the final pass
        // G610/G615, measured on a Mali-G615 MC2 (OPPO CPH2763, 720p x2, real footage): 11 to 16 ms a generated frame at tier 0, 6.1 to 6.7 ms at tier 1 (half precision), 2.7 ms at tier 2
        case 610: case 615: return 2;
        case 57: case 68: case 76: case 77: case 78: return 1;      // 14 cycles, the plain colour is the one that fits 32 registers
        default: return 0;
    }
}

struct Settings {
    int mode = 0;          // 0 automatic (up to the multiplier, never past the display), 1 fixed multiplier, 2 target frame rate
    int multiplier = 4;    // the fixed multiplier, or the most the automatic one may use (2..4)
    int target = 0;        // frames a second the target mode aims at
};

// Held below this, generation is not worth what it costs (every pair pays for the flow whatever the ratio): it is switched off instead, and
// tried again after a while.
constexpr double kMinHeldRatio = 1.5;

// Frames shown per real frame, from the setting: never past what the display can show (a frame the display drops is a frame of cost and no
// smoothness), at most 4, and none below 1.2 (on from 1.2, off under 1.1, so a game wandering around a threshold does not flicker).
// `interval` is the game's frame interval, `cap` the cost guard's limit (0 none), `generating` whether frames are being made now.
// `reference` (0: none) is the game's frame interval before generation slowed it (CostGuard::reference): the ratio follows what the game does
// alone, or a game near the display's rate would be given frames that slow it down and so call for more of them.
// `force` (the player's choice): the display's rate is no limit either, the setting is pushed as far as the engine goes (4 per game frame).
inline double ratioFor(double interval, double refresh, const Settings &s, double cap, bool generating, double reference = 0, bool force = false) {
    if (interval <= 0) return 0;                  // without a measured pace, there is no pair to schedule
    if (!force && interval > 0.100) return 0;    // normally skip stalls, loading and sustained rates below 10 FPS
    if (reference > 0)
        interval = std::min(interval, reference);
    double display = force ? 4.0 : (refresh >= 30.0 ? refresh : 60.0) * interval;
    int multiplier = std::clamp(s.multiplier, 2, 4);
    double ratio;
    switch (s.mode) {
        case 1:  ratio = std::min<double>(multiplier, display); break;
        case 2: {
            ratio = s.target > 0 ? std::min({ s.target * interval, 4.0, display }) : std::min<double>(2.0, display);
            break;
        }
        default: ratio = std::min<double>(multiplier, display); break;
    }
    if (cap > 0 && cap < kMinHeldRatio)
        return 0;
    if (cap > 0)
        ratio = std::min(ratio, cap);
    return ratio < (generating ? 1.1 : 1.2) ? 0 : ratio;
}

// The points of the pair (0 previous real frame .. 1 newest) the generated frames of this pair stand for, carried on from the last pair so a
// fractional ratio is as even as a whole one. A frame falling on the newest real frame (within `snap`) is the real frame itself.
struct Plan {
    float phases[4];
    int count = 0;
    double r = 0;       // phase step, 1 / ratio
    double end = 0;     // where the next frame after the last one planned falls
};

inline Plan planPhases(double carried, double ratio, int maxOutputs, double snap = 0.05) {
    Plan plan{};
    plan.r = 1.0 / ratio;
    double p = carried > 0 ? carried : plan.r;
    for (double q = p; q < 1.0 - snap && plan.count < maxOutputs && plan.count < 4; q += plan.r)
        plan.phases[plan.count++] = float(q);
    plan.end = p + plan.count * plan.r;
    return plan;
}

// When each frame of a pair is due: no sooner than its generation can be done (`readyMs`: the GPU time of the pair's frames up to and including
// this one, as last measured), else on the cadence; far behind or far ahead (the game sped up), the cadence starts again from here.
struct Cadence {
    double next = 0;    // the next frame's time, 0 until set

    void reset() { next = 0; }
    // k >= 0 the generated frame k of the pair just submitted at `submitted`, k < 0 the real frame itself
    double due(int k, double submitted, double readyMs, double now, double step) {
        double ready = submitted + (readyMs + 2.0) / 1000.0;
        if (k < 0)
            ready = now;
        if (next < ready || next > ready + step * 2)
            next = ready;
        return next;
    }
    void shown(double step) { next += step; }
};

// The cost guard: the most frames per game frame the GPU finishes in time, found from the measured cost of a generated frame.
class CostGuard {
    public:
        // what a call decided, for the caller to log and to tell the user
        struct Event {
            enum Kind { None, Held, Cleared, Cheaper, Richer } kind = None;   // Cheaper/Richer: the engine's cost tier moved (tier)
            bool display = false;       // held because the display was not getting the frames, not because the cost model said so
            bool loss = false;          // held because the game slowed down (the loss check)
            int tier = 0;
            double slower = 0;
            double cap = 0;
            double costMs = 0, intervalMs = 0, ratio = 0, shownFps = 0, askedFps = 0;
        };

        std::atomic<double> cap{0};     // 0: no limit. The UI thread clears it when the setting changes.

        // The engine's cost tier: 0 the full engine, 1 and 2 give up a little picture for much less GPU time (DfOption bits in zerofg.h: tier 1 the
        // coarser flow and two steps, -0.1 dB on real footage; tier 2 the lite final pass as well, a quarter of tier 0 and less than half of tier 1; 2.7 ms on a Mali-G615 MC2 at 720p x2). When generation costs
        // more than it may, a cheaper tier comes first and the ratio is lowered only when there is none; with room to spare the tier comes back.
        static constexpr int kMaxTier = 2;
        static constexpr double kTierCost[3] = {1.0, 0.55, 0.25};     // GPU time of a generated frame, relative to the full engine
        std::atomic<int> tier{0};
        bool seeded = false;                     // the GPU's starting tier is taken once per guard
        void seed(int t) {
            if (seeded) return;
            seeded = true;
            if (t > tier.load()) tier = std::min(t, maxTier.load());
        }
        // The player's own choice (the in-game menu): 0..kMaxTier holds that tier, -1 leaves it to the guard. The ratio is still lowered when it does not fit.
        std::atomic<int> fixedTier{-1};
        std::atomic<int> maxTier{kMaxTier};      // the Quality engine has no cheaper steps (its flow does not use them): 0 there

        // too heavy at this pace (the cap fell under 1.2): try again from the full setting after a while, the load may have changed
        bool heavy(double interval) const { return interval > 0 && interval <= 0.100 && cap.load() > 0 && cap.load() < kMinHeldRatio; }
        Event retry(double interval, double now) {
            Event e;
            if (heavy(interval) && now - capSince > quiet) {
                cap = 0;
                e.kind = Event::Cleared;
            }
            return e;
        }

        // The share of the game's frame time generation may take from the same GPU, and the loss of the game's own frame rate it may cause.
        // A game that is not limited by the GPU gives its frames away for nothing; one that is pays for every millisecond, and the player feels
        // that as the game getting slower. Both limits bring the ratio down before that happens.
        static constexpr double kMaxShare = 0.35;     // of a game frame, the GPU time of one pair (frames generated, shown frames' filter passes)
        static constexpr double kPresentMs = 1.0;     // what showing one more frame costs the GPU (the scene pass and the filter), a floor for the budget
        static constexpr double kMaxLoss = 0.25;      // the game may run this much slower than before generation started (a GPU-bound game always pays something)

        // Once a pair that made `count` frames: over for about a second, hold the ratio to what fits; clear room for a few seconds, let it climb.
        Event pair(double ratio, double interval, double perFrameMs, double now) {
            Event e;
            idleFrames = 0;
            costAvg = costAvg <= 0 ? perFrameMs : costAvg * 0.95 + perFrameMs * 0.05;
            double fits = interval * 1000.0 / (costAvg + 2.5);
            // the budget: frames made per game frame are ratio - 1, each costing its GPU time and one more shown frame
            // measured on the game's own frame time, not the one generation has already stretched
            const double ref = baseline > 0 ? std::min(interval, baseline) : interval;
            const double budget = 1.0 + kMaxShare * ref * 1000.0 / (costAvg + kPresentMs);
            fits = std::min(fits, budget);
            if (richer(ratio, interval, now, e)) return e;
            if (ratio > fits * 1.03) {
                headroom = 0;
                if (++over >= 30) {
                    over = 0;
                    if (cheaper(now, e)) return e;
                    escalate(now);
                    cap = floored(std::max(fits * 0.97, 1.0), interval > 0 ? ratio / interval : 0);
                    capSince = now;
                    e.kind = Event::Held;
                    e.cap = cap.load();
                    e.costMs = costAvg;
                    e.ratio = ratio;
                    e.intervalMs = interval * 1000.0;
                }
            } else {
                over = 0;
                if (cap.load() > 0 && fits > cap.load() * 1.3) {
                    if (now - capSince > quiet && ++headroom >= 60) {
                        headroom = 0;
                        cap = cap.load() * 1.25;
                        if (cap.load() >= fits || cap.load() >= 4.0) {
                            cap = 0;
                            e.kind = Event::Cleared;
                        }
                    }
                } else {
                    headroom = 0;
                }
            }
            return e;
        }

        // Once a second: whatever the cost model says, if the display is not getting the frames asked for (the filter and the swap cost the GPU
        // too), hold the ratio to what is achieved. A second with a hitch in it shows fewer frames by design: that is not the GPU falling behind.
        Event second(double ratio, double gameFps, double shownFps, bool hitched, double now) {
            Event e;
            if (now < graceUntil)
                return e;
            if (!hitched && gameFps > 0 && ratio >= 1.1 && shownFps < gameFps * ratio * 0.88) {
                if (++shortSeconds >= 4) {
                    shortSeconds = 0;
                    if (cheaper(now, e)) return e;
                    over = 0;
                    escalate(now);
                    cap = floored(std::max<double>(shownFps / gameFps * 0.97, 1.0), shownFps);
                    capSince = now;
                    e.kind = Event::Held;
                    e.display = true;
                    e.cap = cap.load();
                    e.shownFps = shownFps;
                    e.askedFps = gameFps * ratio;
                }
            } else {
                shortSeconds = 0;
            }
            return e;
        }

        // Generation is about to start: the game's pace right now, before it pays for anything, is the reference (kept if idle() already has one).
        void begin(double interval) {
            idleFrames = 0;
            if (baseline <= 0 && interval > 0)
                baseline = interval;
        }

        // Not generating (too slow, too fast, or just started): the game's own pace, the reference for what generation costs it. The first
        // frames after generation stops still carry its cost in the interval estimate (it averages the last eight): they are not taken.
        void idle(double interval) {
            lossSeconds = 0;
            holdPending = false;
            if (interval <= 0 || ++idleFrames < 12)
                return;
            baseline = baseline <= 0 ? interval : baseline * 0.8 + interval * 0.2;
        }

        // Once a second while generating: has the game slowed down by more than it may? If so hold the ratio so the predicted loss falls to
        // half of that; and if it did not get faster after the hold, the slowdown was the game's own (a new scene) and the reference moves.
        Event loss(double ratio, double interval, double now) {
            Event e;
            if (interval <= 0)
                return e;
            if (baseline <= 0) {
                baseline = interval;
                return e;
            }
            const double slower = interval / baseline - 1.0;
            if (now < graceUntil)
                return e;
            if (holdPending && now - heldAt >= 4.0) {
                holdPending = false;
                if (slower > kMaxLoss && interval > intervalAtHold * 0.97) {
                    baseline = interval;        // not ours
                    cap = 0;
                    e.kind = Event::Cleared;
                    return e;
                }
            }
            if (slower < 0) baseline = baseline * 0.9 + interval * 0.1;     // the game got faster: follow it down
            if (slower > kMaxLoss && ratio >= 1.1 && !holdPending) {
                if (++lossSeconds >= 4) {
                    lossSeconds = 0;
                    if (cheaper(now, e)) return e;
                    const double generated = (ratio - 1.0) * (kMaxLoss * 0.6) / slower;
                    escalate(now);
                    // x2 is tried before giving up: a pair pays for its flow whatever the ratio, so the loss does not fall in proportion
                    double held = 1.0 + generated * 0.97;
                    if (ratio > 2.0 && held < 2.0) held = 2.0;
                    cap = floored(std::max(held, 1.0), ratio / interval);
                    capSince = now;
                    holdPending = true;
                    heldAt = now;
                    intervalAtHold = interval;
                    e.kind = Event::Held;
                    e.loss = true;
                    e.cap = cap.load();
                    e.slower = slower;
                    e.ratio = ratio;
                }
            } else if (slower <= kMaxLoss) {
                lossSeconds = 0;
            }
            return e;
        }

        // the game's own frame interval: the baseline while generation is on, never more than what is measured now
        double reference(double interval) const { return baseline > 0 ? std::min(interval, baseline) : interval; }

        double costAverage() const { return costAvg; }
        double quietSeconds() const { return quiet; }

    private:
        // A hold under the least worth having (kMinHeldRatio) would switch generation off. It stays at that least while what the screen shows
        // (`shownFps`, measured or worked out from the ratio and the game's pace) still beats the game alone by 15 %: a GPU-bound game pays for
        // generation, and the player still gets more frames than without it. Under that, generation is not worth its cost and is left to switch off.
        double floored(double c, double shownFps) const {
            if (c >= kMinHeldRatio || baseline <= 0 || shownFps < 1.15 / baseline)
                return c;
            return kMinHeldRatio;
        }
        // over what it may cost: one tier cheaper if there is one (the cost average starts again, and a few seconds go by before the next check)
        bool cheaper(double now, Event &e) {
            if (fixedTier.load() >= 0 || tier.load() >= maxTier.load())
                return false;
            const int t = ++tier;
            costAvg = 0;
            over = shortSeconds = lossSeconds = headroom = 0;
            calmSince = 0;
            graceUntil = now + 4.0;
            // back up soon after coming down means the cheaper tier is needed: stay there longer
            tierQuiet = (lastRicher > 0 && now - lastRicher < 180.0) ? std::min(tierQuiet * 2, 900.0) : 60.0;
            e.kind = Event::Cheaper;
            e.tier = t;
            return true;
        }
        // room to spare for long enough at the current tier: the next richer one would fit as well
        bool richer(double ratio, double interval, double now, Event &e) {
            const int t = tier.load();
            if (t == 0 || fixedTier.load() >= 0 || cap.load() > 0 || now < graceUntil)
                return false;
            const double lower = costAvg / kTierCost[t] * kTierCost[t - 1];
            const double ref = baseline > 0 ? std::min(interval, baseline) : interval;
            const double fitsLower = std::min(interval * 1000.0 / (lower + 2.5), 1.0 + kMaxShare * ref * 1000.0 / (lower + kPresentMs));
            if (ratio * 1.2 > fitsLower) {
                calmSince = 0;
                return false;
            }
            if (calmSince <= 0) {
                calmSince = now;
                return false;
            }
            if (now - calmSince < tierQuiet)
                return false;
            tier = t - 1;
            costAvg = 0;
            calmSince = 0;
            lastRicher = now;
            graceUntil = now + 4.0;
            e.kind = Event::Richer;
            e.tier = t - 1;
            return true;
        }
        double calmSince = 0, graceUntil = 0, tierQuiet = 60, lastRicher = 0;
        // a hold soon after the last one means the GPU really cannot do it: wait longer before trying again (30 s, doubling, 5 min at most; back to 30 s after ten calm minutes)
        void escalate(double now) {
            quiet = (lastHold > 0 && now - lastHold < 600.0) ? std::min(quiet * 2, 300.0) : 30.0;
            lastHold = now;
        }
        double lastHold = 0;
        int over = 0, headroom = 0, shortSeconds = 0;
        double quiet = 30;          // seconds the guard waits after holding the ratio before it tries a higher one (doubles each time it fails)
        double costAvg = 0;         // the cost of a generated frame, smoothed over about 20 game frames
        double capSince = 0;
        double baseline = 0;        // the game's frame interval without generation
        int lossSeconds = 0, idleFrames = 0;
        bool holdPending = false;
        double heldAt = 0, intervalAtHold = 0;
};

}  // namespace fgpace
