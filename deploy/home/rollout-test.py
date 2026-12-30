"""실제 deploy.sh·nginx로 commit 불일치 롤백, 롤백 중 긴 요청, 같은 태그 재빌드, 방문자별 연결 한도와
포트폴리오 공유 주소 가리기를 검증한다.

python3 deploy/home/rollout-test.py <Node가 있는 웹 이미지>
API·웹·DB는 격리된 모형이며 운영 접속·외부 모델 호출은 없다. proxy 는 실제 compose.yml 의 설정(권한·망·명령)으로 띄운다.
"""

import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import time
import uuid


ROOT = Path(__file__).resolve().parents[2]
APP = r"""
const fs = require('node:fs');
const http = require('node:http');
let gate = false;
http.createServer((req, res) => {
  if (process.env.ROLE === 'web') {
    if (req.url === '/') { res.end(process.env.REVIEW_MARKER); return; }
    const up = http.request('http://api:8080' + req.url, response => {
      res.writeHead(response.statusCode, response.headers); response.pipe(res);
    });
    up.on('error', error => { res.statusCode = 502; res.end(error.code); });
    req.pipe(up); return;
  }
  if (req.url === '/open-gate') { gate = true; res.end(); return; }
  if (req.url === '/close-gate') { gate = false; res.end(); return; }
  if (req.url === '/slow') {
    const wait = setInterval(() => {
      if (!gate && !fs.existsSync('/review/gate/open')) return;
      clearInterval(wait); res.end('completed ' + (process.env.WRONG_COMMIT || 'original'));
    }, 200);
    return;
  }
  res.setHeader('Content-Type', 'application/json');
  res.end(JSON.stringify({commit: process.env.WRONG_COMMIT || process.env.RENDER_GIT_COMMIT.slice(0, 7), marker: process.env.REVIEW_MARKER}));
}).listen(process.env.ROLE === 'web' ? 3000 : 8080, '0.0.0.0');
"""
# 터널 자리에서 한 방문자가 끝나지 않는 요청을 151개 맺는다. 다른 방문자와 머리말 없는 내부 요청은 세지 않는다.
VISITORS = r"""
const http = require('node:http');
const get = (path, ip) => new Promise((resolve, reject) => {
  const req = http.get({host: 'web', port: 3000, path, agent: false, headers: ip ? {'CF-Connecting-IP': ip} : {}}, res => {
    let body = ''; res.on('data', part => body += part); res.on('end', () => resolve({status: res.statusCode, body}));
  });
  req.on('error', reject);
});
const count = all => all.reduce((sum, {status}) => ({...sum, [status]: (sum[status] ?? 0) + 1}), {});
(async () => {
  const hold = async ipOf => {
    const open = Array.from({length: 151}, (_, i) => get('/slow', ipOf(i)));
    await new Promise(resolve => setTimeout(resolve, 1500));
    return open;
  };
  const same = await hold(() => '192.0.2.1');
  const other = (await get('/', '192.0.2.2')).status;
  await get('/open-gate');
  const sameDone = await Promise.all(same);
  await get('/close-gate');
  const statuses = async ipOf => {
    const open = await hold(ipOf);
    await get('/open-gate');
    const done = await Promise.all(open);
    await get('/close-gate');
    return count(done);
  };
  const sameV6 = await statuses(i => '2001:db8:1:2:' + (i + 1).toString(16) + '::1');
  const shortV6 = await statuses(i => '2001:db8:1::' + (i + 1).toString(16));
  const none = await statuses(() => null);
  console.log(JSON.stringify({same: count(sameDone), sameV6, shortV6, other, none,
    tooMany: JSON.parse(sameDone.find(({status}) => status === 429)?.body ?? '{}').detail}));
})().catch(error => { console.error(error); process.exit(1); });
"""
COMPOSE = """
name: ${COMPOSE_PROJECT_NAME}
services:
  db:
    image: nginx:1.30.5-alpine
    healthcheck:
      test: [CMD, wget, -q, -O, /dev/null, 'http://127.0.0.1/']
      interval: 1s
      timeout: 1s
      retries: 3
  api:
    image: ${API_IMAGE}
    entrypoint: [node, /review/app.cjs]
    volumes: ['./app.cjs:/review/app.cjs:ro', './gate:/review/gate:ro']
    env_file: [.env]
    environment: {ROLE: api}
    networks: [default]
    healthcheck:
      test: [CMD, node, -e, "fetch('http://127.0.0.1:8080/health').then(r=>process.exit(r.ok?0:1),()=>process.exit(1))"]
      interval: 1s
      timeout: 2s
      retries: 3
  web:
    image: ${WEB_IMAGE}
    entrypoint: [node, /review/app.cjs]
    volumes: ['./app.cjs:/review/app.cjs:ro']
    environment: {ROLE: web}
    networks: [front]
    healthcheck:
      test: [CMD, node, -e, "fetch('http://127.0.0.1:3000/').then(r=>process.exit(r.ok?0:1),()=>process.exit(1))"]
      interval: 1s
      timeout: 2s
      retries: 3
  proxy: PROXY
networks:
  default: {}
  front: {}
  edge: {}
"""


def main() -> None:
    base = sys.argv[1]
    project = "rollout-test-" + uuid.uuid4().hex[:10]
    image, bad_web = project + ":same-tag", project + ":bad-web"
    with tempfile.TemporaryDirectory(prefix=project) as directory:
        work = Path(directory)

        def run(*args: str) -> str:
            return subprocess.check_output(args, cwd=work, text=True, stderr=subprocess.STDOUT).strip()

        def compose(*args: str) -> str:
            return run("docker", "compose", "--env-file", ".env", "--env-file", "release.env", *args)

        def deploy(web: str = image) -> subprocess.Popen[str]:
            return subprocess.Popen(
                [str(ROOT / "deploy/home/deploy.sh"), image, web],
                cwd=work, stdout=log, stderr=subprocess.STDOUT,
                env={**os.environ, "DEPLOY_PULL_POLICY": "missing", "DEPLOY_WAIT_SECONDS": "30"},
                text=True,
            )

        def build(marker: str) -> None:
            # 실제 api 이미지처럼 구운 커밋을 담는다(apps/api/Dockerfile). deploy.sh 는 /health 를 이 값과 대조한다.
            (work / "Dockerfile").write_text(f"FROM {base}\nENV RENDER_GIT_COMMIT=0123456789abcdef REVIEW_MARKER={marker}\n")
            run("docker", "build", "--network=none", "-t", image, str(work))

        def get(path: str) -> str:
            return compose("exec", "-T", "proxy", "wget", "-q", "-O", "-", "http://127.0.0.1:3000" + path)

        (work / "proxy").mkdir()
        (work / "gate").mkdir()
        shutil.copy(ROOT / "deploy/home/proxy/nginx.conf", work / "proxy/nginx.conf")
        (work / "app.cjs").write_text(APP)
        env = "COMPOSE_PROJECT_NAME=" + project + "\n"
        (work / ".env").write_text(env)
        config = subprocess.run(
            ["docker", "compose", "-f", str(ROOT / "deploy/home/compose.yml"), "--project-directory", str(work),
             "config", "--no-interpolate", "--format", "json"],
            stdout=subprocess.PIPE, text=True, check=True).stdout
        proxy = json.loads(config)["services"]["proxy"]
        proxy["healthcheck"].update(interval="1s", timeout="1s")
        (work / "compose.yml").write_text(COMPOSE.replace("PROXY", json.dumps(proxy)))
        (work / "release.env").write_text(f"API_IMAGE={image}\nWEB_IMAGE={image}\n")
        active_deploy = None
        client = None
        with (work / "deploy.log").open("w+") as log:
            try:
                build("v1")
                active_deploy = deploy()
                assert active_deploy.wait(timeout=90) == 0, "첫 배포 실패"
                before = {service: compose("ps", "-q", service) for service in ("api", "web")}
                run("docker", "run", "-d", "--rm", "--name", project + "-client", "--network", project + "_edge",
                    "--entrypoint", "node", base, "-e", "setInterval(()=>{},1000)")
                run("docker", "tag", image, bad_web)
                (work / ".env").write_text(env + "WRONG_COMMIT=fffffff\n")
                active_deploy = deploy(bad_web)
                deadline = time.monotonic() + 45
                while time.monotonic() < deadline:
                    if json.loads(get("/health"))["commit"] == "fffffff":
                        break
                    time.sleep(0.1)
                else:
                    raise AssertionError("새 판으로 전환되지 않았다")
                client = subprocess.Popen(
                    ["docker", "exec", project + "-client", "node", "-e",
                     "fetch('http://web:3000/slow').then(async r=>console.log(JSON.stringify({status:r.status,body:await r.text()}))).catch(e=>{console.error(e);process.exit(1)})"],
                    stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
                )
                # 되돌리기가 처리 중인 요청을 기다리기 시작하면 잠시 두고 본 뒤 요청을 끝낸다. 기다리지 않는 되돌리기는 여기서 먼저 끝난다.
                deadline = time.monotonic() + 90
                while "요청을 끝내기를 기다린다" not in (work / "deploy.log").read_text().partition("▶ 되돌리기")[2]:
                    assert active_deploy.poll() is None, "되돌리기가 처리 중인 요청을 기다리지 않았다"
                    assert time.monotonic() < deadline, "되돌리기가 시작되지 않았다"
                    time.sleep(0.1)
                try:
                    active_deploy.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    pass
                else:
                    raise AssertionError("처리 중인 요청이 남았는데 되돌리기가 끝났다")
                (work / "gate/open").touch()
                assert active_deploy.wait(timeout=90) == 1, "commit 불일치 배포를 허용했다"
                rollback_log = (work / "deploy.log").read_text()
                stdout, stderr = client.communicate(timeout=40)
                response = json.loads(stdout) if stdout else {"error": stderr}
                rollback_health = json.loads(get("/health"))
                after_rollback = {service: compose("ps", "-q", service) for service in before}
                (work / ".env").write_text(env)
                build("v2")
                desired = run("docker", "image", "inspect", "-f", "{{.Id}}", image)
                active_deploy = deploy()
                assert active_deploy.wait(timeout=90) == 0, "같은 태그 재빌드 배포 실패"
                after_rebuild = {service: compose("ps", "-q", service) for service in before}
                actual = {service: run("docker", "inspect", "-f", "{{.Image}}", container)
                          for service, container in after_rebuild.items()}
                rebuilt_health, rebuilt_web = json.loads(get("/health")), get("/")
                active_deploy = deploy()
                assert active_deploy.wait(timeout=90) == 0, "같은 이미지 재실행 실패"
                repeated = {service: compose("ps", "-q", service) for service in before}
                print(json.dumps({"rollback_response": response, "after_rollback": rollback_health,
                                  "rebuilt_api": rebuilt_health, "rebuilt_web": rebuilt_web,
                                  "running_images": actual, "desired_image": desired}, ensure_ascii=False))
                assert "commit(fffffff)이 api 이미지의 커밋(0123456)과 다르다" in rollback_log, "commit 불일치가 아닌 다른 이유로 실패했다"
                assert "proxy 를 옛 컨테이너로 되돌렸다" in rollback_log, "proxy 를 옛 컨테이너로 되돌렸다는 기록이 없다"
                assert response == {"status": 200, "body": "completed fffffff"}, "새 판이 받았던 요청을 롤백이 끊었다"
                assert after_rollback == before, "롤백 후 기존 컨테이너가 보존되지 않았다"
                assert rollback_health == {"commit": "0123456", "marker": "v1"}
                assert rebuilt_health == {"commit": "0123456", "marker": "v2"}
                assert rebuilt_web == "v2", "같은 태그의 새 웹 이미지가 반영되지 않았다"
                assert all(actual[service] == desired for service in before), "실행 이미지가 새 이미지와 다르다"
                assert repeated == after_rebuild, "같은 이미지 재실행이 컨테이너를 교체했다"
                (work / "gate/open").unlink()
                visitors = json.loads(run("docker", "exec", project + "-client", "node", "-e", VISITORS))
                assert visitors == {"same": {"200": 150, "429": 1}, "sameV6": {"200": 150, "429": 1},
                                    "shortV6": {"200": 150, "429": 1}, "other": 200, "none": {"200": 151},
                                    "tooMany": "too_many_connections"}, visitors
                headers = compose("exec", "-T", "proxy", "sh", "-c", "wget -S -q -O /dev/null http://127.0.0.1:3000/p/share-name 2>&1")
                assert "Referrer-Policy: strict-origin" in headers, headers
                # 넘겨줄 곳이 없으면 nginx 가 오류 로그에도 요청 주소를 적는다.
                compose("stop", "-t", "1", "api", "web")
                for path in ("/p/share-name", "/v2/public/portfolios/share-name"):
                    compose("exec", "-T", "proxy", "sh", "-c", f"wget -q -O /dev/null http://127.0.0.1:3000{path} || true")
                proxy_log = compose("logs", "--no-color", "proxy")
                for path in ("/p/{slug}", "/v2/public/portfolios/{slug}"):
                    assert f'"path":"{path}","status":50' in proxy_log, proxy_log[-3000:]
                assert "share-name" not in proxy_log, "포트폴리오 공유 주소의 이름이 proxy 로그에 남았다"
                print("✔ commit 불일치 거부와 proxy 되돌림 · 롤백 중 긴 요청 200 · 기존 컨테이너 복구 · 같은 태그 API·웹 v2 반영 · 재실행 무변경 · 방문자별 연결 한도 · 공유 주소 가리기")
            except BaseException:
                log.flush()
                print((work / "deploy.log").read_text(), file=sys.stderr)
                raise
            finally:
                if active_deploy is not None and active_deploy.poll() is None:
                    active_deploy.terminate()
                    active_deploy.wait(timeout=10)
                subprocess.run(["docker", "rm", "-f", project + "-client"], capture_output=True)
                if client is not None:
                    client.communicate(timeout=10)
                compose("down", "--remove-orphans", "--volumes")
                run("docker", "image", "rm", image, bad_web)


if __name__ == "__main__":
    main()
