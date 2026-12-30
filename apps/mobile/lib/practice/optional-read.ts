import { errorCode } from '../api-request.ts';

/** 해당 회차의 자료가 아직 없는 경우만 빈 상태다. 다른 404나 권한·연결 실패는 조회 오류로 남긴다. */
export function optionalPracticeRead<T>(missing: 'note_not_found' | 'journal_not_found') {
  return async (get: (practiceId: string) => Promise<T>, practiceId: string): Promise<T | null> => {
    try {
      return await get(practiceId);
    } catch (error) {
      if (errorCode(error) === missing) return null;
      throw error;
    }
  };
}
