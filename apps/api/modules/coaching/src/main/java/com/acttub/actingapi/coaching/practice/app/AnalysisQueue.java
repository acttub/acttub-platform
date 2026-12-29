package com.acttub.actingapi.coaching.practice.app;

/** 분석 작업을 넣고 확정한 뒤 부른다. 듣는 쪽은 다음 주기를 기다리지 않고 바로 집는다. 놓쳐도 주기가 집는다. */
@FunctionalInterface
public interface AnalysisQueue {
    AnalysisQueue NONE = () -> { };

    void added();
}
