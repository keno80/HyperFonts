cmake_minimum_required(VERSION 3.22.1)
project(hyperfonts_instancer LANGUAGES C CXX)

set(HARFBUZZ_SRC_DIR "" CACHE PATH "Path to the prepared HarfBuzz source tree")
if(NOT HARFBUZZ_SRC_DIR OR NOT EXISTS "${HARFBUZZ_SRC_DIR}/src/harfbuzz-subset.cc")
    message(FATAL_ERROR
        "HARFBUZZ_SRC_DIR must point to the unpacked HarfBuzz source "
        "(missing ${HARFBUZZ_SRC_DIR}/src/harfbuzz-subset.cc)")
endif()

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

# HarfBuzz's amalgamated harfbuzz-subset.cc is generated from hb_base_sources +
# hb_subset_sources and therefore already contains the complete core HarfBuzz
# implementation. Compiling harfbuzz.cc alongside it would duplicate every core
# symbol (and HarfBuzz's singleton static state) in a single static archive.
add_library(harfbuzz STATIC "${HARFBUZZ_SRC_DIR}/src/harfbuzz-subset.cc")
target_include_directories(harfbuzz PUBLIC "${HARFBUZZ_SRC_DIR}/src")
target_compile_definitions(harfbuzz PRIVATE
        HAVE_SUBSET=1
        HAVE_OT=1
        HB_NO_MT
        HB_NO_ICU
        HB_NO_FREETYPE
        HB_NO_GLIB
        HB_NO_CORETEXT
        HB_NO_DIRECTWRITE
        HB_NO_GDI
        HB_NO_UNISCRIBE
        HB_NO_GRAPHITE
        HB_NO_WASM
)
target_compile_options(harfbuzz PRIVATE -O2 -fvisibility=hidden -fno-exceptions -fno-rtti)

add_library(hyperfonts_instancer SHARED hyperfonts_instancer_jni.cpp)
target_link_libraries(hyperfonts_instancer PRIVATE harfbuzz)
target_compile_options(hyperfonts_instancer PRIVATE -O2 -fvisibility=hidden -fno-rtti)
target_link_options(hyperfonts_instancer PRIVATE
        -Wl,-z,max-page-size=16384
        -Wl,-z,common-page-size=16384
        -Wl,--exclude-libs,ALL
)
