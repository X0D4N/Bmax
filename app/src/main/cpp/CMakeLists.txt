cmake_minimum_required(VERSION 3.22.1)
project(bmax_cactus CXX)

set(CACTUS_DIR ${CMAKE_CURRENT_SOURCE_DIR}/cactus/${ANDROID_ABI})

add_library(cactus STATIC IMPORTED)
set_target_properties(cactus PROPERTIES IMPORTED_LOCATION ${CACTUS_DIR}/libcactus.a)

add_library(bmax_cactus SHARED cactus_jni.cpp)
target_include_directories(bmax_cactus PRIVATE ${CACTUS_DIR})
target_compile_options(bmax_cactus PRIVATE -O2 -fvisibility=hidden)
# 16 KB page alignment is required for Android 15+ devices.
target_link_options(bmax_cactus PRIVATE -Wl,-z,max-page-size=16384)
target_link_libraries(bmax_cactus cactus log m)
