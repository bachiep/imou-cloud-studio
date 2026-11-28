package com.iotcom.commonsdk.log;

public class LCLogger {
    public static native void d(String tag, String msg);
    public static native void e(String tag, String msg);
    public static native void f(String tag, String msg);
    public static native void i(String tag, String msg);
    public static native void w(String tag, String msg);
    public static native void setCommonLogLevel(int level, String path);
    public static native void setExtendLogLevel(int level);
    public static native void setLogFile(String path, int maxSize, int maxCount);
    public static native void setLogLevel(int level, String path);
}
