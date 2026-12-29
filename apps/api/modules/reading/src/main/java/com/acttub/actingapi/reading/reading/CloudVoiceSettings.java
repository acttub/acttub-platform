package com.acttub.actingapi.reading.reading;

import java.time.OffsetDateTime;

/** 고품질 목소리의 무료 기간과 한도. 모델·키는 엔진({@link VoiceEngine})이 갖는다. */
class CloudVoiceSettings {
    private final OffsetDateTime freeUntil;
    private final int dailyLineCap;
    private final int monthlyLineCap;
    private final int proMonthlyLineCap;

    CloudVoiceSettings(OffsetDateTime freeUntil, int dailyLineCap, int monthlyLineCap, int proMonthlyLineCap) {
        this.freeUntil = freeUntil;
        this.dailyLineCap = dailyLineCap;
        this.monthlyLineCap = monthlyLineCap;
        this.proMonthlyLineCap = proMonthlyLineCap;
    }

    OffsetDateTime freeUntil() {
        return freeUntil;
    }

    int dailyLineCap() {
        return dailyLineCap;
    }

    int monthlyLineCap() {
        return monthlyLineCap;
    }

    int proMonthlyLineCap() {
        return proMonthlyLineCap;
    }
}
