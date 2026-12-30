import Feather from '@expo/vector-icons/Feather';
import { Stack, useLocalSearchParams, useRouter } from 'expo-router';
import * as Haptics from 'expo-haptics';
import { Image } from 'expo-image';
import { StatusBar } from 'expo-status-bar';
import { useIsFocused } from 'expo-router/react-navigation';
import { VideoView, type VideoPlayer } from 'expo-video';
import { useCallback, useEffect, useEffectEvent, useRef, useState } from 'react';
import {
  Animated,
  FlatList,
  Pressable,
  StyleSheet,
  Text,
  useAnimatedValue,
  useWindowDimensions,
  View,
  type GestureResponderEvent,
  type NativeScrollEvent,
  type NativeSyntheticEvent,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { useAppDialog, type DialogAction } from '@/components/app-dialog';
import { ChallengeCommentsSheet } from '@/components/challenge-comments-sheet';
import { ChallengeReportSheet } from '@/components/challenge-report-sheet';
import { useEntryShare } from '@/components/entry-share-sheet';
import { pt } from '@/components/ui/anchored-menu';
import { Button } from '@/components/ui/buttons';
import { UserAvatar } from '@/components/ui/default-avatar';
import { DialogButtons, DialogCard } from '@/components/ui/dialog';
import { MASCOT } from '@/components/ui/mascot';
import { StatusScreen } from '@/components/ui/status-screen';
import { Toast } from '@/components/ui/toast';
import { ScrimGradient } from '@/components/ui/band-gradient';
import { MaterialIcon } from '@/components/ui/material-icon';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { useFeedPlayers } from '@/hooks/use-feed-players';
import { useLatestRef } from '@/hooks/use-latest-ref';
import { useOnMount } from '@/hooks/use-on-mount';
import { type Page, usePagedList } from '@/hooks/use-paged-list';
import { useRenderSnapshot } from '@/hooks/use-render-snapshot';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { browseFailure, browseFailureMessage, isCursorExpired, isEnded, rankEntries } from '@/lib/challenge/browse';
import { blockFailureMessage, buildReportBody, canBlock, reportDoneMessage, reportFailure, reportFailureMessage } from '@/lib/challenge/moderation';
import { commentCountAfter } from '@/lib/challenge/entry';
import { playMenuItems, type PlayMenuItem } from '@/lib/challenge/menu';
import { cachedEntryThumb } from '@/lib/challenge/entry-thumbs';
import { takeOpeningEntry } from '@/lib/challenge/opening';
import { openChallengeRecording } from '@/lib/challenge/perform';
import {
  canReact,
  DOUBLE_TAP_MS,
  doubleTapAction,
  isDoubleTap,
  optimisticLike,
  optimisticSave,
  reactFailure,
  reactFailureMessage,
  type LastTap,
} from '@/lib/challenge/react';
import type { ChallengeDetail, EntryCard, ReportReason, ReportTarget } from '@/lib/challenge/types';
import { createViewTracker, VIEW_THRESHOLD_MS } from '@/lib/challenge/views';
import { enteredChallengeIds } from '@/lib/challenge/entered';
import { useAuth } from '@/lib/auth';
import { translate as t } from '@/lib/i18n';
import { iosStatusBar } from '@/lib/ios-status-bar';
import { newRequestId } from '@/lib/request-id';
import { runTask } from '@/lib/run-task';

/** 목록에 든 참여작. 재생 주소는 받은 지 10분이면 닫히므로 받은 시각을 함께 든다. */
type FeedEntry = EntryCard & { received_at: number };
const received = (entry: EntryCard): FeedEntry => ({ ...entry, received_at: Date.now() });
/** 받은 지 이만큼 지난 재생 주소는 틀기 전에 새로 받는다. */
const URL_FRESH_MS = 9 * 60_000;

// 훅에서 받은 재생기의 네이티브 속성은 화면 밖에서 바꾼다. React Compiler는 훅의 반환값을 읽기 전용으로 본다.
function setPlayerMuted(player: VideoPlayer, muted: boolean) {
  player.muted = muted;
}

function seekTo(player: VideoPlayer, seconds: number) {
  player.currentTime = seconds;
}

/**
 * A15 챌린지 피드 — 고른 챌린지 **안에서만** 참여작을 위아래로 넘겨 본다.
 *
 * 진입한 참여작부터 상세와 같은 순서(좋아요순)로 이어지고 끝에서 종료 안내를 보여 준다. 여러
 * 챌린지를 섞는 전체 피드는 없다. 20개씩 커서로 이어 받는다. 플레이어는 하나만 두고 활성
 * 페이지에서만 그린다. 조회수는 3초 이상 재생된 사건마다 한 번 보내고(본인 재생·미리 불러오기·
 * 자동 반복은 세지 않는다) 실패해도 재생을 막지 않는다.
 *
 * 반응(challenge.react): 좋아요는 먼저 표시를 바꾸고 서버가 실패하면 되돌려 알린다. 저장·댓글도
 * 같은 자리에 있고 자기 참여작에는 좋아요·저장을 하지 않는다. 신고(A15.4)는 사유 다섯에 기타
 * 메모이고, 차단하면 그 사람의 참여작이 이 화면에서 바로 사라진다(상대에게 알리지 않는다).
 *
 * 영상을 두 번 누르면 인스타처럼 누른 자리에 하트가 뜨고 좋아요가 된다(이미 눌렀으면 취소하지
 * 않고 하트만). 한 번 누르기(재생·멈춤)는 두 번 누르기와 구분하려고 DOUBLE_TAP_MS 만큼 늦게 반응한다.
 */
export default function ChallengePlayScreen() {
  const router = useRouter();
  const { width, height } = useWindowDimensions();
  // SafeAreaView 대신 루트 값을 쓴다 — 전체 화면 모달 안의 SafeAreaView 는 올라오는 중 받은 0을 고치지 않아 iOS 에서 닫기가 상태 표시줄 밑에 깔렸다.
  const insets = useSafeAreaInsets();
  const { alert, confirm, sheet, dialog } = useAppDialog();
  const { user } = useAuth();
  const { id, entryId } = useLocalSearchParams<{ id?: string; entryId?: string }>();
  // 방금 누른 카드에 재생 주소가 있으면 목록을 기다리지 않고 그 영상부터 튼다. 목록이 오면 첫 줄이 같은 참여작이라 그대로 이어진다.
  const [tapped] = useState<FeedEntry | null>(() => takeOpeningEntry(entryId));
  const [challenge, setChallenge] = useState<ChallengeDetail | null>(null);
  const canRecord = useRenderSnapshot(() => !!challenge && !isEnded(challenge));
  // 이미 참여했으면(나만 보기 포함) 빈 화면에서 「첫 번째로 참여해 보세요」를 띄우지 않고 버튼도 「한 번 더 찍기」로 둔다(SOMA-995).
  const [entered, setEntered] = useState(false);
  const challengeIdRef = useRef<string | null>(null);
  const fetchEntries = useCallback(
    async (cursor?: string): Promise<Page<FeedEntry>> => {
      if (cursor) {
        // 참여작 id 로만 들어오면 라우트에 챌린지 id 가 없다 — 불러온 챌린지의 id 로 이어 받는다.
        const list = await api.listChallengeEntries(challengeIdRef.current ?? '', { sort: 'likes', cursor });
        return { items: rankEntries(list.entries, 'likes').map(received), next: list.next_cursor };
      }
      // 저장한 영상·내 영상에서는 챌린지 id 없이 참여작 id 만 넘어온다 — 참여작에서 챌린지를 알아낸다.
      // 내 비공개 참여작은 피드(공개 목록)에 없어 404 가 되므로 그 참여작 한 개만 보여 준다(SOMA-738).
      // 챌린지 id 를 알면 참여작·챌린지·목록을 한꺼번에 묻는다 — 전에는 셋을 차례로 받아 영상이 늦게 떴다(11/2 폰 QA).
      const ownRead = entryId ? api.getEntry(entryId).catch(() => null) : Promise.resolve(null);
      const challengeId = id ?? (await ownRead)?.challenge_id;
      if (!challengeId) throw Object.assign(new Error('not_found'), { status: 404 });
      const listRead = api.listChallengeEntries(challengeId, { sort: 'likes', fromEntry: entryId });
      listRead.catch(() => undefined);
      const [detail, own] = await Promise.all([api.getChallenge(challengeId), ownRead]);
      const onUsed = () => {
        challengeIdRef.current = detail.id;
        setChallenge(detail);
      };
      try {
        const list = await listRead;
        return { items: rankEntries(list.entries, 'likes').map(received), next: list.next_cursor, onUsed };
      } catch (e) {
        if (own && browseFailure(e).kind === 'not_found') return { items: [received(own)], next: null, onUsed };
        throw e;
      }
    },
    [entryId, id],
  );
  // 정렬 기준이 바뀌면(410) 처음부터 다시 읽는다.
  const {
    items: entries,
    error: listError,
    hasMore,
    refresh,
    loadMore,
    setItems: setEntries,
  } = usePagedList(id || entryId ? fetchEntries : null, {
    idOf: (entry) => entry.id,
    isExpired: isCursorExpired,
    initial: tapped ? { items: [tapped], next: null } : null,
  });
  const error = listError && !entries ? browseFailureMessage(browseFailure(listError)) : null;
  const patchEntry = (entryId: string, patch: Partial<FeedEntry>) =>
    setEntries((prev) => prev.map((e) => (e.id === entryId ? { ...e, ...patch } : e)));

  useEffect(() => {
    void refresh();
  }, [refresh]);
  const [active, setActive] = useState(0);
  const [atEnd, setAtEnd] = useState(false);
  const [playing, setPlaying] = useState(true);
  // 소리는 켠 채로 튼다 — 연기 영상은 대사가 반이다. 끄고 싶으면 위의 스피커로 끈다.
  const [muted, setMuted] = useState(false);
  /** 서버 답을 기다리는 좋아요·저장 — 참여작과 동작마다 따로 막는다. */
  const reacting = useRef(new Set<string>());
  const [commentsOpen, setCommentsOpen] = useState(false);
  const [playFailed, setPlayFailed] = useState(false);
  /** 「다시 시도」를 누를 때마다 올라가 같은 참여작의 영상을 다시 받는다. */
  const [retryTick, setRetryTick] = useState(0);
  // 모자이크를 잠시 빼고 원본으로 보는 내 참여작(SOMA-809). 다른 참여작으로 넘기면 그 참여작은 모자이크본이다.
  const [originalFor, setOriginalFor] = useState<string | null>(null);
  const resumeAt = useRef(0);
  const [reportTarget, setReportTarget] = useState<{ type: ReportTarget; id: string } | null>(null);
  const listRef = useRef<FlatList<FeedEntry>>(null);
  // 신고·차단은 서버 답을 기다린 뒤 빼므로, 그때 보고 있는 자리를 읽는다.
  const shown = useLatestRef({ entries, active });

  const focused = useIsFocused();
  const { player, playerOf, load, unload, prepare, turnTo } = useFeedPlayers();

  // 재생할 수 없는 영상(0.2초짜리 등)이면 무한 로딩 대신 안내한다.
  useEffect(() => {
    const sub = player.addListener('statusChange', ({ status }) => {
      if (status === 'error') setPlayFailed(true);
      else if (status === 'readyToPlay') setPlayFailed(false);
    });
    return () => sub.remove();
  }, [player]);

  useEffect(() => {
    setPlayerMuted(player, muted);
  }, [muted, player]);

  /** 조회수 사건 — 한 재생에 한 번, 실패는 삼킨다. */
  const [viewTracker] = useState(() =>
    createViewTracker({
      send: (entry, eventId) => api.recordEntryView(entry, eventId),
      newEventId: newRequestId,
    }),
  );

  useEffect(() => {
    const cid = challenge?.id;
    if (!cid) return;
    let live = true;
    void enteredChallengeIds().then((ids) => {
      if (live) setEntered(ids.has(cid));
    });
    return () => {
      live = false;
    };
  }, [challenge?.id]);

  // 목록이 보던 자리보다 짧아지면 효과가 돌기 전에 남은 마지막 참여작으로 당긴다.
  if (entries?.length && active >= entries.length) setActive(entries.length - 1);

  const current = entries?.[active];
  const currentId = current?.id;
  const showOriginal = originalFor === currentId;

  // 넘긴 참여작마다 한 번 센다. 차단으로 자리 번호만 바뀐 것은 넘긴 것이 아니다.
  const logSwipe = useEffectEvent(() => logEvent('challenge_swipe', { index: active }));
  useEffect(() => {
    if (currentId) logSwipe();
  }, [currentId]);

  // 보는 참여작의 영상으로 갈아끼운다. 원본·모자이크본을 바꿀 때도 보던 자리에서 이어 튼다. 위에 촬영 같은 다른 화면이
  // 올라오면 영상을 내려놓아 메모리를 돌려주고, 돌아오면 다시 튼다(SOMA-699).
  const switchVideo = useEffectEvent(() => {
    if (!focused) {
      player.pause();
      unload();
      return;
    }
    if (!current) return;
    let alive = true;
    const play = async () => {
      let entry = current;
      if (Date.now() - entry.received_at > URL_FRESH_MS) {
        player.pause();
        // 새 주소를 못 받으면 받아 둔 주소로 틀어 본다.
        const again = await api.getEntry(entry.id).catch(() => null);
        if (!alive) return;
        if (again) {
          const fresh = { playback_url: again.playback_url, original_playback_url: again.original_playback_url, received_at: Date.now() };
          entry = { ...entry, ...fresh };
          patchEntry(entry.id, fresh);
        }
      }
      const source = sourceOf(entry, originalFor);
      setPlayFailed(!source);
      if (!source) return;
      await load(source);
      if (!alive) return;
      if (resumeAt.current > 0) {
        seekTo(player, resumeAt.current);
        resumeAt.current = 0;
      }
      player.play();
      setPlaying(true);
    };
    void play().catch(() => alive && setPlayFailed(true));
    // 불러오기가 끝나지 않는 영상은 안내로 바꾼다.
    const timer = setTimeout(() => {
      if (alive && player.status !== 'readyToPlay') setPlayFailed(true);
    }, 15_000);
    return () => {
      alive = false;
      clearTimeout(timer);
    };
  });
  // 참여작 id 에 묶는다 — 좋아요·저장·이어 받기로 배열만 바뀌거나 주소만 새로 받아도 영상이 처음부터 다시 틀리지 않는다(SOMA-1073).
  useEffect(() => switchVideo(), [currentId, showOriginal, focused, player, retryTick]);

  // 보는 영상이 돌기 시작하면 다음 영상의 앞부분을 받아 둔다. 넘기는 동안 첫 장면이 보이고, 넘기면 바로 돈다.
  const following = entries?.[active + 1];
  const nextSource = useRenderSnapshot(() =>
    following && Date.now() - following.received_at < URL_FRESH_MS ? sourceOf(following, null) : null,
  );
  useEffect(() => {
    if (!focused || !nextSource) return;
    let timer: ReturnType<typeof setTimeout> | null = null;
    // 넘기는 움직임이 끝난 뒤에 받는다. 되돌아가면 앞 영상이 아직 올라가 있어 바로 이어진다.
    const later = () => {
      if (timer === null) timer = setTimeout(() => prepare(nextSource), 400);
    };
    if (player.status === 'readyToPlay') later();
    const sub = player.addListener('statusChange', ({ status }) => {
      if (status === 'readyToPlay') later();
    });
    return () => {
      sub.remove();
      if (timer) clearTimeout(timer);
    };
  }, [focused, nextSource, player, prepare]);

  /** 내 참여작의 원본·모자이크본을 바꾼다. 보던 자리는 그대로 둔다. */
  const toggleOriginal = (entry: EntryCard) => {
    resumeAt.current = player.currentTime;
    setOriginalFor((was) => (was === entry.id ? null : entry.id));
  };

  // 3초 이상 본 재생만 조회수가 된다. 자동 반복으로 되감긴 뒤는 같은 재생으로 다시 세지 않는다.
  // 참여작 id 에 묶는다 — 좋아요로 배열이 바뀔 때마다 시작 시각이 다시 잡혀 조회가 안 세지면 안 된다.
  const currentIsMine = Boolean(current?.is_mine);
  useEffect(() => {
    if (!currentId || !playing) return;
    const startedAt = Date.now();
    const timer = setInterval(() => {
      void viewTracker.onProgress(currentId, {
        elapsedMs: Date.now() - startedAt,
        isOwn: currentIsMine,
        isRepeat: player.currentTime < VIEW_THRESHOLD_MS / 1000 && Date.now() - startedAt > VIEW_THRESHOLD_MS,
      });
    }, 1_000);
    return () => clearInterval(timer);
  }, [currentId, currentIsMine, player, playing, viewTracker]);

  /** 화면의 절반을 넘으면 그 영상으로 바꾼다. 손을 뗀 뒤 미끄러지는 0.3초를 기다리지 않는다. */
  const onPage = useCallback(
    (e: NativeSyntheticEvent<NativeScrollEvent>) => {
      const next = Math.round(e.nativeEvent.contentOffset.y / height);
      const to = entries?.[next];
      if (next === active || !to) return;
      viewTracker.leave(entries?.[active]?.id ?? '');
      turnTo(sourceOf(to, originalFor));
      setActive(next);
    },
    [active, entries, height, originalFor, turnTo, viewTracker],
  );
  const onMomentumEnd = useCallback(
    (e: NativeSyntheticEvent<NativeScrollEvent>) => {
      onPage(e);
      const next = Math.round(e.nativeEvent.contentOffset.y / height);
      const total = entries?.length ?? 0;
      // 끝에 닿으면 다음 20개를 받고, 더 없으면 종료 안내를 보인다.
      if (next >= total - 2) {
        if (hasMore) void loadMore();
        else if (next === total - 1) setAtEnd(true);
      }
    },
    [entries, hasMore, height, loadMore, onPage],
  );

  const togglePlay = useCallback(() => {
    if (playing) player.pause();
    else player.play();
    setPlaying((v) => !v);
  }, [player, playing]);
  // 한 번 누르기는 잠깐 기다렸다가 처리하므로 그때의 최신 재생 상태로 바꾸게 한다.
  const togglePlayRef = useLatestRef(togglePlay);

  const lastTap = useRef<LastTap | null>(null);
  const singleTapTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  /** 두 번 누른 자리에 띄울 하트. key 가 바뀌면 애니메이션을 처음부터 다시 한다. */
  const [burst, setBurst] = useState<{ key: number; x: number; y: number; tilt: number } | null>(null);
  const cancelSingleTap = () => {
    if (singleTapTimer.current) clearTimeout(singleTapTimer.current);
    singleTapTimer.current = null;
  };
  // 다른 참여작으로 넘기거나 화면을 닫으면 기다리던 한 번 누르기와 하트를 버린다.
  useEffect(() => {
    cancelSingleTap();
    lastTap.current = null;
    setBurst(null);
  }, [active]);
  useEffect(() => cancelSingleTap, []);

  const perform = () => {
    if (challenge) openChallengeRecording(router, challenge);
  };
  const entryShare = useEntryShare(challenge?.line ?? '', () =>
    void alert({ title: t('entryShare.title'), message: t('entryShare.none') }),
  );
  const share = (entry: EntryCard) => {
    logEvent('challenge_share', { id: entry.id });
    // 공유 시트(SOMA-819) — 내 참여작은 인스타 스토리·영상 저장, 공개 참여작은 딥링크(회원 앱에서 열면 노출 조건을 확인한 뒤 그 참여작부터 연다).
    entryShare.open(entry);
  };

  /** 좋아요 — 먼저 표시를 바꾸고 서버가 실패하면 되돌린다. 자기 것에는 하지 않는다. */
  const toggleLike = async (entry: EntryCard) => {
    const key = `like:${entry.id}`;
    if (!canReact(entry) || reacting.current.has(key)) return;
    const before = { liked: entry.liked, likeCount: entry.like_count };
    const next = optimisticLike(before);
    patchEntry(entry.id, { liked: next.liked, like_count: next.likeCount });
    reacting.current.add(key);
    await runTask(
      async () => {
        const result = await api.likeEntry(entry.id, next.liked);
        patchEntry(entry.id, { liked: result.liked, like_count: result.like_count });
      },
      (e) => {
        patchEntry(entry.id, { liked: before.liked, like_count: before.likeCount });
        void alert({ title: t('react.likeFailTitle'), message: reactFailureMessage(reactFailure(e)) });
      },
      () => reacting.current.delete(key),
    );
  };

  /** 영상 누르기 — 한 번은 재생·멈춤, 같은 참여작을 빠르게 두 번 누르면 좋아요(인스타식). */
  const onVideoPress = (entry: EntryCard, e: GestureResponderEvent) => {
    const now = Date.now();
    if (!isDoubleTap(lastTap.current, now, entry.id)) {
      lastTap.current = { at: now, entryId: entry.id };
      cancelSingleTap();
      singleTapTimer.current = setTimeout(() => {
        singleTapTimer.current = null;
        togglePlayRef.current();
      }, DOUBLE_TAP_MS);
      return;
    }
    // 계속 빠르게 누르면 하트만 더 띄우고 재생·멈춤은 건드리지 않는다.
    lastTap.current = { at: now, entryId: entry.id };
    cancelSingleTap();
    const action = doubleTapAction(entry);
    if (action === 'none') return;
    const x = e?.nativeEvent?.locationX ?? width / 2;
    const y = e?.nativeEvent?.locationY ?? height / 2;
    setBurst({ key: now, x, y, tilt: Math.round(Math.random() * 30 - 15) });
    try {
      void Promise.resolve(Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light)).catch(() => {});
    } catch {
      // 진동이 안 되는 기기에서도 좋아요는 그대로 한다.
    }
    if (action === 'like') {
      logEvent('challenge_double_tap_like', { id: entry.id });
      void toggleLike(entry);
    }
  };

  /** 저장 — 다시 찾아볼 개인 북마크다. 자기 것은 저장하지 않는다. */
  const toggleSave = async (entry: EntryCard) => {
    const key = `save:${entry.id}`;
    if (!canReact(entry) || reacting.current.has(key)) return;
    const next = optimisticSave(entry.saved);
    patchEntry(entry.id, { saved: next });
    reacting.current.add(key);
    await runTask(
      async () => {
        const result = await api.saveEntry(entry.id, next);
        patchEntry(entry.id, { saved: result.saved });
      },
      (e) => {
        patchEntry(entry.id, { saved: entry.saved });
        void alert({ title: t('react.saveFailTitle'), message: reactFailureMessage(reactFailure(e)) });
      },
      () => reacting.current.delete(key),
    );
  };

  /** 신고·차단한 참여작을 뺀다. 보던 참여작이 그대로 보이게 앞에서 빠진 만큼 자리를 당기고, 보던 것이 빠졌으면 다음 것이 온다. */
  const dropEntries = (gone: (entry: EntryCard) => boolean) => {
    const list = shown.current.entries ?? [];
    const at = shown.current.active - list.slice(0, shown.current.active).filter(gone).length;
    const next = Math.max(0, Math.min(at, list.filter((entry) => !gone(entry)).length - 1));
    setEntries((prev) => prev.filter((entry) => !gone(entry)));
    setActive(next);
    listRef.current?.scrollToOffset({ offset: height * next, animated: false });
  };

  /** 차단 — 그 사람의 참여작이 이 화면에서 바로 사라진다. 상대에게는 알리지 않는다. */
  const blockAuthor = async (entry: EntryCard) => {
    const authorId = entry.author.user_id ?? null;
    if (!canBlock({ authorId, myId: user?.id ?? null })) return;
    const ok = await confirm({
      title: t('react.blockTitle'),
      message: t('react.blockBody'),
      confirmLabel: t('react.blockConfirm'),
      destructive: true,
    });
    if (!ok) return;
    try {
      await api.blockUser(authorId as string, true);
      dropEntries((e) => e.author.user_id === authorId);
      void alert({ title: t('react.blockDoneTitle'), message: t('react.blockDone') });
    } catch (e) {
      void alert({ title: t('react.blockFailTitle'), message: blockFailureMessage(e) });
    }
  };

  const sendReport = async (reason: ReportReason, note: string) => {
    const target = reportTarget;
    setReportTarget(null);
    if (!target) return;
    try {
      await api.createReport(
        buildReportBody({ requestId: newRequestId(), target: target.type, targetId: target.id, reason, note }),
      );
      logEvent('challenge_report', { reason, target: target.type });
      void alert({ title: t('videoReport.doneTitle'), message: reportDoneMessage(target.type) });
      if (target.type === 'entry') dropEntries((e) => e.id === target.id);
    } catch (e) {
      void alert({ title: t('videoReport.failTitle'), message: reportFailureMessage(reportFailure(e)) });
    }
  };

  /** ⋯ 메뉴 — 화면에 버튼이 있는 좋아요·저장·공유는 빼고 신고·차단만(lib/challenge/menu). */
  const menuFor = (entry: EntryCard) => playMenuItems({ entry, challenge, myId: user?.id ?? null });
  const openMenu = (entry: EntryCard, e?: GestureResponderEvent) => {
    const action: Record<PlayMenuItem, DialogAction> = {
      report_entry: { label: t('react.menuReport'), icon: 'flag', onPress: () => setReportTarget({ type: 'entry', id: entry.id }) },
      report_challenge: {
        label: t('react.menuReportChallenge'),
        icon: 'flag',
        onPress: () => challenge && setReportTarget({ type: 'challenge', id: challenge.id }),
      },
      block: { label: t('react.menuBlock'), icon: 'slash', onPress: () => void blockAuthor(entry) },
    };
    void sheet({ anchor: pt(e), actions: menuFor(entry).map((item) => action[item]) });
  };

  const renderItem = ({ item, index }: { item: EntryCard; index: number }) => {
    const isActive = index === active;
    const canTouch = canReact(item);
    // 보는 참여작의 영상. 바로 다음 참여작은 받아 둔 첫 장면을 미리 보인다. 아직 없으면 목록에서 떠 둔 그림을 보인다.
    const shownBy = isActive || index === active + 1 ? playerOf(sourceOf(item, originalFor)) : null;
    const still = cachedEntryThumb(item.playback_url);
    return (
      <View style={{ width, height }}>
        {still && <Image style={StyleSheet.absoluteFill} source={still} contentFit="cover" />}
        {shownBy && <VideoView style={StyleSheet.absoluteFill} player={shownBy} contentFit="cover" nativeControls={false} />}
        <Pressable
          style={StyleSheet.absoluteFill}
          onPress={(e) => onVideoPress(item, e)}
          accessibilityRole="button"
          accessibilityLabel={t(playing ? 'react.pauseA11y' : 'react.playA11y')}
          ph-label="challenge_play_toggle">
          {isActive && !playing && (
            <View style={styles.pauseCenter}>
              <Feather name="play" size={40} color={palette.onAccent} />
            </View>
          )}
        </Pressable>
        {isActive && burst && (
          <LikeBurst key={burst.key} x={burst.x} y={burst.y} tilt={burst.tilt} onDone={() => setBurst(null)} />
        )}
        {/* 위·아래 막은 가장자리만 진하고 영상 쪽으로 갈수록 투명해진다 — 아래 절반을 같은 진하기로 덮던 박스를 바꿨다. */}
        <ScrimGradient color={SCRIM_COLOR} alphas={SCRIM_TOP} height={130} style={styles.scrimTop} />
        <ScrimGradient color={SCRIM_COLOR} alphas={SCRIM_BOTTOM} height={330} style={styles.scrimBottom} />

        <View style={[styles.overlay, { paddingTop: insets.top, paddingBottom: insets.bottom }]} pointerEvents="box-none">
          <View style={styles.top}>
            <Pressable onPress={() => router.back()} hitSlop={10} accessibilityRole="button" accessibilityLabel={t('common.close')} ph-label="challenge_play_close">
              <Feather name="x" size={24} color={palette.onAccent} />
            </Pressable>
            <View style={styles.author}>
              <UserAvatar size={24} radius={12} seed={item.author.user_id} photoUrl={item.author.photo_url} />
              <Text style={styles.authorName}>{item.author.name}</Text>
            </View>
            <View style={styles.topRight}>
              <Pressable
                onPress={() => setMuted((v) => !v)}
                hitSlop={10}
                accessibilityRole="button"
                accessibilityLabel={t(muted ? 'react.unmute' : 'react.mute')}
                ph-label="challenge_play_mute">
                <Feather name={muted ? 'volume-x' : 'volume-2'} size={22} color={palette.onAccent} />
              </Pressable>
              {menuFor(item).length > 0 ? (
                <Pressable
                  onPress={(e) => openMenu(item, e)}
                  hitSlop={10}
                  accessibilityRole="button"
                  accessibilityLabel={t('react.moreA11y')}
                  ph-label="challenge_play_more">
                  <Feather name="more-horizontal" size={24} color={palette.onAccent} />
                </Pressable>
              ) : null}
            </View>
          </View>

          <View style={styles.flex} pointerEvents="none" />

          <View style={styles.bottom}>
            <Text style={styles.storyLabel}>
              {index + 1} / {entries?.length ?? 0}
            </Text>
            <Text style={styles.line}>{challenge ? `“${challenge.line}”` : ''}</Text>
            <Text style={styles.work}>{challenge?.work ?? ''}</Text>
            {!!item.caption && <Text style={styles.work}>{item.caption}</Text>}
            {item.is_mine && !!item.original_playback_url && (
              <Pressable
                style={styles.originalToggle}
                onPress={() => toggleOriginal(item)}
                hitSlop={8}
                accessibilityRole="button"
                accessibilityLabel={t(originalFor === item.id ? 'challenges.showMosaic' : 'challenges.showOriginal')}
                ph-label="challenge_play_original_toggle">
                <Feather name={originalFor === item.id ? 'eye-off' : 'eye'} size={14} color={palette.onAccent} />
                <Text style={styles.originalToggleText}>{t(originalFor === item.id ? 'challenges.showMosaic' : 'challenges.showOriginal')}</Text>
              </Pressable>
            )}

            <View style={styles.actions}>
              <Pressable
                style={[styles.action, !canTouch && styles.actionOff]}
                onPress={() => void toggleLike(item)}
                disabled={!canTouch}
                accessibilityRole="button"
                accessibilityLabel={t('react.menuLike')}
                ph-label="challenge_play_like">
                {item.liked ? (
                  <MaterialIcon name="heart" size={22} color={palette.danger} testID="liked-heart" />
                ) : (
                  <Feather name="heart" size={22} color={palette.onAccent} />
                )}
                <Text style={styles.actionText}>{item.like_count}</Text>
              </Pressable>
              <Pressable
                style={[styles.action, !canTouch && styles.actionOff]}
                onPress={() => void toggleSave(item)}
                disabled={!canTouch}
                accessibilityRole="button"
                accessibilityLabel={t('react.menuSave')}
                ph-label="challenge_play_save">
                {item.saved ? (
                  <MaterialIcon name="bookmark-check" size={24} color={palette.onAccent} testID="saved-bookmark" />
                ) : (
                  <Feather name="bookmark" size={22} color={palette.onAccent} />
                )}
              </Pressable>
              <Pressable style={styles.action} onPress={() => setCommentsOpen(true)} accessibilityRole="button" accessibilityLabel={t('react.menuComment')} ph-label="challenge_play_comment">
                <Feather name="message-circle" size={22} color={palette.onAccent} />
                <Text style={styles.actionText}>{item.comment_count}</Text>
              </Pressable>
              <Pressable style={styles.action} onPress={() => share(item)} accessibilityRole="button" accessibilityLabel={t('react.menuShare')} ph-label="challenge_play_share">
                <Feather name="share-2" size={22} color={palette.onAccent} />
              </Pressable>
            </View>

            {canRecord && (
              <Button
                style={styles.perform}
                label={t(entered ? 'challenges.performAgainCta' : 'challenges.performCta')}
                icon={<Feather name="video" size={16} color={palette.onAccent} />}
                onPress={perform}
              />
            )}
          </View>
        </View>
        {isActive && playFailed && (
          <View style={styles.playFail}>
            <DialogCard title={t('challenges.playFailTitle')} message={t('challenges.playFailSub')}>
              <DialogButtons
                cancelLabel={t('challenges.playFailClose')}
                onCancel={() => router.back()}
                confirmLabel={t('challenges.playFailRetry')}
                onConfirm={() => {
                  // 닫힌 주소일 수 있다 — 받은 시각을 비워 새 주소를 받게 한다.
                  setPlayFailed(false);
                  patchEntry(item.id, { received_at: 0 });
                  setRetryTick((n) => n + 1);
                }}
              />
            </DialogCard>
          </View>
        )}
      </View>
    );
  };

  const statusBarStyle = error || entries?.length === 0 ? 'dark' : 'light';
  return (
    <View style={styles.root}>
      <Stack.Screen options={{ headerShown: false, ...iosStatusBar(statusBarStyle) }} />
      <StatusBar style={statusBarStyle} />
      {/* 불러오는 중에도 항상 닫을 수 있게 한다(SOMA-738). */}
      {entries === null && (
        <View style={[styles.loadingClose, { paddingTop: 8 + insets.top }]} pointerEvents="box-none">
          <Pressable onPress={() => router.back()} hitSlop={12} accessibilityRole="button" accessibilityLabel={t('common.close')} ph-label="challenge_play_close">
            <Feather name="x" size={24} color={palette.onAccent} />
          </Pressable>
        </View>
      )}
      {!!error && (
        <StatusScreen
          safeArea
          header={t('challenges.entryTitle')}
          onBack={() => router.back()}
          title={t('challenges.loadFailTitle')}
          body={error}
          primary={{
            label: t('common.retry'),
            onPress: () => void refresh(),
          }}
        />
      )}
      {entries !== null && entries.length === 0 && !error && (
        <StatusScreen
          safeArea
          kind="empty"
          mascot={MASCOT.shy}
          header={t('challenges.entryTitle')}
          onBack={() => router.back()}
          title={t(entered ? 'challenges.emptyOthersTitle' : 'challenges.emptyEntriesTitle')}
          body={t(entered ? 'challenges.emptyOthersSub' : 'challenges.emptyEntriesSub')}
          primary={canRecord ? { label: t(entered ? 'challenges.performAgainCta' : 'challenges.performCta'), onPress: perform } : undefined}
        />
      )}
      {entries !== null && entries.length > 0 && (
        <FlatList
          ref={listRef}
          data={entries}
          keyExtractor={(entry) => entry.id}
          renderItem={renderItem}
          pagingEnabled
          showsVerticalScrollIndicator={false}
          getItemLayout={(_, index) => ({ length: height, offset: height * index, index })}
          onScroll={onPage}
          scrollEventThrottle={16}
          onMomentumScrollEnd={onMomentumEnd}
          extraData={{ active, playing }}
        />
      )}
      {atEnd && (
        <Toast
          icon="info"
          message={t('challenges.feedEnd')}
          bottom={insets.bottom + space[4] + ACTION_ROW + space[3] + (canRecord ? 48 + space[3] : 0)}
        />
      )}
      <ChallengeCommentsSheet
        visible={commentsOpen}
        entryId={currentId ?? null}
        count={current?.comment_count ?? 0}
        onClose={() => setCommentsOpen(false)}
        onCountChange={(delta) => {
          if (current) patchEntry(current.id, { comment_count: commentCountAfter(current.comment_count, delta) });
        }}
        onReport={(commentId) => {
          setCommentsOpen(false);
          setReportTarget({ type: 'comment', id: commentId });
        }}
      />
      <ChallengeReportSheet
        visible={reportTarget !== null}
        target={reportTarget?.type ?? 'entry'}
        onClose={() => setReportTarget(null)}
        onSubmit={(reason, note) => void sendReport(reason, note)}
      />
      {dialog}
      {entryShare.sheet}
    </View>
  );
}

const BURST_SIZE = 96;

/** 두 번 누른 자리에 떠오르는 하트 — 튀어 커졌다가 잠깐 머문 뒤 살짝 커지며 사라진다. 누르기를 막지 않는다. */
function LikeBurst({ x, y, tilt, onDone }: { x: number; y: number; tilt: number; onDone: () => void }) {
  const scale = useAnimatedValue(0);
  const opacity = useAnimatedValue(1);
  // 한 번 뜬 하트는 끝까지 같은 애니메이션을 한다(새로 누르면 key 가 바뀌어 새 하트가 된다).
  useOnMount(() => {
    const anim = Animated.sequence([
      Animated.spring(scale, { toValue: 1, friction: 4, tension: 140, useNativeDriver: true }),
      Animated.delay(250),
      Animated.parallel([
        Animated.timing(opacity, { toValue: 0, duration: 220, useNativeDriver: true }),
        Animated.timing(scale, { toValue: 1.25, duration: 220, useNativeDriver: true }),
      ]),
    ]);
    anim.start(({ finished }) => finished && onDone());
    return () => anim.stop();
  });
  return (
    <Animated.View
      pointerEvents="none"
      testID="like-burst"
      style={[
        styles.burst,
        { left: x - BURST_SIZE / 2, top: y - BURST_SIZE / 2, opacity, transform: [{ rotate: `${tilt}deg` }, { scale }] },
      ]}>
      <MaterialIcon name="heart" size={BURST_SIZE} color={palette.danger} />
    </Animated.View>
  );
}

/** 재생할 주소. 원본 보기를 켠 내 참여작이고 원본 주소가 있을 때만 원본이다. */
function sourceOf(entry: EntryCard, originalFor: string | null): string | null {
  return originalFor === entry.id && entry.original_playback_url ? entry.original_playback_url : entry.playback_url;
}

/** 아래 행동 줄(좋아요·저장·댓글·공유) 높이 — 토스트를 그 위에 띄운다. */
const ACTION_ROW = 32;

// 막 색은 palette.scrim(#0F141E)과 같다. 진하기: 아래 끝 55%, 위 끝 35%, 영상 쪽 끝은 0%.
const SCRIM_COLOR = '#0F141E';
const SCRIM_TOP = [[0, 0.35], [1, 0]] as const;
const SCRIM_BOTTOM = [[0, 0], [0.35, 0.15], [1, 0.55]] as const;
// 막이 옅어진 만큼 밝은 영상 위 흰 글자가 묻히지 않게 옅은 그림자를 준다.
const MEDIA_TEXT_SHADOW = { textShadowColor: 'rgba(0,0,0,0.6)', textShadowOffset: { width: 0, height: 1 }, textShadowRadius: 3 };

const styles = StyleSheet.create({
  playFail: { ...StyleSheet.absoluteFill, backgroundColor: palette.scrim, alignItems: 'center', justifyContent: 'center', padding: space.gutter },
  loadingClose: { position: 'absolute', top: 0, left: 0, right: 0, paddingHorizontal: space[4] },
  root: { flex: 1, backgroundColor: palette.text },
  flex: { flex: 1 },
  pauseCenter: { flex: 1, alignItems: 'center', justifyContent: 'center' },
  burst: { position: 'absolute', width: BURST_SIZE, height: BURST_SIZE, shadowColor: '#000', shadowOpacity: 0.25, shadowRadius: 8, shadowOffset: { width: 0, height: 2 } },
  scrimTop: { top: 0 },
  scrimBottom: { bottom: 0 },
  overlay: { flex: 1, justifyContent: 'space-between' },
  top: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', paddingHorizontal: space[4], paddingTop: space[2] },
  author: { flexDirection: 'row', alignItems: 'center', gap: space[2] },
  authorName: { ...type.body2Bold, color: palette.onAccent, ...MEDIA_TEXT_SHADOW },
  bottom: { paddingHorizontal: space.gutter, paddingBottom: space[4], gap: space[2] },
  storyLabel: { ...type.micro, color: palette.onMediaSub, ...MEDIA_TEXT_SHADOW },
  originalToggle: {
    alignSelf: 'flex-start',
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[1.5],
    marginTop: space[2],
    paddingHorizontal: space[3],
    paddingVertical: space[1.5],
    borderRadius: radius.full,
    backgroundColor: palette.scrim,
  },
  originalToggleText: { ...type.captionBold, color: palette.onAccent },
  line: { ...type.title2, color: palette.onAccent, ...MEDIA_TEXT_SHADOW },
  work: { ...type.caption, color: palette.onMediaSub, ...MEDIA_TEXT_SHADOW },
  actions: { flexDirection: 'row', alignItems: 'center', gap: space[5], height: ACTION_ROW, marginTop: space[1] },
  topRight: { flexDirection: 'row', alignItems: 'center', gap: space[4] },
  action: { flexDirection: 'row', alignItems: 'center', gap: space[1.5] },
  actionOff: { opacity: 0.4 },
  actionText: { ...type.body2Bold, color: palette.onAccent, ...MEDIA_TEXT_SHADOW },
  perform: { marginTop: space[1] },
});
