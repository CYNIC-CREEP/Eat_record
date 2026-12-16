#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

namespace eatvision {

// Colour is a cue for a second prompt, never a global skin-colour eraser.
enum class Cue : uint8_t { Other, Skin, Vivid };
inline Cue foodCue(int r, int g, int b) {
    if (r > 65 && r > g && r - b >= 10 && 5 * (g - b) < 3 * (r - b) && 100 * (r - b) < 78 * r)
        return Cue::Skin;
    int high = std::max({r, g, b}), low = std::min({r, g, b});
    return high > 65 && (high - low) * 100 >= 55 * high ? Cue::Vivid : Cue::Other;
}

// Only narrow the initial saliency mask for a dominant, compact subject in
// direct contact with substantial skin-like foreground. Preserve mixed dishes,
// containers and disconnected foods when the evidence is ambiguous.
inline std::vector<uint8_t> heldSubject(const std::vector<Cue>& cue, const std::vector<uint8_t>& saliency,
                                         int side, int width, int height) {
    const int n = side * side;
    if (side < 3 || width <= 0 || height <= 0 || int(cue.size()) != n || int(saliency.size()) != n) return {};
    std::vector<uint8_t> state(n);
    int vivid = 0, skin = 0;
    for (int i = 0; i < n; ++i) {
        if (saliency[i] > 153 && cue[i] == Cue::Vivid) { state[i] = 1; ++vivid; }
        if (saliency[i] >= 128 && cue[i] == Cue::Skin) ++skin;
    }
    if (vivid < n / 25 || skin < n / 500) return {};
    std::vector<int> queue, largest;
    auto flood = [&](uint8_t from, uint8_t to) {
        for (size_t head = 0; head < queue.size(); ++head) {
            int i = queue[head], x = i % side;
            for (int j : {x ? i - 1 : -1, x + 1 < side ? i + 1 : -1, i - side, i + side}) {
                if (j >= 0 && j < n && state[j] == from) {
                    state[j] = to;
                    queue.push_back(j);
                }
            }
        }
    };
    for (int i = 0; i < n; ++i) {
        if (state[i] != 1) continue;
        state[i] = 0;
        queue.clear();
        queue.push_back(i);
        flood(1, 0);
        if (queue.size() > largest.size()) largest.swap(queue);
    }
    const int area = int(largest.size());
    if (area < n / 25 || area > n * .55f || area < vivid * .80f) return {};
    int l = side, t = side, r = 0, b = 0;
    for (int i : largest) {
        l = std::min(l, i % side); r = std::max(r, i % side);
        t = std::min(t, i / side); b = std::max(b, i / side);
        state[i] = 1;
    }
    int w = r - l + 1, h = b - t + 1;
    float aspect = float(w) * width / (float(h) * height);
    if (!l || !t || r == side - 1 || b == side - 1 || aspect < .48f || aspect > 2.f || area < .61f * w * h)
        return {};

    // Exterior flood preserves enclosed highlights and differently coloured
    // stems, but leaves finger-shaped notches open to the background.
    queue.clear();
    queue.push_back(0);
    state[0] = 2;
    flood(0, 2);
    int adjacent = 0, contact = 0, outside = 0, support = 0;
    for (int i : queue) {
        if (saliency[i] < 128) continue;
        ++outside;
        if (cue[i] == Cue::Skin) ++support;
        if (i < side || i >= n - side || i % side == 0 || i % side == side - 1) continue;
        if (state[i-1] == 1 || state[i+1] == 1 || state[i-side] == 1 || state[i+side] == 1) {
            ++adjacent;
            if (cue[i] == Cue::Skin) ++contact;
        }
    }
    if (contact < (w + h) / 3 || contact < .60f * adjacent ||
        support < area / 65 || support < .35f * outside || n - int(queue.size()) > area * 1.28f) return {};
    // The 320 grid has no second decoder. Recover bright edge patches only
    // where the model agrees and the local patch straddles the subject.
    if (side == 320) {
        const int radius = 9;
        for (int i : queue) {
            if (saliency[i] <= 204) continue;
            const int x = i % side, y = i / side;
            if (x < l || x > r || y < t || y > b) continue;
            int near = 0;
            for (int yy = std::max(0,y-radius); yy <= std::min(side-1,y+radius); ++yy)
                for (int xx = std::max(0,x-radius); xx <= std::min(side-1,x+radius); ++xx)
                    if (state[yy*side+xx] < 2) ++near;
            if (near * 100 >= 44 * (2*radius+1) * (2*radius+1)) state[i] = 3;
        }
    }
    for (auto& value : state) value = value == 2 ? 0 : 255;
    return state;
}

inline bool supportsHeldSubject(const std::vector<float>& core, const std::vector<float>& proposal, float score) {
    if (!std::isfinite(score) || score < .84f || core.size() != proposal.size()) return false;
    int area = 0, kept = 0, added = 0;
    for (size_t i = 0; i < core.size(); ++i) {
        if (core[i] > .5f) {
            ++area;
            if (proposal[i] > .5f) ++kept;
        } else if (proposal[i] > .5f) ++added;
    }
    return area > 0 && kept >= .95f * area && added <= .075f * area;
}
} // namespace eatvision
