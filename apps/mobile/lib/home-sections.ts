import type { ServerProfile } from './profile-form.ts';

/**
 * 홈의 「연기 입시」 마감 칸을 보일지 프로필로 정한다(SOMA-654) — 경력이 입시생이면 보인다.
 * 오디션 공고는 홈에 없고, 커뮤니티 탭 「오디션」 분류에서 나이·경력과 상관없이 모두에게 보인다(SOMA-1268).
 */
export function showsHomeAdmissions(profile: Pick<ServerProfile, 'experience'> | null | undefined): boolean {
  return profile?.experience === 'exam_prep';
}
