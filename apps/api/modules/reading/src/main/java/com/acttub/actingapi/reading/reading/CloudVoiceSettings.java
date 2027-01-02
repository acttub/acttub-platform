package com.acttub.actingapi.reading.reading;

/** 고품질 목소리의 한도. 모델·키는 엔진({@link VoiceEngine})이 갖는다. */
record CloudVoiceSettings(int dailyLineCap, int monthlyLineCap, int proMonthlyLineCap) {
}
