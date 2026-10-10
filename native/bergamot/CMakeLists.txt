# libbergamot-jni.so : moteur de traduction Bergamot (Mozilla) + pont JNI pour com.didyme.verbatim.engine.Bergamot.
# Compilé hors Gradle par build.sh (long) ; les .so vont dans app/src/main/jniLibs/<abi>/.
cmake_minimum_required(VERSION 3.22)
project(bergamot_jni CXX C)

set(BERGAMOT_SRC "" CACHE PATH "Dossier inference/ de mozilla/translations")
set(GIT_SUBMODULE OFF CACHE BOOL "" FORCE)        # sous-modules déjà initialisés à la main (sans emsdk/fbgemm/nccl)
set(COMPILE_TESTS OFF CACHE BOOL "" FORCE)
set(SSPLIT_COMPILE_LIBRARY_ONLY ON CACHE BOOL "" FORCE)
set(SSPLIT_USE_INTERNAL_PCRE2 ON CACHE BOOL "" FORCE)  # pas de pcre2 dans le NDK
set(COMPILE_LIBRARY_ONLY ON CACHE BOOL "" FORCE)
set(USE_MKL OFF CACHE BOOL "" FORCE)
set(USE_DOXYGEN OFF CACHE BOOL "" FORCE)
set(COMPILE_CUDA OFF CACHE BOOL "" FORCE)
add_subdirectory(${BERGAMOT_SRC} bergamot EXCLUDE_FROM_ALL)

# Marian déclare ses définitions (ARM, USE_RUY_SGEMM, USE_INTGEMM…) au niveau de SON dossier seulement ;
# le code Bergamot qui inclut ses en-têtes doit compiler avec les mêmes, sinon les en-têtes divergent.
get_directory_property(MARIAN_DEFS DIRECTORY ${BERGAMOT_SRC}/marian-fork COMPILE_DEFINITIONS)
get_directory_property(MARIAN_OPTS DIRECTORY ${BERGAMOT_SRC}/marian-fork COMPILE_OPTIONS)
message(STATUS "Définitions Marian : ${MARIAN_DEFS}")
target_compile_definitions(bergamot-translator-source PUBLIC ${MARIAN_DEFS})
target_compile_options(bergamot-translator-source PUBLIC ${MARIAN_OPTS})

add_library(bergamot-jni SHARED jni.cpp)
target_link_libraries(bergamot-jni PRIVATE bergamot-translator-source log)
target_include_directories(bergamot-jni PRIVATE ${BERGAMOT_SRC}/src)
# Taille : symboles retirés, sections inutilisées éliminées.
target_link_options(bergamot-jni PRIVATE -Wl,--gc-sections -Wl,--strip-all -Wl,-z,max-page-size=16384)
