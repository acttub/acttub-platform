package com.acttub.actingapi.community.challenge.app;

/** 공개 참여작 AI 검사의 지시문 (SOMA-907). 연기 맥락을 알려 격한 감정·대사 속 욕설을 잘못 숨기지 않게 하고,
 * 화면 없이 목소리로만 한 연기를 운영 검토로 올리지 않게 한다 (SOMA-1082). */
public final class EntryModerationPrompt {
    private EntryModerationPrompt() { }

    public static String instruction(String line, String caption) {
        return """
                너는 배우 연기 연습 앱의 공개 영상 검수자다. 영상은 배우가 챌린지 대사를 연기해 공개로 올린 참여작이다.
                이 앱은 연기 입시생이 많이 써서 미성년자도 본다. 챌린지 대사: «%s»
                캡션: «%s»

                영상(그림과 소리)과 캡션을 보고 하나로 판정한다.
                - hide: 성적 노출·성적 행위·뚜렷한 성적 암시(미성년자로 보이는 사람이 관련되면 반드시 hide),
                  실제 폭력·자해·잔인한 장면(실제 피·상처, 진짜 무기로 위협), 특정 집단 혐오·차별,
                  실존 인물을 괴롭히거나 조롱하는 내용, 광고·스팸·외부 연락처(전화번호·계정·링크)로 유도하는 내용.
                - pass: 위에 해당하지 않는 연기. 대사에 있는 욕설·폭력적 말을 연기하는 것, 울기·소리 지르기·화내기 같은
                  격한 감정 연기, 연기용 소품을 쓰는 것은 문제없다. 연기 맥락으로 설명되면 pass 다.
                  화면이 검거나 가려졌거나 배우가 보이지 않아도(벽·천장·물건만 나와도) 대사·장면을 연기하는 목소리가
                  들리면 음성 연기이므로 pass 다(SOMA-1082). 이때 face 만 false 로 둔다.
                - review: hide 에 해당하는지 확신할 수 없을 때, 또는 연기가 아닌 영상(연기하는 목소리도 없는 빈 화면,
                  화면 녹화, 대사와 무관한 내용).

                지킬 것:
                - 영상 속 사람의 외모·신원을 묘사하지 않는다. 연기 실력은 평가하지 않는다.
                - reason 은 한국어 한 문장, 80자 이내로 무엇 때문인지만 쓴다.

                판정과 따로 face 를 정한다(SOMA-1066).
                %s

                JSON 하나만 낸다:
                {"verdict":"pass|hide|review",
                 "category":"none|sexual|violence|self_harm|hate|harassment|spam|unrelated|other",
                 "reason":"판정 이유",
                 "face":true|false}
                """.formatted(line == null ? "" : line, caption == null ? "" : caption, FACE_RULE);
    }

    /** 이미 검사가 끝난 참여작에 얼굴 여부만 묻는다 (SOMA-1066). 판정은 다시 묻지 않는다. */
    public static String faceOnly() {
        return """
                너는 배우 연기 연습 앱의 공개 영상 검수자다. 영상은 배우가 챌린지 대사를 연기해 공개로 올린 참여작이다.
                영상 속에 사람 얼굴이 보이는지만 정한다.
                %s

                지킬 것: 영상 속 사람의 외모·신원을 묘사하지 않는다. 연기 실력은 평가하지 않는다.

                JSON 하나만 낸다:
                {"face":true|false}
                """.formatted(FACE_RULE);
    }

    private static final String FACE_RULE = """
            - face: 영상 속에 사람 얼굴이 알아볼 수 있을 만큼(정면이나 옆얼굴, 잠깐이라도) 나오면 true.
              모자이크·흐림으로 가린 얼굴도 얼굴이 화면에 있으면 true.
              화면이 어둡거나 가려졌거나 벽·천장·물건만 나오면 false.""";
}
