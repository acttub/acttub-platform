package com.acttub.actingapi.coaching.coach.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 모델 답에서 배우에게 보일 말만 남기는 글 규칙. */
class CoachReplyTextTest {

    @Test void aThinkingNoteWithoutItsOpeningTagIsStillHidden() {
        var parsed = CoachReplyText.parse("이번 목표: 정리\n글자 수: 맞아요, 그거예요. (20자)\n</생각>\n\n<다음 테이크>눈을 보며 말하기</다음 테이크>\n맞아요, 그거예요.\n눈을 보며 말해 봐도 좋아요.");
        assertThat(parsed.message()).isEqualTo("맞아요, 그거예요.\n눈을 보며 말해 봐도 좋아요.");
    }

    @Test void theFirstReplyKeepsOnlyItsQuestionAndAnUnearnedAgreementIsDropped() {
        assertThat(CoachReplyText.onlyFirstQuestion("어머, 비프 연기군요. 도전적인 작품이죠.\n\n이 장면에서 아버지는 어디서 듣고 있었어요?"))
                .isEqualTo("이 장면에서 아버지는 어디서 듣고 있었어요?");
        assertThat(CoachReplyText.onlyFirstQuestion("이 장면에서 뭘 얻어 내고 싶었어요?")).isEqualTo("이 장면에서 뭘 얻어 내고 싶었어요?");
        assertThat(CoachReplyText.withoutAgreement("맞아요, 그거예요.\n처음부터 끝까지 엄마를 보며 따져 봐도 좋아요."))
                .isEqualTo("처음부터 끝까지 엄마를 보며 따져 봐도 좋아요.");
        assertThat(CoachReplyText.withoutAgreement("맞아요.")).isEqualTo("맞아요.");
    }

    /** 10/27 dev 실제 녹음: 두 문장짜리 대사의 앞 문장과 여는 따옴표가 빠진 다음 테이크를 대본 줄 그대로 되살린다. */
    @Test void aReadingTakeIsRestoredToTheWholeScriptLine() {
        String material = "[리딩 녹음]\n[소리 안 줄별 시간]\n- 녹음 1: 0:00~0:03 \"안녕.\"\n"
                + "- 녹음 2: 0:04~0:09 \"그래서 더 말하기 싫었어. 네가 그걸 아니까.\"\n[서버가 잰 소리]\n";
        assertThat(CoachReplyText.readingTake("네가 그걸 아니까.\"에서 윤서가 걱정하지 않게 달래며 말해 봐도 좋아요", material))
                .isEqualTo("\"그래서 더 말하기 싫었어. 네가 그걸 아니까.\"에서 윤서가 걱정하지 않게 달래며 말해 봐도 좋아요");
        assertThat(CoachReplyText.readingTake("“그래서 더\n말하기 싫었어. 네가 그걸 아니까.”에서 달래기", material))
                .isEqualTo("\"그래서 더 말하기 싫었어. 네가 그걸 아니까.\"에서 달래기");
        assertThat(CoachReplyText.readingTake("상대를 보며 말해 봐도 좋아요", material)).as("대본 줄과 안 겹치면 그대로")
                .isEqualTo("상대를 보며 말해 봐도 좋아요");
    }

    /** 10/27 dev 합성 음성 시험: 정리 끝에 해요체가 아닌 다음 테이크 메모가 붙어 보였다. */
    @Test void aReadingWrapDropsAPlainMemoTail() {
        assertThat(CoachReplyText.withoutPlainTail("\"괜찮아, 진짜 괜찮다니까\"에서 웃으며 보내 봐요.\n영상으로 찍으면 더 깊게 코칭할 수 있어요.\n"
                + "\"나 혼자서도 잘 지내\"까지 웃으며 보내 주기."))
                .isEqualTo("\"괜찮아, 진짜 괜찮다니까\"에서 웃으며 보내 봐요.\n영상으로 찍으면 더 깊게 코칭할 수 있어요.");
        assertThat(CoachReplyText.withoutPlainTail("영상으로 찍어 볼래요?")).isEqualTo("영상으로 찍어 볼래요?");
        assertThat(CoachReplyText.withoutPlainTail("웃으며 보내 주기.")).as("다 떼면 그대로").isEqualTo("웃으며 보내 주기.");
        assertThat(CoachReplyText.withoutPlainTail("\"가지 마\"에서 붙잡아 봐도 좋아요.\n영상으로 올리면 더 깊게 볼게요.")).as("그대로")
                .isEqualTo("\"가지 마\"에서 붙잡아 봐도 좋아요.\n영상으로 올리면 더 깊게 볼게요.");
    }

    @Test void quotesTheActorNeverWroteAreDropped() {
        String actor = "\"어여쁘다는 말은 취소해\" 이 대사요";
        assertThat(CoachReplyText.withoutUngroundedQuotes("\"취소해\"에서 따져 봐도 좋아요.", actor))
                .isEqualTo("\"취소해\"에서 따져 봐도 좋아요.");
        assertThat(CoachReplyText.withoutUngroundedQuotes("지안은 숨기는 사람이에요. \"고마워요\"에서 눌러 말해 봐도 좋아요.", actor))
                .isEqualTo("지안은 숨기는 사람이에요.");
        assertThat(CoachReplyText.withoutUngroundedQuotes("\"고마워요\"에서 눌러 말해 봐도 좋아요.", actor))
                .as("근거 없는 대사만 있으면 그 말을 다시 노출하지 않는다").isEqualTo("이 부분은 말해 준 내용만으로는 판단하기 어려워요.");
        assertThat(CoachReplyText.withoutUngroundedQuotes("", actor)).isEmpty();
        assertThat(CoachReplyText.withoutUngroundedQuotes("따옴표 없는 말이에요.", null)).isEqualTo("따옴표 없는 말이에요.");
    }

    @Test void talkDropsSentencesThatPromiseAResult() {
        // 10/27 dev 재생 원문.
        String reply = "직접 소리 내어 읽어 주긴 어렵지만, 팁은 줄 수 있어요.\n\"남편 이야기는 얼마든지 받습니다\"를 마치 엄청난 비밀을 허락해 주듯 장난스럽게 던져 보세요.\n꽁트의 재미가 훨씬 더 잘 느껴질 거예요.";
        assertThat(CoachReplyText.withoutPromises(reply)).isEqualTo(
                "직접 소리 내어 읽어 주긴 어렵지만, 팁은 줄 수 있어요.\n\"남편 이야기는 얼마든지 받습니다\"를 마치 엄청난 비밀을 허락해 주듯 장난스럽게 던져 보세요.");
        assertThat(CoachReplyText.withoutPromises("이렇게 해 봐요. 훨씬 자연스러워질 거예요! 어때요?")).isEqualTo("이렇게 해 봐요. 어때요?");
        assertThat(CoachReplyText.withoutPromises("훨씬 나아질 거예요.")).as("한 문장뿐이면 둔다").isEqualTo("훨씬 나아질 거예요.");
        assertThat(CoachReplyText.promises("그 장면에서 해 볼 거예요?")).as("물음은 둔다").isFalse();
        assertThat(CoachReplyText.promises("\"내가 갈 거예요.\"")).as("따옴표 대사는 둔다").isFalse();
        assertThat(CoachReplyText.promises("상대가 웃는 거예요.")).as("ㄹ 받침이 아니면 둔다").isFalse();
        assertThat(CoachReplyText.promises("상대에게 더 잘 들릴 거예요.")).isTrue();
    }

    @Test
    @DisplayName("무료 마지막 응답의 인정 말은 앞선 코치 말에서 이미 썼을 때만 뗀다")
    void theFreeLastReplyDropsAnAgreementOnlyWhenItWasAlreadyUsed() {
        String reply = "맞아요, 그거예요.\n\"오라이\"를 짧게 끊고 한 템포 쉬어 보세요.";
        assertThat(CoachReplyText.withoutRepeatedAgreement(reply, List.of("첫 질문", "맞아요, 그거예요.\n쉬는 곳을 만들어 봐도 좋아요.")))
                .isEqualTo("\"오라이\"를 짧게 끊고 한 템포 쉬어 보세요.");
        assertThat(CoachReplyText.withoutRepeatedAgreement(reply, List.of("첫 질문", "쉬는 곳을 만들어 봐도 좋아요.")))
                .as("앞에 없던 인정 말이면 그대로").isEqualTo(reply);
        assertThat(CoachReplyText.withoutRepeatedAgreement("다음 테이크에서 확인해 봐요.", List.of("맞아요, 그거예요.")))
                .isEqualTo("다음 테이크에서 확인해 봐요.");
    }

    @Test void placeholdersBecomeWords() {
        assertThat(CoachReplyText.withoutPlaceholders("이 장면에서 [상대]는 어디서 어떤 얼굴로 듣고 있었어요?"))
                .isEqualTo("이 장면에서 상대는 어디서 어떤 얼굴로 듣고 있었어요?");
        assertThat(CoachReplyText.withoutPlaceholders("[인물]은 [상대]한테서 뭘 얻고 싶었어요?"))
                .isEqualTo("이 인물은 상대한테서 뭘 얻고 싶었어요?");
        assertThat(CoachReplyText.withoutPlaceholders("\"[웃음]\" 뒤에요")).isEqualTo("\"[웃음]\" 뒤에요");
    }

    @Test void textTrimmingKeepsTheOriginalWhenNothingWouldRemain() {
        assertThat(CoachReplyText.onlyFirstQuestion("말끝이 길어요.\n다음에 봐요.")).isEqualTo("말끝이 길어요.\n다음에 봐요.");
        assertThat(CoachReplyText.withoutQuestions("왜요? 정말요?")).isEqualTo("왜요? 정말요?");
        assertThat(CoachReplyText.firstQuestionOnly("말끝이 길어요. 왜요?")).isEqualTo("말끝이 길어요. 왜요?");
        assertThat(CoachReplyText.withoutEcho("한 문장뿐이에요.", "한 문장뿐이에요")).isEqualTo("한 문장뿐이에요.");
        assertThat(CoachReplyText.withoutEcho("가. 나.", null)).isEqualTo("가. 나.");
        assertThat(CoachReplyText.withoutEcho("붙잡고 싶었는데 애원하긴 싫었군요. 말끝을 봐요.", "붙잡고 싶었는데 애원하긴 싫었어"))
                .isEqualTo("말끝을 봐요.");
        assertThat(CoachReplyText.parse(null)).isEqualTo(new CoachReplyText.Parsed("", "", ""));
        assertThat(CoachReplyText.displayLength(null)).isZero();
        assertThat(CoachReplyText.hasTimestamp(null)).isFalse();
        assertThat(CoachReplyText.nextTake(null)).isEmpty();
    }

    @Test void brokenOutputIsRecognisedButOrdinaryWordsAreNot() {
        assertThat(CoachReplyText.looksBroken(null, null)).isFalse();
        assertThat(CoachReplyText.looksBroken("  ", null)).isFalse();
        assertThat(CoachReplyText.looksBroken("​​", null)).isTrue();
        assertThat(CoachReplyText.looksBroken("<div>안녕</div>", null)).isTrue();
        assertThat(CoachReplyText.looksBroken("좋아요 <answer>", null)).isTrue();
        assertThat(CoachReplyText.looksBroken("This is plain English text", Locale.ENGLISH)).isFalse();
        assertThat(CoachReplyText.looksBroken("This is plain English 텍스트", null)).isTrue();
        assertThat(CoachReplyText.looksBroken("말끝이 ㅋㅋㅋㅋㅋㅋ", null)).isTrue();
        assertThat(CoachReplyText.looksBroken("123 456", null)).isFalse();
        assertThat(CoachReplyText.looksBroken("말끝이 길게 남아요.", Locale.KOREAN)).isFalse();
    }

    @Test void theActionSentenceIsPickedFromTheWrapUp() {
        assertThat(CoachReplyText.actionLine(null)).isEmpty();
        assertThat(CoachReplyText.actionLine(" ")).isEmpty();
        assertThat(CoachReplyText.actionLine("특히 끝을 봐요. 다음 테이크에서 확인해 봐요.\n상대 눈을 보며 말해 봐도 좋아요."))
                .isEqualTo("상대 눈을 보며 말해 봐도 좋아요");
        assertThat(CoachReplyText.actionLine("잘했어요.")).isEmpty();
    }

    @Test void unclosedThinkingTagLineIsDropped() {
        // 2026-10-22 운영: 배우 화면 맨 앞에 "<thought"가 그대로 나갔다(닫는 꺾쇠 없음, 10/14부터 8번).
        assertThat(CoachReplyText.parse("<thought\n화를 누르니까 더 집중됐군요.\n찍을 때도 그렇게 느꼈어요?").message())
                .isEqualTo("화를 누르니까 더 집중됐군요.\n찍을 때도 그렇게 느꼈어요?");
        assertThat(CoachReplyText.parse("  <think \n네. 그럼 장면 내내 뭘 해 볼래요?").message())
                .isEqualTo("네. 그럼 장면 내내 뭘 해 볼래요?");
        assertThat(CoachReplyText.parse("<생각\n아, 그럼 뭘 하려고 했어요?").message()).isEqualTo("아, 그럼 뭘 하려고 했어요?");
        // 대사 속 꺾쇠나 다른 낱말은 건드리지 않는다.
        assertThat(CoachReplyText.parse("\"<thoughtful>\"이 아니라 \"그만해\"에서요.").message())
                .isEqualTo("\"<thoughtful>\"이 아니라 \"그만해\"에서요.");
        assertThat(CoachReplyText.parse("thought 라는 말은 안 써요?").message()).isEqualTo("thought 라는 말은 안 써요?");
    }

    /** 유니코드 대소문자로는 「ı」「İ」가 i, 켈빈 기호(U+212A)가 k와 같다. */
    @Test void thinkingTagsWithUnicodeCaseFormsAreHidden() {
        assertThat(CoachReplyText.parse("<thınk>배우가 한 말: 네\n</thınk>\n좋아요. 그럼 뭘 해 볼래요?").message())
                .isEqualTo("좋아요. 그럼 뭘 해 볼래요?");
        assertThat(CoachReplyText.parse("<THİNK>좋아요.").message()).isEqualTo("좋아요.");
        assertThat(CoachReplyText.parse("<thin\u212A>\n배우가 한 말: 네\n좋아요.").message()).isEqualTo("좋아요.");
        assertThat(CoachReplyText.parse("<THOUGHT>메모</THOUGHT>\n좋아요.").message()).as("ASCII 대문자는 전과 같다").isEqualTo("좋아요.");
    }

    @Test void timestampDetectionLeavesDurationsAndQuotedLinesAlone() {
        assertThat(CoachReplyText.hasTimestamp("0:23에서 고개를 돌려요")).isTrue();
        assertThat(CoachReplyText.hasTimestamp("12초에 목소리가 커져요")).isTrue();
        assertThat(CoachReplyText.hasTimestamp("At 1:05 you look away")).isTrue();
        assertThat(CoachReplyText.hasTimestamp("2초 정도 쉬어 봐도 좋아요")).isFalse();
        assertThat(CoachReplyText.hasTimestamp("\"13개였어요\"에서 말이 빨라져요")).isFalse();
        assertThat(CoachReplyText.stripTimestamps("0:03부터 0:46까지 시선이 아래로 가요.")).isEqualTo("시선이 아래로 가요.");
        assertThat(CoachReplyText.stripTimestamps("At 1:05 you look away.")).isEqualTo("you look away.");
    }

    @Test void lastWordsAndStageQuestionsAreTrimmedFromLiveSessions() {
        // 정리·정리 뒤 답: 질문 문장을 뗀다(운영 10/10 03:10, 10/9 18:26, 10/10 08:01, 10/10 21:51, 10/9 18:32).
        assertThat(CoachReplyText.withoutQuestions("맞아요. 청중을 설득해 봐도 좋아요. \"돈이 최고의야\"에서 누가 끄덕이나 봐요.\n시선이 구체적이라 보였어요. 설득하려고 상대를 한 명씩 붙잡는다면 어떤 행동을 해 볼래요?"))
                .isEqualTo("맞아요.\n청중을 설득해 봐도 좋아요.\n\"돈이 최고의야\"에서 누가 끄덕이나 봐요.\n시선이 구체적이라 보였어요.");
        assertThat(CoachReplyText.withoutQuestions("선생님 반응을 살피는 거예요.\n\"맥베스는 비극이죠\" 할 때 뭘 확인하고 싶을까요?"))
                .isEqualTo("선생님 반응을 살피는 거예요.");
        assertThat(CoachReplyText.withoutQuestions("조금 어색해요, 상대 반응을 안 봐서요. 그렇게 하면 상대가 미안해할까요?"))
                .isEqualTo("조금 어색해요, 상대 반응을 안 봐서요.");
        assertThat(CoachReplyText.withoutQuestions("아쉬운 건 내 울분에만 빠진 거예요. 상대가 헤어지자는 말을 뱉게 하려면 어떤 태도로 대해볼까요?"))
                .isEqualTo("아쉬운 건 내 울분에만 빠진 거예요.");
        assertThat(CoachReplyText.withoutQuestions("시선은 자유롭지만 선생님 눈을 꼭 봐야 해요.\n오버하기 말고 선생님을 꼬시는 다른 방법은요?"))
                .isEqualTo("시선은 자유롭지만 선생님 눈을 꼭 봐야 해요.");
        assertThat(CoachReplyText.withoutQuestions("그때 뭘 받고 싶었어요?")).as("다 떼어지면 그대로").isEqualTo("그때 뭘 받고 싶었어요?");
        // 대사 속 물음표에서는 나누지 않는다.
        assertThat(CoachReplyText.withoutQuestions("\"당신은 누구세요?\"부터 로미오를 보며 말해 봐도 좋아요."))
                .isEqualTo("\"당신은 누구세요?\"부터 로미오를 보며 말해 봐도 좋아요.");
        // 단계 말에 질문이 둘이면 첫 질문까지만(10/10 20:10, 10/9 19:14).
        assertThat(CoachReplyText.firstQuestionOnly("어렵네요. 그럼 상대의 관심을 끌어내려면 장면 내내 뭘 해 볼래요? 또는 따지기, 달래기 중 고른다면요?"))
                .isEqualTo("어렵네요.\n그럼 상대의 관심을 끌어내려면 장면 내내 뭘 해 볼래요?");
        assertThat(CoachReplyText.firstQuestionOnly("네.\n상대를 어떻게 만들고 싶어요?\n장면 내내 뭘 해 볼래요?")).isEqualTo("네.\n상대를 어떻게 만들고 싶어요?");
        assertThat(CoachReplyText.firstQuestionOnly("엄마가 꿈을 인정했을까요, 부담을 느꼈을까요?")).isEqualTo("엄마가 꿈을 인정했을까요, 부담을 느꼈을까요?");
        // 배우 말 따라 하기(10/10 07:53).
        assertThat(CoachReplyText.withoutEcho("아니요, 자책하며 고개를 떨구는 것 같아요. 주희의 무엇을 보며 말해 볼래요?",
                "아니요 난 왜이럴까 자책하며 고개를 떨구는 것 같아요")).isEqualTo("주희의 무엇을 보며 말해 볼래요?");
        assertThat(CoachReplyText.withoutEcho("네. 상대를 위로하려면, 장면 내내 상대한테 뭘 해 볼래요?", "위로해주고싶어"))
                .isEqualTo("네. 상대를 위로하려면, 장면 내내 상대한테 뭘 해 볼래요?");
    }

    /** SOMA-1291: 「연습용」 바로 뒤 따옴표(두 개까지)만 근거로 인정하고, 그 밖의 지어낸 따옴표는 그대로 뗀다. */
    @org.junit.jupiter.api.Test
    void practiceLinesOnlyCoverTheQuotesRightAfterTheWord() {
        assertThat(CoachReplyText.practiceLines("Here is a Practice line: \"Stay a minute.\"")).containsExactly("Stay a minute.");
        assertThat(CoachReplyText.withoutPlaceholders("What did [character] want from [partner]?")).isEqualTo("What did this person want from the other person?");
        String shown = "연습용으로 이 두 줄 써 봐요. \"왜 이제 와?\" \"기다렸잖아.\"\n영화에서는 \"너 없이 못 살아\"라고 했죠.";
        assertThat(CoachReplyText.practiceLines(shown)).containsExactly("왜 이제 와?", "기다렸잖아.");
        String kept = CoachReplyText.withoutUngroundedQuotes(shown, String.join("\n", CoachReplyText.practiceLines(shown)));
        assertThat(kept).contains("왜 이제 와?").doesNotContain("너 없이 못 살아");
        assertThat(CoachReplyText.practiceLines("\"너 없이 못 살아\"에서 붙잡아 봐도 좋아요.")).isEmpty();
    }

    /** SOMA-1291: 따옴표 안의 물음표·마침표에서 문장을 나누지 않는다. 12/14 실제 모델 출력 그대로다. */
    @org.junit.jupiter.api.Test
    void practiceLinesWithPunctuationInsideQuotesStayWhole() {
        String shown = "이런 인물로 해 봐요. 하고 싶은 말을 꾹 삼키며 상대를 살피는 사람이에요. 연습용으로 \"너 진짜 이럴 거야? 알았어.\" 이 두 줄을 상대를 포기하듯 내뱉어 봐도 좋아요.";
        var lines = CoachReplyText.practiceLines(shown);
        assertThat(lines).containsExactly("너 진짜 이럴 거야? 알았어.");
        String kept = CoachReplyText.withoutUngroundedQuotes(shown, "잘 모르겠어요\n" + String.join("\n", lines));
        assertThat(kept).contains("이런 인물로 해 봐요", "연습용으로 \"너 진짜 이럴 거야? 알았어.\" 이 두 줄을");
        assertThat(CoachReplyText.quoteSafeSentences("\"나 이제 안 올 거야. 잘 지내.\"라는 두 줄. 그다음 문장."))
                .containsExactly("\"나 이제 안 올 거야. 잘 지내.\"라는 두 줄.", "그다음 문장.");
    }

    /** SOMA-1291: 질문 떼기·첫 질문만 남기기도 따옴표 안의 물음표·마침표에서 나누지 않는다(#1766 리뷰). */
    @org.junit.jupiter.api.Test
    void questionTrimmingNeverSplitsInsideQuotes() {
        // 정리 응답(talk/direct) 그대로: 따옴표 안 「? 」에서 나누면 「연습용」 앞쪽이 질문으로 떨어지고 따옴표 반쪽만 남았다.
        assertThat(CoachReplyText.withoutQuestions("이런 인물로 해 봐요. 연습용으로 \"너 진짜 이럴 거야? 알았어.\" 이 두 줄을 상대를 포기하듯 내뱉어 봐도 좋아요."))
                .isEqualTo("이런 인물로 해 봐요.\n연습용으로 \"너 진짜 이럴 거야? 알았어.\" 이 두 줄을 상대를 포기하듯 내뱉어 봐도 좋아요.");
        assertThat(CoachReplyText.withoutQuestions("이런 인물로 해 봐요. 연습용으로 “너 진짜 이럴 거야? 알았어.” 이 두 줄을 내뱉어 봐요. 어때요?"))
                .as("둥근 따옴표도 같다").isEqualTo("이런 인물로 해 봐요.\n연습용으로 “너 진짜 이럴 거야? 알았어.” 이 두 줄을 내뱉어 봐요.");
        assertThat(CoachReplyText.firstQuestionOnly("연습용으로 \"왜 이제 와? 늦었잖아.\" 해 봐요. 어떤 느낌이에요? 다른 건요?"))
                .isEqualTo("연습용으로 \"왜 이제 와? 늦었잖아.\" 해 봐요.\n어떤 느낌이에요?");
        assertThat(CoachReplyText.firstQuestionOnly("연습용으로 “왜 이제 와? 늦었잖아.” 해 봐요. 어떤 느낌이에요? 다른 건요?"))
                .isEqualTo("연습용으로 “왜 이제 와? 늦었잖아.” 해 봐요.\n어떤 느낌이에요?");
        // 닫히지 않은 따옴표는 따옴표로 보지 않고 예전처럼 나눈다. 뒤를 한 문장으로 삼켜 질문째 떼면 해 볼 일까지 사라진다.
        assertThat(CoachReplyText.withoutQuestions("좋아요. 오늘은 \"그만해. 이 줄만 해 봐요. 어때요?"))
                .isEqualTo("좋아요.\n오늘은 \"그만해.\n이 줄만 해 봐요.");
        // 따옴표는 줄을 넘어 잇지 않는다.
        assertThat(CoachReplyText.withoutQuestions("연습용으로 \"잠깐만.\n할 말 있어.\" 해 봐요.\n어때요?"))
                .isEqualTo("연습용으로 \"잠깐만.\n할 말 있어.\" 해 봐요.");
    }

    /** 모델이 숨은 칸을 닫지 않고 빈칸만 길게 써도 답을 바로 읽는다. */
    @Test void aLongBlankInAnUnclosedBlockDoesNotSlowTheReplyDown() {
        String blank = " ".repeat(20_000);
        String raw = "<설계>" + blank + "가<상태>" + blank + "나<다음 테이크>" + blank + "다";
        var parsed = org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                java.time.Duration.ofSeconds(5), () -> CoachReplyText.parse(raw));
        assertThat(parsed.design()).isEmpty();
        assertThat(parsed.message()).endsWith("다");
    }
}
