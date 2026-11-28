package com.iotcom.commonsdk.download;

public class DownloadManager {
    public static native boolean setListener(Object listener);
    public static native void destroyListener();
    public static native boolean setDownloadEndPos(int index, int endPosType, long endPos);
    public static native boolean setFirstFrameStoragePath(int index, String path);
    public static native boolean downloadSessionLinkExist(int index);
    public static native int getLocalStreamFileDuration(String filePath);
    public static native int getLocalStreamFileSize(String filePath);
    public static native String getPausedFileID(String filePath);
    public static native boolean startDownloadHttp(
        int index,
        String filePath,
        String url,
        String quicUrl,
        String userName,
        String passWord,
        String deviceSn,
        int encryptMode,
        String psk,
        int offsetTime,
        int protoType,
        boolean isTls,
        float speed,
        boolean isSharedLink,
        String downloadExJson
    );
    public static native boolean startDownloadLocal(
        int index,
        String filePath,
        String url,
        String userName,
        String passWord,
        String deviceSn,
        int encryptMode,
        String psk,
        int offsetTime,
        int protoType,
        boolean isTls,
        float speed,
        String downloadExJson
    );
    public static native boolean stopDownload(int index);
}
