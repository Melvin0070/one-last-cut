cmake_minimum_required(VERSION 3.22.1)
project(olc_qnn_shim C)

add_library(olc_qnn_shim SHARED olc_qnn_shim.c)
target_compile_options(olc_qnn_shim PRIVATE -Wall -Wextra -Werror -fvisibility=hidden)
# LiteRT and the delegate are found with dlsym at run time, so nothing from their packages is linked here.
target_link_libraries(olc_qnn_shim PRIVATE dl)
target_link_options(olc_qnn_shim PRIVATE -Wl,-z,max-page-size=16384)
