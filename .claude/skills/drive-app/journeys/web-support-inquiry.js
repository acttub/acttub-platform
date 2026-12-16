// app.support-inquiry — 로그인 없이 고객센터에서 문의를 보낸다. 지도: features/web-support-inquiry.md
// 돌린 뒤 DB 확인: drive.sh sql "select category, email, client, status from support_inquiries order by created_at desc limit 1" --save support-inquiry
const EMAIL = 'drive-inquiry@example.com';
const BODY = 'drive-app 흐름에서 보낸 문의입니다. 화면 이동과 접수를 확인합니다.';

step('랜딩에서 「고객센터」로 간다');
await page.goto(BASE + '/');
await page.getByRole('link', { name: '고객센터' }).first().click();
await waitPath('/help');
await waitText('무엇을 도와드릴까요?');
await shot('01-help');

step('「문의하기」 카드를 누른다');
await page.getByRole('link', { name: /문의하기/ }).first().click();
await waitPath('/help/contact');
await page.getByRole('heading', { name: '문의하기' }).waitFor({ timeout: 15000 });
const submit = page.getByRole('button', { name: '문의 보내기' });
check(await submit.isDisabled(), '빈 양식에서는 「문의 보내기」가 꺼져 있다');
await shot('02-contact-empty');

step('유형·이메일·내용을 채운다');
await page.getByLabel('유형').selectOption('오류 신고');
await page.getByLabel('회신 이메일').fill(EMAIL);
await page.getByLabel('내용').fill(BODY);
check(await submit.isEnabled(), '채우면 「문의 보내기」가 켜진다');
await shot('03-contact-filled');

step('보낸다');
await submit.click();
await page.getByRole('status').getByText('문의를 받았어요').waitFor({ timeout: 15000 });
check((await page.getByRole('status').innerText()).includes(EMAIL), '접수 화면이 적은 이메일을 다시 보여 준다');
await shot('04-contact-done');
await aria('04-contact-done');
