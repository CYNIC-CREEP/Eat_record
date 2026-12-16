#include "../native/cutout_prompt.hpp"
#include "../native/held_food.hpp"
#include <fstream>
#include <iostream>
#include <stdexcept>
#include <string>

std::vector<float> readMask(const char* path, int side = 512) {
    std::ifstream input(path, std::ios::binary);
    std::vector<float> mask(side * side);
    input.read(reinterpret_cast<char*>(mask.data()), mask.size() * sizeof(float));
    if (input.gcount() != std::streamsize(mask.size() * sizeof(float))) {
        throw std::runtime_error("Invalid mask input");
    }
    return mask;
}

int main(int argc, char** argv) {
    try {
        if (argc == 8 && std::string(argv[1]) == "held") {
            int side = std::stoi(argv[4]);
            if (side != 512 && side != 320) throw std::runtime_error("Bad input side");
            auto old = readMask(argv[2], side);
            std::ifstream rgb(argv[3], std::ios::binary);
            std::vector<eatvision::Cue> cues;
            std::vector<uint8_t> scores;
            for (float value : old) {
                unsigned char pixel[3];
                if (!rgb.read(reinterpret_cast<char*>(pixel), 3)) throw std::runtime_error("Bad RGB");
                cues.push_back(eatvision::foodCue(pixel[0],pixel[1],pixel[2]));
                scores.push_back(uint8_t(std::clamp(value*255,0.f,255.f)));
            }
            auto core = eatvision::heldSubject(cues, scores, side, std::stoi(argv[5]), std::stoi(argv[6]));
            if (!core.empty()) {
                std::ofstream output(argv[7],std::ios::binary);
                if (!output.write(reinterpret_cast<const char*>(core.data()),core.size()))
                    throw std::runtime_error("Cannot write held subject");
            }
            std::cout << (core.empty() ? "false" : "true") << "\n";
            return 0;
        }
        if (argc == 5 && std::string(argv[1]) == "held-check") {
            bool ok = eatvision::supportsHeldSubject(readMask(argv[2]), readMask(argv[3]), std::stof(argv[4]));
            std::cout << (ok ? "true" : "false") << "\n";
            return 0;
        }
        if (argc == 4 && std::string(argv[1]) == "expand") {
            auto baseline = readMask(argv[2]);
            auto expanded = readMask(argv[3]);
            const int count = int(std::count_if(baseline.begin(), baseline.end(), [](float alpha) { return alpha > .5f; }));
            const bool supported = eatvision::expansionStaysNearForeground(
                    eatvision::foregroundDistances(baseline, 512), expanded, count);
            std::cout << (supported ? "true" : "false") << "\n";
            return 0;
        }
        if (argc == 5 && std::string(argv[1]) == "trim") {
            const bool supported = eatvision::isConservativeTrim(readMask(argv[2]), readMask(argv[3]), std::stof(argv[4]));
            std::cout << (supported ? "true" : "false") << "\n";
            return 0;
        }
        if (argc == 7 && (std::string(argv[1]) == "point" || std::string(argv[1]) == "selection-point")) {
            std::array<float, 4> box{std::stof(argv[3]), std::stof(argv[4]),
                                     std::stof(argv[5]), std::stof(argv[6])};
            auto mask = readMask(argv[2]);
            auto point = std::string(argv[1]) == "selection-point"
                    ? eatvision::selectionPoint(mask, 512, box) : eatvision::interiorPoint(mask, 512, box);
            std::cout << "[" << point.x << "," << point.y << "]\n";
            return 0;
        }
        if (argc == 6 && std::string(argv[1]) == "correct") {
            auto result = eatvision::correctedCandidate(readMask(argv[2]), readMask(argv[3]), std::stof(argv[4]));
            std::cout << (result.empty() ? "false" : "true") << "\n";
            if (!result.empty()) {
                std::ofstream output(argv[5], std::ios::binary);
                output.write(reinterpret_cast<const char*>(result.data()), result.size() * sizeof(float));
            }
            return 0;
        }
        if (argc == 9 && std::string(argv[1]) == "detail") {
            std::array<float, 4> box{std::stof(argv[4]), std::stof(argv[5]),
                                     std::stof(argv[6]), std::stof(argv[7])};
            std::cout << eatvision::selectionDetailQuality(readMask(argv[2]), readMask(argv[3]), 512,
                                                           box, std::stof(argv[8])) << "\n";
            return 0;
        }
        if ((argc == 9 || argc == 10) && std::string(argv[1]) == "select") {
            std::array<float, 4> box{std::stof(argv[4]), std::stof(argv[5]),
                                     std::stof(argv[6]), std::stof(argv[7])};
            auto baseline=readMask(argv[2]);
            auto selected=eatvision::selectionCandidate(baseline,readMask(argv[3]),512);
            std::cout << eatvision::selectionQuality(baseline, selected, 512, box, std::stof(argv[8])) << "\n";
            if(argc==10) {
                std::ofstream output(argv[9],std::ios::binary);
                output.write(reinterpret_cast<const char*>(selected.data()),selected.size()*sizeof(float));
            }
            return 0;
        }
        throw std::runtime_error("Expected held, held-check, expand, trim, point, correct, detail or select arguments");
    } catch (const std::exception& failure) {
        std::cerr << failure.what() << "\n";
        return 1;
    }
}
