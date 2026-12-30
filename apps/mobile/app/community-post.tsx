import Feather from '@expo/vector-icons/Feather';
import { useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View, type GestureResponderEvent, type ScrollViewInstance, type StyleProp, type TextInputInstance, type TextStyle } from 'react-native';

import { useAppDialog, type DialogAction } from '@/components/app-dialog';
import { AnonymousToggle } from '@/components/community/anonymous-toggle';
import { PartnerRecruitCard } from '@/components/community/partner-recruit-card';
import { CommunityReportPage } from '@/components/community/community-report-page';
import { FeedbackVideoCard } from '@/components/community/feedback-video-card';
import { PostImages } from '@/components/community/post-images';
import { KeyboardLift } from '@/components/keyboard-lift';
import { pt } from '@/components/ui/anchored-menu';
import { ChatComposer, composerBar } from '@/components/ui/chat-composer';
import { DefaultAvatar } from '@/components/ui/default-avatar';
import { InlineEmpty } from '@/components/ui/inline-empty';
import { InlineErrorLine } from '@/components/ui/inline-error';
import { MaterialIcon } from '@/components/ui/material-icon';
import { NavIconButton } from '@/components/ui/nav-header';
import { Screen } from '@/components/ui/screen';
import { SkeletonDetail } from '@/components/ui/skeleton';
import { StatusScreen } from '@/components/ui/status-screen';
import { palette } from '@/constants/palette';
import { pill, radius, space, type } from '@/constants/tokens';
import { useFocusRefresh } from '@/hooks/use-focus-refresh';
import { type Page, usePagedList } from '@/hooks/use-paged-list';
import { useReadableInput } from '@/hooks/use-readable-input';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { createOnceSender } from '@/lib/api-request';
import { useAuth } from '@/lib/auth';
import {
  COMMENT_MAX,
  EMPTY_COMPOSER,
  authorId,
  avatarSeed,
  boardFailureMessage,
  categoryLabel,
  commentAnonymousPreview,
  displayName,
  hasPostTitle,
  isHiddenPost,
  isMine,
  isPostAuthor,
  postWriteFailure,
  hasCommentText,
  commentSections,
  postFailure,
  withReplyTo,
  type CommentComposer,
  type CommentRow,
  type CommunityComment,
  type CommunityPost,
} from '@/lib/community';
import { communityPostSeed } from '@/lib/community-post-seed';
import { translate as t } from '@/lib/i18n';
import { messageTarget } from '@/lib/messages';
import { runTask } from '@/lib/run-task';
import { screenApi } from '@/lib/screen-api';
import { postedAtLabel } from '@/lib/time-label';

/** 메뉴와 신고가 다루는 것 — 이 글이나 댓글 하나. */
type Target = { type: 'post' | 'comment'; item: CommunityPost | CommunityComment };

/**
 * 게시판 글 상세(pen community-post.menu-open) — NavHeader 44 「게시판」 + 오른쪽 ⋯.
 * ⋯ 는 바로 아래 Menu: 남의 글은 신고하기·이 사람 차단하기, 내 글은 수정하기·삭제(맨 아래 danger, 확인 다이얼로그).
 * 본문 → 좋아요·댓글 수 → 댓글(기본 얼굴 28, 글쓴이 배지). 아래는 TextField 모양 입력칸 + 「등록」, 키보드 위로 올라온다.
 * 신고로 가려진 내 글은 위에 「다른 사람에게는 보이지 않아요」를 둔다.
 */
export default function CommunityPostScreen() {
  const router = useRouter();
  const { user } = useAuth();
  const { ask, confirm, alert, sheet, dialog } = useAppDialog();
  const { id, commentId } = useLocalSearchParams<{ id: string; commentId?: string }>();
  // 목록에서 들고 온 글을 먼저 그린다 — 서버 답(글·댓글)을 기다리지 않는다(lib/community-post-seed).
  const [post, setPost] = useState<CommunityPost | null>(() => communityPostSeed(id));
  const patch = (change: (post: CommunityPost) => Partial<CommunityPost>) => setPost((p) => p && { ...p, ...change(p) });
  /** 다시 받을 때 보던 만큼 받는다 — 다른 화면에 갔다 와도 펼쳐 둔 댓글이 접히지 않는다. */
  const pages = useRef(1);
  /** 글 열기 기록은 처음 받았을 때 한 번만 — 돌아와 다시 받을 때는 남기지 않는다. */
  const opened = useRef(false);
  const fetchComments = useCallback(
    async (cursor?: string): Promise<Page<CommunityComment>> => {
      if (cursor) {
        const { comments: items, next_cursor: next } = await screenApi.communityComments(id, cursor);
        return { items, next, onUsed: () => void (pages.current += 1) };
      }
      const [detail, first] = await Promise.all([screenApi.communityPost(id), screenApi.communityComments(id)]);
      const items = [...first.comments];
      let next = first.next_cursor;
      for (let page = 1; next && page < pages.current; page += 1) {
        const more = await screenApi.communityComments(id, next);
        items.push(...more.comments);
        next = more.next_cursor;
      }
      return {
        items,
        next,
        onUsed: () => {
          if (!opened.current) logEvent('community_post_open', { id: detail.id, category: detail.category_slug });
          opened.current = true;
          setPost(detail);
        },
      };
    },
    [id],
  );
  const { items: loaded, error, hasMore, refresh, loadMore, setItems: setComments } = usePagedList(id ? fetchComments : null, { idOf: (c) => c.id });
  const comments = loaded ?? [];
  const failed = postFailure(error, loaded !== null);
  /** 내가 방금 쓴 댓글. 아직 안 받은 댓글이 있으면 「댓글 더 보기」 아래에 따로 둔다. */
  const [written, setWritten] = useState<CommunityComment[]>([]);
  const [composer, setComposer] = useState(EMPTY_COMPOSER);
  /** `replyTo` 가 있으면 입력칸 위에 「○○님에게 답글」을 보인다. */
  const { draft, replyTo } = composer;
  const [anonymous, setAnonymous] = useState(false);
  const [sending, setSending] = useState(false);
  const [sendError, setSendError] = useState<string | null>(null);
  const [sendOnce] = useState(createOnceSender);
  const [reportTarget, setReportTarget] = useState<Target | null>(null);
  const composerRef = useRef<TextInputInstance>(null);
  const scrollRef = useRef<ScrollViewInstance>(null);
  /** 댓글 줄의 자리(스크롤 내용 기준). 키보드가 올라올 때 답할 댓글을 보이는 자리로 옮기는 데 쓴다. */
  const commentBoxes = useRef(new Map<string, { y: number; height: number }>());
  const scrollY = useRef(0);
  /** 답글 달기를 누른 뒤 보이게 둘 댓글. 사용자가 직접 스크롤하면 놓는다. */
  const revealId = useRef<string | null>(null);

  const edit = (change: (composer: CommentComposer) => CommentComposer) => {
    setComposer(change);
    setSendError(null);
  };
  // 허용 범위 밖 글자는 입력 단계에서 뺀다(SOMA-922, 댓글은 strict).
  const readable = useReadableInput((v) => edit((c) => ({ ...c, draft: v })));
  const note = sendError ?? readable.hint;

  const changeReplyTo = (target: CommunityComment | null) => {
    edit((c) => withReplyTo(c, target));
    revealId.current = target?.id ?? null;
  };

  /** 키보드와 답글 줄이 올라와 목록이 줄면, 답할 댓글이 그 뒤에 가리지 않게 스크롤한다. */
  const revealReplyTarget = (visible: number) => {
    const box = revealId.current ? commentBoxes.current.get(revealId.current) : undefined;
    if (!box) return;
    const bottom = box.y + box.height;
    if (bottom > scrollY.current + visible) scrollRef.current?.scrollTo({ y: bottom - visible, animated: true });
  };

  useFocusRefresh(refresh);

  const requireLogin = () => {
    if (!user) router.push('/login');
    return !!user;
  };

  // 좋아요는 마지막으로 누른 상태만 서버에 맞춘다. 연타하면 요청(누름·취소·누름)이 순서 바뀌어 도착해 화면은 1, 서버는 0이 됐다
  // (11/3 폰 QA). 보내는 중이면(null 이 아니면) 더 보내지 않고, 끝나면 그사이 바뀐 마지막 상태만 한 번 더 보낸다.
  const likeWant = useRef<boolean | null>(null);
  const syncLike = async (postId: string): Promise<void> => {
    const want = likeWant.current!;
    const { like_count, liked_by_me } = await api.likeCommunityPost(postId, want);
    if (likeWant.current !== want) return syncLike(postId);
    patch(() => ({ like_count, liked_by_me }));
  };
  const toggleLike = async () => {
    if (!post || !requireLogin()) return;
    const busy = likeWant.current !== null;
    const next = !(likeWant.current ?? post.liked_by_me);
    likeWant.current = next;
    // 하트는 바로 바뀌어야 눌린 느낌이 난다 — 먼저 바꾸고 서버 답으로 맞춘다.
    patch((p) => ({ liked_by_me: next, like_count: Math.max(0, p.like_count + Number(next) - Number(p.liked_by_me)) }));
    if (busy) return;
    await runTask(
      () => syncLike(post.id),
      // 실패하면 서버 상태를 다시 받아 맞춘다 — 눌러 둔 화면 상태를 믿지 않는다.
      () => void api.communityPost(post.id).then(setPost, () => undefined),
    );
    likeWant.current = null;
  };

  /** 알림에서 온 댓글(SOMA-1304). 찾으면 강조하고 그 자리로 스크롤한다 — 한 번만 찾아간다. */
  const [focusId, setFocusId] = useState<string | null>(null);
  const searched = useRef(0);
  useEffect(() => {
    if (!commentId || focusId || !loaded) return;
    if (loaded.some((c) => c.id === commentId)) {
      setFocusId(commentId);
      const timer = setTimeout(() => {
        const y = commentBoxes.current.get(commentId)?.y;
        if (y != null) scrollRef.current?.scrollTo({ y: Math.max(0, y - 80), animated: true });
      }, 50);
      return () => clearTimeout(timer);
    }
    // 아직 안 받은 쪽에 있으면 나올 때까지 다음 쪽을 받는다(최대 10쪽). 못 찾으면(지워졌거나 가려졌다) 글만 보여 준다 — 따로 알리지 않는다.
    if (hasMore && searched.current < 10) {
      searched.current += 1;
      void loadMore();
    }
  }, [commentId, loaded, hasMore]); // eslint-disable-line react-hooks/exhaustive-deps

  const canSend = hasCommentText(composer) && !sending;

  const submitComment = async () => {
    if (!post || !canSend || !requireLogin()) return;
    setSending(true);
    setSendError(null);
    await runTask(
      async () => {
        const comment = { body: draft.trim(), ...(replyTo && { parent_comment_id: replyTo.id }), ...(anonymous && { anonymous }) };
        const created = await sendOnce(comment, (body) => api.createCommunityComment(post.id, body));
        // 답만 못 받았던 댓글이면 그사이 목록을 다시 받아 이미 보이고 있을 수 있다.
        if (!comments.some((c) => c.id === created.id)) {
          setComments((prev) => [...prev, created]);
          patch((p) => ({ comment_count: p.comment_count + 1 }));
        }
        setWritten((prev) => [...prev, created]);
        setComposer(EMPTY_COMPOSER);
        revealId.current = null;
        logEvent('community_comment_create', { post_id: post.id });
      },
      (e) => setSendError(t(postWriteFailure(e) === 'contact' ? 'communityNew.contactError' : 'communityPost.commentFail')),
    );
    setSending(false);
  };

  const block = (type: Target['type'], userId: string) =>
    ask(
      { title: t('communityPost.blockTitle'), message: t('communityPost.blockMsg'), confirmLabel: t('communityPost.blockConfirm'), destructive: true },
      async () => {
        await api.blockCommunityUser(userId);
        logEvent('community_block', { target: type });
        // 글쓴이를 차단했으면 이 글을 더 볼 이유가 없다 — 목록으로 돌아간다.
        if (type === 'post') router.back();
        else await refresh();
      },
      t('communityPost.blockFail'),
    );

  const remove = ({ type, item: { id: removed } }: Target) => {
    const isPost = type === 'post';
    const title = t(isPost ? 'communityPost.deletePostTitle' : 'communityPost.deleteCommentTitle');
    return ask(
      { title, message: isPost ? t('communityPost.deletePostMsg') : undefined, confirmLabel: t('common.delete'), destructive: true },
      async () => {
        if (isPost) {
          await api.deleteCommunityPost(removed);
          return router.back();
        }
        await api.deleteCommunityComment(removed);
        // 답글이 남은 상위 댓글은 빈자리로 두어 묶음을 잇고, 답글이 없으면 지운다(서버 목록과 같은 규칙).
        const emptied = { placeholder: true, body: '', author: { id: null, nickname: null, alias: null }, author_name: null, is_mine: false, mine: false };
        setComments((prev) =>
          prev.some((c) => c.parent_comment_id === removed)
            ? prev.map((c) => (c.id === removed ? { ...c, ...emptied } : c))
            : prev.filter((c) => c.id !== removed),
        );
        setWritten((prev) => prev.filter((c) => c.id !== removed));
        setComposer((c) => (c.replyTo?.id === removed ? withReplyTo(c, null) : c));
        patch((p) => ({ comment_count: Math.max(0, p.comment_count - 1) }));
      },
      t('communityPost.deleteFail'),
    );
  };

  /** 요청 글의 영상 공개를 철회한다(SOMA-1307). 글과 댓글은 남고, 성공하면 true — 영상 칸이 안내 문장으로 바뀐다. */
  const withdrawVideo = (postId: string) =>
    ask(
      { title: t('feedbackRequest.withdrawTitle'), message: t('feedbackRequest.withdrawBody'), confirmLabel: t('feedbackRequest.withdrawConfirm'), destructive: true },
      async () => {
        await api.withdrawFeedbackVideo(postId);
        patch(() => ({ feedback_request: { video_status: 'withdrawn' } }));
      },
      t('feedbackRequest.withdrawFail'),
    );

  // 모집 마감(SOMA-1309) — 글쓴이만. 되돌릴 수 없어 한 번 묻고, 마감하면 글의 모집 칸만 바꿔 그대로 그린다.
  const [closing, setClosing] = useState<'busy' | 'failed' | null>(null);
  const closeRecruitment = async (postId: string) => {
    if (closing === 'busy') return;
    if (!(await confirm({ title: t('communityPost.recruitCloseTitle'), confirmLabel: t('communityPost.recruitCloseConfirm') }))) return;
    setClosing('busy');
    const closed = await runTask(
      async () => {
        const recruitment = await api.closePartnerRecruitment(postId);
        logEvent('community_recruit_close', { id: postId });
        patch(() => ({ partner_recruitment: recruitment }));
      },
      () => undefined,
    );
    setClosing(closed ? null : 'failed');
  };

  /**
   * 작성자 이름을 누르면 1:1 메시지 대화로 간다(SOMA-1039). 내 이름·작성자를 모르는 것은 아무 일도 하지 않는다.
   * 대화를 여는 요청과 그 실패 안내는 대화 화면이 한다 — 여기서 팝업·시트를 띄우지 않는다.
   */
  const openMessage = ({ type, item }: Target) => {
    const partner = messageTarget(item);
    if (!post || !partner || !requireLogin()) return;
    router.push({ pathname: '/messages/[id]', params: { id: 'new', userId: partner, postId: post.id, from: type } });
  };

  const openMenu = (target: Target, e: GestureResponderEvent) => {
    if (!requireLogin()) return;
    const { type, item } = target;
    const author = authorId(item);
    const actions: DialogAction[] = [];
    if (isMine(item)) {
      if (type === 'post') actions.push({ label: t('communityPost.edit'), onPress: () => router.push({ pathname: '/community-new', params: { id: item.id } }) });
      actions.push({ label: t('common.delete'), destructive: true, onPress: () => void remove(target) });
    } else {
      // 에브리타임 쪽지처럼 글·댓글 메뉴에서 바로 메시지를 보낸다(12/2 사용자 「1대1 DM 왜 없지?」 — 이름 누르기만으로는 몰랐다).
      if (messageTarget(item)) actions.push({ label: t('communityPost.sendMessage'), onPress: () => openMessage(target) });
      actions.push({ label: t('communityPost.report'), onPress: () => setReportTarget(target) });
      if (author) actions.push({ label: t('communityPost.blockAuthor'), onPress: () => void block(type, author) });
    }
    void sheet({ anchor: pt(e), actions });
  };

  const back = () => router.back();

  if (failed) {
    // 다시 받아 볼 만한 것은 연결 실패뿐이다. 지워진 글과 볼 수 없는 계정(게스트·탈퇴, 챌린지 회원 전용과 같은 처리)은 목록으로 돌려보낸다.
    const retry = { label: t('common.retry'), onPress: () => void refresh() };
    return (
      <StatusScreen
        safeArea
        kind={failed === 'member_only' || failed === 'deactivated' ? 'empty' : 'error'}
        header={t('communityPost.headerTitle')}
        onBack={back}
        title={boardFailureMessage(failed)}
        primary={failed === 'error' ? retry : { label: t('communityPost.backToList'), onPress: back }}
      />
    );
  }

  if (!post) {
    return (
      <Screen title={t('communityPost.headerTitle')} edges={['top']}>
        <SkeletonDetail lines={5} />
      </Screen>
    );
  }

  const { rows, late } = commentSections(comments, written, hasMore);
  const renderComment = ({ comment, reply }: CommentRow) => {
    if (comment.placeholder) {
      return (
        <View key={comment.id} style={styles.comment} testID="comment-placeholder">
          <Text style={styles.placeholderText}>{t('communityPost.deletedComment')}</Text>
        </View>
      );
    }
    const target: Target = { type: 'comment', item: comment };
    return (
      <View
        key={comment.id}
        style={[styles.comment, reply && styles.reply, focusId === comment.id && styles.focused]}
        testID={reply ? 'comment-reply' : undefined}
        onLayout={(e) => commentBoxes.current.set(comment.id, e.nativeEvent.layout)}>
        <DefaultAvatar size={28} radius={14} seed={avatarSeed(comment)} />
        <View style={styles.commentMain}>
          <View style={styles.commentHead}>
            <AuthorName item={comment} style={styles.commentName} onPress={() => openMessage(target)} />
            {isPostAuthor(post, comment) ? <Text style={styles.authorBadge}>{t('communityPost.authorBadge')}</Text> : null}
            <Text style={styles.time}>{postedAtLabel(comment.created_at)}</Text>
            <View style={styles.flex} />
            <Pressable
              hitSlop={10}
              onPress={(e) => openMenu(target, e)}
              accessibilityRole="button"
              accessibilityLabel={t('communityPost.commentMenuA11y')}
              ph-label="community_comment_menu">
              <Feather name="more-horizontal" size={16} color={palette.iconFaint} />
            </Pressable>
          </View>
          <Text style={styles.commentBody} selectable>
            {comment.body}
          </Text>
          <Pressable
            style={({ pressed }) => [styles.replyButton, pressed && styles.pressed]}
            hitSlop={8}
            onPress={() => {
              if (!requireLogin()) return;
              changeReplyTo(comment);
              composerRef.current?.focus();
            }}
            accessibilityRole="button"
            accessibilityLabel={t('communityPost.replyA11y', { name: displayName(comment) })}
            ph-label="community_comment_reply">
            <Text style={styles.replyButtonText}>{t('communityPost.reply')}</Text>
          </Pressable>
        </View>
      </View>
    );
  };

  const target: Target = { type: 'post', item: post };
  const mine = isMine(post);
  const { challenge } = post;

  return (
    <Screen
      title={t('communityPost.headerTitle')}
      right={<NavIconButton icon="more-horizontal" label={t('communityPost.menuA11y')} phLabel="community_post_menu" onPress={(e) => openMenu(target, e)} />}>
      <KeyboardLift aboveSafeBottom>
        <ScrollView
          ref={scrollRef}
          testID="community-post-scroll"
          contentContainerStyle={styles.body}
          keyboardShouldPersistTaps="handled"
          scrollEventThrottle={16}
          onScroll={(e) => {
            scrollY.current = e.nativeEvent.contentOffset.y;
          }}
          onScrollBeginDrag={() => {
            revealId.current = null;
          }}
          onLayout={(e) => revealReplyTarget(e.nativeEvent.layout.height)}>
          {isHiddenPost(post) && mine ? (
            <View style={styles.hidden}>
              <Feather name="eye-off" size={16} color={palette.textSub} />
              <Text style={styles.hiddenText}>{t('communityPost.hiddenNotice')}</Text>
            </View>
          ) : null}
          <Text style={styles.category}>{categoryLabel(post.category_slug, post.category_name)}</Text>
          {hasPostTitle(post) ? <Text style={styles.title}>{post.title}</Text> : null}
          {challenge ? (
            <View style={styles.lineBox}>
              <Text style={styles.lineText} numberOfLines={3}>
                {t('communityLine.linkedLabel')} · “{challenge.line}”
              </Text>
              <View style={styles.lineLinks}>
                <Pressable
                  onPress={() => router.push({ pathname: '/challenge-detail', params: { id: challenge.id } })}
                  accessibilityRole="link"
                  ph-label="community_post_see_line">
                  <Text style={styles.lineLink}>{t('communityLine.seeLine')}</Text>
                </Pressable>
                <Pressable
                  onPress={() => router.push({ pathname: '/community-line', params: { id: challenge.id } })}
                  accessibilityRole="link"
                  ph-label="community_post_see_line_posts">
                  <Text style={styles.lineLink}>{t('communityLine.seeAllPosts')}</Text>
                </Pressable>
              </View>
            </View>
          ) : null}
          <View style={styles.author}>
            <DefaultAvatar size={28} radius={14} seed={avatarSeed(post)} />
            <AuthorName item={post} style={styles.authorName} onPress={() => openMessage(target)} />
            <Text style={styles.time}>· {postedAtLabel(post.created_at)}</Text>
          </View>
          <Text style={styles.content} selectable>
            {post.body}
          </Text>
          <PostImages images={post.images ?? []} />
          {post.feedback_request ? <FeedbackVideoCard postId={post.id} mine={mine} onWithdraw={() => withdrawVideo(post.id)} /> : null}
          {post.partner_recruitment ? (
            <PartnerRecruitCard
              recruitment={post.partner_recruitment}
              mine={mine}
              closing={closing === 'busy'}
              onInquire={messageTarget(post) ? () => openMessage(target) : undefined}
              onClose={() => void closeRecruitment(post.id)}
            />
          ) : null}
          {closing === 'failed' ? <InlineErrorLine message={t('communityPost.recruitCloseFail')} /> : null}
          <View style={[styles.divider, !!post.images?.length && styles.dividerAfterImages]} />
          <View style={styles.reactions}>
            <Pressable
              style={({ pressed }) => [styles.reaction, pressed && styles.pressed]}
              onPress={() => void toggleLike()}
              hitSlop={8}
              accessibilityRole="button"
              accessibilityState={{ selected: post.liked_by_me }}
              accessibilityLabel={t('communityPost.likeA11y', { count: post.like_count })}
              ph-label="community_post_like">
              {post.liked_by_me ? (
                <MaterialIcon name="heart" size={20} color={palette.danger} testID="liked-heart" />
              ) : (
                <Feather name="heart" size={20} color={palette.textSub} />
              )}
              <Text style={styles.reactionText}>{t('communityPost.likeCount', { count: post.like_count })}</Text>
            </Pressable>
            <View style={styles.reaction}>
              <Feather name="message-circle" size={20} color={palette.textSub} />
              <Text style={styles.reactionText}>{t('communityPost.commentCount', { count: post.comment_count })}</Text>
            </View>
          </View>
          <View style={styles.divider} />

          {loaded?.length === 0 ? <InlineEmpty title={t('communityPost.firstComment')} /> : null}
          {rows.map(renderComment)}
          {hasMore ? (
            <Pressable style={styles.more} onPress={() => void loadMore()} accessibilityRole="button" ph-label="community_comment_more">
              <Text style={styles.moreText}>{t('communityPost.moreComments')}</Text>
            </Pressable>
          ) : null}
          {late.map(renderComment)}
        </ScrollView>

        <View style={styles.bar}>
          {note ? <InlineErrorLine message={note} /> : null}
          <AnonymousToggle
            checked={anonymous}
            onChange={setAnonymous}
            preview={commentAnonymousPreview(anonymous, post, comments)}
            phLabel="community_comment_anonymous"
          />
          {replyTo ? (
            <View style={styles.replyBanner}>
              <Text style={styles.replyBannerText} numberOfLines={1}>
                {t('communityPost.replyingTo', { name: displayName(replyTo) })}
              </Text>
              <Pressable onPress={() => changeReplyTo(null)} hitSlop={10} accessibilityRole="button" accessibilityLabel={t('communityPost.replyCancel')} ph-label="community_reply_cancel">
                <Feather name="x" size={16} color={palette.textSub} />
              </Pressable>
            </View>
          ) : null}
          {/* 댓글 입력은 챌린지 댓글과 같은 Chat/Composer 다(SOMA-1052) — 보낼 수 없으면 보내기를 그리지 않는다. */}
          <ChatComposer
            inputRef={composerRef}
            value={draft}
            onChangeText={readable.onChangeText}
            onFocus={() => {
              if (!user) router.push('/login');
            }}
            placeholder={t('communityPost.commentPh')}
            maxLength={COMMENT_MAX}
            canSend={canSend}
            onSend={() => void submitComment()}
            sendLabel={t('communityPost.send')}
            sendPhLabel="community_comment_send"
          />
        </View>
      </KeyboardLift>
      <CommunityReportPage
        visible={!!reportTarget}
        target={reportTarget?.type ?? 'post'}
        alert={alert}
        onClose={() => setReportTarget(null)}
        send={async (report) => {
          if (!reportTarget) return;
          const { type, item } = reportTarget;
          await api.reportCommunityContent({ target_type: type, target_id: item.id, ...report });
          logEvent('community_report', { target: type, reason: report.reason });
        }}
      />
      {dialog}
    </Screen>
  );
}

/** 작성자 이름. 대화를 열 수 있는 남의 이름만 눌린다 — 모양은 그대로 두고 누를 때만 흐려진다. */
function AuthorName({ item, style, onPress }: { item: Target['item']; style: StyleProp<TextStyle>; onPress: () => void }) {
  const name = displayName(item);
  const text = (
    <Text style={style} numberOfLines={1}>
      {name}
    </Text>
  );
  if (!messageTarget(item)) return text;
  return (
    <Pressable
      onPress={onPress}
      hitSlop={6}
      style={({ pressed }) => [styles.nameButton, pressed && styles.pressed]}
      accessibilityRole="button"
      accessibilityLabel={t('communityPost.nameA11y', { name })}
      ph-label="community_author_message">
      {text}
    </Pressable>
  );
}

const styles = StyleSheet.create({
  nameButton: { flexShrink: 1 },
  flex: { flex: 1 },
  pressed: { opacity: 0.6 },
  body: { paddingHorizontal: space.gutter, paddingTop: space[3], paddingBottom: space[6], gap: space[2] },
  hidden: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[1.5],
    padding: space[3],
    borderRadius: radius.md,
    backgroundColor: palette.bgSoft,
    marginBottom: space[2],
  },
  hiddenText: { ...type.caption, flex: 1, color: palette.textSub },
  category: { ...pill, alignSelf: 'flex-start', color: palette.textSub, backgroundColor: palette.bgSoft },
  title: { ...type.title2, color: palette.text },
  lineBox: { backgroundColor: palette.bgSoft, borderRadius: radius.md, padding: space[3], gap: space[2] },
  lineText: { ...type.body2, color: palette.textSub },
  lineLinks: { flexDirection: 'row', flexWrap: 'wrap', gap: space[4] },
  lineLink: { ...type.body2Bold, color: palette.blueDeep },
  author: { flexDirection: 'row', alignItems: 'center', gap: space[2] },
  authorName: { ...type.body2Bold, color: palette.text, flexShrink: 1 },
  time: { ...type.caption, color: palette.textMeta },
  content: { ...type.body1, color: palette.text, marginTop: space[2], marginBottom: space[2] },
  divider: { height: 1, backgroundColor: palette.border },
  dividerAfterImages: { marginTop: space[2] },
  reactions: { flexDirection: 'row', gap: space[4], paddingVertical: space[1] },
  reaction: { flexDirection: 'row', alignItems: 'center', gap: space[1.5], minHeight: 32 },
  reactionText: { ...type.body2Bold, color: palette.textSub },
  comment: { flexDirection: 'row', gap: space[3], paddingVertical: space[3] },
  commentMain: { flex: 1, gap: 2 },
  commentHead: { flexDirection: 'row', alignItems: 'center', gap: space[1.5] },
  commentName: { ...type.body2Bold, color: palette.text, flexShrink: 1 },
  authorBadge: { ...pill, paddingVertical: 1, color: palette.blueDeep, backgroundColor: palette.blueSoft },
  commentBody: { ...type.body2, color: palette.text },
  focused: { backgroundColor: palette.blueSoft, borderRadius: radius.sm },
  reply: { marginLeft: space[8], paddingVertical: space[2] },
  placeholderText: { ...type.body2, color: palette.textMeta },
  replyButton: { alignSelf: 'flex-start', paddingTop: space[1] },
  replyButtonText: { ...type.caption, color: palette.textSub },
  replyBanner: { flexDirection: 'row', alignItems: 'center', gap: space[2], paddingVertical: space[1] },
  replyBannerText: { ...type.caption, color: palette.textSub, flex: 1 },
  more: { alignItems: 'center', paddingVertical: space[3] },
  moreText: { ...type.body2Bold, color: palette.blueDeep },
  bar: composerBar,
});
