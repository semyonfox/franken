# PDFBox checks for the optional JPEG 2000 codec at runtime. previews use PdfRenderer
-dontwarn com.gemalto.jp2.JP2Decoder
-dontwarn com.gemalto.jp2.JP2Encoder

# its public-key security handler is registered by reflection even for plain PDFs
# encrypted files are rejected and ink signatures don't use a certificate
-dontwarn org.bouncycastle.asn1.**
-dontwarn org.bouncycastle.cms.**
-dontwarn org.bouncycastle.cert.**
-dontwarn org.bouncycastle.jce.provider.BouncyCastleProvider
-dontwarn org.bouncycastle.util.Arrays

# tesseract4android ships no consumer rules. its static initialiser calls nativeClassInit, which
# looks up onProgressValues by name and signature, so the class fails to load if R8 drops or
# renames it. only called from native code so R8 sees it as unused. @Keep upstream covers this
# only while androidx's annotation rules are on the classpath, so don't rely on it.
# the Java_com_googlecode_* JNI names are already kept by the default file's native <methods> rule
-keepclassmembers class com.googlecode.tesseract.android.TessBaseAPI {
    void onProgressValues(int, int, int, int, int, int, int, int, int);
}
