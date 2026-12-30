# PDFBox: optionaler JPEG2000-Decoder ist nicht eingebunden.
-dontwarn com.gemalto.jp2.**
-keep class com.tom_roush.** { *; }
# ONNX Runtime ruft die Java-Klassen aus nativem Code auf.
-keep class ai.onnxruntime.** { *; }
