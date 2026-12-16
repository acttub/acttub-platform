// app.blog — 운영자가 게시한 글을 방문자가 블로그 목록에서 찾아 읽는다. 지도: features/web-blog.md
// 먼저 운영 경로로 글을 만든다(지도 「Driving」의 drive.sh api 줄). 제목·본문 글자는 그 줄과 같아야 한다.
const TITLE = 'drive-app 블로그 글';
const BODY_LINE = '이 문단은 drive-app 흐름이 게시한 글의 본문이다.';

step('랜딩 위 메뉴에서 「블로그」로 간다');
await page.goto(BASE + '/');
await page.getByRole('link', { name: '블로그' }).first().click();
await waitPath('/blog');
await page.getByRole('heading', { name: '블로그', level: 1 }).waitFor({ timeout: 15000 });
await waitText(TITLE);
await shot('01-blog-list');

step('게시한 글을 누른다');
await page.getByRole('link', { name: new RegExp(TITLE) }).first().click();
await waitPath('/blog/drive-skill-post');
await page.getByRole('heading', { name: TITLE, level: 1 }).waitFor({ timeout: 15000 });
await waitText(BODY_LINE);
check(await page.getByText(BODY_LINE).first().isVisible(), '본문 문단이 화면에 보인다');
await shot('02-blog-post');
await aria('02-blog-post');
