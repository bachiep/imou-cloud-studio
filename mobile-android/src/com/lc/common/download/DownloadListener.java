package com.lc.common.download;

public interface DownloadListener {
    void onDevPassword(int index, String deviceSn, String pid, String password, String userName);
    void onDevPasswordStart(int index);
    void onDownloadReceiveData(int index, int dataLen);
    void onDownloadState(int index, String code, int type);
    void onRecvImageFrame(int index, byte[] data, String info);
}
