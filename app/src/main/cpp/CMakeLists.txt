cmake_minimum_required(VERSION 3.22.1)
project(shottimer_audio)

find_package(oboe REQUIRED CONFIG)

add_library(shottimer_audio SHARED audio_engine.cpp)

target_link_libraries(shottimer_audio oboe::oboe log)

# Explicit 16 KB ELF segment alignment (belt-and-suspenders alongside NDK
# r28+, which defaults to this): required for compatibility with 16 KB
# page-size Android devices.
target_link_options(shottimer_audio PRIVATE "-Wl,-z,max-page-size=16384")
