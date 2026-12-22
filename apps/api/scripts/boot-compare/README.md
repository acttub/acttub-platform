# 올리기 전후 비교

Spring Boot·Jackson·Java·Gradle처럼 API 전체에 닿는 것을 바꿀 때, 바꾸기 전과 뒤의 jar를 같은 조건으로 띄워
바깥에서 보이는 것을 견준다. 테스트가 보지 않는 기동 로그, 로그 필드, 지표 이름과 라벨, DB에 남는 값까지 본다.

## 돌린다

Docker가 떠 있어야 한다. 비교할 커밋(예: `origin/dev`)을 임시 worktree로 꺼내고, 이 폴더를 그 안에 복사해 전을 뜬다.
스크립트가 그 커밋에 없을 수 있어서다. 같은 포트를 쓰므로 하나씩 돌린다.

```sh
git worktree add --detach /tmp/before origin/dev
cp -R apps/api/scripts/boot-compare /tmp/before/apps/api/scripts/
/tmp/before/apps/api/scripts/boot-compare/snapshot.sh /tmp/snap-before
apps/api/scripts/boot-compare/snapshot.sh /tmp/snap-after
python3 -I apps/api/scripts/boot-compare/compare.py /tmp/snap-before /tmp/snap-after
git worktree remove --force /tmp/before
```

포트는 `APP_PORT`(기본 18080)·`MGMT_PORT`(기본 18081)로 바꾼다. 앱이 기동하다 죽으면 `<출력 폴더>/startup.log`를 본다.

jar는 그 체크아웃의 Gradle toolchain JDK로 띄운다. PATH·`JAVA_HOME`의 `java`는 toolchain과 다른 버전일 수 있어서다(예: 맥북 기본
21, API toolchain 25). 그래서 Java를 올리는 비교에서도 전은 옛 JDK, 뒤는 새 JDK로 뜬다. 다른 `java`로 띄우려면 `SNAPSHOT_JAVA`에
실행 파일 경로를 준다.

## 읽는다

`compare.py`가 찍는 차이를 하나씩 가른다. 프레임워크가 바꾼 표현일 뿐인지(예: 기동 로그 문구), 실제 응답·저장 값·
대시보드가 보는 지표가 달라지는지. 뒤의 것은 [CONTRACT.md 「계약 변경 절차」](../../CONTRACT.md#계약-변경-절차)에 해당한다.
`api-docs.txt`는 키를 정렬해 견준다. 스펙 바이트 비교는 `OpenApiSnapshotIT`가 한다.
