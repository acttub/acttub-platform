import Feather from '@expo/vector-icons/Feather';
import { Fragment, memo, useLayoutEffect, useRef, useState, type ReactNode, type RefObject } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View, type GestureResponderEvent, type ScrollViewInstance, type StyleProp, type TextStyle } from 'react-native';

import { palette } from '@/constants/palette';
import { type } from '@/constants/tokens';
import { translate as t } from '@/lib/i18n';
import { lineGroups } from '@/lib/reading/line-groups';
import { sentenceOverflows, windowStart } from '@/lib/reading/long-line';
import { roleLabel } from '@/lib/reading/session-plan';
import { directionLabel } from '@/lib/reading/session-results';
import { hiddenLineCount, type RunState } from '@/lib/reading/session-run';
import type { SavedScript } from '@/lib/reading/store';
import type { ScriptLine } from '@/lib/reading/types';
import { diffWords } from '@/lib/reading/word-diff';

/** 리딩 실행 화면(app/reading/play)이 대사를 그리는 부품. 받은 것만 그리고 진행은 모른다. */

/** 긴 대사 창의 한 칸 — 문장(가렸으면 shown 이 null) 또는 독백 말풍선 안의 지문. partial 은 「첫 단어」만 드러낸 문장. */
export type WindowItem = { key: string; kind: 'line' | 'direction'; text: string; shown: string | null; partial?: boolean };

/** 아래로 흐려지는 띠 — 그라데이션 라이브러리 없이 카드 바탕색을 진하기만 달리해 겹친다. */
const FADE_STEPS = [0.2, 0.45, 0.7, 0.92];
const FADE_STEP_H = 8;
const FADE_H = FADE_STEPS.length * FADE_STEP_H;

/**
 * 긴 대사 창에서 이만큼 넘게 움직인 손짓은 어디서 떼든 누르기로 치지 않는다(SOMA-1414). 미는 손짓은 보통 스크롤이 가져가며 누르기를 취소하는데,
 * Android 는 창도 바깥 목록도 밀 것이 없으면(첫 카드) 아무도 가져가지 않아 카드 안에서 손을 떼기만 해도 누르기가 된다.
 */
const TAP_SLOP = 10;

/**
 * 긴 대사 창(SOMA-1298, pen soma-121/1045 B안). 지금 문장 바로 앞 한 문장부터 그리고, 지금 문장만 title2(20/28 굵게), 나머지는
 * body2(14) text-meta. 카드 높이가 묶여 있어 뒤 문장은 아래에서 잘리고 흐려진다. 누르면 다음 문장으로 간다 — 받아쓰기가 없거나
 * (상대 줄·인식 못 하는 기기) 말과 어긋날 때 손으로 옮기는 길이다. 탭 기록에 대본 글이 실리지 않게 ph-label 을 붙인다.
 *
 * 지금 문장이 창보다 길면 그때만 창 안을 밀 수 있다(SOMA-1411). 다 보일 때 창 스크롤을 켜 두면 카드 위에서 바깥 대사 목록을 못 민다.
 */
export function SentenceWindow({ scrollRef, items, current, follows, fade, onNext }: { scrollRef: RefObject<ScrollViewInstance | null>; items: WindowItem[]; current: number; follows: boolean; fade: string; onNext: () => void }) {
  const from = windowStart(current);
  const currentKey = items[current]?.key;
  const [windowH, setWindowH] = useState(0);
  // 지금 문장의 끝. 문장이 바뀌면 새로 잴 때까지 앞 값을 둔다 — 비우면 안내가 잠깐 다른 말로 바뀌었다 돌아온다.
  const [nowBottom, setNowBottom] = useState<number | null>(null);
  const overflows = nowBottom !== null && sentenceOverflows(nowBottom, windowH, FADE_H);
  const hasNext = items.slice(current + 1).some((it) => it.kind === 'line');
  const touch = useRef({ x: 0, y: 0, moved: false });
  const onTouchMove = ({ nativeEvent: { pageX, pageY } }: GestureResponderEvent) => {
    if (Math.hypot(pageX - touch.current.x, pageY - touch.current.y) > TAP_SLOP) touch.current.moved = true;
  };
  const onPress = (e?: GestureResponderEvent) => {
    // 화면 읽기 기능(TalkBack·VoiceOver)의 누르기에는 좌표가 없다 — 그 전에 민 적이 있어도 다음 문장으로 간다.
    if (touch.current.moved && e?.nativeEvent?.pageX !== undefined) return;
    onNext();
  };
  // 문장이 바뀔 때와, 민 채로 그 문장이 짧아져(가리기·고치기) 스크롤이 꺼질 때 처음으로 되돌린다. 안 그러면 밀린 채 잠긴다.
  useLayoutEffect(() => {
    scrollRef.current?.scrollTo({ y: 0, animated: false });
  }, [scrollRef, currentKey, overflows]);

  const itemBody = (it: WindowItem, i: number) => {
    if (it.kind === 'direction') return <Text style={styles.direction}>{it.text}</Text>;
    const now = i === current;
    if (it.shown === null) return <HiddenBars text={it.text} tone={now ? 'current' : 'past'} />;
    if (it.partial) return <FirstWord shown={it.shown} text={it.text} style={now ? styles.longNow : styles.longOther} />;
    return (
      <Text style={now ? styles.longNow : styles.longOther} numberOfLines={i < current ? 2 : undefined} ellipsizeMode="head">
        {it.shown}
      </Text>
    );
  };

  return (
    <>
      <View testID="reading-long-frame" style={styles.longFrame}>
        <ScrollView
          ref={scrollRef}
          testID="reading-long-scroll"
          style={styles.longScroll}
          contentContainerStyle={styles.longScrollContent}
          scrollEnabled={overflows}
          // Android 는 이 값이 없으면 바깥 대사 목록이 손짓을 가져가 창 안이 밀리지 않는다.
          nestedScrollEnabled
          // iOS 는 이 값이 켜진 스크롤이 둘이면 상태 표시줄을 눌러 맨 위로 가기가 둘 다 꺼진다.
          scrollsToTop={false}
          onLayout={(e) => setWindowH(e.nativeEvent.layout.height)}>
          <Pressable
            testID="reading-long-window"
            style={styles.longWindow}
            onTouchStart={(e) => (touch.current = { x: e.nativeEvent.pageX, y: e.nativeEvent.pageY, moved: false })}
            onTouchMove={onTouchMove}
            onPress={onPress}
            accessibilityRole="button"
            accessibilityHint={hasNext ? t('reading.longLineTap') : overflows ? t('reading.longLineScroll') : undefined}
            ph-label="reading_play_long_next">
            {items.slice(from).map((it, k) => {
              const i = from + k;
              // 지금 문장이 되면 칸을 새로 만든다 — 자리와 크기가 그대로면(가림 막대) onLayout 이 다시 오지 않는다.
              if (i !== current) return <View key={it.key}>{itemBody(it, i)}</View>;
              return (
                <View key={`${it.key}-now`} testID="reading-long-now" onLayout={(e) => setNowBottom(e.nativeEvent.layout.y + e.nativeEvent.layout.height)}>
                  {itemBody(it, i)}
                </View>
              );
            })}
          </Pressable>
        </ScrollView>
        <View pointerEvents="none" style={styles.longFade}>
          {FADE_STEPS.map((o) => (
            <View key={o} style={[styles.longFadeStep, { backgroundColor: fade, opacity: o }]} />
          ))}
        </View>
      </View>
      <View style={[styles.longHint, nowBottom === null && styles.longHintUnmeasured]}>
        <Feather name={follows && !overflows ? 'chevrons-down' : 'chevron-down'} size={12} color={palette.textMeta} />
        <Text style={styles.longHintText} numberOfLines={1}>
          {t(overflows ? 'reading.longLineScroll' : follows ? 'reading.longLineFollow' : 'reading.longLineTap')}
        </Text>
      </View>
    </>
  );
}

/** 보이지 않게 펼쳐 높이만 재는 칸 — 카드 글 폭과 같고, 화면 읽기·누름에서 빠진다. */
export function MeasureBox({ testID, onHeight, children }: { testID: string; onHeight: (h: number) => void; children: ReactNode }) {
  return (
    <View
      testID={testID}
      style={styles.measure}
      pointerEvents="none"
      aria-hidden
      accessibilityElementsHidden
      importantForAccessibility="no-hide-descendants"
      onLayout={(e) => onHeight(Math.round(e.nativeEvent.layout.height))}>
      {children}
    </View>
  );
}

/**
 * 가린 대사 자리의 줄(SOMA-1047). 대사 길이만큼 1~3줄을 그어 「여기 대사가 있는데 가려져 있다」로 읽히게 한다.
 * 지금 줄은 blue-soft 카드 위 연한 파랑(blueMask), 독백의 다음 줄은 bg-soft. 높이 10 · 모서리 5 · 줄 사이 10, 마지막 줄은 60%.
 */
export function HiddenBars({ text, tone }: { text: string; tone: 'past' | 'current' }) {
  const lines = hiddenLineCount(text);
  return (
    <View style={styles.bars}>
      {Array.from({ length: lines }, (_, i) => (
        <View key={i} style={[styles.bar, tone === 'current' && styles.barCurrent, { width: i === lines - 1 ? '60%' : '100%' }]} />
      ))}
    </View>
  );
}

/**
 * 가렸던 내 지나간 대사(SOMA-785) — 원문을 펼치고, 받아쓴 글이 있으면 다르게 말한 어절에 주황 밑줄을 긋고 아래에
 * 「말한 것  …」을 작게 둔다. 받아쓴 글이 없으면(말없이 넘김·음성 인식 없음) 원문만.
 */
function SpokenText({ text, said }: { text: string; said?: string }) {
  const heard = said?.trim();
  const words = heard ? diffWords(text, heard) : null;
  return (
    <View style={styles.spoken}>
      <Text style={styles.pastText}>
        {words
          ? words.map((w, i) => (
              <Fragment key={i}>
                {i > 0 ? ' ' : ''}
                <Text style={w.differs ? styles.differs : undefined}>{w.text}</Text>
              </Fragment>
            ))
          : text}
      </Text>
      {!!heard && (
        <Text style={styles.spokenSaid}>
          <Text style={styles.spokenLabel}>{t('reading.spokenLabel')}</Text>
          {`  ${heard}`}
        </Text>
      )}
    </View>
  );
}

/** 「듣는 중」 소리 막대. */
export function ListeningBars() {
  return (
    <View style={styles.listenBars}>
      {[6, 12, 16, 10, 6].map((h, i) => (
        <View key={i} style={[styles.listenBar, { height: h }]} />
      ))}
    </View>
  );
}

/** 지문·장면 한 줄. */
export function DirectionText({ line }: { line: ScriptLine }) {
  return <Text style={styles.direction}>{line.type === 'direction' ? directionLabel(line.text) : line.text}</Text>;
}

/** 「첫 단어」만 드러낸 대사 — 나머지는 막대로 잇는다. */
export function FirstWord({ shown, text, style }: { shown: string; text: string; style: StyleProp<TextStyle> }) {
  return (
    <View style={styles.firstWordRow}>
      <Text style={style}>{shown}</Text>
      <View style={styles.firstWordRest}>
        <HiddenBars text={text.trim().slice(shown.length)} tone="current" />
      </View>
    </View>
  );
}

type PastGroupProps = {
  lines: ScriptLine[];
  lineIds: string[];
  /** 묶음의 첫 줄과 끝 줄(둘 다 포함). */
  start: number;
  end: number;
  characters: SavedScript['characters'];
  /** 가렸던 내 대사면 줄마다 말한 것. 가리지 않은 묶음은 null 이다. */
  said: (string | undefined)[] | null;
  onJump: (index: number) => void;
};

/** 보이는 것이 그대로인가. said 는 줄이 넘어갈 때마다 새 배열이라 글로 견준다. */
const samePastGroup = ({ said: before, ...a }: PastGroupProps, { said: after, ...b }: PastGroupProps) =>
  (Object.keys(b) as (keyof typeof b)[]).every((key) => a[key] === b[key]) &&
  before?.length === after?.length &&
  (after ?? []).every((text, k) => text === before?.[k]);

/** 지나간 묶음 하나. 누르면 그 줄부터 다시 한다(SOMA-785). 탭 기록에 대본 글이 실리지 않게 ph-label 을 붙인다. */
const PastGroup = memo(function PastGroup({ lines, lineIds, start, end, characters, said, onJump }: PastGroupProps) {
  const first = lines[start];
  if (first.type !== 'dialogue') return <DirectionText line={first} />;
  return (
    <Pressable
      style={({ pressed }) => [styles.pastRow, pressed && styles.pastRowPressed]}
      onPress={() => onJump(start)}
      accessibilityRole="button"
      ph-label="reading_play_jump">
      <Text style={styles.pastRole}>{roleLabel(characters, first.role, t('reading.together'))}</Text>
      {lines.slice(start, end + 1).map((line, k) =>
        said ? (
          <SpokenText key={lineIds[start + k]} text={line.text} said={said[k]} />
        ) : (
          <Text key={lineIds[start + k]} style={styles.pastText}>{line.text}</Text>
        ),
      )}
    </Pressable>
  );
}, samePastGroup);

/**
 * 지나간 대사 — 같은 배역 묶음(SOMA-806)마다 하나로 쌓는다. 줄이 넘어갈 때 새로 지나간 묶음만 그린다. 지나온 줄을 모두 다시 그리면
 * 긴 대본에서 뒤로 갈수록 느려진다.
 */
export const PastLines = memo(function PastLines({ run, upTo, characters, masking, compares, onJump }: {
  run: RunState;
  /** 이 줄 앞까지 지나갔다. */
  upTo: number;
  characters: SavedScript['characters'];
  /** 대사를 가리고 있다 — 지나간 내 대사는 말한 것과 함께 펼친다. */
  masking: boolean;
  /** 받아쓰기를 쓰는 회차라 말한 것을 보인다. */
  compares: boolean;
  onJump: (index: number) => void;
}) {
  return lineGroups(run.lines, { monologue: false, maxLines: run.chunkLines }).map((g) => {
    const start = Math.max(g.start, run.startIndex);
    const end = Math.min(g.end, upTo - 1, run.endIndex);
    if (start > end) return null;
    const first = run.lines[start];
    // 지금 줄보다 앞의 대사는 가리지 않는다(SOMA-802, 10/22 결정). 가린 내 대사는 말한 것과 함께 펼친다.
    const opened = masking && first.type === 'dialogue' && run.myRoles.includes(first.role);
    return (
      <PastGroup
        key={run.lineIds[start]}
        lines={run.lines}
        lineIds={run.lineIds}
        start={start}
        end={end}
        characters={characters}
        said={opened ? run.lineIds.slice(start, end + 1).map((id) => (compares ? run.said[id] : undefined)) : null}
        onJump={onJump}
      />
    );
  });
});

const styles = StyleSheet.create({
  // 지나간 지문은 대사보다 한 단계 진하게 — 같은 연회색이라 지문인지 알아보기 어려웠다(SOMA-937).
  direction: { ...type.caption, color: palette.textMeta },
  pastRow: { gap: 3, paddingHorizontal: 4 },
  pastRole: { ...type.micro, color: palette.textMeta },
  pastText: { ...type.body2, color: palette.textMeta },
  pastRowPressed: { backgroundColor: palette.blueSoft, borderRadius: 12 },
  spoken: { gap: 2 },
  differs: { textDecorationLine: 'underline', textDecorationColor: palette.flame, color: palette.textMeta },
  spokenSaid: { ...type.caption, color: palette.textMeta },
  spokenLabel: { fontWeight: '600' },
  longFrame: { flex: 1, minHeight: 0, overflow: 'hidden' },
  longScroll: { flex: 1 },
  longScrollContent: { flexGrow: 1 },
  // 아래 여백은 흐림 높이만큼 — 끝까지 밀었을 때 마지막 줄이 흐림 위로 올라온다(SOMA-1411).
  longWindow: { flexGrow: 1, gap: 8, paddingBottom: FADE_H },
  longNow: { ...type.title2, color: palette.text },
  longOther: { ...type.body2, color: palette.textMeta },
  longFade: { position: 'absolute', left: 0, right: 0, bottom: 0 },
  longFadeStep: { height: FADE_STEP_H },
  longHint: { flexDirection: 'row', alignItems: 'center', gap: 4 },
  longHintUnmeasured: { opacity: 0 },
  longHintText: { ...type.micro, color: palette.textMeta, flexShrink: 1 },
  measure: { position: 'absolute', top: 0, left: 18, right: 18, opacity: 0, gap: 10 },
  firstWordRow: { flexDirection: 'row', alignItems: 'center', gap: 8 },
  firstWordRest: { flex: 1 },
  bars: { gap: 10, justifyContent: 'center' },
  bar: { height: 10, borderRadius: 5, backgroundColor: palette.bgSoft },
  barCurrent: { backgroundColor: palette.blueMask },
  listenBars: { flexDirection: 'row', alignItems: 'center', gap: 2, height: 16 },
  listenBar: { width: 3, borderRadius: 2, backgroundColor: palette.blue },
});
