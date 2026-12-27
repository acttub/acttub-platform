import { useLocalSearchParams, useRouter } from 'expo-router';
import { useCallback, useEffect, useRef, useState } from 'react';
import { BackHandler, Linking, ScrollView, StyleSheet, Text, View, type ScrollViewInstance } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { useAppDialog } from '@/components/app-dialog';
import { AnonymousToggle } from '@/components/community/anonymous-toggle';
import { CommunityImageRow } from '@/components/community/community-image-row';
import { PartnerRecruitFields } from '@/components/community/partner-recruit-fields';
import { KeyboardLift } from '@/components/keyboard-lift';
import { PrimaryButton } from '@/components/ui/buttons';
import { Chip } from '@/components/ui/chip';
import { CtaBar } from '@/components/ui/cta-bar';
import { InlineError, InlineErrorLine } from '@/components/ui/inline-error';
import { NavBackButton, NavHeader } from '@/components/ui/nav-header';
import { SkeletonBlock, SkeletonGroup } from '@/components/ui/skeleton';
import { TextField } from '@/components/ui/text-field';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { useCommunityImages } from '@/hooks/use-community-images';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import {
  BODY_MAX,
  TITLE_MAX,
  bodyCounter,
  canSubmitPost,
  canSubmitRecruit,
  categoryLabel,
  charCount,
  draftsFromPost,
  imageIdsOf,
  imagesState,
  postAnonymousPreview,
  postWriteFailure,
  remainingSlots,
  type CommunityCategory,
  type PostWriteFailure,
  type PracticeMode,
} from '@/lib/community';
import { pickCommunityImages } from '@/lib/community-image-picker';
import { ASK_EXAMPLE_KEYS, applyAskExample, postOrigin } from '@/lib/community-prompt';
import { translate as t } from '@/lib/i18n';

/**
 * 게시판 글쓰기·글 수정(pen community-new.writing · contact-blocked). `id` 가 있으면 내 글을 고친다(분류는 그대로).
 * 「어떤 글인가요?」 분류 칩 → 제목 TextField → 내용(높이 140, `n / 2,000`) → 아래 고정 바: 연락처 안내 caption + 「올리기」.
 * 내용 아래 사진 줄(5장까지): 고르는 즉시 뒤에서 올리고, 올리는 중이면 「올리기」가 「사진 올리는 중…」으로 꺼진다. 실패한 사진은
 * 빨간 테두리 — 누르면 다시 올리고 x 로 뺀다. 고치는 글은 기존 사진을 보여 주고 빼거나 더할 수 있다.
 * 연락처가 든 글(422 community_contact_info)은 내용 칸을 1.5px danger 로 두고 바로 아래 한 줄, 그 밖의 실패는 버튼 바로 위 한 줄이다.
 */
export default function CommunityNewScreen() {
  const router = useRouter();
  const { confirm, alert, dialog } = useAppDialog();
  const images = useCommunityImages();
  const resetImages = images.reset;
  const params = useLocalSearchParams<{ id?: string; category?: string; title?: string; body?: string; from?: string; kind?: string; challengeId?: string; line?: string }>();
  const { id, category: initialCategory } = params;
  const editing = !!id;
  // 연습 완료 화면에서 이어 온 글(SOMA-1054)은 제목·내용이 미리 채워져 있다. 손대지 않고 나가면 묻지 않는다.
  const initialTitle = editing ? '' : (params.title ?? '');
  const initialBody = editing ? '' : (params.body ?? '');
  const origin = postOrigin(editing ? null : params.from, params.kind);
  // 대사별 이야기(SOMA-1308)에서 연 글은 그 챌린지에 묶여 올라간다. 고치는 글은 처음 묶음을 그대로 둔다.
  // 쓰는 동안 챌린지가 내려가면 묶음만 풀어, 다시 올리면 일반 글로 올라간다.
  const [lineGone, setLineGone] = useState(false);
  const challengeId = editing || lineGone ? undefined : params.challengeId || undefined;
  const scrollRef = useRef<ScrollViewInstance>(null);
  const [categories, setCategories] = useState<CommunityCategory[] | null>(null);
  const [categoriesFailed, setCategoriesFailed] = useState(false);
  // 글쓰기는 「자유」가 골라진 채로 연다(11/2 폰 QA). 고치는 글은 불러온 글의 분류로 바뀐다.
  const [category, setCategory] = useState<string | null>(initialCategory || (id ? null : 'free'));
  const [title, setTitle] = useState(initialTitle);
  const [body, setBody] = useState(initialBody);
  const [loadingPost, setLoadingPost] = useState(editing);
  const [submitting, setSubmitting] = useState(false);
  const [failure, setFailure] = useState<PostWriteFailure | null>(null);
  // 「물어보기」로 온 글(SOMA-1430)은 질문 예시를 띄우고 익명을 켠 채 시작한다 — 무엇을 물을지 비어 있어 아무도 올리지 않았다.
  const asking = !editing && origin.kind === 'question';
  const [anonymous, setAnonymous] = useState(asking);
  const [askPicked, setAskPicked] = useState<number | null>(null);
  // 상대역 모집으로 쓰기(SOMA-1309) — 「상대역 구하기」에서 이어 온 글은 켜진 채로 열린다. 자유 칸의 새 글에서만 켤 수 있다.
  // 대사에 묶인 글은 모집 글이 되지 않는다 — 모집 글에는 대사를 묶을 칸이 없어 묶음이 말없이 사라진다.
  const [recruit, setRecruit] = useState(!editing && origin.kind === 'partner');
  const [roles, setRoles] = useState('');
  const [timeSlots, setTimeSlots] = useState('');
  const [mode, setMode] = useState<PracticeMode | null>(null);
  const recruiting = recruit && !editing && !challengeId && category === 'free';

  // 일반 글의 제목은 선택이지만 모집 글은 서버가 제목을 꼭 받는다.
  const titleLabel = recruiting ? t('communityNew.recruitTitleLabel') : t('communityNew.titleLabel');

  const loadCategories = useCallback(async () => {
    setCategoriesFailed(false);
    try {
      const r = await api.communityCategories();
      setCategories(r.categories);
    } catch {
      setCategoriesFailed(true);
    }
  }, []);

  useEffect(() => {
    void loadCategories();
  }, [loadCategories]);

  const [postFailed, setPostFailed] = useState(false);
  const loadPost = useCallback(async () => {
    if (!id) return;
    setPostFailed(false);
    setLoadingPost(true);
    try {
      const post = await api.communityPost(id);
      setCategory(post.category_slug);
      setTitle(post.title ?? '');
      setBody(post.body);
      resetImages(draftsFromPost(post));
    } catch {
      setPostFailed(true);
    } finally {
      setLoadingPost(false);
    }
  }, [id, resetImages]);

  useEffect(() => {
    void loadPost();
  }, [loadPost]);

  const changeTitle = (v: string) => {
    setTitle(v);
    if (failure) setFailure(null);
  };
  const changeBody = (v: string) => {
    setBody(v);
    if (failure) setFailure(null);
  };

  const photos = imagesState(images.drafts);
  const ready =
    canSubmitPost({ category, title, body }) &&
    !loadingPost &&
    !postFailed &&
    photos === 'ready' &&
    (!recruiting || canSubmitRecruit({ title, roles, timeSlots, mode }));

  const addImages = async () => {
    const result = await pickCommunityImages(remainingSlots(images.drafts));
    if (result.kind === 'blocked') {
      const open = await confirm({
        title: t('communityNew.photoBlockedTitle'),
        message: t('communityNew.photoBlockedBody'),
        confirmLabel: t('communityNew.photoOpenSettings'),
      });
      if (open) void Linking.openSettings();
      return;
    }
    if (result.kind === 'denied') {
      await alert({ title: t('communityNew.photoDeniedTitle'), message: t('communityNew.photoDeniedBody') });
      return;
    }
    if (result.kind === 'picked') {
      images.add(result.uris);
      if (failure === 'too_many_images' || failure === 'invalid_image') setFailure(null);
    }
  };

  const submit = async () => {
    if (!ready || submitting || !category) return;
    setSubmitting(true);
    setFailure(null);
    try {
      if (editing && id) {
        await api.updateCommunityPost(id, { title: title.trim(), body: body.trim(), image_ids: imageIdsOf(images.drafts) });
        logEvent('community_post_update', { id });
        router.back();
      } else if (recruiting && mode) {
        const created = await api.createPartnerRecruitment({
          title: title.trim(),
          body: body.trim(),
          roles: roles.trim(),
          time_slots: timeSlots.trim(),
          practice_mode: mode,
        });
        logEvent('community_post_create', { category, images: 0, from: origin.from, kind: 'partner', recruit: true });
        router.replace({ pathname: '/community-post', params: { id: created.id } });
      } else {
        const imageIds = imageIdsOf(images.drafts);
        const created = await api.createCommunityPost({
          category_slug: category,
          title: title.trim(),
          body: body.trim(),
          image_ids: imageIds,
          ...(challengeId ? { challenge_id: challengeId } : {}),
          ...(anonymous ? { anonymous: true } : {}),
        });
        logEvent('community_post_create', {
          category,
          images: imageIds.length,
          from: origin.from,
          kind: origin.kind,
          ...(challengeId ? { line: true } : {}),
          ...(asking ? { example: askPicked !== null } : {}),
        });
        router.replace({ pathname: '/community-post', params: { id: created.id } });
      }
    } catch (e) {
      const reason = postWriteFailure(e);
      setFailure(reason);
      if (reason === 'line_gone') setLineGone(true);
      // 키보드가 올라와 있으면 내용 칸 아래 이유 한 줄이 버튼 뒤로 가려 빨간 칸만 보였다 — 그 줄이 보이게 내린다(11/2 폰 QA).
      if (reason === 'contact') setTimeout(() => scrollRef.current?.scrollToEnd({ animated: true }), 50);
    } finally {
      setSubmitting(false);
    }
  };

  const dirty =
    !editing &&
    (title.trim() !== initialTitle.trim() ||
      body.trim() !== initialBody.trim() ||
      images.drafts.length > 0 ||
      roles.trim() !== '' ||
      timeSlots.trim() !== '');
  const back = async () => {
    if (dirty) {
      const ok = await confirm({
        title: t('communityNew.discardTitle'),
        confirmLabel: t('communityNew.discardConfirm'),
        destructive: true,
      });
      if (!ok) return;
    }
    router.back();
  };

  // 안드로이드 뒤로 키도 위 뒤로 버튼과 같이 쓰던 글을 버릴지 묻는다 — 전에는 묻지 않고 입력이 사라졌다(11/2 폰 QA).
  const backRef = useRef(back);
  backRef.current = back;
  useEffect(() => {
    if (!dirty) return undefined;
    const sub = BackHandler.addEventListener('hardwareBackPress', () => {
      void backRef.current();
      return true;
    });
    return () => sub.remove();
  }, [dirty]);

  return (
    <SafeAreaView style={styles.safe} edges={['top', 'bottom']}>
      <NavHeader
        title={editing ? t('communityNew.editTitle') : t('communityNew.title')}
        left={<NavBackButton onPress={() => void back()} />}
      />
      <KeyboardLift aboveSafeBottom>
        <ScrollView ref={scrollRef} style={styles.scroll} contentContainerStyle={styles.body} keyboardShouldPersistTaps="handled">
          {postFailed ? <InlineError message={t('communityNew.loadFail')} onRetry={() => void loadPost()} /> : null}
          {categoriesFailed ? (
            <InlineError message={t('communityNew.categoryFail')} onRetry={() => void loadCategories()} />
          ) : categories === null ? (
            <SkeletonGroup style={styles.chips}>
              {[56, 56, 56].map((w, i) => (
                <SkeletonBlock key={i} width={w} height={40} radius={radius.full} />
              ))}
            </SkeletonGroup>
          ) : (
            <View style={styles.chips}>
              {categories.map((c) => (
                <Chip
                  key={c.slug}
                  label={categoryLabel(c.slug, c.name)}
                  role="radio"
                  selected={category === c.slug}
                  // 글을 고칠 때는 분류를 바꾸지 않는다(서버 수정은 제목·내용만 받는다).
                  disabled={editing && category !== c.slug}
                  phLabel={`community_new_category_${c.slug}`}
                  onPress={() => {
                    if (editing) return;
                    setCategory(c.slug);
                    // 모집은 자유 칸에서만 쓴다. 켜 둔 채 옮기면 다른 칸에서 고른 사진·익명이 자유로 돌아왔을 때 모집 요청에서 빠진다.
                    if (c.slug !== 'free') setRecruit(false);
                  }}
                />
              ))}
            </View>
          )}

          {challengeId && params.line ? (
            <Text style={styles.linked} numberOfLines={2}>
              {t('communityLine.linkedLabel')} · “{params.line}”
            </Text>
          ) : null}

          {!editing && !challengeId && category === 'free' ? (
            <Chip
              label={t('communityNew.recruitToggle')}
              role="checkbox"
              selected={recruit}
              // 모집 글에는 사진을 붙이지 않는다 — 사진을 이미 골랐으면 켜지 못한다.
              disabled={!recruit && images.drafts.length > 0}
              phLabel="community_new_recruit_toggle"
              style={styles.recruitChip}
              onPress={() => setRecruit((v) => !v)}
            />
          ) : null}

          <Text style={[styles.label, styles.gapTop]}>{titleLabel}</Text>
          <TextField
            value={title}
            onChangeText={changeTitle}
            placeholder={recruiting ? t('communityNew.recruitTitlePh') : t('communityNew.titlePh')}
            accessibilityLabel={titleLabel}
            maxLength={TITLE_MAX}
            returnKeyType="next"
          />

          <Text style={[styles.label, styles.gapTop]}>{t('communityNew.bodyLabel')}</Text>
          {asking ? (
            <View style={styles.chips}>
              {ASK_EXAMPLE_KEYS.map((key, i) => (
                <Chip
                  key={key}
                  label={t(key)}
                  role="radio"
                  selected={askPicked === i}
                  phLabel={`community_new_ask_example_${i}`}
                  onPress={() => {
                    setAskPicked(i);
                    // 직접 쓴 글은 지우지 않는다 — 손대지 않은 본문만 예시를 바꿔 끼우고, 쓴 글이 있으면 아래에 덧붙인다.
                    setBody((cur) => applyAskExample(cur, initialBody, t(key), ASK_EXAMPLE_KEYS.map((k) => t(k))));
                    logEvent('community_ask_example', { index: i, from: origin.from });
                    if (failure) setFailure(null);
                  }}
                />
              ))}
            </View>
          ) : null}
          <TextField
            value={body}
            onChangeText={changeBody}
            placeholder={t('communityNew.bodyPh')}
            accessibilityLabel={t('communityNew.bodyLabel')}
            multiline
            textAlignVertical="top"
            maxLength={BODY_MAX}
            error={failure === 'contact' ? t('communityNew.contactError') : null}
            style={styles.bodyInput}
          />
          <Text style={[styles.counter, charCount(body) > BODY_MAX && styles.counterOver]}>{bodyCounter(body)}</Text>
          {recruiting ? (
            <PartnerRecruitFields
              roles={roles}
              timeSlots={timeSlots}
              mode={mode}
              contactError={failure === 'contact'}
              onRoles={(v) => {
                setRoles(v);
                if (failure) setFailure(null);
              }}
              onTimeSlots={(v) => {
                setTimeSlots(v);
                if (failure) setFailure(null);
              }}
              onMode={setMode}
            />
          ) : (
            <CommunityImageRow
              drafts={images.drafts}
              onAdd={() => void addImages()}
              onRemove={(key) => {
                images.remove(key);
                if (failure === 'too_many_images' || failure === 'invalid_image') setFailure(null);
              }}
              onRetry={images.retry}
            />
          )}
          {photos === 'failed' ? <InlineErrorLine message={t('communityNew.imageFailedLine')} /> : null}
        </ScrollView>
        <CtaBar safeBottom={false}>
          {/* 익명 여부는 올릴 때만 고른다. 서버 수정은 익명 여부를 바꾸지 않는다. 모집 글은 메시지로 연락을 받아 실명만 쓴다. */}
          {editing || recruiting ? null : (
            <AnonymousToggle checked={anonymous} onChange={setAnonymous} preview={postAnonymousPreview(anonymous)} phLabel="community_new_anonymous" />
          )}
          {failure && failure !== 'contact' ? <InlineErrorLine message={submitFailMessage(failure)} /> : null}
          {origin.kind === 'partner' ? <Text style={styles.hint}>{t('communityNew.partnerHint')}</Text> : null}
          <Text style={styles.hint}>{t('communityNew.contactHint')}</Text>
          <PrimaryButton
            label={photos === 'uploading' ? t('communityNew.imagesUploading') : editing ? t('communityNew.save') : t('communityNew.submit')}
            loading={submitting}
            loadingLabel={editing ? t('loadingText.saving') : t('loadingText.uploading')}
            disabled={!ready}
            phLabel={editing ? 'community_edit_submit' : 'community_new_submit'}
            onPress={() => void submit()}
          />
        </CtaBar>
      </KeyboardLift>
      {dialog}
    </SafeAreaView>
  );
}

function submitFailMessage(failure: Exclude<PostWriteFailure, 'contact'>): string {
  switch (failure) {
    case 'too_many_images':
      return t('communityNew.tooManyImages');
    case 'invalid_image':
      return t('communityNew.invalidImage');
    case 'member_only':
      return t('community.memberOnly');
    case 'line_gone':
      return t('communityNew.lineGone');
    default:
      return t('communityNew.submitFail');
  }
}

const styles = StyleSheet.create({
  safe: { flex: 1, backgroundColor: palette.bg },
  scroll: { flex: 1 },
  body: { paddingHorizontal: space.gutter, paddingTop: space[3], paddingBottom: space[6], gap: space[2] },
  label: { ...type.body2Bold, color: palette.text },
  gapTop: { marginTop: space[1] },
  chips: { flexDirection: 'row', flexWrap: 'wrap', gap: space[2] },
  recruitChip: { alignSelf: 'flex-start' },
  bodyInput: { height: 140, paddingTop: space[3], paddingBottom: space[3] },
  counter: { ...type.caption, color: palette.textMeta, textAlign: 'right' },
  counterOver: { color: palette.danger },
  linked: { ...type.body2, color: palette.textSub },
  hint: { ...type.caption, color: palette.textMeta, textAlign: 'center' },
});
