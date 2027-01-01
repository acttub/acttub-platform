import releases from "./releases.json";

/**
 * 앱 버전별 패치노트. 내용은 releases.json 에 있고 새 버전은 맨 위에 더한다.
 * 문구는 스토어 「새로운 기능」에 올린 것을 따르고, 날짜는 App Store 출시일(한국 시각)이다.
 * 스토어 정보만 바꾼 0.0.4는 뺐다.
 */
export type Release = {
  version: string;
  /** YYYY-MM-DD */
  date: string;
  title: string;
  added?: string[];
  improved?: string[];
  fixed?: string[];
};

export const RELEASES: readonly Release[] = releases;
