import { useFocusEffect } from 'expo-router';
import { useCallback, useEffect, useRef, useState } from 'react';

import { useFocusLoad } from '@/hooks/use-focus-load';
import { screenApi } from '@/lib/screen-api';
import { readHomeSnapshot, writeHomeSnapshot } from '@/lib/home-snapshot';
import type { PracticeDayCount } from '@/lib/practice-activity';
import type { PracticeGroup } from '@/lib/practice/types';
import { rememberPracticeDays, serverPracticeDayRecords } from '@/lib/practice-days';
import type { ScriptCard } from '@/lib/reading/types';

type Records = {
  /** 이 기록을 받은 계정. */
  owner: string | null;
  groups: PracticeGroup[];
  scripts: ScriptCard[];
  /** 서버가 센 날마다의 연습 횟수(코칭·리딩·챌린지) — 「연습 1회」 기준 하나로 센다(SOMA-773). */
  counts: PracticeDayCount[];
  /** 연습한 날 — 서버 기록 ∪ 기기에 쌓인 날(기록을 지워도 남는다). */
  days: { created_at: string }[];
  groupsFailed: boolean;
  /** 대본 목록·연습한 날 중 못 받은 것이 있다 — 센 날이 실제보다 적을 수 있다. */
  recordsFailed: boolean;
};

/** 못 받은 갈래 없이 다 받은 기록인가. */
const whole = (records: Records) => !records.groupsFailed && !records.recordsFailed;

const NOTHING: Records = { owner: null, groups: [], scripts: [], counts: [], days: [], groupsFailed: false, recordsFailed: false };

/** 홈 기록을 한 번 받는다. 떠난 뒤(`alive()`가 false)면 null — 기기에 쌓지도 않는다. */
async function readRecords(owner: string | null, alive: () => boolean): Promise<Records | null> {
  let groupsFailed = false;
  let recordsFailed = false;
  const orEmpty = <T,>(read: () => Promise<T[]>) =>
    Promise.resolve()
      .then(read)
      .catch((): T[] => {
        recordsFailed = true;
        return [];
      });

  const [groups, scripts, counts] = await Promise.all([
    screenApi.listPracticeGroups('all').then(
      (r) => r.groups,
      (): PracticeGroup[] => {
        groupsFailed = true;
        return [];
      },
    ),
    orEmpty(async () => (await screenApi.listReadingScripts()).scripts),
    // 못 받으면 기기 누적분으로 연속일만 그리고, 첫 사용자인지는 정하지 않는다.
    orEmpty(async () => (await screenApi.practiceDays()).counts),
  ]);
  if (!alive()) return null;

  const days = await rememberPracticeDays(serverPracticeDayRecords(counts.map((c) => c.day)), owner);
  if (!alive()) return null;
  // 다음에 앱을 켤 때 이 홈을 먼저 그린다. 받기에 실패한 갈래가 있으면 남기지 않는다.
  const records = { owner, groups, scripts, counts, days, groupsFailed, recordsFailed };
  if (owner && whole(records)) void writeHomeSnapshot({ owner, groups, scripts, counts, activityDays: days });
  return records;
}

/**
 * 홈이 쓰는 기록(연습 묶음·대본·날마다 센 횟수·연습한 날). 홈이 보일 때 새로 받되 방금 받은 것이면 그대로 두고(useFocusLoad), 앱을 켤 때는 지난번 홈(lib/home-snapshot)을 먼저 준다.
 *
 * `status` — loading: 아직 한 번도 못 받음, partial: 못 받은 갈래가 있음(적게 셌을 수 있다), ready: 다 받음.
 */
export function useHomeRecords({ gateOpen, userId }: { gateOpen: boolean; userId: string | null }) {
  const [read, setRecords] = useState<Records | null>(null);
  // 계정이 바뀌면 앞 계정의 기록은 없는 것으로 본다.
  const records = read?.owner === userId ? read : null;
  const focused = useRef(false);
  /** 마지막 읽기 — 이 계정으로 다 받았으면 true. */
  const lastRead = useRef<Promise<boolean>>(Promise.resolve(false));

  const load = useCallback((alive: () => boolean) => {
    lastRead.current = readRecords(userId, alive).then(
      (next) => {
        if (!next) return false;
        // 다 받은 홈이 보이고 있으면 일부만 받은 것으로 바꾸지 않는다.
        setRecords((now) => (now?.owner === userId && whole(now) && !whole(next) ? now : next));
        return whole(next) && userId !== null;
      },
      () => false,
    );
    return lastRead.current;
  }, [userId]);

  useFocusEffect(
    useCallback(() => {
      focused.current = true;
      return () => {
        focused.current = false;
      };
    }, []),
  );
  useFocusLoad(load, [load]);

  // 오프라인으로 켜면 홈이 동의 팝업 뒤에서 기록을 먼저 읽고 실패한 채 남는다. 게이트가 열리는 순간 다시 읽는다(11/2 폰 QA).
  const gateWasOpen = useRef(gateOpen);
  useEffect(() => {
    const opened = gateOpen && !gateWasOpen.current;
    gateWasOpen.current = gateOpen;
    if (!opened) return;
    // 게이트 전에 이 계정으로 다 받았으면 다시 읽지 않는다 — 앱을 켤 때마다 같은 기록을 두 번 받았다(11/3 측정).
    let stale = false;
    void lastRead.current.then((ok) => {
      if (ok || stale) return;
      // 실패했거나 계정을 모르고 센 기록은 버리고 뼈대로 돌린다. 지금 홈에 없으면 홈에 올 때 읽는다.
      setRecords(null);
      if (focused.current) void load(() => focused.current);
    });
    return () => {
      stale = true;
    };
  }, [gateOpen, load]);

  // 앱을 켤 때 지난번 홈(같은 계정, 7일 안)을 먼저 그린다 — 로고를 홈 기록 받기까지 붙잡지 않는다(11/3 폰 QA: 켜는 데 4~6초).
  const snapshotOwner = gateOpen ? userId : null;
  useEffect(() => {
    if (!snapshotOwner) return;
    let live = true;
    void readHomeSnapshot<PracticeGroup, ScriptCard>(snapshotOwner).then((snap) => {
      if (!live || !snap) return;
      // 다 받은 새 답이 먼저 왔으면 덮지 않는다.
      setRecords((now) => (now?.owner === snapshotOwner && whole(now) ? now : { ...NOTHING, owner: snapshotOwner, groups: snap.groups, scripts: snap.scripts, counts: snap.counts, days: snap.activityDays }));
    });
    return () => {
      live = false;
    };
  }, [snapshotOwner]);

  const { groups, scripts, counts, days, recordsFailed } = records ?? NOTHING;
  const status: 'loading' | 'partial' | 'ready' = !records ? 'loading' : whole(records) ? 'ready' : 'partial';
  /** 맨 위에서 당겼을 때 — 떠났으면 답을 버린다. */
  const refresh = useCallback(() => load(() => focused.current), [load]);
  return { status, groups, scripts, counts, days, recordsFailed, refresh };
}
