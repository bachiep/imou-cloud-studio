package com.iotcom.commonsdk.talk;

public class NativeAudioTalker {
    public static native long createAudioTalker(String json);
    public static native void destroyAudioTalker(long handle);
    public static native boolean enableTalkVideo(long handle, boolean enable);
    public static native int getPreLinkStatus(long handle);
    public static native String getReportData(long handle);
    public static native int getStreamMode(long handle);
    public static native boolean isOptHandleOK(long handle, String key);
    public static native boolean isShareLink(long handle);
    public static native int playSound(long handle);
    public static native boolean pushMediaData(long handle, int type, byte[] data, int len, boolean flag);
    public static native boolean setAceDebugSavePath(long handle, String path);
    public static native boolean setAecEnable(long handle, boolean enable);
    public static native boolean setAudioRecScaling(long handle, float scale);
    public static native boolean setHardwareAecEnable(long handle, boolean enable);
    public static native int setListener(long handle, Object listener);
    public static native boolean setSpeechChange(long handle, boolean enable, int type, float pitch);
    public static native boolean setTalkAudioSaveTimeLimit(long handle, int limitSec);
    public static native int startSampleAudio(long handle);
    public static native int startTalk(long handle);
    public static native boolean startTalkStream(long handle, String url);
    public static native boolean startTalkStreamEx(long handle, String url, String ext);
    public static native int stopSampleAudio(long handle);
    public static native int stopSound(long handle);
    public static native void stopTalk(long handle);
}
