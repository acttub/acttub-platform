package com.acttub.actingapi.content.audition.app;

import java.time.LocalDate;
import java.util.List;

import com.acttub.actingapi.content.audition.domain.AuditionPosting;

/**
 * 출처의 목록 페이지·RSS 를 읽어 오는 바깥 의존(네트워크). 목록만 열고 상세 페이지는 열지 않는다. 출처가 답하지 않거나
 * 목록 구조가 바뀌었으면 예외를 던진다 — 부르는 쪽이 External Failure 로 보고하고 다음 출처로 간다.
 */
public interface AuditionSources {

    /** {@code today}(KST) 는 시각만 적힌 게시일을 날짜로 읽을 때 쓴다. */
    Reading read(String source, LocalDate today);

    /**
     * 목록 한 번을 읽은 결과.
     *
     * @param postings 읽은 공고
     * @param candidates 공고로 본 줄 수
     * @param dropped 그 가운데 번호나 게시일을 못 읽어 버린 줄 수
     * @param unreadDeadlines 마감 칸에 글이 있는데 날짜로 못 읽은 공고 수
     */
    record Reading(List<AuditionPosting> postings, int candidates, int dropped, int unreadDeadlines) {

        /** 출처의 칸 모양이 바뀐 것으로 보이는가. */
        boolean suspicious() {
            return unreadDeadlines > 0 || dropped * 2 > candidates;
        }
    }
}
