import { useRouter } from 'expo-router';
import { useEffect } from 'react';

import { practiceHref } from '@/lib/practice-mode';

/**
 * 예전 코칭 탭 주소('/coaching') — 연습 탭 코칭으로 보낸다. 서버 공지 버튼·광고·옛 딥링크가 이 주소를 쓸 수 있어 남긴다.
 * 탭 밖 화면이라 Redirect(replace) 대신 이미 있는 탭까지 내려간다. replace 는 탭 묶음을 하나 더 쌓는다.
 */
export default function CoachingRedirect() {
  const router = useRouter();
  useEffect(() => router.dismissTo(practiceHref('coaching')), [router]);
  return null;
}
