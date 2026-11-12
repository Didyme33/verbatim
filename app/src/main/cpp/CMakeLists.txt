cmake_minimum_required(VERSION 3.22)
project(reservefs C)
add_library(reservefs SHARED reserve_fs.c)
target_link_libraries(reservefs log dl)
