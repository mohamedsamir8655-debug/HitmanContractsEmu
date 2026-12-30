cmake_minimum_required(VERSION 3.22.1)
project("hitman_native")

add_library(hitman_native SHARED native_engine.cpp)

find_library(log-lib log)
find_library(android-lib android)

target_link_libraries(hitman_native
    ${log-lib}
    ${android-lib}
    dl
)
