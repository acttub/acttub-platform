/// <reference types="vitest/config" />
import { getViteConfig } from 'astro/config'

// 서버는 사람 목록 환경변수가 없으면 던진다(src/lib/private-data.ts). 테스트는 빈 목록으로 시작하고,
// 목록이 필요한 테스트는 vi.stubEnv 로 바꾼다.
export default getViteConfig({
  test: {
    env: {
      OPS_TEAM_ACTORS: '{"actors":[]}',
      OPS_ADVISORS: '{"advisors":[]}',
    },
  },
})
