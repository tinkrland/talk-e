# talk-e: builds liblpac_jni.so out of the lpac checkout.
#
# only libeuicc is built (LPAC_BUILD_LIBEUICC_ONLY): the cli, the pcsc driver and
# the curl http driver are all desktop concerns. on android the apdu comes from
# omapi or a usb reader, and the http comes from okhttp, both over jni.

cmake_minimum_required(VERSION 3.22.1)

project(talke_lpac_jni LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# app/core-euicc/src/main/cpp -> app
get_filename_component(TALKE_APP_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../../.." ABSOLUTE)
set(TALKE_LPAC_DIR "${TALKE_APP_ROOT}/third_party/lpac" CACHE PATH "lpac source tree")

if(NOT EXISTS "${TALKE_LPAC_DIR}/euicc/euicc.h")
    message(FATAL_ERROR
        "lpac is not checked out at ${TALKE_LPAC_DIR}.\n"
        "run: git submodule update --init app/third_party/lpac")
endif()

set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
set(LPAC_BUILD_LIBEUICC_ONLY ON CACHE BOOL "" FORCE)
set(LPAC_DYNAMIC_LIBEUICC OFF CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF)

# lpac fetches cjson itself (network on first configure) unless USE_SYSTEM_DEPS
add_subdirectory("${TALKE_LPAC_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/lpac" EXCLUDE_FROM_ALL)

add_library(lpac_jni SHARED lpac_jni.cpp)

target_include_directories(lpac_jni PRIVATE "${TALKE_LPAC_DIR}")
target_link_libraries(lpac_jni PRIVATE euicc cjson-ext log)

target_compile_options(lpac_jni PRIVATE -Wall -Wextra -Wno-unused-parameter)
