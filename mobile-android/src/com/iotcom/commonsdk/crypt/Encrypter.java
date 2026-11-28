package com.iotcom.commonsdk.crypt;

public class Encrypter {
    private long encHandle = 0;

    public static native long createEncrypter(int type);
    public static native boolean computeSecretKey(long handle, String key, byte[] outBuf, int[] outLen);
    public static native int destroyEncrypter(long handle);

    public int initEncrypter(int type) {
        this.encHandle = createEncrypter(type);
        return this.encHandle != 0 ? 0 : -1;
    }

    public boolean computeSecretKey(String key, byte[] outBuf, int[] outLen) {
        if (this.encHandle == 0) {
            return false;
        }
        return computeSecretKey(this.encHandle, key, outBuf, outLen);
    }

    public void destroyEncrypter() {
        if (this.encHandle != 0) {
            destroyEncrypter(this.encHandle);
            this.encHandle = 0;
        }
    }

    public static String deriveMode1Key(String md5Lower) {
        try {
            Encrypter enc = new Encrypter();
            enc.initEncrypter(0);
            byte[] buf = new byte[1024];
            int[] len = new int[]{1024};
            boolean ok = enc.computeSecretKey(md5Lower, buf, len);
            enc.destroyEncrypter();
            if (ok && len[0] > 0 && len[0] <= 1024) {
                return new String(buf, 0, len[0], java.nio.charset.StandardCharsets.UTF_8);
            }
        } catch (Throwable ignored) {
        }
        return md5Lower;
    }
}
