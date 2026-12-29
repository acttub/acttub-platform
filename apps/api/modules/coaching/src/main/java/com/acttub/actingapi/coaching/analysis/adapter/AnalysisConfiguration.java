package com.acttub.actingapi.coaching.analysis.adapter;

import com.acttub.actingapi.coaching.analysis.adapter.media.VideoDurationProbe;
import com.acttub.actingapi.coaching.analysis.app.AnalysisProcessor;
import com.acttub.actingapi.coaching.analysis.app.DirectVideoPreparation;
import com.acttub.actingapi.coaching.analysis.app.DirectVideoWarmup;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 올린 영상을 코치가 볼 수 있게 준비하는 일의 배선. 그것을 부르는 것은 {@code AnalysisWorker} 다. */
@Configuration(proxyBeanMethods = false)
class AnalysisConfiguration {

    @Bean
    VideoDurationProbe videoDurationProbe() {
        return new VideoDurationProbe();
    }

    /** 코치가 첫 질문용 영상을 미리 올린다(SOMA-780). 객체 저장소가 없는 곳(로컬·테스트 기본 설정)에는 없다. */
    @Bean
    AnalysisProcessor directVideoPreparation(ObjectProvider<DirectVideoWarmup> warmup) {
        return new DirectVideoPreparation(warmup.getIfAvailable(() -> DirectVideoWarmup.NONE));
    }
}
