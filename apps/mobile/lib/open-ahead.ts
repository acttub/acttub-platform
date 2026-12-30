import { aheadApi, screenApi } from './screen-api';

/** 다음 화면이 부를 답을 미리 받는다. 답은 lib/kept-reads 에 남아 화면이 열리자마자 쓴다. 실패하면 화면이 다시 부른다. */
const ask = (...reads: Promise<unknown>[]) => {
  for (const read of reads) void read.catch(() => undefined);
};

export const openAhead = {
  post: (id: string) => ask(screenApi.communityPost(id), screenApi.communityComments(id)),
  challenge: (id: string) => ask(screenApi.getChallenge(id), screenApi.listChallengeEntries(id, { sort: 'likes' })),
  group: (rootId: string) => ask(screenApi.getPracticeGroup(rootId)),
  conversation: (id: string) => ask(screenApi.conversation(id), screenApi.listMessages(id)),
  script: (id: string) => ask(screenApi.getReadingScript(id), screenApi.listReadingSessions(id)),
  /** 대화 화면 — 연습을 받자마자 대화, 본 장면, 노트를 함께 부른다. */
  coach: (practiceId: string, conversationId: string, closed: boolean) =>
    ask(aheadApi.getConversation(conversationId), aheadApi.getPracticeAnalysis(practiceId), ...(closed ? [aheadApi.getPracticeNote(practiceId)] : [])),
  session: (id: string) => ask(screenApi.getReadingSession(id)),
  report: (id: string) => ask(screenApi.getPracticeNote(id), screenApi.getPractice(id), screenApi.getPracticeJournal(id)),
};

/** 목록을 밀려고 댄 손가락은 이만큼 머물지 않는다. */
const HOLD_MS = 40;
let timer: ReturnType<typeof setTimeout> | undefined;

/** 손가락이 잠깐 머물면 다음 화면의 답을 미리 받는다. 돌려받은 둘을 누르는 줄에 그대로 붙인다. */
export function pressAhead(run: () => void): { onPressIn: () => void; onPressOut: () => void } {
  return {
    onPressIn: () => {
      clearTimeout(timer);
      timer = setTimeout(run, HOLD_MS);
    },
    onPressOut: () => clearTimeout(timer),
  };
}
