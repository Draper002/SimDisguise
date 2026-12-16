# Adapted from RikkaApps/Shizuku v13.6.0 (Apache-2.0). Pairing client only.
cmake_minimum_required(VERSION 3.22.1)
project(SimDisguisePairing LANGUAGES CXX)

find_package(boringssl REQUIRED CONFIG)
add_library(sim_pairing SHARED adb_pairing.cpp)
target_compile_features(sim_pairing PRIVATE cxx_std_17)
target_compile_options(sim_pairing PRIVATE -fvisibility=hidden -fno-rtti -fno-exceptions)
target_link_options(sim_pairing PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,--exclude-libs,ALL")
target_link_libraries(sim_pairing PRIVATE boringssl::crypto_static)
