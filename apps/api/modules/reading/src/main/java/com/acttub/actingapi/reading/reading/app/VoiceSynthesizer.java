package com.acttub.actingapi.reading.reading.app;

@FunctionalInterface
public interface VoiceSynthesizer {
    byte[] synthesizePcm(String text, String geminiVoiceName);
}
