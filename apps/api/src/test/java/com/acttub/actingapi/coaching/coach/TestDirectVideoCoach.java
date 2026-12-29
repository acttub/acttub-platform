package com.acttub.actingapi.coaching.coach;

import com.acttub.actingapi.integration.media.FaceMosaic;
import com.acttub.actingapi.integration.observation.DirectVideoModel;
import com.acttub.actingapi.integration.storage.ObjectStorage;
import com.acttub.actingapi.platform.observability.FailureReporter;
import com.acttub.actingapi.platform.observability.LlmTelemetry;

/** 바꿀 설정만 골라 코치를 만든다. 설정을 바꿔도 이미 만들어 둔 코치는 그대로다. */
final class TestDirectVideoCoach {
    private final DirectVideoModel model;
    private final CoachVideoSource videos;
    private final ObjectStorage storage;
    private final FailureReporter failures;
    private final LlmTelemetry telemetry;
    private CoachPersonas personas;
    private CoachVideoCache cache;
    private CoachLayerOne layerOne;
    private FaceMosaic mosaic;
    private CoachReadingAudio audio;
    private CoachPro pro;
    private CoachProMemory memory;
    private DirectVideoModel compared;
    private int comparedShare;
    private boolean alternateProOnly;
    private DirectVideoModel classifier;
    private int history;
    private boolean stablePrefix;
    private boolean staticRulesInPrefix;
    private long tokenBudget;
    private boolean freeVideoFirstOnly;

    static TestDirectVideoCoach of(DirectVideoModel model, CoachVideoSource videos, ObjectStorage storage,
            FailureReporter failures, LlmTelemetry telemetry) {
        return new TestDirectVideoCoach(model, videos, storage, failures, telemetry);
    }

    private TestDirectVideoCoach(DirectVideoModel model, CoachVideoSource videos, ObjectStorage storage,
            FailureReporter failures, LlmTelemetry telemetry) {
        this.model = model;
        this.videos = videos;
        this.storage = storage;
        this.failures = failures;
        this.telemetry = telemetry;
    }

    TestDirectVideoCoach personas(CoachPersonas value) { personas = value; return this; }
    TestDirectVideoCoach cache(CoachVideoCache value) { cache = value; return this; }
    TestDirectVideoCoach layerOne(CoachLayerOne value) { layerOne = value; return this; }
    TestDirectVideoCoach withFaceMosaic(FaceMosaic value) { mosaic = value; return this; }
    TestDirectVideoCoach withReadingAudio(CoachReadingAudio value) { audio = value; return this; }
    TestDirectVideoCoach withAlternateProOnly(boolean enabled) { alternateProOnly = enabled; return this; }
    TestDirectVideoCoach withStablePrefix(boolean enabled) { stablePrefix = enabled; return this; }
    TestDirectVideoCoach withStaticRulesInPrefix(boolean enabled) { staticRulesInPrefix = enabled; return this; }
    TestDirectVideoCoach withVideoTokenBudget(long value) { tokenBudget = value; return this; }
    TestDirectVideoCoach withFreeVideoFirstOnly(boolean enabled) { freeVideoFirstOnly = enabled; return this; }

    TestDirectVideoCoach compared(DirectVideoModel value, int share) {
        compared = value;
        comparedShare = share;
        return this;
    }

    TestDirectVideoCoach withClassifier(DirectVideoModel value, int turns) {
        classifier = value;
        history = turns;
        return this;
    }

    TestDirectVideoCoach withProMemory(CoachPro pro, CoachProMemory memory) {
        this.pro = pro;
        this.memory = memory;
        return this;
    }

    DirectVideoCoach build() {
        var models = new DirectVideoCoach.ModelOptions(compared, comparedShare, alternateProOnly, classifier, history);
        var options = new DirectVideoCoach.ReplyOptions(stablePrefix, staticRulesInPrefix, tokenBudget, freeVideoFirstOnly);
        return new DirectVideoCoach(model, videos, storage, failures, telemetry, personas, cache, layerOne, mosaic,
                audio, pro, memory, models, options);
    }
}
