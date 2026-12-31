# 保留应用自身全部类（防止 ViewModelProvider / Compose / 反射构造器被 R8 混淆或裁剪导致闪退）
-keep class com.shuhui.reader.** { *; }

# 保留所有 ViewModel 子类及其构造函数（AndroidViewModel(Application) 依赖反射实例化）
-keep class * extends androidx.lifecycle.ViewModel {
    public <init>(...);
}
-keep class * extends androidx.lifecycle.AndroidViewModel {
    public <init>(android.app.Application);
}

# 保留 Sherpa-ONNX 离线听书 JNI 与模型配置类
-keep class com.k2fsa.sherpa.onnx.** { *; }

# 保留 llama-android 离线翻译 JNI 类
-keep class dev.ffmpegkit.llama.** { *; }

# 保留液态玻璃与连续曲率渲染库（含 RuntimeShader / RenderEffect JNI 调用）
-keep class top.yukonga.miuix.** { *; }

# 保留所有 native 方法及所属类名
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# 保留注解、泛型签名、行号等运行时与排查元数据
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable

# OkHttp / Okio / Jsoup 常见无关可选依赖警告屏蔽
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.jsoup.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.bouncycastle.**
