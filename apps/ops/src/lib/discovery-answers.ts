/** 앱에 가입할 때 「액터브를 처음 어디서 알게 됐어요?」에 고른 답(SOMA-649)의 짧은 이름. */
const SHORT: Record<string, string> = {
  instagram: '인스타그램', naver_search: '네이버 검색', google_youtube: '구글·유튜브', app_store_search: '스토어 검색', friend: '친구 소개', academy_school: '학원·학교', community: '커뮤니티', other: '그 밖',
}
export const discoveryWord = (source: string | null): string | null => source && (SHORT[source] ?? source)
