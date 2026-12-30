import Feather from '@expo/vector-icons/Feather';
import { useFocusEffect, useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback, useRef, useState, useSyncExternalStore, type RefObject } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View, type GestureResponderEvent, type ScrollViewInstance } from 'react-native';
import Animated, { FadeInDown, useReducedMotion } from 'react-native-reanimated';

import { useAppDialog } from '@/components/app-dialog';
import { CommunityReportPage } from '@/components/community/community-report-page';
import { KeyboardLift } from '@/components/keyboard-lift';
import { PartnerAvatar } from '@/components/messages/partner-avatar';
import { pt } from '@/components/ui/anchored-menu';
import { TextButton } from '@/components/ui/buttons';
import { ChatComposer, composerBar } from '@/components/ui/chat-composer';
import { InlineErrorLine } from '@/components/ui/inline-error';
import { NavIconButton } from '@/components/ui/nav-header';
import { Screen } from '@/components/ui/screen';
import { SkeletonDetail } from '@/components/ui/skeleton';
import { StatusScreen } from '@/components/ui/status-screen';
import { easing, motion } from '@/constants/motion';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { useKeptChange } from '@/hooks/use-focus-load';
import { useOnMount } from '@/hooks/use-on-mount';
import { useReadableInput } from '@/hooks/use-readable-input';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { translate as t } from '@/lib/i18n';
import { changeMessageBox, messageBox, subscribeMessageBoxes } from '@/lib/message-box';
import {
  MESSAGE_MAX,
  POLL_MS,
  bubbles,
  canSendBody,
  mergeMessages,
  sendFailure,
  startFailure,
  unavailableKey,
  type Bubble,
  type DirectConversation,
  type DirectMessage,
  type PendingMessage,
  type StartFailure,
} from '@/lib/messages';
import { hideForegroundPush } from '@/lib/notifications';
import { newRequestId } from '@/lib/request-id';
import { runTask } from '@/lib/run-task';
import { screenApi } from '@/lib/screen-api';
import { sentAtLabel } from '@/lib/time-label';

/** 맨 아래에서 이만큼 안이면 끝을 보고 있는 것으로 본다. */
const END_SLACK = 80;

/** 받은 쪽에서 가장 최근 메시지까지만 읽음으로 남긴다 — 그 뒤에 온 것은 아직 화면에 없다. 서버는 최근 것부터 준다. */
function markRead(id: string, [last]: DirectMessage[]) {
  if (last) void api.markConversationRead(id, last.id).catch(() => undefined);
}

/**
 * 1:1 메시지 대화방(SOMA-1039). 머리 NavHeader(상대 이름 + 오른쪽 ⋯: 신고하기·이 사람 차단하기), 그 아래 대화를 연 글 한 줄
 * (누르면 그 글로), 말풍선(내 것 오른쪽 파랑, 상대 왼쪽 회색), 아래 입력칸 + 「보내기」. 키보드 처리는 게시판 글 화면과 같다.
 *
 * 게시판 글·댓글의 작성자 이름에서 오면 `id=new`·`userId`·`postId`·`from` 을 받아 여기서 대화를 연다(이미 있으면 그 대화).
 * 화면이 보이는 동안 5초마다 새 메시지를 묻고, 상대 메시지가 오면 읽음을 남긴다. 푸시를 눌러 오면 대화 id 로 바로 연다.
 * 보내는 말풍선은 흐리게 먼저 그리고 서버 답으로 진하게 바꾼다. 실패하면 「다시 보내기」 — 처음 요청 id 를 그대로 쓴다.
 */
export default function ConversationScreen() {
  const router = useRouter();
  const { ask, alert, sheet, dialog } = useAppDialog();
  const { id, userId, postId, from } = useLocalSearchParams<{ id: string; userId?: string; postId?: string; from?: string }>();
  const [conversationId, setConversationId] = useState<string | null>(id && id !== 'new' ? id : null);
  const [conversation, setConversation] = useState<DirectConversation | null>(null);
  const [messages, setMessages] = useState<DirectMessage[]>([]);
  const [olderCursor, setOlderCursor] = useState<string | null>(null);
  const [failed, setFailed] = useState<StartFailure | null>(null);
  const { draft, pending } = useSyncExternalStore(subscribeMessageBoxes, () => messageBox(conversationId));
  const [notice, setNotice] = useState<string | null>(null);
  const [reportOpen, setReportOpen] = useState(false);
  const scrollRef = useRef<ScrollViewInstance>(null);
  /** 맨 아래를 보고 있는가. 옛 메시지를 읽는 중에는 새 메시지가 와도 내려가지 않는다. */
  const atEnd = useRef(true);
  const stayAtEnd = () => {
    if (atEnd.current) scrollRef.current?.scrollToEnd({ animated: false });
  };
  /** 처음 받은 말풍선은 떠오르지 않는다 — 들어온 뒤에 생긴 것만 아래에서 살짝 떠오른다. */
  const seen = useRef<Set<string> | null>(null);
  const readable = useReadableInput((text) => {
    if (conversationId) changeMessageBox(conversationId, () => ({ draft: text }));
    setNotice(null);
  });
  const note = notice ?? readable.hint;

  // 글·댓글에서 왔으면 대화를 연다(SOMA-1039). 이미 있으면 서버가 그 대화를 준다.
  const start = async () => {
    if (!userId) return setFailed('gone');
    await runTask(
      async () => {
        const started = await api.startDirectConversation({ user_id: userId, ...(postId && { post_id: postId }) });
        logEvent('dm_start', { from: from === 'comment' ? 'comment' : 'post' });
        setConversation(started);
        setConversationId(started.id);
      },
      (e) => setFailed(startFailure(e)),
    );
  };
  useOnMount(() => {
    if (!conversationId) void start();
  });

  const load = useCallback(async () => {
    if (!conversationId) return;
    setFailed(null);
    await runTask(
      async () => {
        const [detail, page] = await Promise.all([screenApi.conversation(conversationId), screenApi.listMessages(conversationId)]);
        setConversation(detail);
        setMessages((prev) => {
          const merged = mergeMessages(prev, page.messages);
          if (!seen.current) seen.current = new Set(merged.map((m) => m.id));
          return merged;
        });
        setOlderCursor((prev) => prev ?? page.next_cursor ?? null);
        markRead(conversationId, page.messages);
      },
      (e) => {
        // 이미 대화를 보여 줬으면 없어진 대화일 때만 화면을 바꾼다. 연결이 끊긴 것은 보던 대로 두고 다음 받기에 맡긴다.
        const reason = startFailure(e);
        if (reason === 'gone' || reason === 'member_only') setFailed(reason);
        else if (!seen.current) setFailed('other');
      },
    );
  }, [conversationId]);

  // 보이는 동안만 새 메시지를 묻는다. 상대 메시지가 새로 오면 읽음을 남긴다.
  useFocusEffect(
    useCallback(() => {
      void load();
      if (!conversationId) return undefined;
      const timer = setInterval(() => {
        void api
          .listMessages(conversationId)
          .then(({ messages: latest }) =>
            setMessages((prev) => {
              const have = new Set(prev.map((m) => m.id));
              if (latest.some((m) => !m.mine && !have.has(m.id))) markRead(conversationId, latest);
              return mergeMessages(prev, latest);
            }),
          )
          .catch(() => undefined);
      }, POLL_MS);
      return () => clearInterval(timer);
    }, [load, conversationId]),
  );

  useKeptChange(load);

  // 보고 있는 대화의 푸시는 배너로 띄우지 않는다. 다른 대화의 푸시는 뜬다.
  useFocusEffect(
    useCallback(
      () =>
        hideForegroundPush((data) => {
          const push = data as { kind?: unknown; conversation_id?: unknown } | null;
          return push?.kind === 'direct_message' && push.conversation_id === conversationId;
        }),
      [conversationId],
    ),
  );

  const loadOlder = async () => {
    if (!conversationId || !olderCursor) return;
    const page = await screenApi.listMessages(conversationId, olderCursor).catch(() => null);
    if (!page) return;
    // 옛 메시지는 떠오르지 않는다.
    page.messages.forEach((m) => seen.current?.add(m.id));
    atEnd.current = false;
    setMessages((prev) => mergeMessages(prev, page.messages));
    setOlderCursor(page.next_cursor ?? null);
  };

  const deliver = async (item: PendingMessage) => {
    if (!conversationId) return;
    // 나갔다 와도 결과가 남도록 화면 상태가 아니라 대화별 칸에 적는다.
    const mark = (status: PendingMessage['status']) =>
      changeMessageBox(conversationId, (box) => ({ pending: box.pending.map((p) => (p.key === item.key ? { ...p, status } : p)) }));
    mark('sending');
    await runTask(
      async () => {
        const sent = await api.sendMessage(conversationId, { request_id: item.requestId, body: item.body });
        changeMessageBox(conversationId, (box) => ({ pending: box.pending.filter((p) => p.key !== item.key) }));
        // 방금 보낸 것은 흐린 말풍선이 이미 떠올랐으니 다시 떠오르지 않는다.
        seen.current?.add(sent.id);
        setMessages((prev) => mergeMessages(prev, [sent]));
        logEvent('dm_send');
      },
      (e) => {
        const reason = sendFailure(e);
        mark('failed');
        if (reason === 'daily_limit') setNotice(t('messages.dailyLimit'));
        // 차단·상대 탈퇴는 다시 보내도 같다 — 머리를 다시 받아 입력칸 대신 안내를 둔다.
        if (reason === 'blocked' || reason === 'partner_left') void load();
      },
    );
  };

  const send = () => {
    const body = draft.trim();
    if (!conversationId || !canSendBody(body)) return;
    const item: PendingMessage = { key: `pending-${newRequestId()}`, requestId: newRequestId(), body, status: 'sending' };
    atEnd.current = true;
    changeMessageBox(conversationId, (box) => ({ draft: '', pending: [...box.pending, item] }));
    void deliver(item);
  };

  const back = () => router.back();
  const title = conversation?.partner.name ?? t('messages.title');

  if (failed) {
    const copy: Record<StartFailure, string> = {
      gone: t('messages.goneTitle'),
      other: t(conversationId ? 'messages.loadFail' : 'messages.startFail'),
      blocked: t('messages.blocked'),
      daily_limit: t('messages.startLimit'),
      member_only: t('community.memberOnly'),
    };
    const retry = () => {
      setFailed(null);
      void (conversationId ? load() : start());
    };
    return (
      <StatusScreen
        safeArea
        kind={failed === 'other' ? 'error' : 'empty'}
        header={title}
        onBack={back}
        title={copy[failed]}
        primary={failed === 'other' ? { label: t('common.retry'), onPress: retry } : { label: t('messages.backToList'), onPress: back }}
      />
    );
  }

  if (!conversationId || !conversation) {
    return (
      <Screen title={title} edges={['top']}>
        <SkeletonDetail lines={4} />
      </Screen>
    );
  }

  const { partner, origin_post: origin } = conversation;

  const block = () =>
    ask(
      { title: t('communityPost.blockTitle'), message: t('messages.blockMsg'), confirmLabel: t('communityPost.blockConfirm'), destructive: true },
      async () => {
        // 게시판의 차단 걸기를 그대로 쓴다(user_blocks) — 풀기는 설정의 차단 목록에서 한다.
        await api.blockCommunityUser(partner.id);
        logEvent('dm_block');
        await load();
      },
      t('communityPost.blockFail'),
    );

  const openMenu = (e: GestureResponderEvent) =>
    void sheet({
      anchor: pt(e),
      actions: [
        { label: t('messages.report'), onPress: () => setReportOpen(true) },
        ...(partner.withdrawn ? [] : [{ label: t('messages.block'), onPress: () => void block() }]),
      ],
    });

  const closed = unavailableKey(conversation);

  return (
    <Screen
      title={title}
      back={{ phLabel: 'dm_back' }}
      right={<NavIconButton icon="more-horizontal" label={t('messages.menuA11y')} phLabel="dm_menu" onPress={openMenu} />}>
      {origin ? (
        <Pressable
          style={({ pressed }) => [styles.origin, pressed && styles.pressed]}
          onPress={() => router.push({ pathname: '/community-post', params: { id: origin.id } })}
          accessibilityRole="link"
          accessibilityLabel={t('messages.originA11y', { title: origin.title })}
          ph-label="dm_origin_post">
          <Feather name="file-text" size={14} color={palette.textSub} />
          <Text style={styles.originText} numberOfLines={1}>
            {t('messages.origin', { title: origin.title })}
          </Text>
          <Feather name="chevron-right" size={14} color={palette.iconFaint} />
        </Pressable>
      ) : null}
      <KeyboardLift aboveSafeBottom>
        <ScrollView
          ref={scrollRef}
          testID="dm-list"
          contentContainerStyle={styles.body}
          keyboardShouldPersistTaps="handled"
          onScroll={({ nativeEvent: { contentOffset, contentSize, layoutMeasurement } }) => {
            atEnd.current = contentSize.height - contentOffset.y - layoutMeasurement.height < END_SLACK;
          }}
          scrollEventThrottle={16}
          // 위에 옛 메시지가 붙어도 보던 줄을 지킨다. 「이전 메시지」 버튼이 있으면 첫 자식이라 그다음 말풍선을 기준으로 삼는다.
          maintainVisibleContentPosition={{ minIndexForVisible: olderCursor ? 1 : 0 }}
          onLayout={stayAtEnd}
          onContentSizeChange={stayAtEnd}>
          {olderCursor ? (
            <View style={styles.older}>
              <TextButton tone="accent" label={t('messages.older')} phLabel="dm_older" onPress={() => void loadOlder()} />
            </View>
          ) : null}
          {bubbles(messages, pending).map((item) => (
            <BubbleRow key={item.key} item={item} partner={partner} seen={seen} onRetry={(p) => void deliver(p)} />
          ))}
        </ScrollView>

        <View style={styles.bar}>
          {closed ? (
            <Text style={styles.closed}>{t(closed)}</Text>
          ) : (
            <>
              {note ? <InlineErrorLine message={note} /> : null}
              <ChatComposer
                value={draft}
                onChangeText={readable.onChangeText}
                placeholder={t('messages.inputPh')}
                maxLength={MESSAGE_MAX}
                canSend={canSendBody(draft)}
                onSend={send}
                sendLabel={t('messages.send')}
                sendPhLabel="dm_send"
              />
            </>
          )}
        </View>
      </KeyboardLift>
      <CommunityReportPage
        visible={reportOpen}
        target="conversation"
        alert={alert}
        onClose={() => setReportOpen(false)}
        send={async (report) => {
          await api.reportConversation(conversationId, report);
          logEvent('dm_report', { reason: report.reason });
        }}
      />
      {dialog}
    </Screen>
  );
}

/** 말풍선 한 줄. 내 것은 오른쪽 파랑, 상대 것은 왼쪽 회색(얼굴과 함께). 보내는 중은 흐리고, 실패하면 아래에 「다시 보내기」. */
function BubbleRow({
  item,
  partner,
  seen,
  onRetry,
}: {
  item: Bubble;
  partner: DirectConversation['partner'];
  /** 처음 받은 말풍선과 흐린 말풍선에서 이어진 말풍선. 떠오르지 않는다. */
  seen: RefObject<Set<string> | null>;
  onRetry: (pending: PendingMessage) => void;
}) {
  const reduceMotion = useReducedMotion();
  const [animate] = useState(() => !reduceMotion && !(item.kind === 'sent' && seen.current?.has(item.key)));
  // 보낸 시각(SOMA-1188 12-2) — 서버에 저장된 말풍선만. 보내는 중·못 보낸 말풍선은 시각 대신 상태를 보인다.
  const { body, mine, sentAt, testID, unsent } =
    item.kind === 'pending'
      ? { body: item.pending.body, mine: true, sentAt: '', testID: `dm-pending-${item.pending.status}`, unsent: item.pending }
      : { body: item.message.body, mine: item.message.mine, sentAt: sentAtLabel(item.message.created_at), testID: `dm-message-${item.key}`, unsent: null };
  return (
    <Animated.View
      entering={animate ? FadeInDown.duration(motion.standard).easing(easing.enter) : undefined}
      style={[styles.row, mine ? styles.rowMine : styles.rowTheirs]}
      testID={testID}>
      {!mine ? <PartnerAvatar uri={partner.photo_url} seed={partner.id} size={28} /> : null}
      <View style={[styles.column, mine && styles.columnMine]}>
        <View style={[styles.bubbleLine, mine && styles.bubbleLineMine]}>
          <View style={[styles.bubble, mine ? styles.bubbleMine : styles.bubbleTheirs, unsent?.status === 'sending' && styles.sending]}>
            <Text style={[styles.bubbleText, mine && styles.bubbleTextMine]} selectable>
              {body}
            </Text>
          </View>
          {sentAt ? <Text style={styles.sentAt}>{sentAt}</Text> : null}
        </View>
        {unsent?.status === 'failed' ? (
          <Pressable
            onPress={() => onRetry(unsent)}
            hitSlop={8}
            accessibilityRole="button"
            accessibilityLabel={t('messages.retry')}
            ph-label="dm_retry"
            style={styles.retry}>
            <Feather name="alert-circle" size={12} color={palette.danger} />
            <Text style={styles.retryText}>
              {t('messages.sendFail')} · {t('messages.retry')}
            </Text>
          </Pressable>
        ) : null}
      </View>
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  pressed: { opacity: 0.6 },
  origin: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[1.5],
    paddingHorizontal: space.gutter,
    paddingVertical: space[2],
    backgroundColor: palette.bgSoft,
  },
  originText: { ...type.caption, color: palette.textSub, flex: 1 },
  body: { paddingHorizontal: space.gutter, paddingTop: space[3], paddingBottom: space[3], gap: space[2] },
  older: { alignItems: 'center', paddingBottom: space[2] },
  row: { flexDirection: 'row', alignItems: 'flex-end', gap: space[2] },
  rowMine: { justifyContent: 'flex-end' },
  rowTheirs: { justifyContent: 'flex-start' },
  column: { maxWidth: '78%', gap: space[1] },
  columnMine: { alignItems: 'flex-end' },
  // 말풍선과 보낸 시각 — 시각은 말풍선 바깥 아래쪽(내 말풍선은 왼쪽, 상대는 오른쪽).
  bubbleLine: { flexDirection: 'row', alignItems: 'flex-end', gap: space[1.5] },
  bubbleLineMine: { flexDirection: 'row-reverse' },
  sentAt: { ...type.micro, color: palette.textMeta, flexShrink: 0 },
  bubble: { flexShrink: 1, paddingHorizontal: space[3], paddingVertical: space[2], borderRadius: radius.lg },
  bubbleMine: { backgroundColor: palette.blue },
  bubbleTheirs: { backgroundColor: palette.bgSoft },
  sending: { opacity: 0.5 },
  bubbleText: { ...type.body2, color: palette.text },
  bubbleTextMine: { color: palette.onAccent },
  retry: { flexDirection: 'row', alignItems: 'center', gap: space[1] },
  retryText: { ...type.caption, color: palette.danger },
  bar: composerBar,
  closed: { ...type.body2, color: palette.textSub, textAlign: 'center', paddingVertical: space[2] },
});
