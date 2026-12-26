import Feather from '@expo/vector-icons/Feather';
import { Image } from 'expo-image';
import { Stack, useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback, useEffect, useRef, useState, type ComponentProps, type ReactNode } from 'react';
import { Keyboard, Pressable, ScrollView, StyleSheet, Text, View, type ScrollViewInstance } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { useAppDialog } from '@/components/app-dialog';
import { KeyboardLift } from '@/components/keyboard-lift';
import { ChatComposer } from '@/components/ui/chat-composer';
import { Chip } from '@/components/ui/chip';
import { InlineError, InlineErrorLine } from '@/components/ui/inline-error';
import { MASCOT, MASCOT_SIZE } from '@/components/ui/mascot';
import { NavBackButton, NavIconButton } from '@/components/ui/nav-header';
import { SkeletonBlock, SkeletonGroup } from '@/components/ui/skeleton';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import {
  ACTI_CHAT_PAGE,
  ACTI_CHAT_TEXT_MAX,
  bubbleSegments,
  canSendText,
  chatRows,
  EXAMPLE_KEYS,
  failureNotice,
  mergeChat,
  quoteContext,
  sendFailure,
  visibleChoices,
  type ActiChatMessage,
  type ActiChatQuote,
  type ContextLine,
  type PendingQuestion,
  type ScriptRow,
} from '@/lib/acti-chat/chat';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { translate as t } from '@/lib/i18n';
import { getScriptDetail, listScripts, loadIntoCurrent, toSavedScript } from '@/lib/reading/store';
import type { ScriptCard } from '@/lib/reading/types';
import { newRequestId } from '@/lib/request-id';

type Attached = { id: string; title: string };
type Panel = 'closed' | 'menu' | 'scripts';
type ScriptList = { state: 'loading' } | { state: 'failed' } | { state: 'ready'; scripts: ScriptCard[] };
type OpenQuote = {
  key: string;
  scriptId: string | null;
  lineId: string;
  state: 'loading' | 'failed' | 'gone' | ContextLine[];
};
type ScriptLines = { lines: readonly ScriptRow[]; lineIds: readonly string[] };

function clock(iso: string): string {
  const at = new Date(iso);
  if (Number.isNaN(at.getTime())) return '';
  return `${String(at.getHours()).padStart(2, '0')}:${String(at.getMinutes()).padStart(2, '0')}`;
}

/**
 * 액티한테 질문하기(SOMA-1423, pen 시안 ②③). 탭 밖 스택 화면이고 사람마다 대화 하나다.
 *
 * 첫 화면은 인사와 예시 질문 셋, 대화가 있으면 말풍선(날짜 줄·시각). 답을 기다리는 동안 액티 자리에 「…」를 두고(스피너 없음),
 * 못 받으면 그 말 옆 「다시 보내기」가 같은 요청 id 로 다시 보낸다. ＋ 는 키보드 자리에 패널을 연다(팝업·바텀시트 없음):
 * 내 대본을 붙이거나 새 대본·영상 코칭으로 간다. 붙인 대본은 떼기 전까지 질문마다 script_id 로 함께 보낸다.
 * 답 속 파란 「대사」 를 누르면 그 줄 앞뒤 두 줄 카드가 펼쳐지고, 「대본에서 보기」 가 전체 대본의 그 줄로 간다.
 */
export default function ActiChatScreen() {
  const router = useRouter();
  const params = useLocalSearchParams<{ scriptId?: string; scriptTitle?: string; from?: string }>();
  const { confirm, dialog } = useAppDialog();

  const [messages, setMessages] = useState<ActiChatMessage[]>([]);
  const [load, setLoad] = useState<'loading' | 'failed' | 'ready'>('loading');
  const [hasMore, setHasMore] = useState(false);
  const [olderBusy, setOlderBusy] = useState(false);
  const [olderFailed, setOlderFailed] = useState(false);
  const [pending, setPending] = useState<PendingQuestion[]>([]);
  const [text, setText] = useState('');
  const [notice, setNotice] = useState<string | null>(null);
  const [attached, setAttached] = useState<Attached | null>(
    params.scriptId ? { id: params.scriptId, title: params.scriptTitle ?? '' } : null,
  );
  const [panel, setPanel] = useState<Panel>('closed');
  const [scriptList, setScriptList] = useState<ScriptList>({ state: 'loading' });
  const [quote, setQuote] = useState<OpenQuote | null>(null);

  const sendingRef = useRef(false);
  const stickRef = useRef(true);
  const scrollRef = useRef<ScrollViewInstance | null>(null);
  const scriptCache = useRef(new Map<string, ScriptLines>());

  const loadFirst = useCallback(async () => {
    setLoad('loading');
    try {
      const page = await api.listActiChat(undefined, ACTI_CHAT_PAGE);
      setMessages((have) => mergeChat(have, page.messages));
      setHasMore(page.has_more);
      setLoad('ready');
    } catch {
      setLoad('failed');
    }
  }, []);

  useEffect(() => {
    logEvent('acti_chat_open', { from: params.from ?? 'direct', attached: !!params.scriptId });
    void loadFirst();
    // 처음 열 때 한 번만 센다.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const loadOlder = async () => {
    const oldest = messages[0];
    if (!oldest || olderBusy) return;
    stickRef.current = false;
    setOlderBusy(true);
    setOlderFailed(false);
    try {
      const page = await api.listActiChat(oldest.id, ACTI_CHAT_PAGE);
      setMessages((have) => mergeChat(have, page.messages));
      setHasMore(page.has_more);
    } catch {
      setOlderFailed(true);
    } finally {
      setOlderBusy(false);
    }
  };

  const send = async (raw: string, options: { retry?: PendingQuestion; choice?: boolean } = {}) => {
    if (sendingRef.current) return;
    const body = (options.retry?.text ?? raw).trim();
    if (!canSendText(body)) {
      if (body.length > ACTI_CHAT_TEXT_MAX) setNotice(t('actiChat.tooLong', { max: ACTI_CHAT_TEXT_MAX }));
      return;
    }
    sendingRef.current = true;
    stickRef.current = true;
    const requestId = options.retry?.requestId ?? newRequestId();
    const item: PendingQuestion = options.retry
      ? { ...options.retry, status: 'sending' }
      : { key: `pending-${requestId}`, requestId, text: body, scriptId: attached?.id ?? null, sentAt: new Date().toISOString(), status: 'sending' };
    setPending([item]);
    setNotice(null);
    setPanel('closed');
    if (!options.retry) setText('');
    logEvent('acti_chat_send', { attached: !!item.scriptId, retry: !!options.retry, choice: !!options.choice });
    try {
      const sent = await api.sendActiChat({
        request_id: item.requestId,
        text: item.text,
        ...(item.scriptId ? { script_id: item.scriptId } : {}),
      });
      setMessages((have) => mergeChat(have, [sent.question, sent.answer]));
      setPending([]);
    } catch (error) {
      const failure = sendFailure(error);
      if (failure === 'free_limit') {
        setPending([]);
        setText(item.text);
        logEvent('free_limit_shown', { kind: 'acti_chat', from: 'acti_chat' });
        const pro = await confirm({
          title: t('actiChat.freeLimitTitle'),
          message: t('actiChat.freeLimitBody'),
          confirmLabel: t('pro.explore'),
          cancelLabel: t('pro.coachingLimitLater'),
        });
        logEvent('free_limit_action', { kind: 'acti_chat', from: 'acti_chat', action: pro ? 'pro' : 'later' });
        if (pro) router.push({ pathname: '/pro', params: { from: 'acti_chat' } });
      } else if (failure === 'script_gone') {
        // 붙인 대본이 지워졌다 — 떼고, 대본 없이 다시 보낼 수 있게 새 요청으로 남긴다.
        setAttached(null);
        const next = newRequestId();
        setPending([{ ...item, key: `pending-${next}`, requestId: next, scriptId: null, status: 'failed' }]);
        setNotice(failureNotice(failure));
      } else if (failure === 'daily_limit' || failure === 'invalid') {
        setPending([]);
        setText(item.text);
        setNotice(failureNotice(failure));
      } else {
        setPending([{ ...item, status: 'failed' }]);
        setNotice(failureNotice(failure));
      }
    } finally {
      sendingRef.current = false;
    }
  };

  const openPanel = () => {
    Keyboard.dismiss();
    setPanel((was) => (was === 'closed' ? 'menu' : 'closed'));
  };

  const openScripts = async () => {
    setPanel('scripts');
    setScriptList({ state: 'loading' });
    try {
      const { scripts } = await listScripts();
      setScriptList({ state: 'ready', scripts });
    } catch {
      setScriptList({ state: 'failed' });
    }
  };

  const attach = (script: ScriptCard) => {
    setAttached({ id: script.id, title: script.title });
    setPanel('closed');
    logEvent('acti_chat_attach_script', { from: 'panel' });
  };

  const scriptLines = async (scriptId: string): Promise<ScriptLines> => {
    const have = scriptCache.current.get(scriptId);
    if (have) return have;
    const saved = toSavedScript(await getScriptDetail(scriptId));
    const lines = { lines: saved.lines, lineIds: saved.lineIds };
    scriptCache.current.set(scriptId, lines);
    return lines;
  };

  const toggleQuote = async (message: ActiChatMessage, item: ActiChatQuote, key: string) => {
    if (quote?.key === key) {
      setQuote(null);
      return;
    }
    logEvent('acti_chat_quote_open', { attached: !!message.script_id });
    if (!message.script_id) {
      setQuote({ key, scriptId: null, lineId: item.line_id, state: 'gone' });
      return;
    }
    const scriptId = message.script_id;
    setQuote({ key, scriptId, lineId: item.line_id, state: 'loading' });
    let state: OpenQuote['state'];
    try {
      state = quoteContext(await scriptLines(scriptId), item) ?? 'gone';
    } catch {
      state = 'failed';
    }
    setQuote((was) => (was?.key === key ? { ...was, state } : was));
  };

  const openInScript = async (open: OpenQuote) => {
    if (!open.scriptId) return;
    const loaded = await loadIntoCurrent(open.scriptId);
    if (!loaded) {
      setQuote((was) => (was?.key === open.key ? { ...was, state: 'gone' } : was));
      return;
    }
    router.push({ pathname: '/reading/full', params: { line: open.lineId } });
  };

  const rows = chatRows(messages, pending);
  const choices = visibleChoices(messages, pending);
  const empty = load === 'ready' && messages.length === 0 && pending.length === 0;
  const busy = pending.some((item) => item.status === 'sending');

  return (
    <SafeAreaView style={styles.safe} edges={['top', 'bottom']}>
      <Stack.Screen options={{ headerShown: false }} />
      <View style={styles.header}>
        <NavBackButton onPress={() => router.back()} phLabel="acti_chat_back" />
        <Image source={MASCOT.coach} style={styles.headerAvatar} contentFit="contain" cachePolicy="memory-disk" accessibilityIgnoresInvertColors />
        <View style={styles.headerText}>
          <Text style={styles.headerName} accessibilityRole="header">
            {t('actiChat.name')}
          </Text>
          <Text style={styles.headerSub} numberOfLines={1}>
            {t('actiChat.headerSub')}
          </Text>
        </View>
      </View>
      <KeyboardLift aboveSafeBottom>
        {load === 'loading' ? (
          <SkeletonGroup style={styles.skeleton}>
            <View style={styles.skeletonActi}>
              <SkeletonBlock width={32} height={32} radius={16} />
              <SkeletonBlock width="62%" height={56} radius={radius.lg} />
            </View>
            <SkeletonBlock width="48%" height={40} radius={radius.lg} style={styles.skeletonMine} />
            <View style={styles.skeletonActi}>
              <SkeletonBlock width={32} height={32} radius={16} />
              <SkeletonBlock width="70%" height={72} radius={radius.lg} />
            </View>
          </SkeletonGroup>
        ) : load === 'failed' ? (
          <View style={styles.center}>
            <InlineError message={t('actiChat.loadFail')} onRetry={() => void loadFirst()} />
          </View>
        ) : empty ? (
          <ScrollView contentContainerStyle={styles.hello} keyboardShouldPersistTaps="handled">
            <Image source={MASCOT.coach} style={styles.helloAvatar} contentFit="contain" cachePolicy="memory-disk" accessibilityIgnoresInvertColors />
            <Text style={styles.helloTitle}>{t('actiChat.helloTitle')}</Text>
            <Text style={styles.helloSub}>{t('actiChat.helloSub')}</Text>
            <View style={styles.examples}>
              {EXAMPLE_KEYS.map((key) => (
                <Chip key={key} label={t(key)} phLabel="acti_chat_example" onPress={() => void send(t(key))} />
              ))}
            </View>
          </ScrollView>
        ) : (
          <ScrollView
            ref={scrollRef}
            contentContainerStyle={styles.list}
            keyboardShouldPersistTaps="handled"
            onContentSizeChange={() => {
              if (stickRef.current) scrollRef.current?.scrollToEnd({ animated: false });
            }}>
            {hasMore ? (
              <View style={styles.older}>
                <Chip
                  size="sm"
                  label={t('actiChat.older')}
                  phLabel="acti_chat_older"
                  disabled={olderBusy}
                  onPress={() => void loadOlder()}
                />
                {olderFailed ? <InlineErrorLine message={t('actiChat.loadFail')} /> : null}
              </View>
            ) : null}
            {rows.map((row) => {
              if (row.kind === 'day') {
                return (
                  <Text key={row.key} style={styles.day}>
                    {row.label}
                  </Text>
                );
              }
              if (row.kind === 'pending') {
                const item = row.pending;
                return (
                  <View key={row.key} style={styles.turn}>
                    <MineBubble text={item.text} time={clock(item.sentAt)} />
                    {item.status === 'sending' ? (
                      <ActiRow>
                        <View style={styles.actiBubble} accessible accessibilityLabel={t('actiChat.typingA11y')} testID="acti-chat-typing">
                          <Text style={styles.typing} accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
                            …
                          </Text>
                        </View>
                      </ActiRow>
                    ) : (
                      <View style={styles.failed}>
                        <Text style={styles.failedText}>{t('actiChat.sendFail')}</Text>
                        <Chip
                          size="sm"
                          label={t('actiChat.retry')}
                          phLabel="acti_chat_retry"
                          disabled={busy}
                          onPress={() => void send(item.text, { retry: item })}
                        />
                      </View>
                    )}
                  </View>
                );
              }
              const message = row.message;
              if (message.role === 'actor') {
                return <MineBubble key={row.key} text={message.text} time={clock(message.created_at)} scriptTitle={message.script_title} />;
              }
              return (
                <ActiRow key={row.key} time={clock(message.created_at)}>
                  {message.bubbles.map((bubble, b) => (
                    <View key={b} style={styles.actiBubble}>
                      <Text style={styles.actiText}>
                        {bubbleSegments(bubble, b, message.quotes).map((segment, s) =>
                          segment.kind === 'text' ? (
                            segment.text
                          ) : (
                            <Text
                              key={s}
                              style={styles.quote}
                              accessibilityRole="button"
                              accessibilityLabel={t('actiChat.quoteA11y', { text: segment.quote.text })}
                              ph-label="acti_chat_quote"
                              onPress={() => void toggleQuote(message, segment.quote, `${message.id}-${b}-${s}`)}>
                              {segment.text}
                            </Text>
                          ),
                        )}
                      </Text>
                      {quote && quote.key.startsWith(`${message.id}-${b}-`) ? (
                        <QuoteCard open={quote} onOpen={() => void openInScript(quote)} />
                      ) : null}
                    </View>
                  ))}
                </ActiRow>
              );
            })}
            {choices.length > 0 ? (
              <View style={styles.choices}>
                {choices.map((choice, i) => (
                  <Chip
                    key={`${i}-${choice}`}
                    label={choice}
                    phLabel="acti_chat_choice"
                    onPress={() => {
                      logEvent('acti_chat_choice', { index: i });
                      void send(choice, { choice: true });
                    }}
                  />
                ))}
              </View>
            ) : null}
          </ScrollView>
        )}

        <View style={styles.bottom}>
          {notice ? <InlineErrorLine message={notice} /> : null}
          {attached ? (
            <View style={styles.attached} accessible={false}>
              <Feather name="file-text" size={16} color={palette.blueDeep} />
              <Text
                style={styles.attachedTitle}
                numberOfLines={1}
                accessibilityLabel={t('actiChat.attachedA11y', { title: attached.title || t('actiChat.attachedFallback') })}>
                {attached.title || t('actiChat.attachedFallback')}
              </Text>
              <NavIconButton icon="x" size={18} label={t('actiChat.detach')} phLabel="acti_chat_detach" onPress={() => setAttached(null)} />
            </View>
          ) : null}
          <View style={styles.inputRow}>
            <NavIconButton
              icon={panel === 'closed' ? 'plus' : 'x'}
              label={panel === 'closed' ? t('actiChat.plusOpen') : t('actiChat.plusClose')}
              phLabel="acti_chat_plus"
              onPress={openPanel}
            />
            <View style={styles.composer}>
              <ChatComposer
                value={text}
                onChangeText={(value) => {
                  setText(value);
                  if (notice) setNotice(null);
                }}
                onSend={() => void send(text)}
                canSend={canSendText(text) && !busy}
                sendLabel={t('actiChat.send')}
                placeholder={t('actiChat.inputPh')}
                label={t('actiChat.inputLabel')}
                maxLength={ACTI_CHAT_TEXT_MAX}
                onFocus={() => setPanel('closed')}
                sendPhLabel="acti_chat_send"
              />
            </View>
          </View>
          {panel === 'menu' ? (
            <View style={styles.panel} testID="acti-chat-panel">
              <PanelCell icon="file-text" label={t('actiChat.panelScripts')} phLabel="acti_chat_panel_scripts" onPress={() => void openScripts()} />
              <PanelCell
                icon="file-plus"
                label={t('actiChat.panelNewScript')}
                phLabel="acti_chat_panel_new_script"
                onPress={() => {
                  setPanel('closed');
                  router.push('/reading/new');
                }}
              />
              <PanelCell
                icon="video"
                label={t('actiChat.panelCoach')}
                phLabel="acti_chat_panel_coach"
                onPress={() => {
                  setPanel('closed');
                  router.push('/upload');
                }}
              />
            </View>
          ) : panel === 'scripts' ? (
            <View style={styles.pick} testID="acti-chat-panel">
              <View style={styles.pickHead}>
                <NavBackButton label={t('actiChat.pickBack')} phLabel="acti_chat_pick_back" onPress={() => setPanel('menu')} />
                <Text style={styles.pickTitle}>{t('actiChat.pickTitle')}</Text>
              </View>
              {scriptList.state === 'loading' ? (
                <SkeletonGroup style={styles.pickList}>
                  <SkeletonBlock height={44} radius={radius.md} />
                  <SkeletonBlock height={44} radius={radius.md} />
                </SkeletonGroup>
              ) : scriptList.state === 'failed' ? (
                <InlineError message={t('actiChat.pickFail')} onRetry={() => void openScripts()} />
              ) : scriptList.scripts.length === 0 ? (
                <Text style={styles.pickEmpty}>{t('actiChat.pickEmpty')}</Text>
              ) : (
                <ScrollView style={styles.pickScroll} contentContainerStyle={styles.pickList} keyboardShouldPersistTaps="handled">
                  {scriptList.scripts.map((script) => (
                    <Pressable
                      key={script.id}
                      style={({ pressed }) => [styles.pickRow, pressed && styles.pressed]}
                      accessibilityRole="button"
                      accessibilityLabel={script.title}
                      ph-label="acti_chat_pick_script"
                      onPress={() => attach(script)}>
                      <Feather name="file-text" size={18} color={palette.textSub} />
                      <Text style={styles.pickRowTitle} numberOfLines={1}>
                        {script.title}
                      </Text>
                    </Pressable>
                  ))}
                </ScrollView>
              )}
            </View>
          ) : null}
        </View>
      </KeyboardLift>
      {dialog}
    </SafeAreaView>
  );
}

function MineBubble({ text, time, scriptTitle }: { text: string; time: string; scriptTitle?: string | null }) {
  return (
    <View style={styles.mineRow}>
      {scriptTitle ? (
        <Text style={styles.mineScript} numberOfLines={1}>
          {scriptTitle}
        </Text>
      ) : null}
      <View style={styles.mineLine}>
        {time ? <Text style={styles.time}>{time}</Text> : null}
        <View style={styles.mineBubble}>
          <Text style={styles.mineText}>{text}</Text>
        </View>
      </View>
    </View>
  );
}

function ActiRow({ children, time }: { children: ReactNode; time?: string }) {
  return (
    <View style={styles.actiRow}>
      <Image source={MASCOT.coach} style={MASCOT_SIZE.chat} contentFit="contain" cachePolicy="memory-disk" accessibilityIgnoresInvertColors />
      <View style={styles.actiContent}>
        <Text style={styles.actiName}>{t('actiChat.name')}</Text>
        {children}
        {time ? <Text style={styles.time}>{time}</Text> : null}
      </View>
    </View>
  );
}

function QuoteCard({ open, onOpen }: { open: OpenQuote; onOpen: () => void }) {
  return (
    <View style={styles.quoteCard} testID="acti-chat-quote-card">
      <Text style={styles.quoteHead}>{t('actiChat.quoteHead')}</Text>
      {open.state === 'loading' ? (
        <SkeletonGroup style={styles.quoteLines}>
          <SkeletonBlock height={12} />
          <SkeletonBlock width="70%" height={12} />
        </SkeletonGroup>
      ) : open.state === 'failed' ? (
        <Text style={styles.quoteNote}>{t('actiChat.quoteFail')}</Text>
      ) : open.state === 'gone' ? (
        <Text style={styles.quoteNote}>{t('actiChat.quoteGone')}</Text>
      ) : (
        <>
          <View style={styles.quoteLines}>
            {open.state.map((line) => (
              <Text key={line.index} style={[styles.quoteLine, line.type !== 'dialogue' && styles.quoteDirection, line.hit && styles.quoteHit]}>
                {line.role ? `${line.role}: ` : line.type === 'direction' ? '(' : ''}
                {line.text}
                {line.type === 'direction' ? ')' : ''}
              </Text>
            ))}
          </View>
          <Pressable onPress={onOpen} accessibilityRole="button" ph-label="acti_chat_quote_full" hitSlop={8}>
            <Text style={styles.quoteOpen}>{`${t('actiChat.quoteOpen')} ›`}</Text>
          </Pressable>
        </>
      )}
    </View>
  );
}

function PanelCell({
  icon,
  label,
  phLabel,
  onPress,
}: {
  icon: ComponentProps<typeof Feather>['name'];
  label: string;
  phLabel: string;
  onPress: () => void;
}) {
  return (
    <Pressable style={({ pressed }) => [styles.cell, pressed && styles.pressed]} onPress={onPress} accessibilityRole="button" accessibilityLabel={label} ph-label={phLabel}>
      <View style={styles.cellIcon}>
        <Feather name={icon} size={22} color={palette.blueDeep} />
      </View>
      <Text style={styles.cellLabel} numberOfLines={2}>
        {label}
      </Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1, backgroundColor: palette.bg },
  header: { height: 56, flexDirection: 'row', alignItems: 'center', paddingHorizontal: space[1], gap: space[2] },
  headerAvatar: { width: 36, height: 36 },
  headerText: { flex: 1, minWidth: 0 },
  headerName: { ...type.body1Bold, color: palette.text },
  headerSub: { ...type.caption, color: palette.textMeta },
  skeleton: { flex: 1, gap: space[4], paddingHorizontal: space.gutter, paddingTop: space[4] },
  skeletonActi: { flexDirection: 'row', alignItems: 'flex-start', gap: space[2] },
  skeletonMine: { alignSelf: 'flex-end' },
  center: { flex: 1, justifyContent: 'center', paddingHorizontal: space.gutter },
  hello: { flexGrow: 1, alignItems: 'center', justifyContent: 'center', paddingHorizontal: space.gutter, paddingVertical: space[6], gap: space[2] },
  helloAvatar: { width: 56, height: 56 },
  helloTitle: { ...type.title2, color: palette.text, textAlign: 'center', marginTop: space[2] },
  helloSub: { ...type.body2, color: palette.textSub, textAlign: 'center' },
  examples: { flexDirection: 'row', flexWrap: 'wrap', justifyContent: 'center', gap: space[2], marginTop: space[4] },
  list: { flexGrow: 1, justifyContent: 'flex-end', paddingHorizontal: space.gutter, paddingVertical: space[4], gap: space[4] },
  older: { alignItems: 'center', gap: space[1] },
  day: { ...type.caption, color: palette.textMeta, textAlign: 'center' },
  turn: { gap: space[4] },
  mineRow: { alignItems: 'flex-end', gap: space[1] },
  mineScript: { ...type.caption, color: palette.textMeta, maxWidth: '80%' },
  mineLine: { flexDirection: 'row', alignItems: 'flex-end', justifyContent: 'flex-end', gap: space[1.5], maxWidth: '86%' },
  mineBubble: {
    flexShrink: 1,
    backgroundColor: palette.blue,
    borderRadius: radius.lg,
    borderTopRightRadius: radius.xs,
    paddingVertical: space[3],
    paddingHorizontal: space[4],
  },
  mineText: { ...type.body1, color: palette.onAccent },
  time: { ...type.micro, color: palette.textMeta },
  actiRow: { flexDirection: 'row', alignItems: 'flex-start', gap: space[2] },
  actiContent: { flex: 1, minWidth: 0, gap: space[1.5], alignItems: 'flex-start' },
  actiName: { ...type.captionBold, color: palette.text },
  actiBubble: {
    maxWidth: '100%',
    gap: space[2],
    backgroundColor: palette.bgSoft,
    borderRadius: radius.lg,
    borderTopLeftRadius: radius.xs,
    paddingVertical: space[3],
    paddingHorizontal: space[4],
  },
  actiText: { ...type.body1, color: palette.text },
  typing: { ...type.body1Bold, color: palette.textMeta, letterSpacing: 2 },
  quote: { color: palette.blueDeep, fontWeight: '700' },
  quoteCard: { backgroundColor: palette.bg, borderRadius: radius.md, borderWidth: 1, borderColor: palette.border, padding: space[3], gap: space[2] },
  quoteHead: { ...type.captionBold, color: palette.textMeta },
  quoteLines: { gap: space[1] },
  quoteLine: { ...type.body2, color: palette.textSub },
  quoteDirection: { color: palette.textMeta },
  quoteHit: { ...type.body2Bold, color: palette.text, backgroundColor: palette.blueSoft },
  quoteNote: { ...type.body2, color: palette.textMeta },
  quoteOpen: { ...type.body2Bold, color: palette.blueDeep },
  failed: { flexDirection: 'row', alignItems: 'center', justifyContent: 'flex-end', gap: space[2] },
  failedText: { ...type.caption, color: palette.danger },
  choices: { flexDirection: 'row', flexWrap: 'wrap', gap: space[2], paddingLeft: 32 + space[2] },
  bottom: { paddingHorizontal: space[3], paddingTop: space[2], paddingBottom: space[2], gap: space[2], backgroundColor: palette.bg },
  attached: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[1.5],
    paddingLeft: space[3],
    backgroundColor: palette.blueSoft,
    borderRadius: radius.md,
  },
  attachedTitle: { ...type.body2Bold, color: palette.blueDeep, flex: 1, minWidth: 0 },
  inputRow: { flexDirection: 'row', alignItems: 'flex-end', gap: space[1] },
  composer: { flex: 1, minWidth: 0 },
  panel: { flexDirection: 'row', gap: space[2], paddingVertical: space[3] },
  cell: { flex: 1, alignItems: 'center', gap: space[2], paddingVertical: space[3], borderRadius: radius.md, backgroundColor: palette.bgSubtle },
  cellIcon: { width: 48, height: 48, borderRadius: radius.full, alignItems: 'center', justifyContent: 'center', backgroundColor: palette.blueSoft },
  cellLabel: { ...type.caption, color: palette.text, textAlign: 'center' },
  pick: { gap: space[1], paddingBottom: space[2] },
  pickHead: { flexDirection: 'row', alignItems: 'center' },
  pickTitle: { ...type.body2Bold, color: palette.text },
  pickScroll: { maxHeight: 240 },
  pickList: { gap: space[2], paddingHorizontal: space[1] },
  pickEmpty: { ...type.body2, color: palette.textMeta, textAlign: 'center', paddingVertical: space[4] },
  pickRow: { flexDirection: 'row', alignItems: 'center', gap: space[2], paddingVertical: space[3], paddingHorizontal: space[3], borderRadius: radius.md, backgroundColor: palette.bgSubtle },
  pickRowTitle: { ...type.body1, color: palette.text, flex: 1, minWidth: 0 },
  pressed: { opacity: 0.6 },
});
