# acting-api 런타임 이미지. 멀티스테이지가 아니다 — jar 는 밖에서(로컬·Actions) 만든다.
#
#   (cd apps/api && ./gradlew bootJar)
#   docker build --build-arg GIT_COMMIT="$(git rev-parse HEAD)" -t acttub-api:local apps/api   # 빌드 컨텍스트 = apps/api
#
# 컨텍스트에서 jar 하나만 올라온다(apps/api/.dockerignore). 환경 무관 이미지 하나이며
# 설정은 전부 런타임 env 로 받는다(deploy/home/compose.yml, .env.example). 구운 커밋만 빌드 인자로 굽는다(아래).
FROM eclipse-temurin:25-jre-noble

# ffmpeg·ffprobe 는 음성 추출(AudioExtractor)·리딩 녹음 변환(AudioTranscoder)·길이 측정(VideoProbe)·보관함 포스터(PosterFrameExtractor)가 PATH 에서 찾는다. 문서에 없던 호스트 의존을 이미지에 넣는다.
# tesseract(한국어 포함)는 글자 없는 그림 PDF 대본의 글자 인식(DocumentText)이 PATH 에서 찾는다.
# curl 은 compose healthcheck 와 배포 스크립트의 /health 확인이 쓴다.
RUN apt-get update \
 && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends ffmpeg curl tesseract-ocr tesseract-ocr-kor \
 && rm -rf /var/lib/apt/lists/*

# non-root. 고정 uid 라 볼륨을 붙이더라도 호스트 쪽 소유권을 예측할 수 있다.
RUN useradd --system --uid 10001 --user-group --home-dir /app --shell /usr/sbin/nologin app
WORKDIR /app
# jar 는 root 것이라 읽기만 된다. 올린 문서를 읽는 자식(DocumentProcess)도 같은 사용자로 돌아, 거기서 뚫려도 서버의 코드는 바뀌지 않는다.
COPY build/libs/acting-api.jar /app/acting-api.jar
USER app

# 이 이미지를 구운 커밋. /health 의 commit(HealthController, 앞 7자)과 Sentry 릴리스가 된다. 이미지 이름은 커밋이 아니라
# 들어가는 입력의 지문이라(deploy/image-tag.sh) 같은 이미지가 뒤 커밋의 배포에도 나간다 — 그때도 답은 이 이미지를 구운 커밋이다.
# 런타임 env 로 주지 않는다: 배포마다 바뀌는 값이 컨테이너 설정에 들어가면 바뀐 것이 없어도 deploy.sh 가 api 를 다시 띄운다.
# 빈 값이면 /health 가 빈 commit 을 내고 배포 대조가 멈추므로 빌드를 멈춘다. apt 층 뒤에 둬 그 캐시를 깨지 않는다.
ARG GIT_COMMIT
RUN test -n "$GIT_COMMIT" || { echo "build-arg GIT_COMMIT 이 비어 있다 — /health 의 commit 과 Sentry 릴리스가 된다" >&2; exit 1; }
ENV RENDER_GIT_COMMIT=$GIT_COMMIT \
    SENTRY_RELEASE=$GIT_COMMIT

# 힙은 컨테이너 메모리 상한의 비율로 잡는다(systemd 의 고정 -Xmx512m 대체). 상한은 compose 의
# deploy.resources.limits.memory 가 준다. OOM 이면 프로세스를 끝내 restart 정책이 다시 띄우게 한다 —
# 살아 있되 요청마다 OOM 을 내는 상태보다 낫다. 이 env 는 compose .env 로 덮어쓸 수 있다.
# TrimNativeHeapInterval: glibc 가 free 뒤에도 아레나에 쥔 빈 메모리를 10초마다 OS 에 돌려준다.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70 -XX:+ExitOnOutOfMemoryError -XX:TrimNativeHeapInterval=10000"

# 문서용이다 — 호스트에 publish 하지 않는다(홈서버 8080 은 다른 서비스가 쓴다).
EXPOSE 8080
# 격리한 jar 는 dotenv 를 끈다(DotenvEnvironmentPostProcessor). 설정은 컨테이너 env 로만 들어온다.
# parallelism: 가상 스레드를 돌리는 OS 스레드(캐리어) 수. 정하지 않으면 CPU 상한 1.5 를 보고 2 개라, 두 개만 묶이거나 계산으로
# 바빠도 서버 전체가 멈춘다. dev·운영이 같은 값을 쓰도록 .env 가 덮을 수 있는 위 env 가 아니라 여기 둔다.
# repository: 묶임 기록(CarrierPinLog)의 임시 파일을 메모리(/dev/shm)에 둔다. JFR 은 디스크가 꽉 차 쓰지 못하면 JVM 을 끝낸다.
ENTRYPOINT ["java", "-Djdk.virtualThreadScheduler.parallelism=8", "-XX:FlightRecorderOptions=repository=/dev/shm", "-Dacttub.dotenv.enabled=false", "-jar", "/app/acting-api.jar"]
