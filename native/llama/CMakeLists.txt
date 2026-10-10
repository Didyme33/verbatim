# libllama-jni.so : llama.cpp (CPU) + pont JNI pour com.didyme.verbatim.engine.Llm (TranslateGemma).
# Compilé hors Gradle par build.sh ; les .so vont dans app/src/main/jniLibs/<abi>/.
cmake_minimum_required(VERSION 3.22)
project(llama_jni C CXX)

set(LLAMA_SRC "" CACHE PATH "Sources de llama.cpp")
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)          # aucun accès réseau
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)         # threads ggml internes, pas de libomp à embarquer
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
add_subdirectory(${LLAMA_SRC} llama EXCLUDE_FROM_ALL)

add_library(llama-jni SHARED jni.cpp)
target_link_libraries(llama-jni PRIVATE llama log)
target_link_options(llama-jni PRIVATE -Wl,--gc-sections -Wl,--strip-all -Wl,-z,max-page-size=16384)
