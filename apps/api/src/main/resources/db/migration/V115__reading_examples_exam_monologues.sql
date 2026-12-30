-- 입시 독백 예시 4편(SOMA-1382). 11/20~12/16 가입자 중 경력 「입시 준비」를 고른 사람의 34%가 아무 연습도 하지 않고 나갔다(취미 16%).
-- 지어낸 장면 3편뿐인 「예시 대본 고르기」에 입시 자유연기처럼 쓸 수 있는 1분 안팎 독백을 더한다 — 10대 여·10대 남·20대 여·20대 남,
-- 말하는 상대 한 명과 원하는 것 하나가 첫 줄부터 보이게 새로 쓴 글이다(실제 작품 인용 없음).
-- 규칙은 V61·V89 와 같다: raw_text 는 제목 줄·빈 줄·지문·빈 줄·대사 한 문단, draft 는 지문 한 줄 + 서버 독백 문장 나누기(Monologue.sentences)와
-- 같은 문장 줄이다. 독백이라 상대역 음성은 빈 값이다. 한국어 기기 목록에만 나온다(language 'ko'). 앱 내장 목록에는 넣지 않는다.
-- 더하기만 하는 변경이다: 새 줄 넷. sort_order 는 기존 한국어 3편 뒤(4~7). id 는 V71·V74 가 지운 예시(exam-result·exam-brother·exam-studio)와 겹치지 않게 했다.

INSERT INTO public.reading_examples(id,title,summary,sort_order,active,language,raw_text,draft,audio) VALUES (
    'exam-mom', '발표 난 날', '수진 · 고3 · 입시 독백', 4, true, 'ko',
    $raw$발표 난 날

(밤. 거실. 엄마가 불합격 문자가 뜬 휴대폰을 식탁에 엎어 둔다.)

엄마, 그거 엎어 놓는다고 안 없어져. 나 봤어. 떨어진 거. 괜찮아. 진짜 괜찮아. 그러니까 그 얼굴 좀 하지 마. 엄마가 그 얼굴 하면 내가 잘못한 것 같잖아. 알아. 학원비 얼마 들었는지. 아빠 몰래 엄마가 보험 깬 것도 알아. 그래서 하는 말이야. 1년만 더 줘. 이번엔 학원 안 다닐게. 알바해서 내가 낼게. 엄마, 나 실기장에서 처음으로 안 떨었어. 대사 하는데 심사위원이 고개를 들었어. 나를 봤어. 그게 2초였는데, 나 그 2초 때문에 1년 더 하고 싶어. 안 되면 그때는 엄마 말 들을게. 약속해. 그러니까 지금 "그만하자"는 말만 하지 마. 그 말 들으면 나 진짜 그만둘 것 같아서 그래.$raw$,
    $draft$
    {"characters": ["수진"], "lines": [
      {"kind": "direction", "character": null, "text": "(밤. 거실. 엄마가 불합격 문자가 뜬 휴대폰을 식탁에 엎어 둔다.)"},
      {"kind": "dialogue", "character": 0, "text": "엄마, 그거 엎어 놓는다고 안 없어져."},
      {"kind": "dialogue", "character": 0, "text": "나 봤어."},
      {"kind": "dialogue", "character": 0, "text": "떨어진 거."},
      {"kind": "dialogue", "character": 0, "text": "괜찮아."},
      {"kind": "dialogue", "character": 0, "text": "진짜 괜찮아."},
      {"kind": "dialogue", "character": 0, "text": "그러니까 그 얼굴 좀 하지 마."},
      {"kind": "dialogue", "character": 0, "text": "엄마가 그 얼굴 하면 내가 잘못한 것 같잖아."},
      {"kind": "dialogue", "character": 0, "text": "알아."},
      {"kind": "dialogue", "character": 0, "text": "학원비 얼마 들었는지."},
      {"kind": "dialogue", "character": 0, "text": "아빠 몰래 엄마가 보험 깬 것도 알아."},
      {"kind": "dialogue", "character": 0, "text": "그래서 하는 말이야."},
      {"kind": "dialogue", "character": 0, "text": "1년만 더 줘."},
      {"kind": "dialogue", "character": 0, "text": "이번엔 학원 안 다닐게."},
      {"kind": "dialogue", "character": 0, "text": "알바해서 내가 낼게."},
      {"kind": "dialogue", "character": 0, "text": "엄마, 나 실기장에서 처음으로 안 떨었어."},
      {"kind": "dialogue", "character": 0, "text": "대사 하는데 심사위원이 고개를 들었어."},
      {"kind": "dialogue", "character": 0, "text": "나를 봤어."},
      {"kind": "dialogue", "character": 0, "text": "그게 2초였는데, 나 그 2초 때문에 1년 더 하고 싶어."},
      {"kind": "dialogue", "character": 0, "text": "안 되면 그때는 엄마 말 들을게."},
      {"kind": "dialogue", "character": 0, "text": "약속해."},
      {"kind": "dialogue", "character": 0, "text": "그러니까 지금 \"그만하자\"는 말만 하지 마."},
      {"kind": "dialogue", "character": 0, "text": "그 말 들으면 나 진짜 그만둘 것 같아서 그래."}
    ]}$draft$::jsonb,
    '{"voices": {}, "lines": []}'::jsonb);

INSERT INTO public.reading_examples(id,title,summary,sort_order,active,language,raw_text,draft,audio) VALUES (
    'exam-saturday', '토요일에', '도현 · 고2 · 입시 독백', 5, true, 'ko',
    $raw$토요일에

(현관. 운동화를 신는 형의 등 뒤에서.)

형, 잠깐만. 1분이면 돼. 토요일에 학교 강당에서 공연해. 나 주인공이야. 웃지 마. 웃을 줄 알았어. 형이 야구 그만둔 날, 나 형 방 앞에 밤새 앉아 있었던 거 알아? 문 열어 달라고 안 했어. 그냥 있었어. 형은 그때 아무도 안 왔다고 했지만 나는 있었어. 이번엔 내 차례야. 나 무대 올라가면 다리 떨려. 대사 까먹을 수도 있어. 근데 객석에 형 있으면 안 떨 것 같아. 멋있게 보이려는 거 아니야. 그냥 형이 봐 줬으면 좋겠어. 맨 뒷줄에 앉아도 돼. 중간에 나가도 돼. 대신 표는 받아. (표를 내민다) 버리든 말든 형 마음대로 해. …받았다. 받은 거다, 형.$raw$,
    $draft$
    {"characters": ["도현"], "lines": [
      {"kind": "direction", "character": null, "text": "(현관. 운동화를 신는 형의 등 뒤에서.)"},
      {"kind": "dialogue", "character": 0, "text": "형, 잠깐만."},
      {"kind": "dialogue", "character": 0, "text": "1분이면 돼."},
      {"kind": "dialogue", "character": 0, "text": "토요일에 학교 강당에서 공연해."},
      {"kind": "dialogue", "character": 0, "text": "나 주인공이야."},
      {"kind": "dialogue", "character": 0, "text": "웃지 마."},
      {"kind": "dialogue", "character": 0, "text": "웃을 줄 알았어."},
      {"kind": "dialogue", "character": 0, "text": "형이 야구 그만둔 날, 나 형 방 앞에 밤새 앉아 있었던 거 알아?"},
      {"kind": "dialogue", "character": 0, "text": "문 열어 달라고 안 했어."},
      {"kind": "dialogue", "character": 0, "text": "그냥 있었어."},
      {"kind": "dialogue", "character": 0, "text": "형은 그때 아무도 안 왔다고 했지만 나는 있었어."},
      {"kind": "dialogue", "character": 0, "text": "이번엔 내 차례야."},
      {"kind": "dialogue", "character": 0, "text": "나 무대 올라가면 다리 떨려."},
      {"kind": "dialogue", "character": 0, "text": "대사 까먹을 수도 있어."},
      {"kind": "dialogue", "character": 0, "text": "근데 객석에 형 있으면 안 떨 것 같아."},
      {"kind": "dialogue", "character": 0, "text": "멋있게 보이려는 거 아니야."},
      {"kind": "dialogue", "character": 0, "text": "그냥 형이 봐 줬으면 좋겠어."},
      {"kind": "dialogue", "character": 0, "text": "맨 뒷줄에 앉아도 돼."},
      {"kind": "dialogue", "character": 0, "text": "중간에 나가도 돼."},
      {"kind": "dialogue", "character": 0, "text": "대신 표는 받아."},
      {"kind": "dialogue", "character": 0, "text": "(표를 내민다) 버리든 말든 형 마음대로 해."},
      {"kind": "dialogue", "character": 0, "text": "…받았다."},
      {"kind": "dialogue", "character": 0, "text": "받은 거다, 형."}
    ]}$draft$::jsonb,
    '{"voices": {}, "lines": []}'::jsonb);

INSERT INTO public.reading_examples(id,title,summary,sort_order,active,language,raw_text,draft,audio) VALUES (
    'exam-speech', '축사', '다은 · 20대 · 입시 독백', 6, true, 'ko',
    $raw$축사

(결혼식 전날 밤. 리허설을 마친 친구에게.)

야, 나 축사 못 하겠어. 진짜로. 아니, 써 오긴 했지. 열두 장. 열두 장인데 웃긴 얘기가 하나도 없어. 다 너 울린 얘기야. 고1 때 너 짝사랑하던 애한테 차인 날 같이 떡볶이 먹은 거, 그 집 사장님이 우리 불쌍하다고 튀김 서비스 준 거, 그거 말고는 생각나는 게 없어. 그걸 너희 시어머니 앞에서 어떻게 읽어. …웃지 마. 나 지금 심각해. 알았어. 그럼 한 장으로 줄일게. "지수야, 너는 떡볶이를 같이 먹어 주는 사람이랑 결혼한다. 그거면 된 거야." …왜 울어. 아직 안 읽었잖아. 내일 읽을 거라고. 이러면 내일 내가 어떻게 해.$raw$,
    $draft$
    {"characters": ["다은"], "lines": [
      {"kind": "direction", "character": null, "text": "(결혼식 전날 밤. 리허설을 마친 친구에게.)"},
      {"kind": "dialogue", "character": 0, "text": "야, 나 축사 못 하겠어."},
      {"kind": "dialogue", "character": 0, "text": "진짜로."},
      {"kind": "dialogue", "character": 0, "text": "아니, 써 오긴 했지."},
      {"kind": "dialogue", "character": 0, "text": "열두 장."},
      {"kind": "dialogue", "character": 0, "text": "열두 장인데 웃긴 얘기가 하나도 없어."},
      {"kind": "dialogue", "character": 0, "text": "다 너 울린 얘기야."},
      {"kind": "dialogue", "character": 0, "text": "고1 때 너 짝사랑하던 애한테 차인 날 같이 떡볶이 먹은 거, 그 집 사장님이 우리 불쌍하다고 튀김 서비스 준 거, 그거 말고는 생각나는 게 없어."},
      {"kind": "dialogue", "character": 0, "text": "그걸 너희 시어머니 앞에서 어떻게 읽어."},
      {"kind": "dialogue", "character": 0, "text": "…웃지 마."},
      {"kind": "dialogue", "character": 0, "text": "나 지금 심각해."},
      {"kind": "dialogue", "character": 0, "text": "알았어."},
      {"kind": "dialogue", "character": 0, "text": "그럼 한 장으로 줄일게."},
      {"kind": "dialogue", "character": 0, "text": "\"지수야, 너는 떡볶이를 같이 먹어 주는 사람이랑 결혼한다."},
      {"kind": "dialogue", "character": 0, "text": "그거면 된 거야.\""},
      {"kind": "dialogue", "character": 0, "text": "…왜 울어."},
      {"kind": "dialogue", "character": 0, "text": "아직 안 읽었잖아."},
      {"kind": "dialogue", "character": 0, "text": "내일 읽을 거라고."},
      {"kind": "dialogue", "character": 0, "text": "이러면 내일 내가 어떻게 해."}
    ]}$draft$::jsonb,
    '{"voices": {}, "lines": []}'::jsonb);

INSERT INTO public.reading_examples(id,title,summary,sort_order,active,language,raw_text,draft,audio) VALUES (
    'exam-father', '문 닫는 날', '준혁 · 20대 · 입시 독백', 7, true, 'ko',
    $raw$문 닫는 날

(저녁. 셔터를 반쯤 내린 식당. 아버지가 의자를 테이블에 올린다.)

아버지, 그거 제가 할게요. 앉아 계세요. …네, 들었어요. 이번 달까지만 하신다고. 그 말씀 하시려고 오늘 부르신 거죠. 저 서운한 거 아니에요. 잘하신 거예요. 허리도 안 좋으시고. 근데 하나만 여쭤볼게요. 왜 저한테는 한 번도 물어보지 않으셨어요. 해 볼 생각 있냐고. 제가 회사 그만둔다고 할까 봐요? 아니면 저도 아버지처럼 고생할까 봐요? 저 어릴 때 여기 구석 테이블에서 숙제했어요. 손님 오면 숨고, 가면 나와서 아버지 국물 맛봤어요. "싱거워요" 하면 아버지가 웃으면서 소금 한 꼬집 넣으셨어요. 저 그 맛 기억해요. …대답 안 하셔도 돼요. 오늘은 그냥 이 의자만 같이 올려요. 내일 다시 물어볼게요.$raw$,
    $draft$
    {"characters": ["준혁"], "lines": [
      {"kind": "direction", "character": null, "text": "(저녁. 셔터를 반쯤 내린 식당. 아버지가 의자를 테이블에 올린다.)"},
      {"kind": "dialogue", "character": 0, "text": "아버지, 그거 제가 할게요."},
      {"kind": "dialogue", "character": 0, "text": "앉아 계세요."},
      {"kind": "dialogue", "character": 0, "text": "…네, 들었어요."},
      {"kind": "dialogue", "character": 0, "text": "이번 달까지만 하신다고."},
      {"kind": "dialogue", "character": 0, "text": "그 말씀 하시려고 오늘 부르신 거죠."},
      {"kind": "dialogue", "character": 0, "text": "저 서운한 거 아니에요."},
      {"kind": "dialogue", "character": 0, "text": "잘하신 거예요."},
      {"kind": "dialogue", "character": 0, "text": "허리도 안 좋으시고."},
      {"kind": "dialogue", "character": 0, "text": "근데 하나만 여쭤볼게요."},
      {"kind": "dialogue", "character": 0, "text": "왜 저한테는 한 번도 물어보지 않으셨어요."},
      {"kind": "dialogue", "character": 0, "text": "해 볼 생각 있냐고."},
      {"kind": "dialogue", "character": 0, "text": "제가 회사 그만둔다고 할까 봐요?"},
      {"kind": "dialogue", "character": 0, "text": "아니면 저도 아버지처럼 고생할까 봐요?"},
      {"kind": "dialogue", "character": 0, "text": "저 어릴 때 여기 구석 테이블에서 숙제했어요."},
      {"kind": "dialogue", "character": 0, "text": "손님 오면 숨고, 가면 나와서 아버지 국물 맛봤어요."},
      {"kind": "dialogue", "character": 0, "text": "\"싱거워요\" 하면 아버지가 웃으면서 소금 한 꼬집 넣으셨어요."},
      {"kind": "dialogue", "character": 0, "text": "저 그 맛 기억해요."},
      {"kind": "dialogue", "character": 0, "text": "…대답 안 하셔도 돼요."},
      {"kind": "dialogue", "character": 0, "text": "오늘은 그냥 이 의자만 같이 올려요."},
      {"kind": "dialogue", "character": 0, "text": "내일 다시 물어볼게요."}
    ]}$draft$::jsonb,
    '{"voices": {}, "lines": []}'::jsonb);
