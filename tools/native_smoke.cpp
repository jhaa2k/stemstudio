#include "demucs/model.hpp"
#include "demucs/dsp.hpp"
#include "Eigen/Dense"
#include <fstream>
#include <iostream>
#include <vector>
#include <cmath>

int main(int argc, char** argv) {
    if (argc != 2) return 1;
    std::ifstream f(argv[1], std::ios::binary);
    if (!f) return 2;
    std::vector<char> weights((std::istreambuf_iterator<char>(f)), {});
    demucscpp::demucs_model model{};
    if (!demucscpp::load_demucs_model(weights, &model) || model.num_sources != 4) return 3;
    Eigen::MatrixXf audio(2, 44100);
    for (int i = 0; i < audio.cols(); i++) {
        double t = i / 44100.;
        audio(0,i) = .17 * sin(2*3.141592653589793*112*t) + .08 * sin(2*3.141592653589793*613*t)*sin(2*3.141592653589793*4*t);
        audio(1,i) = .17 * sin(2*3.141592653589793*112*t) + .06 * sin(2*3.141592653589793*517*t)*sin(2*3.141592653589793*5*t);
    }
    const auto output = demucscpp::demucs_inference(model,audio,[](float,std::string){});
    if (output.dimension(0) != 4 || output.dimension(1) != 2 || output.dimension(2) != audio.cols()) return 4;
    double energies[4]{};
    for (int stem=0; stem<4; ++stem) {
        for (int c=0; c<2; ++c) for (int i=0; i<audio.cols(); ++i) {
            auto v=output(stem,c,i); if (!std::isfinite(v)) return 5;
            energies[stem] += v*v;
        }
        if (!(energies[stem] > 0.0)) return 6;
        for (int prior=0; prior<stem; ++prior) if (energies[prior] == energies[stem]) return 7;
        std::cout << "Stem " << stem << ": " << energies[stem] << "\n";
    }
    std::cout << "Demucs smoke passed: four distinct, finite, aligned outputs.\n";
}
