cmake_minimum_required(VERSION 3.22.1)
project("jvirtu_native" LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(
    jvirtu-native
    SHARED
    jvirtu_native.cpp
    io_redirector.cpp
    plt_hook.cpp
)

target_compile_options(
    jvirtu-native
    PRIVATE
    -Wall
    -Wextra
    -Werror=return-type
    -fvisibility=hidden
)

find_library(log-lib log)

target_link_libraries(
    jvirtu-native
    ${log-lib}
    dl
)
