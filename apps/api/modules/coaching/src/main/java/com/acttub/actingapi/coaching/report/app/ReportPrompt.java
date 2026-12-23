package com.acttub.actingapi.coaching.report.app;


import com.acttub.actingapi.platform.observability.LlmPrompt;
import com.acttub.actingapi.platform.resource.AppResources;

public final class ReportPrompt {

    private static final String ANALYSIS = load("/report/report-analysis-prompt.txt");
    private static final String EXPRESSION = load("/report/report-expression-prompt.txt");

    private ReportPrompt() {
    }

    public static String select(String reportType) {
        return "expression".equals(reportType) ? EXPRESSION : ANALYSIS;
    }

    /** 기록에 잇는 고정 본문. 이름은 프롬프트 갈래로만 정해 바깥에서 온 값이 프롬프트 이름을 늘리지 못하게 한다. */
    static LlmPrompt template(String reportType) {
        return "expression".equals(reportType)
                ? new LlmPrompt("report.expression", EXPRESSION) : new LlmPrompt("report.analysis", ANALYSIS);
    }

    private static String load(String resource) {
        String value = AppResources.text(resource);
        return value.endsWith("\n") ? value.substring(0, value.length() - 1) : value;
    }
}
