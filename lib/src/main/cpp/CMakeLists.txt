cmake_minimum_required(VERSION 3.22.1)

project(va_native LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

add_library(
    va++
    SHARED
    va_jni.cpp
    path_utils.cpp
    io_redirect.cpp
    elf_hook.cpp
    io_hooks.cpp
    runtime_bridge.cpp
)

target_include_directories(va++ PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})

target_compile_options(
    va++
    PRIVATE
    -O2
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
    -Wall
    -Wextra
    -Wno-unused-parameter
)

target_link_options(
    va++
    PRIVATE
    -Wl,--gc-sections
    -Wl,-z,max-page-size=16384
)

find_library(log-lib log REQUIRED)
find_library(dl-lib dl REQUIRED)

target_link_libraries(
    va++
    PRIVATE
    ${log-lib}
    ${dl-lib}
)
