# JNI constructs these configurations and calls their named methods/fields.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keep class xusu616.vormor.scantranslate.backend.NativeSpeechCallback { *; }

# OpenCV and Tesseract expose JNI entry points through their Java wrappers.
-keep class org.opencv.** { *; }
-keep class com.googlecode.tesseract.android.** { *; }

# app_process invokes this public main entry point by name outside the Android lifecycle.
-keep class xusu616.vormor.scantranslate.service.RootStatusBarMain {
    public static void main(java.lang.String[]);
}
