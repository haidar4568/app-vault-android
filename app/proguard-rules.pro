# JC App Store uses only the Android framework; components are kept by the manifest rules R8 generates.
-keep class com.jclicktv.appvault.GoldProgressView { <init>(android.content.Context, android.util.AttributeSet); }
