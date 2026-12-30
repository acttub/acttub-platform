import Feather from '@expo/vector-icons/Feather';
import { useFocusEffect, useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View, type GestureResponderEvent, type ScrollViewInstance, type StyleProp, type TextInputInstance, type TextStyle } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { useAppDialog, type DialogAction } from '@/components/app-dialog';
import { AnonymousToggle } from '@/components/community/anonymous-toggle';
import { PartnerRecruitCard } from '@/components/community/partner-recruit-card';
import { CommunityReportPage } from '@/components/community/community-report-page';
import { FeedbackVideoCard } from '@/components/community/feedback-video-card';
import { PostImages } from '@/components/community/post-images';
import { KeyboardLift } from '@/components/keyboard-lift';
import { pt } from '@/components/ui/anchored-menu';
import { ChatComposer } from '@/components/ui/chat-composer';
import { DefaultAvatar } from '@/components/ui/default-avatar';
import { InlineEmpty } from '@/components/ui/inline-empty';
import { InlineErrorLine } from '@/components/ui/inline-error';
import { MaterialIcon } from '@/components/ui/material-icon';
import { NavBackButton, NavHeader, NavIconButton } from '@/components/ui/nav-header';
import { SkeletonDetail } from '@/components/ui/skeleton';
import { StatusScreen } from '@/components/ui/status-screen';
import { palette } from '@/constants/palette';
import { type Page, usePagedList } from '@/hooks/use-paged-list';
import { useReadableInput } from '@/hooks/use-readable-input';
import { radius, space, type } from '@/constants/tokens';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { errorStatus } from '@/lib/api-request';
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
  relativeTime,
  type CommentRow,
  type CommunityComment,
  type CommunityPost,
  type CommunityReportReason,
} from '@/lib/community';
import { communityPostSeed } from '@/lib/community-post-seed';
import { translate as t } from '@/lib/i18n';
import { attemptAfterFailure, attemptFor, newRequestId, type RequestAttempt } from '@/lib/request-id';
import { messageTarget } from '@/lib/messages';
import { runTask } from '@/lib/run-task';

type Target = { type: 'post' | 'comment'; id: string; authorId: string | null };

/**
 * 게시판 글 상세(pen community-post.menu-open) — NavHeader 44 「게시판」 + 오른쪽 ⋯.
 * ⋯ 는 바로 아래 Menu: 남의 글은 신고하기·이 사람 차단하기, 내 글은 수정하기·삭제(맨 아래 danger, 확인 다이얼로그).
 * 본문 → 좋아요·댓글 수 → 댓글(기본 얼굴 28, 글쓴이 배지). 아래는 TextField 모양 입력칸 + 「등록」, 키보드 위로 올라온다.
 * 신고로 가려진 내 글은 위에 「다른 사람에게는 보이지 않아요」를 둔다.
 */
export default function CommunityPostScreen() {
  const router = useRouter();
  const { user } = useAuth();
  const { confirm, alert, sheet, dialog } = useAppDialog();
  const { id, commentId } = useLocalSearchParams<{ id: string; commentId?: string }>();
  // 목록에서 들고 온 글을 먼저 그린다 — 서버 답(글·댓글)을 기다리지 않는다(lib/community-post-seed).
  const [post, setPost] = useState<CommunityPost | null>(() => communityPostSeed(id));
  /** 다시 받을 때 보던 만큼 받는다 — 다른 화면에 갔다 와도 펼쳐 둔 댓글이 접히지 않는다. */
  const pages = useRef(1);
  const fetchComments = useCallback(
    async (cursor?: string): Promise<Page<CommunityComment>> => {
      if (cursor) {
        const list = await api.communityComments(id, cursor);
        return {
          items: list.comments,
          next: list.next_cursor,
          onUsed: () => {
            pages.current += 1;
          },
        };
      }
      const [detail, first] = await Promise.all([api.communityPost(id), api.communityComments(id)]);
      const items = [...first.comments];
      let next = first.next_cursor;
      for (let page = 1; next && page < pages.current; page += 1) {
        const more = await api.communityComments(id, next);
        items.push(...more.comments);
        next = more.next_cursor;
      }
      return {
        items,
        next,
        onUsed: () => {
          if (!opened.current) {
            opened.current = true;
            logEvent('community_post_open', { id: detail.id, category: detail.category_slug });
          }
          setPost(detail);
        },
      };
    },
    [id],
  );
  const list = usePagedList(id ? fetchComments : null, { idOf: (c) => c.id });
  const { refresh, loadMore: loadMoreComments, hasMore, setItems: setComments } = list;
  const commentsLoaded = list.items !== null;
  const comments = list.items ?? [];
  /** 내가 방금 쓴 댓글. 아직 안 받은 댓글이 있으면 「댓글 더 보기」 아래에 따로 둔다. */
  const [written, setWritten] = useState<CommunityComment[]>([]);
  const failed = postFailure(list.error, commentsLoaded);
  const [composer, setComposer] = useState(EMPTY_COMPOSER);
  /** `replyTo` 가 있으면 입력칸 위에 「○○님에게 답글」을 보인다. */
  const { draft, replyTo } = composer;
  const [sending, setSending] = useState(false);
  const [sendError, setSendError] = useState<string | null>(null);
  const composerRef = useRef<TextInputInstance>(null);
  const scrollRef = useRef<ScrollViewInstance>(null);
  /** 댓글 줄의 자리(스크롤 내용 기준). 키보드가 올라올 때 답할 댓글을 보이는 자리로 옮기는 데 쓴다. */
  const commentBoxes = useRef(new Map<string, { y: number; height: number }>());
  const scrollY = useRef(0);
  /** 답글 달기를 누른 뒤 보이게 둘 댓글. 사용자가 직접 스크롤하면 놓는다. */
  const revealId = useRef<string | null>(null);
  const [anonymous, setAnonymous] = useState(false);
  /** 알림으로 들어왔을 때 찾아갈 댓글(SOMA-1304). 한 번만 찾아간다. */
  const focusDone = useRef(false);
  const [focusId, setFocusId] = useState<string | null>(null);
  const [reportTarget, setReportTarget] = useState<Target | null>(null);
  const [reporting, setReporting] = useState(false);
  /** 글 열기 기록은 처음 받았을 때 한 번만 — 돌아와 다시 받을 때는 남기지 않는다. */
  const opened = useRef(false);
  const changeDraft = useCallback((v: string) => {
    setComposer((c) => ({ ...c, draft: v }));
    setSendError(null);
  }, []);
  // 허용 범위 밖 글자는 입력 단계에서 뺀다(SOMA-922, 댓글은 strict).
  const readable = useReadableInput(changeDraft);

  const changeReplyTo = (target: CommunityComment | null) => {
    setComposer((c) => withReplyTo(c, target));
    setSendError(null);
    revealId.current = target?.id ?? null;
  };

  /** 키보드와 답글 줄이 올라와 목록이 줄면, 답할 댓글이 그 뒤에 가리지 않게 스크롤한다. */
  const revealReplyTarget = (visible: number) => {
    const box = revealId.current ? commentBoxes.current.get(revealId.current) : undefined;
    if (!box) return;
    const bottom = box.y + box.height;
    if (bottom > scrollY.current + visible) scrollRef.current?.scrollTo({ y: bottom - visible, animated: true });
  };

  useFocusEffect(
    useCallback(() => {
      void refresh();
    }, [refresh]),
  );

  const requireLogin = () => {
    if (user) return true;
    router.push('/login');
    return false;
  };

  // 좋아요는 마지막으로 누른 상태만 서버에 맞춘다. 연타하면 요청(누름·취소·누름)이 순서 바뀌어 도착해 화면은 1, 서버는 0이 됐다
  // (11/3 폰 QA). 보내는 중이면 더 보내지 않고, 끝나면 그사이 바뀐 마지막 상태만 한 번 더 보낸다.
  const likeWant = useRef<boolean | null>(null);
  const likeBusy = useRef(false);
  const toggleLike = async () => {
    if (!post || !requireLogin()) return;
    const next = !(likeWant.current ?? post.liked_by_me);
    likeWant.current = next;
    // 하트는 바로 바뀌어야 눌린 느낌이 난다 — 먼저 바꾸고 서버 답으로 맞춘다.
    setPost((p) => (p ? { ...p, liked_by_me: next, like_count: Math.max(0, p.like_count + (next === p.liked_by_me ? 0 : next ? 1 : -1)) } : p));
    if (likeBusy.current) return;
    likeBusy.current = true;
    const id = post.id;
    let sent: boolean | null = null;
    let last: { like_count: number; liked_by_me: boolean } | null = null;
    await runTask(
      async () => {
        while (likeWant.current !== null && likeWant.current !== sent) {
          sent = likeWant.current;
          last = await api.likeCommunityPost(id, sent);
        }
        if (last) {
          const res = last;
          setPost((p) => (p ? { ...p, like_count: res.like_count, liked_by_me: res.liked_by_me } : p));
        }
      },
      () => {
        // 실패하면 서버 상태를 다시 받아 맞춘다 — 눌러 둔 화면 상태를 믿지 않는다.
        void api.communityPost(id).then((detail) => setPost(detail), () => undefined);
      },
    );
    likeBusy.current = false;
    likeWant.current = null;
  };

  // 알림에서 온 댓글이 아직 안 받은 쪽에 있으면 그 댓글이 나올 때까지 다음 쪽을 받고(최대 10쪽), 나오면 그 자리로 스크롤한다.
  const loadedPages = useRef(0);
  useEffect(() => {
    if (!commentId || focusDone.current || !commentsLoaded) return;
    if (list.items?.some((c) => c.id === commentId)) {
      focusDone.current = true;
      setFocusId(commentId);
      const timer = setTimeout(() => {
        const y = commentBoxes.current.get(commentId)?.y;
        if (y != null) scrollRef.current?.scrollTo({ y: Math.max(0, y - 80), animated: true });
      }, 50);
      return () => clearTimeout(timer);
    }
    if (hasMore && loadedPages.current < 10) {
      loadedPages.current += 1;
      void loadMoreComments();
    }
    // 못 찾으면(지워졌거나 가려졌다) 글만 보여 준다 — 내용을 따로 알리지 않는다.
  }, [commentId, commentsLoaded, list.items, hasMore]); // eslint-disable-line react-hooks/exhaustive-deps

  const canSend = hasCommentText(composer) && !sending;

  /** 답을 못 받은 댓글. 같은 글을 다시 보내면 같은 요청 id 로 보내 댓글과 알림이 둘이 되지 않는다. */
  const attempt = useRef<RequestAttempt | null>(null);

  const submitComment = async () => {
    const body = draft.trim();
    if (!post || !canSend || !requireLogin()) return;
    setSending(true);
    setSendError(null);
    const submit = async () => {
      const input = { body, ...(replyTo ? { parent_comment_id: replyTo.id } : {}), ...(anonymous ? { anonymous: true } : {}) };
      attempt.current = attemptFor(attempt.current, JSON.stringify(input), newRequestId);
      const created = await api.createCommunityComment(post.id, { ...input, request_id: attempt.current.requestId });
      attempt.current = null;
      // 답만 못 받았던 댓글이면 그사이 목록을 다시 받아 이미 보이고 있을 수 있다.
      const shown = comments.some((c) => c.id === created.id);
      if (!shown) setComments((prev) => [...prev, created]);
      setWritten((prev) => [...prev, created]);
      setComposer(EMPTY_COMPOSER);
      revealId.current = null;
      if (!shown) setPost((p) => (p ? { ...p, comment_count: p.comment_count + 1 } : p));
      logEvent('community_comment_create', { post_id: post.id });
    };
    try {
      await submit();
    } catch (e) {
      attempt.current = attemptAfterFailure(attempt.current, errorStatus(e));
      setSendError(postWriteFailure(e) === 'contact' ? t('communityNew.contactError') : t('communityPost.commentFail'));
    }
    setSending(false);
  };

  const doBlock = async (target: Target) => {
    if (!target.authorId) return;
    const ok = await confirm({
      title: t('communityPost.blockTitle'),
      message: t('communityPost.blockMsg'),
      confirmLabel: t('communityPost.blockConfirm'),
      destructive: true,
    });
    if (!ok) return;
    try {
      await api.blockCommunityUser(target.authorId);
      logEvent('community_block', { target: target.type });
      // 글쓴이를 차단했으면 이 글을 더 볼 이유가 없다 — 목록으로 돌아간다.
      if (target.type === 'post') router.back();
      else await refresh();
    } catch {
      await alert({ title: t('communityPost.blockFail'), message: t('common.tryLater') });
    }
  };

  const submitReport = async (reason: CommunityReportReason, detail: string) => {
    if (!reportTarget || reporting) return;
    setReporting(true);
    await runTask(
      async () => {
        await api.reportCommunityContent({
          target_type: reportTarget.type,
          target_id: reportTarget.id,
          reason,
          ...(detail ? { detail } : {}),
        });
        logEvent('community_report', { target: reportTarget.type, reason });
        setReportTarget(null);
        await alert({ title: t('communityPost.reportedTitle'), message: t('communityPost.reportedBody') });
      },
      async (e) => {
        setReportTarget(null);
        await alert({
          title: t('communityPost.reportFailTitle'),
          message: errorStatus(e) === 409 ? t('communityPost.reportDuplicate') : t('common.tryLater'),
        });
      },
    );
    setReporting(false);
  };

  const confirmDelete = async (target: Target) => {
    const isPost = target.type === 'post';
    const ok = await confirm({
      title: isPost ? t('communityPost.deletePostTitle') : t('communityPost.deleteCommentTitle'),
      message: isPost ? t('communityPost.deletePostMsg') : undefined,
      confirmLabel: t('common.delete'),
      destructive: true,
    });
    if (!ok) return;
    try {
      if (isPost) {
        await api.deleteCommunityPost(target.id);
        router.back();
      } else {
        await api.deleteCommunityComment(target.id);
        // 답글이 남은 상위 댓글은 빈자리로 두어 묶음을 잇고, 답글이 없으면 지운다(서버 목록과 같은 규칙).
        setComments((prev) =>
          prev.some((c) => c.parent_comment_id === target.id)
            ? prev.map((c) => (c.id === target.id ? { ...c, placeholder: true, body: '', author: null, author_name: null, is_mine: false, mine: false } : c))
            : prev.filter((c) => c.id !== target.id),
        );
        setWritten((prev) => prev.filter((c) => c.id !== target.id));
        setComposer((c) => (c.replyTo?.id === target.id ? withReplyTo(c, null) : c));
        setPost((p) => (p ? { ...p, comment_count: Math.max(0, p.comment_count - 1) } : p));
      }
    } catch {
      await alert({ title: t('communityPost.deleteFail'), message: t('common.tryLater') });
    }
  };

  /** 요청 글의 영상 공개를 철회한다(SOMA-1307). 글과 댓글은 남고, 성공하면 true — 영상 칸이 안내 문장으로 바뀐다. */
  const withdrawFeedbackVideo = async (postId: string): Promise<boolean> => {
    const ok = await confirm({
      title: t('feedbackRequest.withdrawTitle'),
      message: t('feedbackRequest.withdrawBody'),
      confirmLabel: t('feedbackRequest.withdrawConfirm'),
      destructive: true,
    });
    if (!ok) return false;
    try {
      await api.withdrawFeedbackVideo(postId);
      setPost((p) => (p ? { ...p, feedback_request: { video_status: 'withdrawn' } } : p));
      return true;
    } catch {
      await alert({ title: t('feedbackRequest.withdrawFail'), message: t('common.tryLater') });
      return false;
    }
  };

  const openMenu = (target: Target, mine: boolean, e?: GestureResponderEvent) => {
    if (!requireLogin()) return;
    const actions: DialogAction[] = mine
      ? [
          ...(target.type === 'post'
            ? [{ label: t('communityPost.edit'), onPress: () => router.push({ pathname: '/community-new', params: { id: target.id } }) }]
            : []),
          { label: t('common.delete'), destructive: true, onPress: () => void confirmDelete(target) },
        ]
      : [
          // 에브리타임 쪽지처럼 글·댓글 메뉴에서 바로 메시지를 보낸다(12/2 사용자 「1대1 DM 왜 없지?」 — 이름 누르기만으로는 몰랐다).
          ...(() => {
            const item = target.type === 'post' ? post : comments.find((c) => c.id === target.id);
            return item && messageTarget(item)
              ? [{ label: t('communityPost.sendMessage'), onPress: () => openMessage(item, target.type === 'post' ? 'post' : 'comment') }]
              : [];
          })(),
          { label: t('communityPost.report'), onPress: () => setReportTarget(target) },
          ...(target.authorId ? [{ label: t('communityPost.blockAuthor'), onPress: () => void doBlock(target) }] : []),
        ];
    void sheet({ anchor: pt(e), actions });
  };

  /**
   * 작성자 이름을 누르면 1:1 메시지 대화로 간다(SOMA-1039). 내 이름·작성자를 모르는 것은 아무 일도 하지 않는다.
   * 대화를 여는 요청과 그 실패 안내는 대화 화면이 한다 — 여기서 팝업·시트를 띄우지 않는다.
   */
  const openMessage = (item: CommunityPost | CommunityComment, from: 'post' | 'comment') => {
    const partner = messageTarget(item);
    if (!post || !partner || !requireLogin()) return;
    router.push({ pathname: '/messages/[id]', params: { id: 'new', userId: partner, postId: post.id, from } });
  };

  // 모집 마감(SOMA-1309) — 글쓴이만. 되돌릴 수 없어 한 번 묻고, 마감하면 글의 모집 칸만 바꿔 그대로 그린다.
  const [closingRecruit, setClosingRecruit] = useState(false);
  const [recruitError, setRecruitError] = useState(false);
  const closeRecruitment = async () => {
    if (!post || closingRecruit) return;
    const ok = await confirm({ title: t('communityPost.recruitCloseTitle'), confirmLabel: t('communityPost.recruitCloseConfirm') });
    if (!ok) return;
    setClosingRecruit(true);
    setRecruitError(false);
    try {
      const closed = await api.closePartnerRecruitment(post.id);
      logEvent('community_recruit_close', { id: post.id });
      setPost((prev) => (prev ? { ...prev, partner_recruitment: closed } : prev));
    } catch {
      setRecruitError(true);
    }
    setClosingRecruit(false);
  };

  const back = () => router.back();

  if (failed === 'member_only' || failed === 'deactivated') {
    // 게스트·탈퇴 계정 — 다시 불러와도 같아 다시 시도 없이 알리고 목록으로 돌려보낸다(챌린지 회원 전용과 같은 처리).
    return (
      <StatusScreen
        safeArea
        kind="empty"
        header={t('communityPost.headerTitle')}
        onBack={back}
        title={boardFailureMessage(failed)}
        primary={{ label: t('communityPost.backToList'), onPress: back }}
      />
    );
  }

  if (failed) {
    return (
      <StatusScreen
        safeArea
        header={t('communityPost.headerTitle')}
        onBack={back}
        title={failed === 'gone' ? t('communityPost.goneTitle') : t('communityPost.loadFail')}
        primary={failed === 'gone' ? { label: t('communityPost.backToList'), onPress: back } : { label: t('common.retry'), onPress: () => void refresh() }}
      />
    );
  }

  if (!post) {
    return (
      <SafeAreaView style={styles.safe} edges={['top']}>
        <NavHeader title={t('communityPost.headerTitle')} left={<NavBackButton onPress={back} />} />
        <SkeletonDetail lines={5} />
      </SafeAreaView>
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
    const mine = isMine(comment);
    return (
      <View
        key={comment.id}
        style={[styles.comment, reply && styles.reply, focusId === comment.id && styles.focused]}
        testID={reply ? 'comment-reply' : undefined}
        onLayout={(e) => commentBoxes.current.set(comment.id, e.nativeEvent.layout)}>
        <DefaultAvatar size={28} radius={14} seed={avatarSeed(comment)} />
        <View style={styles.commentMain}>
          <View style={styles.commentHead}>
            <AuthorName
              name={displayName(comment)}
              style={styles.commentName}
              onPress={messageTarget(comment) ? () => openMessage(comment, 'comment') : undefined}
            />
            {isPostAuthor(post, comment) ? <Text style={styles.authorBadge}>{t('communityPost.authorBadge')}</Text> : null}
            <Text style={styles.time}>{relativeTime(comment.created_at)}</Text>
            <View style={styles.flex} />
            <Pressable
              hitSlop={10}
              onPress={(e) => openMenu({ type: 'comment', id: comment.id, authorId: authorId(comment) }, mine, e)}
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

  const postTarget: Target = { type: 'post', id: post.id, authorId: authorId(post) };

  return (
    <SafeAreaView style={styles.safe} edges={['top', 'bottom']}>
      <NavHeader
        title={t('communityPost.headerTitle')}
        left={<NavBackButton onPress={back} />}
        right={
          <NavIconButton
            icon="more-horizontal"
            label={t('communityPost.menuA11y')}
            phLabel="community_post_menu"
            onPress={(e) => openMenu(postTarget, isMine(post), e)}
          />
        }
      />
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
          {isHiddenPost(post) && isMine(post) ? (
            <View style={styles.hidden}>
              <Feather name="eye-off" size={16} color={palette.textSub} />
              <Text style={styles.hiddenText}>{t('communityPost.hiddenNotice')}</Text>
            </View>
          ) : null}
          <Text style={styles.category}>{categoryLabel(post.category_slug, post.category_name)}</Text>
          {hasPostTitle(post) ? <Text style={styles.title}>{post.title}</Text> : null}
          {post.challenge ? (
            <View style={styles.lineBox}>
              <Text style={styles.lineText} numberOfLines={3}>
                {t('communityLine.linkedLabel')} · “{post.challenge.line}”
              </Text>
              <View style={styles.lineLinks}>
                <Pressable
                  onPress={() => router.push({ pathname: '/challenge-detail', params: { id: post.challenge!.id } })}
                  accessibilityRole="link"
                  ph-label="community_post_see_line">
                  <Text style={styles.lineLink}>{t('communityLine.seeLine')}</Text>
                </Pressable>
                <Pressable
                  onPress={() => router.push({ pathname: '/community-line', params: { id: post.challenge!.id } })}
                  accessibilityRole="link"
                  ph-label="community_post_see_line_posts">
                  <Text style={styles.lineLink}>{t('communityLine.seeAllPosts')}</Text>
                </Pressable>
              </View>
            </View>
          ) : null}
          <View style={styles.author}>
            <DefaultAvatar size={28} radius={14} seed={avatarSeed(post)} />
            <AuthorName name={displayName(post)} style={styles.authorName} onPress={messageTarget(post) ? () => openMessage(post, 'post') : undefined} />

            <Text style={styles.time}>· {relativeTime(post.created_at)}</Text>
          </View>
          <Text style={styles.content} selectable>
            {post.body}
          </Text>
          <PostImages images={post.images ?? []} />
          {post.feedback_request ? (
            <FeedbackVideoCard postId={post.id} mine={isMine(post)} onWithdraw={() => withdrawFeedbackVideo(post.id)} />
          ) : null}
          {post.partner_recruitment ? (
            <PartnerRecruitCard
              recruitment={post.partner_recruitment}
              mine={isMine(post)}
              closing={closingRecruit}
              onInquire={messageTarget(post) ? () => openMessage(post, 'post') : undefined}
              onClose={() => void closeRecruitment()}
            />
          ) : null}
          {recruitError ? <InlineErrorLine message={t('communityPost.recruitCloseFail')} /> : null}
          <View style={[styles.divider, (post.images?.length ?? 0) > 0 && styles.dividerAfterImages]} />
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

          {commentsLoaded && comments.length === 0 ? <InlineEmpty title={t('communityPost.firstComment')} /> : null}
          {rows.map(renderComment)}
          {hasMore ? (
            <Pressable style={styles.more} onPress={() => void loadMoreComments()} accessibilityRole="button" ph-label="community_comment_more">
              <Text style={styles.moreText}>{t('communityPost.moreComments')}</Text>
            </Pressable>
          ) : null}
          {late.map(renderComment)}
        </ScrollView>

        <View style={styles.bar}>
          {sendError || readable.hint ? <InlineErrorLine message={sendError ?? readable.hint ?? ''} /> : null}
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
            label={t('communityPost.commentPh')}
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
        busy={reporting}
        onClose={() => setReportTarget(null)}
        onSubmit={(reason, detail) => void submitReport(reason, detail)}
      />
      {dialog}
    </SafeAreaView>
  );
}

/** 작성자 이름. 대화를 열 수 있는 남의 이름만 눌린다 — 모양은 그대로 두고 누를 때만 흐려진다. */
function AuthorName({ name, style, onPress }: { name: string; style: StyleProp<TextStyle>; onPress?: () => void }) {
  if (!onPress) {
    return (
      <Text style={style} numberOfLines={1}>
        {name}
      </Text>
    );
  }
  return (
    <Pressable
      onPress={onPress}
      hitSlop={6}
      style={({ pressed }) => [styles.nameButton, pressed && styles.pressed]}
      accessibilityRole="button"
      accessibilityLabel={t('communityPost.nameA11y', { name })}
      ph-label="community_author_message">
      <Text style={style} numberOfLines={1}>
        {name}
      </Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1, backgroundColor: palette.bg },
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
  category: {
    ...type.micro,
    alignSelf: 'flex-start',
    color: palette.textSub,
    backgroundColor: palette.bgSoft,
    borderRadius: radius.xs,
    overflow: 'hidden',
    paddingHorizontal: space[1.5],
    paddingVertical: 2,
  },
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
  authorBadge: {
    ...type.micro,
    color: palette.blueDeep,
    backgroundColor: palette.blueSoft,
    borderRadius: radius.xs,
    overflow: 'hidden',
    paddingHorizontal: space[1.5],
    paddingVertical: 1,
  },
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
  bar: {
    borderTopWidth: 1,
    borderTopColor: palette.border,
    backgroundColor: palette.bg,
    paddingTop: space[3],
    paddingBottom: space[3],
    paddingHorizontal: space.gutter,
    gap: space[2],
  },
});
