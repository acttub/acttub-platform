import { useCallback, useEffect, useState } from 'react';
import {
  FlatList,
  Pressable,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { runTask } from '@/lib/run-task';
import { DEFAULT_AVATAR_GONE, UserAvatar } from '@/components/ui/default-avatar';
import { InlineEmpty } from '@/components/ui/inline-empty';
import { ChatComposer } from '@/components/ui/chat-composer';
import { InlineError, InlineErrorLine } from '@/components/ui/inline-error';
import { PageModal } from '@/components/ui/page-modal';
import { NavHeader, NavIconButton } from '@/components/ui/nav-header';
import { SkeletonRows } from '@/components/ui/skeleton';
import { usePagedList } from '@/hooks/use-paged-list';
import { useReadableInput } from '@/hooks/use-readable-input';
import { palette } from '@/constants/palette';
import { space, type } from '@/constants/tokens';
import { useKeyboardHeight } from '@/hooks/use-keyboard-height';
import { api } from '@/lib/api';
import { useAppDialog } from '@/components/app-dialog';
import {
  buildCommentBody,
  canDeleteComment,
  canSendComment,
  commentAuthorName,
  commentText,
  reactFailure,
  reactFailureMessage,
} from '@/lib/challenge/react';
import { destructivePrompt } from '@/lib/challenge/moderation';
import { codePoints } from '@/lib/challenge/text';
import { COMMENT_MAX, type EntryComment } from '@/lib/challenge/types';
import { translate as t } from '@/lib/i18n';
import { attemptFor, newRequestId, type RequestAttempt } from '@/lib/request-id';
import { postedAtLabel } from '@/lib/time-label';

/**
 * A15.3 댓글(challenge.react) — 아래에서 올라오는 시트 대신 전체 화면 페이지다(SOMA-821, 하단 시트 금지).
 * 위 머리줄에 가운데 「댓글 N」·왼쪽 닫기 X, 입력줄은 맨 아래 둥근 칸 하나다 (SOMA-494).
 *
 * 최신순 20개씩 이어 받고, 공백 정리 뒤 1~500자만 보낸다. 같은 댓글의 재전송은 같은 요청 id 라
 * 행이 늘지 않는다. 본인 댓글만 지울 수 있고, 신고로 숨겨진 내 댓글은 원래 자리에 "확인 중"으로
 * 보인다. 작성자가 탈퇴하면 이름만 "탈퇴한 사용자"로 바뀐다. 댓글 좋아요·답글은 0.1.0에 없다.
 */
export function ChallengeCommentsSheet({
  visible,
  entryId,
  count,
  onClose,
  onReport,
  onCountChange,
}: {
  visible: boolean;
  entryId: string | null;
  /** 참여작의 댓글 수. 목록은 20개씩 받으므로 제목에는 이 수를 쓴다. */
  count: number;
  onClose: () => void;
  onReport: (commentId: string) => void;
  /** 댓글을 쓰거나 지운 직후 뷰어 하단 댓글 수를 바로 맞추도록 알린다(+1 / -1). */
  onCountChange: (delta: number) => void;
}) {
  const insets = useSafeAreaInsets();
  // 키보드만큼 아래 여백을 늘려 입력줄을 올린다 — 모달 안에서는 창이 줄지 않아 입력줄이 키보드 뒤로 숨었다.
  // KeyboardAvoidingView 가 edge-to-edge 에서 어긋나는 까닭은 use-keyboard-height 에 적었다.
  const keyboard = useKeyboardHeight();
  const { confirm, dialog } = useAppDialog();
  const fetchComments = useCallback(
    async (cursor?: string) => {
      const page = await api.listComments(entryId ?? '', cursor);
      return { items: page.comments, next: page.next_cursor };
    },
    [entryId],
  );
  const { items: comments, error: listError, refresh, loadMore, setItems } = usePagedList(entryId ? fetchComments : null, { idOf: (c) => c.id });
  const [draft, setDraft] = useState('');
  const readable = useReadableInput(setDraft);
  const [sending, setSending] = useState(false);
  /** 목록을 못 받았을 때는 다시 시도를, 보내기·지우기가 실패했을 때는 입력줄 위 한 줄을 보인다. */
  const loadError = listError && !comments ? reactFailureMessage(reactFailure(listError)) : null;
  const [error, setError] = useState<string | null>(null);
  const [attempt, setAttempt] = useState<RequestAttempt | null>(null);

  const load = useCallback(() => {
    setError(null);
    void refresh();
  }, [refresh]);

  useEffect(() => {
    if (visible) load();
  }, [load, visible]);

  const send = async () => {
    if (!entryId || !canSendComment(draft) || sending) return;
    setSending(true);
    setError(null);
    const body = buildCommentBody('pending', draft);
    const next = attemptFor(attempt, body.body, newRequestId);
    setAttempt(next);
    await runTask(
      async () => {
        const created = await api.createComment(entryId, { ...body, request_id: next.requestId });
        // 목록을 못 받은 채 끼워 넣으면 내 댓글 하나가 전부처럼 보인다. 처음부터 다시 받는다.
        if (loadError) void refresh();
        else setItems((prev) => [created, ...prev]);
        onCountChange(1);
        setDraft('');
        setAttempt(null);
      },
      (e) => setError(reactFailureMessage(reactFailure(e))),
      () => setSending(false),
    );
  };

  // 지우면 되돌릴 수 없으니 한 번 묻는다(UX 가이드 3절, 10/28 폰 확인 — 누르자마자 지워졌다).
  const remove = async (comment: EntryComment) => {
    if (!(await confirm(destructivePrompt('comment')))) return;
    try {
      await api.deleteComment(comment.id);
      setItems((prev) => prev.filter((c) => c.id !== comment.id));
      onCountChange(-1);
    } catch (e) {
      setError(reactFailureMessage(reactFailure(e)));
    }
  };

  const length = codePoints(draft);

  return (
    <PageModal statusBar="dark" visible={visible} animationType="fade" onRequestClose={onClose}>
      <View style={[styles.page, { paddingTop: insets.top, paddingBottom: keyboard > 0 ? keyboard + space[1.5] : insets.bottom + space[1.5] }]}>
        <NavHeader
          title={t('comments.title', { count })}
          left={<NavIconButton icon="x" label={t('comments.close')} phLabel="comments_close" onPress={onClose} />}
        />
        <View style={styles.divider} />
          {comments === null && !loadError && <SkeletonRows count={4} card={false} />}
          {!!loadError && (
            <View style={styles.errorBox}>
              <InlineError message={loadError} onRetry={load} />
            </View>
          )}

          <FlatList
            data={comments ?? []}
            keyExtractor={(c) => c.id}
            style={styles.list}
            contentContainerStyle={styles.listContent}
            keyboardShouldPersistTaps="handled"
            onEndReached={() => void loadMore()}
            onEndReachedThreshold={0.3}
            ListEmptyComponent={
              comments !== null && !loadError ? (
                <InlineEmpty title={t('comments.emptyTitle')} description={t('comments.empty')} />
              ) : undefined
            }
            renderItem={({ item }) => (
              <View style={styles.row}>
                <UserAvatar
                  photoUrl={item.author_withdrawn ? null : item.author.photo_url}
                  size={32}
                  radius={16}
                  seed={item.author.user_id}
                  color={item.author_withdrawn ? DEFAULT_AVATAR_GONE : undefined}
                />
                <View style={styles.body}>
                  <Text style={styles.meta}>
                    <Text style={styles.name}>{commentAuthorName(item)}</Text>
                    {'  '}
                    {postedAtLabel(item.created_at)}
                  </Text>
                  <Text style={[styles.text, item.status === 'hidden' && styles.hidden]}>{commentText(item)}</Text>
                  {canDeleteComment(item) ? (
                    <Pressable onPress={() => void remove(item)} hitSlop={8} accessibilityRole="button">
                      <Text style={styles.actionDelete}>{t('comments.delete')}</Text>
                    </Pressable>
                  ) : (
                    <Pressable onPress={() => onReport(item.id)} hitSlop={8} accessibilityRole="button">
                      <Text style={styles.action}>{t('comments.report')}</Text>
                    </Pressable>
                  )}
                </View>
              </View>
            )}
          />

          <View style={styles.inputBar}>
            {!!(error || readable.hint) && <InlineErrorLine message={(error || readable.hint) as string} />}
            <ChatComposer
              placeholder={t('comments.placeholder')}
              value={draft}
              onChangeText={readable.onChangeText}
              maxLength={COMMENT_MAX}
              canSend={canSendComment(draft)}
              onSend={() => void send()}
              sendLabel={t('comments.send')}
            />
            {/* 글자 수는 한도 가까이 갔을 때만 보인다 — 평소엔 입력줄만. */}
            {length >= COMMENT_MAX - 50 && (
              <Text style={styles.counter}>{t('comments.counter', { count: length, max: COMMENT_MAX })}</Text>
            )}
          </View>
      </View>
      {dialog}
    </PageModal>
  );
}

const styles = StyleSheet.create({
  page: { flex: 1, backgroundColor: palette.bg },
  divider: { height: StyleSheet.hairlineWidth, backgroundColor: palette.border },
  errorBox: { paddingHorizontal: space.gutter, paddingTop: space[3] },
  list: { flex: 1 },
  listContent: { paddingHorizontal: space.gutter, paddingTop: space[4], paddingBottom: space[3], gap: space[5] },
  row: { flexDirection: 'row', gap: space[3], alignItems: 'flex-start' },
  body: { flex: 1, gap: space[1] },
  meta: { ...type.caption, color: palette.textMeta },
  name: { ...type.captionBold, color: palette.text },
  text: { ...type.body2, color: palette.text },
  hidden: { color: palette.textMeta },
  action: { ...type.captionBold, color: palette.textMeta, marginTop: space[1] },
  actionDelete: { ...type.captionBold, color: palette.danger, marginTop: space[1] },
  inputBar: {
    borderTopWidth: StyleSheet.hairlineWidth,
    borderTopColor: palette.border,
    paddingHorizontal: space[3],
    paddingTop: space[2],
    gap: space[2],
  },
  counter: { ...type.caption, color: palette.textMeta, textAlign: 'right', paddingRight: space[1.5] },
});
