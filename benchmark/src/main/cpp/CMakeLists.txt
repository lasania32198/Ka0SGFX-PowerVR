cmake_minimum_required(VERSION 3.22.1)
project(kaosbench LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(ADRENOTOOLS_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/libadrenotools")
add_subdirectory("${ADRENOTOOLS_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/adrenotools_build")

# Embed the pre-compiled SPIR-V shaders (CI compiles src/main/shaders/* into src/main/cpp/spv/*.spv).
set(SPV_DIR "${CMAKE_CURRENT_SOURCE_DIR}/spv")
set(SPV_HEADER "${CMAKE_CURRENT_BINARY_DIR}/spv_data.h")
set(SPV_NAMES quad_vert fill_frag alu_frag tex_frag inst_vert inst_frag scene_vert scene_inst_vert scene_frag)
set(SPV_OUT "// generated\n#pragma once\n#include <cstddef>\n")
foreach(n ${SPV_NAMES})
    set(file "${SPV_DIR}/${n}.spv")
    if(NOT EXISTS "${file}")
        message(FATAL_ERROR "Missing compiled shader ${file} (run glslangValidator first)")
    endif()
    file(READ "${file}" hex HEX)
    string(REGEX REPLACE "([0-9a-f][0-9a-f])" "0x\\1," bytes "${hex}")
    string(LENGTH "${hex}" hexlen)
    math(EXPR len "${hexlen} / 2")
    string(APPEND SPV_OUT "alignas(4) static const unsigned char SPV_${n}[] = {${bytes}};\n")
    string(APPEND SPV_OUT "static const size_t SPV_${n}_len = ${len};\n")
endforeach()
file(WRITE "${SPV_HEADER}" "${SPV_OUT}")

add_library(kaosbench SHARED jni.cpp gl_bench.cpp vk_bench.cpp)
target_include_directories(kaosbench PRIVATE
    "${ADRENOTOOLS_DIR}/include"
    "${CMAKE_CURRENT_SOURCE_DIR}"
    "${CMAKE_CURRENT_BINARY_DIR}")
target_link_options(kaosbench PRIVATE "-Wl,-z,max-page-size=16384")
target_link_libraries(kaosbench PRIVATE adrenotools EGL GLESv3 android log dl)
