cmake_minimum_required(VERSION 3.22)
project(sfmixer)

# libfluidsynth.so do release oficial v2.6.3 (+ libs dependentes) em app/src/main/jniLibs/<abi>/
add_library(fluidsynth SHARED IMPORTED)
set_target_properties(fluidsynth PROPERTIES
    IMPORTED_LOCATION ${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libfluidsynth.so)

add_library(sfmixer SHARED native.cpp)
target_include_directories(sfmixer PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/include)
target_link_libraries(sfmixer fluidsynth log)
