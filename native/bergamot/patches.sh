#!/bin/sh
# Correctifs locaux de mozilla/translations/inference (69455ac) pour le NDK r29 (clang récent).
# Idempotent ; à relancer après un nouveau clone.
set -e
SRC=${BERGAMOT_SRC:-/data/src/moz-translations/inference}
# 1. sentencepiece : cast de -1 vers une enum sans type sous-jacent refusé en constexpr.
sed -i 's/  constexpr unicode_script::ScriptType kAnyType =/  const unicode_script::ScriptType kAnyType =/' \
  "$SRC/marian-fork/src/3rd_party/sentencepiece/src/trainer_interface.cc"
# 2. simd_utils : fesetround/FE_* utilisés sans <fenv.h> (le NDK ne l'inclut pas via <math.h>).
F="$SRC/marian-fork/src/3rd_party/simd_utils/simd_utils.h"
grep -q '#include <fenv.h>' "$F" || sed -i 's/^#include <math.h>\r\?$/#include <math.h>\r\n#include <fenv.h>\r/' "$F"  # fichier en CRLF
# 3. faiss (x86_64) : intrinsèques SSE utilisés sans <immintrin.h> (inclus implicitement ailleurs qu'avec le NDK).
F="$SRC/marian-fork/src/3rd_party/faiss/VectorTransform.cpp"
grep -q '#include <immintrin.h>' "$F" || sed -i 's|^#include "common/logging.h"$|#include "common/logging.h"\n#ifdef __SSE__\n#include <immintrin.h>\n#endif|' "$F"
# 4. onnxjs (sgemm de la variante x86_64 de l'émulateur) : size_t sans <cstddef>.
for F in $(grep -rl size_t --include=*.h --include=*.cpp "$SRC/marian-fork/src/3rd_party/onnxjs/src/wasm-ops"); do
  grep -q '#include <cstddef>' "$F" || sed -i '1i #include <cstddef>' "$F"
done
