#pragma once
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <vector>

namespace eatvision {
// Measure each pixel's distance to the first model's foreground in mask pixels.
inline std::vector<int> foregroundDistances(const std::vector<float>& mask, int side) {
    std::vector<int> distances(mask.size(), 2 * side);
    for (int y = 0; y < side; y++) {
        for (int x = 0; x < side; x++) {
            const int index = y * side + x;
            if (mask[index] > .5f) {
                distances[index] = 0;
                continue;
            }
            if (x > 0) distances[index] = std::min(distances[index], distances[index - 1] + 1);
            if (y > 0) distances[index] = std::min(distances[index], distances[index - side] + 1);
        }
    }
    for (int y = side - 1; y >= 0; y--) {
        for (int x = side - 1; x >= 0; x--) {
            const int index = y * side + x;
            if (x + 1 < side) distances[index] = std::min(distances[index], distances[index + 1] + 1);
            if (y + 1 < side) distances[index] = std::min(distances[index], distances[index + side] + 1);
        }
    }
    return distances;
}

// High overlap with the original is insufficient when a thin connection leads
// to a large second object. Require most newly added pixels to support the rim.
inline bool expansionStaysNearForeground(const std::vector<int>& distances,
                                         const std::vector<float>& candidate, int foreground) {
    if (foreground <= 0 || distances.size() != candidate.size()) return false;
    const int reach = std::max(1, int(std::sqrt(float(foreground)) * .10f));
    int added = 0, distant = 0;
    for (size_t index = 0; index < candidate.size(); index++) {
        if (candidate[index] <= .5f || distances[index] == 0) continue;
        added++;
        distant += distances[index] > reach;
    }
    return added > 0 && distant * 100 <= added * 45;
}

// When expansion is unreliable, a tight-box proposal may remove a small
// attached background patch. Keep the vast majority of the original mask.
inline bool isConservativeTrim(const std::vector<float>& baseline,
                               const std::vector<float>& candidate, float score) {
    if (baseline.size() != candidate.size() || !std::isfinite(score) || score < .90f) return false;
    int foreground = 0, removed = 0, added = 0;
    for (size_t index = 0; index < baseline.size(); index++) {
        const bool before = baseline[index] > .5f;
        const bool after = candidate[index] > .5f;
        foreground += before;
        removed += before && !after;
        added += after && !before;
    }
    return foreground > 0 && removed * 100 <= foreground * 6 && added * 100 <= foreground * 2
            && (removed - added) * 100 >= foreground;
}

struct InteriorPoint {
    float x = 512.f;
    float y = 512.f;
};

inline InteriorPoint interiorPoint(const std::vector<float>& mask, int side,
                                  const std::array<float, 4>& box) {
    std::vector<int> distance(side * side, 0);
    for (int y = 0; y < side; y++) {
        for (int x = 0; x < side; x++) {
            const float px = (x + .5f) * 1024 / side;
            const float py = (y + .5f) * 1024 / side;
            if (px < box[0] || px > box[2] || py < box[1] || py > box[3]
                    || mask[y * side + x] <= .9f) continue;
            const int left = x > 0 ? distance[y * side + x - 1] : 0;
            const int top = y > 0 ? distance[(y - 1) * side + x] : 0;
            distance[y * side + x] = 1 + std::min(left, top);
        }
    }
    int best = -1;
    int bestDistance = 0;
    for (int y = side - 1; y >= 0; y--) {
        for (int x = side - 1; x >= 0; x--) {
            const int index = y * side + x;
            if (distance[index] == 0) continue;
            const int right = x + 1 < side ? distance[index + 1] : 0;
            const int bottom = y + 1 < side ? distance[index + side] : 0;
            distance[index] = std::min(distance[index], 1 + std::min(right, bottom));
            if (distance[index] > bestDistance) {
                best = index;
                bestDistance = distance[index];
            }
        }
    }
    if (best < 0) return {(box[0] + box[2]) * .5f, (box[1] + box[3]) * .5f};
    return {(best % side + .5f) * 1024 / side, (best / side + .5f) * 1024 / side};
}

inline InteriorPoint selectionPoint(const std::vector<float>& mask, int side,
                                   const std::array<float, 4>& box) {
    const InteriorPoint center{(box[0] + box[2]) * .5f, (box[1] + box[3]) * .5f};
    const int x = std::max(0, std::min(side - 1, int(center.x * side / 1024)));
    const int y = std::max(0, std::min(side - 1, int(center.y * side / 1024)));
    return mask[y * side + x] > .5f ? center : interiorPoint(mask, side, box);
}

/** A prompted correction may remove weak background while retaining confident foreground. */
inline std::vector<float> correctedCandidate(const std::vector<float>& baseline,
                                           const std::vector<float>& candidate, float score) {
    if (baseline.size() != candidate.size() || !std::isfinite(score) || score < .85f) return {};
    int foreground = 0;
    int strong = 0;
    int area = 0;
    int supported = 0;
    int preserved = 0;
    for (size_t index = 0; index < baseline.size(); index++) {
        if (!std::isfinite(candidate[index])) return {};
        foreground += baseline[index] > .5f;
        strong += baseline[index] > .9f;
        if (candidate[index] > .5f) {
            area++;
            supported += baseline[index] > .5f;
            preserved += baseline[index] > .9f;
        }
    }
    if (foreground == 0 || strong < int(baseline.size() / 100)
            || preserved < strong * .995f || area < foreground * .35f
            || area > foreground * .97f || supported < area * .9f) return {};
    std::vector<float> result(candidate);
    for (size_t index = 0; index < result.size(); index++) {
        if (baseline[index] > .9f) result[index] = std::max(result[index], baseline[index]);
    }
    return result;
}

inline std::vector<float> selectionCandidate(const std::vector<float>& baseline,
                                             const std::vector<float>& candidate, int side) {
    if (std::count_if(baseline.begin(), baseline.end(), [](float value) { return value > .5f; }) < 32) return candidate;
    std::vector<uint8_t> visited(candidate.size(),0),kept(candidate.size(),0);
    std::vector<int> queue;
    for(int seed=0;seed<side*side;seed++) {
        if(visited[seed]||candidate[seed]<=.5f)continue;
        queue.clear();queue.push_back(seed);visited[seed]=1;
        int supported=0;
        for(size_t head=0;head<queue.size();head++) {
            const int index=queue[head],x=index%side,y=index/side;
            supported+=baseline[index]>.5f;
            for(int next:{x>0?index-1:-1,x+1<side?index+1:-1,y>0?index-side:-1,y+1<side?index+side:-1}) {
                if(next>=0&&!visited[next]&&candidate[next]>.5f){visited[next]=1;queue.push_back(next);}
            }
        }
        if(supported>=16)for(int index:queue)kept[index]=1;
    }
    std::vector<float> result(candidate);
    for(int y=0;y<side;y++)for(int x=0;x<side;x++) {
        if(kept[y*side+x])continue;
        bool nearby=false;
        for(int dy=-1;dy<=1;dy++)for(int dx=-1;dx<=1;dx++) {
            const int nx=x+dx,ny=y+dy;
            if(nx>=0&&nx<side&&ny>=0&&ny<side&&kept[ny*side+nx])nearby=true;
        }
        if(!nearby)result[y*side+x]=0;
    }
    return result;
}

/** Rank a user-requested editing preview. The user accepts the pixels through Save. */
inline float selectionQuality(const std::vector<float>& baseline, const std::vector<float>& candidate,
                              int side, const std::array<float, 4>& box, float score) {
    if (baseline.size() != candidate.size() || !std::isfinite(score) || score < 0) return -1;
    const auto anchor = selectionPoint(baseline, side, box);
    const int anchorX = std::max(0, std::min(side - 1, int(anchor.x * side / 1024)));
    const int anchorY = std::max(0, std::min(side - 1, int(anchor.y * side / 1024)));
    if (candidate[anchorY * side + anchorX] <= .5f) return -1;
    int reference = 0;
    int covered = 0;
    int inside = 0;
    int outside = 0;
    int boxArea = 0;
    int minX = side, minY = side, maxX = -1, maxY = -1;
    const float insetX = (box[2] - box[0]) * .15f;
    const float insetY = (box[3] - box[1]) * .15f;
    for (int y = 0; y < side; y++) {
        for (int x = 0; x < side; x++) {
            const int index = y * side + x;
            if (!std::isfinite(candidate[index])) return -1;
            const float px = (x + .5f) * 1024 / side;
            const float py = (y + .5f) * 1024 / side;
            const bool inBox = px >= box[0] && px <= box[2] && py >= box[1] && py <= box[3];
            if (inBox) {
                boxArea++;
                const bool inCore = px >= box[0] + insetX && px <= box[2] - insetX
                        && py >= box[1] + insetY && py <= box[3] - insetY;
                if (inCore) reference += baseline[index] > .5f;
                if (candidate[index] > .5f) {
                    inside++;
                    if (inCore) covered += baseline[index] > .5f;
                    minX = std::min(minX, x); maxX = std::max(maxX, x);
                    minY = std::min(minY, y); maxY = std::max(maxY, y);
                }
            } else if (candidate[index] > .5f) {
                outside++;
            }
        }
    }
    if (inside < 32 || inside < boxArea * .06f || outside > inside * .35f
            || (reference > 0 && covered < reference * .85f)) return -1;
    if ((maxX-minX+1)*1024.f/side < (box[2]-box[0])*.75f
            || (maxY-minY+1)*1024.f/side < (box[3]-box[1])*.75f) return -1;
    const float coverage = reference > 0 ? float(covered) / reference : 1.f;
    return score + .25f * coverage - .25f * outside / std::max(1, inside);
}

// A center-point prompt can separate objects that touch at their edges. Use
// it only as a narrower alternative to a valid box preview.
inline float selectionDetailQuality(const std::vector<float>& boxMask, const std::vector<float>& candidate,
                                    int side, const std::array<float, 4>& box, float score) {
    if (boxMask.empty() || boxMask.size() != candidate.size() || !std::isfinite(score) || score < .52f) return -1.f;
    const float xInset = (box[2] - box[0]) * .26f;
    const float yInset = (box[3] - box[1]) * .26f;
    int area = 0, removed = 0, added = 0, core = 0, coreRemoved = 0;
    for (int y = 0; y < side; y++) {
        for (int x = 0; x < side; x++) {
            const int index = y * side + x;
            const bool before = boxMask[index] > .5f, after = candidate[index] > .5f;
            const float px = (x + .5f) * 1024 / side, py = (y + .5f) * 1024 / side;
            const bool inCore = px >= box[0] + xInset && px <= box[2] - xInset
                    && py >= box[1] + yInset && py <= box[3] - yInset;
            area += before;
            removed += before && !after;
            added += after && !before;
            core += inCore && before;
            coreRemoved += inCore && before && !after;
        }
    }
    if (area == 0 || core == 0 || removed < area * .008f || removed > area * .30f
            || added > area * .05f || coreRemoved > core * .05f) return -1.f;
    return score + float(removed - added) / area;
}
}
