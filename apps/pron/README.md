# apps/pron — 리딩 발음 채점 서비스 (SOMA-606)

api 가 리딩 회차의 줄 녹음을 보내 음소별 점수(lpr)를 받는 내부 서비스. 외부 API 를 쓰지 않는다(비용 없음).
대본이나 소리가 규칙에 맞지 않으면 4xx 로 답한다. 다시 보내도 같은 실패라, api 는 그 밖의 실패(5xx·끊김)만 나중에 다시 보낸다.

메모리는 대부분 모델 자체(가중치 약 1.2GB + 계산 중간값)라, 기본 한도 2GB(`PRON_MEM_LIMIT`, `deploy/home/compose.yml`)는
긴 줄에서 빠듯하다. 맥에서 잰 속도·메모리와 평가 세트 결과는 팀 위키 `research/2026-11-01-pron-gop-window-measurement`에 있다.

로컬: `pip install -r requirements.txt && uvicorn app:app --port 8000`, 테스트: `pytest tests`(모델 없이 도는 규칙만).
한계·검증 상태: 정확도는 검증되지 않았다(실험 규모는 위 위키 문서).
