package com.acttub.actingapi.reading.reading.app;

import java.time.OffsetDateTime;

/** 고품질 목소리의 무료 기간과 한도. 모델·키는 엔진({@link VoiceEngine})이 갖는다. */
public record CloudVoiceSettings(OffsetDateTime freeUntil, int dailyLineCap, int monthlyLineCap, int proMonthlyLineCap) {
}
