package com.acttub.actingapi.coaching.analysis.adapter;

import com.acttub.actingapi.coaching.analysis.adapter.media.VideoDurationProbe;
import com.acttub.actingapi.coaching.analysis.app.AnalysisProcessor;
import com.acttub.actingapi.coaching.analysis.app.SummaryAnalyzer;
import com.acttub.actingapi.coaching.analysis.app.VideoCompressor;
import com.acttub.actingapi.integration.media.GeminiVideoCompressor;
import com.acttub.actingapi.integration.observation.ObservationAnalyzer;
import com.acttub.actingapi.integration.observation.SpeechAnalyzer;
import com.acttub.actingapi.platform.observability.FailureReporter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 분석 체인의 배선. 여기 빈들의 소비자는 전부 이 클래스 안에서 닫힌다 —
 * {@code summaryAnalyzer} 하나가 나머지 넷을 받고, 그것을 받는 것이 {@code AnalysisWorker} 다.
 *
 * <p>📌 한때 이 설정 전체를 프로파일로 걷어내 스텁으로 갈아끼우는 모드가 있었지만
 * (`SOMA-403` 4단계에서 사라진 {@code contract} 프로파일), 대체를 다시 만든다면
 * {@code GeminiConfiguration} 의 설명을 먼저 읽는다.
 */
@Configuration(proxyBeanMethods = false)
class AnalysisConfiguration {

    @Bean
    VideoDurationProbe videoDurationProbe() {
        return new VideoDurationProbe();
    }

    @Bean
    VideoCompressor analysisVideoCompressor(GeminiVideoCompressor compressor) {
        return compressor::compress;
    }



    @Bean
    AnalysisProcessor summaryAnalyzer(
            VideoDurationProbe durationProbe,
            VideoCompressor compressor,
            ObservationAnalyzer observations,
            SpeechAnalyzer speech,
            FailureReporter failureReporter,
            // 코치가 첫 질문용 영상을 미리 올린다(SOMA-780). 객체 저장소가 없는 곳(로컬·테스트 기본 설정)에는 없다.
            org.springframework.beans.factory.ObjectProvider<com.acttub.actingapi.coaching.analysis.app.DirectVideoWarmup> warmup) {
        // 신형(three_layers_v1) 회차는 1층 분석을 하지 않는다 — 코치가 원본 영상을 직접 본다. 옛 회차만 1층 분석기로 간다.
        AnalysisProcessor analyzer = new SummaryAnalyzer(durationProbe, compressor, observations, speech, failureReporter);
        return new com.acttub.actingapi.coaching.analysis.app.DirectVideoPreparation(durationProbe, analyzer,
                warmup.getIfAvailable(() -> com.acttub.actingapi.coaching.analysis.app.DirectVideoWarmup.NONE));
    }
}
