# acttub ops 런타임 이미지(SOMA-1274). 멀티스테이지 — pnpm 설치 → astro build → 런타임 스테이지에는 빌드한 서버(dist)와
# 운영 의존성만 담는다.
#
#   docker build -f apps/ops/Dockerfile \
#     --build-arg OPS_HOST=ops.acttub.com --build-arg OPS_ADS_HOSTS=ad.acttub.com,ads.acttub.com \
#     -t acttub-ops:local .                                  # 빌드 컨텍스트 = 저장소 루트
#
# 컨텍스트가 루트인 이유는 웹과 같다 — pnpm 워크스페이스라 lockfile 이 루트에 있다(apps/web/Dockerfile 머리 주석).
#
# 호스트 설정은 빌드 때 굳어(src/lib/ops-hosts.ts) 웹처럼 환경별로 굽는다(ops:dev-<지문>·ops:prod-<지문>, deploy/image-tag.sh).
# build-arg 는 공개 호스트 이름뿐이라 이미지를 공개(GHCR)해도 된다. 비밀번호·토큰은 실행 때 compose 가 넣는다(deploy/home/compose.yml).

FROM node:24-bookworm-slim AS manifests
# corepack 이 루트 package.json 의 packageManager(pnpm@x.y.z)를 읽어 lockfile 과 같은 pnpm 을 받는다(웹과 같다).
ENV COREPACK_ENABLE_DOWNLOAD_PROMPT=0
RUN corepack enable
WORKDIR /app
COPY package.json pnpm-lock.yaml pnpm-workspace.yaml ./
COPY apps/ops/package.json apps/ops/
COPY packages/shared/package.json packages/shared/

FROM manifests AS build
RUN --mount=type=cache,id=acttub-pnpm-store,target=/pnpm/store \
    pnpm install --frozen-lockfile --filter ops... --store-dir /pnpm/store
COPY apps/ops apps/ops
# 블로그 미리보기와 서버 빌드에 묶이므로 런타임에는 원본이 필요 없다.
COPY packages/shared/src/blog-markdown.ts packages/shared/src/kst.ts packages/shared/src/
ARG OPS_HOST=
ARG OPS_ADS_HOSTS=
# 비면 astro.config.mjs 가 운영 호스트를 기본값으로 쓴다(로컬·CI 용). dev 이미지가 운영 호스트로 조용히 구워지지 않게 여기서 멈춘다.
RUN test -n "$OPS_HOST" && test -n "$OPS_ADS_HOSTS" \
 || { echo "build-arg OPS_HOST·OPS_ADS_HOSTS 가 비어 있다 — allowedDomains 와 광고 관리 주소가 된다" >&2; exit 1; }
WORKDIR /app/apps/ops
RUN ASTRO_TELEMETRY_DISABLED=1 pnpm build

FROM manifests AS prod-deps
RUN --mount=type=cache,id=acttub-pnpm-store,target=/pnpm/store \
    pnpm install --frozen-lockfile --prod --filter ops --store-dir /pnpm/store

FROM node:24-bookworm-slim AS runtime
# 서버 주소는 compose 의 healthcheck 와 터널 서비스 주소(http://ops:4321)가 전제한다. 웹처럼 이미지가 정한다.
ENV NODE_ENV=production \
    HOST=0.0.0.0 \
    PORT=4321
WORKDIR /app
# pnpm 의 node_modules 는 루트 .pnpm 으로 가는 상대 심링크라 두 곳을 같은 자리에 옮긴다. 파일은 root 소유로 두고(읽기만) node 로 돈다.
COPY --from=prod-deps /app/node_modules ./node_modules
COPY --from=prod-deps /app/apps/ops/node_modules ./apps/ops/node_modules
COPY --from=prod-deps /app/apps/ops/package.json ./apps/ops/
COPY --from=build /app/apps/ops/dist ./apps/ops/dist
USER node
WORKDIR /app/apps/ops
# 문서용이다 — 호스트에 publish 하지 않는다. 노출은 cloudflared 가 edge 망에서 http://ops:4321 로 부른다(deploy/home/compose.yml).
EXPOSE 4321
CMD ["node", "dist/server/entry.mjs"]
