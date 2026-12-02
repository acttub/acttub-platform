package com.acttub.actingapi.reading.reading.app;

public interface CloudVoiceStorage {
    boolean configured();
    void upload(String key, byte[] wav);
    String playbackUrl(String key, int expiresInSeconds);
}
