// verify.sh web-run 이 흐름 파일 앞에 붙이는 머리말. BASE(웹 주소)는 verify.sh 가 이 앞에 넣는다.
// Aside repl 은 Playwright 모양의 API 를 주고, openTab 으로 연 탭은 사용자 탭 목록·포커스와 무관하며 repl 이 끝나면 닫힌다.
// 한 repl 은 120초에서 끊기므로 흐름 하나는 그 안에 끝나야 한다.
// 출력 규약: "SHOT <이름> <base64 그림>", "ARIA <이름> <base64 글>", "STEP <글>", "CHECK <글>", "CONSOLE <수준> <글>" 줄을
// web-evidence.py 가 파일로 푼다. Aside 탭은 page.on('console') 을 받지 않아 page.console.logs() 를 끝에 한 번 읽는다.
const page = await openTab(BASE + '/');
// 지난 실행이 같은 origin 에 남긴 게스트 토큰·동의 기록을 지우고 처음 온 방문자로 시작한다(이 origin 만 지운다).
await page.evaluate(() => {
  localStorage.clear();
  sessionStorage.clear();
  for (const c of document.cookie.split(';')) {
    const name = c.split('=')[0].trim();
    if (name) document.cookie = name + '=; Max-Age=0; path=/';
  }
});

function step(text) { console.log('STEP ' + text); }
function check(cond, text) {
  if (!cond) throw new Error('CHECK FAILED: ' + text);
  console.log('CHECK ok ' + text);
}
async function shot(name) {
  const buf = await page.screenshot({ fullPage: true });
  console.log('SHOT ' + name + ' ' + buf.toString('base64'));
}
// 흐름이 끝날 때(성공·실패 모두) verify.sh 가 부른다. 브라우저 콘솔의 오류·경고를 증거에 남긴다.
async function dumpConsole() {
  const logs = await page.console.logs().catch(() => []);
  for (const l of logs) if (/error|warn/.test(l.level)) console.log('CONSOLE ' + l.level + ' ' + String(l.message).replace(/\s+/g, ' ').slice(0, 400));
}
// 보이는 글을 남긴다. Aside 는 ariaSnapshot 을 주지 않아 지금은 innerText 로 대신한다.
async function aria(name) {
  let text;
  try { text = await page.locator('body').ariaSnapshot(); } catch (e) { text = await page.evaluate(() => document.body.innerText); }
  console.log('ARIA ' + name + ' ' + Buffer.from(String(text), 'utf8').toString('base64'));
}
// 클라이언트 이동(Next Link)은 load 이벤트가 없어 waitForURL 이 기다리지 못한다. 주소를 직접 본다.
async function waitPath(path, timeout = 15000) {
  const end = Date.now() + timeout;
  while (Date.now() < end) {
    if (new URL(page.url()).pathname === path) return;
    await sleep(200);
  }
  throw new Error('주소가 ' + path + ' 가 되지 않았다: ' + page.url());
}
async function waitText(text, timeout = 15000) {
  await page.getByText(text, { exact: false }).first().waitFor({ state: 'visible', timeout });
}
// 같은 브라우저 문맥에서 API 를 부른다(웹 프록시를 거친다). 앱이 보내는 판 헤더를 붙인다.
async function apiGet(path, token) {
  return page.evaluate(async ([p, t]) => {
    const headers = { 'X-Acttub-Client': 'web/verify' };
    if (t) headers.Authorization = 'Bearer ' + t;
    const r = await fetch(p, { headers });
    return { status: r.status, body: await r.text() };
  }, [path, token || null]);
}
