#include "../native/cutout_prompt.hpp"
#include "../native/held_food.hpp"
#include <iostream>
#include <stdexcept>

int main() {
    int checks = 0;
    auto check = [&](bool value, const char* message) {
        checks++;
        if (!value) throw std::runtime_error(message);
    };
    const int side = 100;
    {
        auto fruit = eatvision::foodCue(246,184,5);
        auto hand = eatvision::foodCue(220,156,133);
        std::vector<eatvision::Cue> cues(side*side, hand);
        std::vector<uint8_t> alpha(side*side, 0);
        for (int y=18; y<82; ++y) for (int x=10; x<90; ++x) {
            int i = y*side+x;
            alpha[i] = 236;
            if (x>=25 && x<75 && y>=25 && y<75) cues[i]=fruit;
        }
        cues[5050] = eatvision::Cue::Other;
        auto core = eatvision::heldSubject(cues,alpha,side,1200,900);
        check(!core.empty() && core[5050]==255 && core[5025]==255 && !core[5024], "preserve highlight, omit hand");
        std::vector<float> base(core.begin(),core.end()), extra(base);
        std::fill(extra.begin(),extra.begin()+300,1.f);
        check(eatvision::supportsHeldSubject(base,base,.96f), "supported outline");
        check(!eatvision::supportsHeldSubject(base,extra,.96f), "reject fingers returning");
        check(!eatvision::supportsHeldSubject(extra,base,.96f), "reject lost food");
        check(!eatvision::supportsHeldSubject(base,base,.4f), "reject weak mask");
        check(eatvision::heldSubject(cues,alpha,side,200,900).empty(), "reject elongated food");
        std::replace(cues.begin(),cues.end(),hand,eatvision::Cue::Other);
        check(eatvision::heldSubject(cues,alpha,side,1200,900).empty(), "do not trim a plate");
    }
    std::vector<float> original(side * side, 0.f);
    std::vector<float> candidate(side * side, 0.f);
    for (int y = 25; y < 75; y++) {
        for (int x = 25; x < 75; x++) original[y * side + x] = candidate[y * side + x] = 1.f;
    }
    for (int y = 75; y < 90; y++) {
        for (int x = 35; x < 65; x++) original[y * side + x] = .7f;
    }
    check(!eatvision::correctedCandidate(original, candidate, .95f).empty(), "supported correction removes weak background");
    check(eatvision::correctedCandidate(original, candidate, .5f).empty(), "uncertain correction is rejected");
    auto missingFood = candidate;
    for (int y = 35; y < 65; y++) {
        for (int x = 35; x < 65; x++) missingFood[y * side + x] = 0;
    }
    check(eatvision::correctedCandidate(original, missingFood, .99f).empty(), "hollow mask cannot erase confident food");
    check(eatvision::correctedCandidate(original, original, .95f).empty(), "same foreground does not trigger correction");
    auto point = eatvision::interiorPoint(original, side, {0, 0, 1023, 1023});
    check(point.x > 400 && point.x < 620 && point.y > 400 && point.y < 620, "point lies in the strong subject interior");
    check(eatvision::selectionQuality(original, candidate, side, {200, 200, 800, 800}, .9f) > 0, "bounded whole subject is selectable");
    check(eatvision::selectionQuality(original, missingFood, side, {200, 200, 800, 800}, .99f) < 0, "selection rejects large interior loss");
    std::vector<float> background(side * side, 1.f);
    check(eatvision::selectionQuality(original, background, side, {200, 200, 800, 800}, .99f) < 0, "selection rejects spreading outside the user box");
    check(eatvision::selectionQuality(original, candidate, side, {200, 200, 800, 800}, .3f) > 0, "explicit box can preview a supported candidate for human review");
    auto detached=candidate;
    for(int y=5;y<15;y++)for(int x=5;x<15;x++)detached[y*side+x]=1;
    auto pruned=eatvision::selectionCandidate(original,detached,side);
    check(pruned[10*side+10]==0&&pruned[50*side+50]==1,"selection removes unsupported detached background");
    check(eatvision::selectionDetailQuality(original, candidate, side, {200, 200, 800, 950}, .7f) > 0,
          "center candidate can remove an attached perimeter fragment");
    check(eatvision::selectionDetailQuality(original, missingFood, side, {200, 200, 800, 950}, .99f) < 0,
          "center candidate cannot discard the protected interior");
    // An accessory may be long and narrow. Keep it, but reject a large new object at its end.
    auto foreground = candidate;
    for (int y = 21; y < 25; y++) foreground[y * side + 50] = 1.f;
    for (int x = 50; x < 85; x++) foreground[21 * side + x] = 1.f;
    auto nearbyRim = foreground;
    for (int y = 22; y < 78; y++) {
        for (int x = 22; x < 78; x++) nearbyRim[y * side + x] = 1.f;
    }
    auto distantObject = foreground;
    for (int y = 2; y <= 21; y++) {
        for (int x = 70; x < 98; x++) distantObject[y * side + x] = 1.f;
    }
    const auto foregroundDistance = eatvision::foregroundDistances(foreground, side);
    const int foregroundSize = int(std::count_if(foreground.begin(), foreground.end(), [](float alpha) { return alpha > .5f; }));
    check(eatvision::expansionStaysNearForeground(foregroundDistance, nearbyRim, foregroundSize),
          "automatic expansion accepts an adjacent rim");
    check(!eatvision::expansionStaysNearForeground(foregroundDistance, distantObject, foregroundSize),
          "automatic expansion rejects a large background object joined through an accessory");
    auto attachedBackground = foreground;
    for (int y = 15; y < 25; y++) {
        for (int x = 32; x < 42; x++) attachedBackground[y * side + x] = 1.f;
    }
    check(eatvision::isConservativeTrim(attachedBackground, foreground, .95f),
          "high-confidence tight box can remove a small attached background patch");
    check(!eatvision::isConservativeTrim(distantObject, foreground, .95f),
          "tight fallback retains the original when too much foreground would be lost");
    check(!eatvision::isConservativeTrim(attachedBackground, foreground, .75f),
          "uncertain trims must not replace the original foreground");
    std::cout << "PASS: " << checks << " prompted mask policy checks\n";
}
