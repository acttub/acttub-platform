/**
 * 크롬이 미리 그려 둘 링크. 화면 안 링크에 마우스를 올리면 그 화면을 미리 받아 그려 두어 누르자마자 뜬다. 다른 브라우저는 누른 뒤에
 * 받는다. 응답 머리말 Speculation-Rules(src/lib/site-rules.ts)가 이 주소를 가리킨다.
 * 로그인 전에도 받는다. 주소의 모양만 있고, 미리 그리는 요청도 로그인 문을 지난다.
 */
import type { APIRoute } from 'astro'

const rules = {
  prerender: [{
    where: { and: [{ href_matches: '/ops*' }, { not: { href_matches: '/ops/*\\?*tab=ai*' } }, { not: { selector_matches: '[download], [target=_blank]' } }] },
    eagerness: 'moderate',
  }],
}

export const GET: APIRoute = () =>
  new Response(JSON.stringify(rules), { headers: { 'Content-Type': 'application/speculationrules+json', 'Cache-Control': 'public, max-age=3600' } })
