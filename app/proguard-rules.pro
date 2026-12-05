# 项目专用 ProGuard / R8 规则。
#
# 当前 release 构建 minifyEnabled = false（课程项目，APK 体积不敏感），
# 所以这些规则暂时不会生效——但写在这里是为了「将来打开混淆时不会崩」：
# 本项目有几个地方依赖「类名/方法名不能被改」，混淆后必须显式保留。

# ---------------------------------------------------------------------------
# 1. 崩溃栈可读性
# ---------------------------------------------------------------------------
# 保留行号，否则线上堆栈只有混淆后的方法名，定位不到源码行。
-keepattributes SourceFile,LineNumberTable
# 行号保留后把原始文件名抹掉，避免暴露源码路径。
-renamesourcefileattribute SourceFile

# ---------------------------------------------------------------------------
# 2. 反射与系统回调入口
# ---------------------------------------------------------------------------
# AndroidManifest 里声明的四大组件由 AGP 自动保留，这里补充的是
# 「靠反射实例化」的组件：BroadcastReceiver / Service / JobService 的
# onReceive / onStartCommand / onStartJob 都是系统回调，签名不能改。
-keepclassmembers class * extends android.content.BroadcastReceiver {
    public void onReceive(android.content.Context, android.content.Intent);
}
-keepclassmembers class * extends android.app.Service {
    public int onStartCommand(android.content.Intent, int, int);
}
-keepclassmembers class * extends android.app.job.JobService {
    public boolean onStartJob(android.app.job.JobParameters);
    public boolean onStopJob(android.app.job.JobParameters);
}

# ---------------------------------------------------------------------------
# 3. 自定义 View（布局 XML 里按全限定类名引用）
# ---------------------------------------------------------------------------
# 布局里写 <com.jzteam.ledger.xxx.CustomView> 时，类名被混淆会导致
# 运行时 InflateException。
-keep class com.jzteam.ledger.** extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

# ---------------------------------------------------------------------------
# 4. 数据模型与序列化
# ---------------------------------------------------------------------------
# MonthStats 的 toRecord/fromRecord 用 "|" 拼字符串存取 SharedPreferences，
# 字段名不参与序列化（只按顺序），但保留类结构便于排查问题。
-keep class com.jzteam.ledger.stats.MonthStats { *; }
-keep class com.jzteam.ledger.db.Bill { *; }

# ---------------------------------------------------------------------------
# 5. 枚举
# ---------------------------------------------------------------------------
# PasswordUtils.Match / Prefs.CategoryNameError / Prefs.Result 用到 values()、
# valueOf()，混淆后方法名变化会抛 NoSuchMethodError。
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# ---------------------------------------------------------------------------
# 6. org.json 是系统自带的，不需要额外规则；
#    HttpURLConnection / SecretKeyFactory 同理（Android SDK 内的类不会被混淆）。
# ---------------------------------------------------------------------------
