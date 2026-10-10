# sherpa-onnx : le code natif lit les champs des configs et construit les résultats par JNI.
-keep class com.k2fsa.sherpa.onnx.** { *; }
# llama.cpp (native/llama) : le natif rappelle onPrompt/onPiece par leur nom.
-keep interface com.didyme.verbatim.engine.Llm$Listener { *; }
-keepclassmembers class * implements com.didyme.verbatim.engine.Llm$Listener { *; }
# LiteRT-LM : le natif rappelle les classes Kotlin par JNI ; gson lit les messages par réflexion.
-keep class com.google.ai.edge.litertlm.** { *; }
