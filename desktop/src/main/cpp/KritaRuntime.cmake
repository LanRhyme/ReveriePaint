# SPDX-License-Identifier: GPL-3.0-or-later
# The generated export headers and shared objects must come from the same desktop build.
if(NOT CMAKE_SYSTEM_NAME STREQUAL "Linux" OR NOT EXISTS "${KRITA_BUILD}/CMakeCache.txt")
    message(FATAL_ERROR "KRITA_BUILD must point to a configured Linux Krita build directory")
endif()
file(STRINGS "${KRITA_BUILD}/CMakeCache.txt" source REGEX "^CMAKE_HOME_DIRECTORY:INTERNAL=")
string(REGEX REPLACE "^CMAKE_HOME_DIRECTORY:INTERNAL=" "" source "${source}")
find_package(Qt6 REQUIRED COMPONENTS Core)
find_package(KF6I18n REQUIRED)
target_compile_definitions(reverie_desktop PRIVATE REVERIE_KRITA)
set_source_files_properties(DesktopKrita.cpp PROPERTIES COMPILE_OPTIONS "-fno-operator-names")
target_include_directories(reverie_desktop SYSTEM PRIVATE
    "${source}/libs/image" "${source}/libs/global"
    "${KRITA_BUILD}/libs/image" "${KRITA_BUILD}/libs/global" "${KRITA_BUILD}")
target_link_libraries(reverie_desktop PRIVATE
    "${KRITA_BUILD}/bin/libkritaimage.so" "${KRITA_BUILD}/bin/libkritaglobal.so" Qt6::Core KF6::I18n)
set_target_properties(reverie_desktop PROPERTIES BUILD_WITH_INSTALL_RPATH ON INSTALL_RPATH "$ORIGIN")
