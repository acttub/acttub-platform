/** 2 = 0.1.0 회차(practice) 기록. 옛 세션 기록(1)은 읽지 않고 버린다. */
export const ANALYSIS_SCHEMA_VERSION = 2;

export type PendingAnalysisRecord = {
  schemaVersion: number;
  owner: string;
  practice_id: string;
  /** 기다리기 시작한 시각. 시각을 적지 않던 옛 기록에는 없고, 가장 오래된 것으로 본다. */
  saved_at?: number;
};

export type PendingAnalysisHandle = {
  key: string;
  record: PendingAnalysisRecord;
};
