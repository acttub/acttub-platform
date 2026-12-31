package com.acttub.actingapi.reading.reading;

@FunctionalInterface
interface VoiceSynthesizer {
    byte[] synthesizePcm(String text, String geminiVoiceName);
}
