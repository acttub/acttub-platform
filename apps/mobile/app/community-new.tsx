import { useLocalSearchParams, useRouter } from 'expo-router';
import { useRef, useState, type ComponentProps } from 'react';
import { Linking, ScrollView, StyleSheet, Text, View, type ScrollViewInstance } from 'react-native';

import { useAppDialog } from '@/components/app-dialog';
import { AnonymousToggle } from '@/components/community/anonymous-toggle';
import { CommunityImageRow } from '@/components/community/community-image-row';
import { KeyboardLift } from '@/components/keyboard-lift';
import { PrimaryButton } from '@/components/ui/buttons';
import { Chip } from '@/components/ui/chip';
import { CtaBar } from '@/components/ui/cta-bar';
import { InlineError, InlineErrorLine } from '@/components/ui/inline-error';
import { Screen } from '@/components/ui/screen';
import { SkeletonBlock, SkeletonGroup } from '@/components/ui/skeleton';
import { TextField } from '@/components/ui/text-field';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { useCommunityImages } from '@/hooks/use-community-images';
import { useDiscardGuard } from '@/hooks/use-discard-guard';
import { useLoad } from '@/hooks/use-load';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { createOnceSender } from '@/lib/api-request';
import {
  BODY_MAX,
  PRACTICE_MODES,
  RECRUIT_FIELD_MAX,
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
  practiceModeLabel,
  remainingSlots,
  type DraftImage,
  type PostWriteFailure,
  type PracticeMode,
} from '@/lib/community';
import { pickCommunityImages } from '@/lib/community-image-picker';
import { postOrigin } from '@/lib/community-prompt';
import { translate as t } from '@/lib/i18n';
import { runTask } from '@/lib/run-task';

type Form = { title: string; body: string; roles: string; timeSlots: string };

/** 나갈 때 견줄 내용. 앞뒤 공백만 다른 것은 같은 내용이다. */
const contentsOf = ({ title, body, roles, timeSlots }: Form, photos: DraftImage[]) =>
  JSON.stringify([...[title, body, roles, timeSlots].map((text) => text.trim()), ...photos.map((d) => d.key)]);

/** 버튼 위에 알리는 실패. 연락처(contact)는 내용 칸 아래에 알린다. */
const SUBMIT_FAIL = {
  too_many_images: 'communityNew.tooManyImages',
  invalid_image: 'communityNew.invalidImage',
  member_only: 'community.memberOnly',
  line_gone: 'communityNew.lineGone',
  other: 'communityNew.submitFail',
} as const;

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
  const params = useLocalSearchParams<{ id?: string; category?: string; title?: string; body?: string; from?: string; kind?: string; challengeId?: string; line?: string }>();
  const { id } = params;
  const editing = !!id;
  const origin = postOrigin(editing ? null : params.from, params.kind);
  // 대사별 이야기(SOMA-1308)에서 연 글은 그 챌린지에 묶여 올라간다. 고치는 글은 처음 묶음을 그대로 둔다.
  // 쓰는 동안 챌린지가 내려가면 묶음만 풀어, 다시 올리면 일반 글로 올라간다.
  const [lineGone, setLineGone] = useState(false);
  const challengeId = editing || lineGone ? undefined : params.challengeId || undefined;
  const scrollRef = useRef<ScrollViewInstance>(null);
  // 글쓰기는 「자유」가 골라진 채로 연다(11/2 폰 QA). 고치는 글은 불러온 글의 분류로 바뀐다.
  const [category, setCategory] = useState<string | null>(params.category || (id ? null : 'free'));
  // 연습 완료 화면에서 이어 온 글(SOMA-1054)은 제목·내용이 미리 채워져 있다. 손대지 않고 나가면 묻지 않는다.
  const [form, setForm] = useState<Form>({ title: (!editing && params.title) || '', body: (!editing && params.body) || '', roles: '', timeSlots: '' });
  const { title, body, roles, timeSlots } = form;
  const [saved, setSaved] = useState(() => contentsOf(form, []));
  const [submitting, setSubmitting] = useState(false);
  const [failure, setFailure] = useState<PostWriteFailure | null>(null);
  const [anonymous, setAnonymous] = useState(false);
  // 상대역 모집으로 쓰기(SOMA-1309) — 「상대역 구하기」에서 이어 온 글은 켜진 채로 열린다. 자유 칸의 새 글에서만 켤 수 있다.
  // 대사에 묶인 글은 모집 글이 되지 않는다 — 모집 글에는 대사를 묶을 칸이 없어 묶음이 말없이 사라진다.
  const [recruit, setRecruit] = useState(!editing && origin.kind === 'partner');
  const [mode, setMode] = useState<PracticeMode | null>(null);
  const canRecruit = !editing && !challengeId && category === 'free';
  const recruiting = recruit && canRecruit;
  const [sendOnce] = useState(createOnceSender);

  const { data: categories, ...categoryLoad } = useLoad('categories', async () => (await api.communityCategories()).categories);
  const { data: post, ...postLoad } = useLoad(id, async (postId) => {
    const loaded = await api.communityPost(postId);
    const next = { ...form, title: loaded.title ?? '', body: loaded.body };
    const photos = draftsFromPost(loaded);
    setCategory(loaded.category_slug);
    setForm(next);
    images.reset(photos);
    setSaved(contentsOf(next, photos));
    return loaded;
  });

  const edit = (field: keyof Form) => (text: string) => {
    setForm((now) => ({ ...now, [field]: text }));
    setFailure(null);
  };
  /** 사진을 더하거나 빼면 사진 때문에 난 실패를 지운다. */
  const clearPhotoFailure = () => setFailure((now) => (now === 'too_many_images' || now === 'invalid_image' ? null : now));

  const photos = imagesState(images.drafts);
  const ready =
    canSubmitPost({ category, title, body }) &&
    (!editing || !!post) &&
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
    } else if (result.kind === 'denied') {
      await alert({ title: t('communityNew.photoDeniedTitle'), message: t('communityNew.photoDeniedBody') });
    } else if (result.kind === 'picked') {
      images.add(result.uris);
      clearPhotoFailure();
    }
  };

  const release = useDiscardGuard(contentsOf(form, images.drafts) !== saved, () =>
    confirm({ title: t('communityNew.discardTitle'), confirmLabel: t('communityNew.discardConfirm'), destructive: true }),
  );

  const submit = async () => {
    if (!ready || submitting || !category) return;
    setSubmitting(true);
    setFailure(null);
    const words = { title: title.trim(), body: body.trim() };
    const imageIds = imageIdsOf(images.drafts);
    const { from, kind } = origin;
    await runTask(
      async () => {
        if (id) {
          await api.updateCommunityPost(id, { ...words, image_ids: imageIds });
          logEvent('community_post_update', { id });
          release();
          return router.back();
        }
        let created;
        if (recruiting && mode) {
          created = await sendOnce({ ...words, roles: roles.trim(), time_slots: timeSlots.trim(), practice_mode: mode }, api.createPartnerRecruitment);
          logEvent('community_post_create', { category, images: 0, from, kind: 'partner', recruit: true });
        } else {
          const options = { ...(challengeId && { challenge_id: challengeId }), ...(anonymous && { anonymous }) };
          created = await sendOnce({ category_slug: category, ...words, image_ids: imageIds, ...options }, api.createCommunityPost);
          logEvent('community_post_create', { category, images: imageIds.length, from, kind, ...(challengeId ? { line: true } : {}) });
        }
        release();
        router.replace({ pathname: '/community-post', params: { id: created.id } });
      },
      (e) => {
        const reason = postWriteFailure(e);
        setFailure(reason);
        if (reason === 'line_gone') setLineGone(true);
        // 키보드가 올라와 있으면 내용 칸 아래 이유 한 줄이 버튼 뒤로 가려 빨간 칸만 보였다 — 그 줄이 보이게 내린다(11/2 폰 QA).
        if (reason === 'contact') setTimeout(() => scrollRef.current?.scrollToEnd({ animated: true }), 50);
      },
    );
    setSubmitting(false);
  };

  const contactError = failure === 'contact' ? t('communityNew.contactError') : null;
  const field = (name: keyof Form, label: string, props: ComponentProps<typeof TextField>, first = false) => (
    <>
      <Text style={[styles.label, !first && styles.gapTop]}>{label}</Text>
      <TextField value={form[name]} onChangeText={edit(name)} accessibilityLabel={label} {...props} />
    </>
  );

  return (
    <Screen title={t(editing ? 'communityNew.editTitle' : 'communityNew.title')}>
      <KeyboardLift aboveSafeBottom>
        <ScrollView ref={scrollRef} style={styles.scroll} contentContainerStyle={styles.body} keyboardShouldPersistTaps="handled">
          {postLoad.error ? <InlineError message={t('communityNew.loadFail')} onRetry={() => void postLoad.reload()} /> : null}
          {categoryLoad.error ? (
            <InlineError message={t('communityNew.categoryFail')} onRetry={() => void categoryLoad.reload()} />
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

          {canRecruit ? (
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

          {field('title', t(recruiting ? 'communityNew.recruitTitleLabel' : 'communityNew.titleLabel'), {
            placeholder: t(recruiting ? 'communityNew.recruitTitlePh' : 'communityNew.titlePh'),
            maxLength: TITLE_MAX,
            returnKeyType: 'next',
          })}
          {field('body', t('communityNew.bodyLabel'), {
            placeholder: t('communityNew.bodyPh'),
            multiline: true,
            textAlignVertical: 'top',
            maxLength: BODY_MAX,
            error: contactError,
            style: styles.bodyInput,
          })}
          <Text style={[styles.counter, charCount(body) > BODY_MAX && styles.counterOver]}>{bodyCounter(body)}</Text>
          {recruiting ? (
            // 연습 파트너 모집(SOMA-1309) — 문의한 사람에게는 공개 이름과 프로필 사진이 보이고, 연락은 앱 안 메시지로 온다.
            <View style={styles.recruit}>
              {field(
                'roles',
                t('communityNew.recruitRolesLabel'),
                { placeholder: t('communityNew.recruitRolesPh'), maxLength: RECRUIT_FIELD_MAX, error: contactError },
                true,
              )}
              {field('timeSlots', t('communityNew.recruitTimeLabel'), {
                placeholder: t('communityNew.recruitTimePh'),
                maxLength: RECRUIT_FIELD_MAX,
              })}
              <Text style={[styles.label, styles.gapTop]}>{t('communityNew.recruitModeLabel')}</Text>
              <View style={styles.chips}>
                {PRACTICE_MODES.map((value) => (
                  <Chip
                    key={value}
                    label={practiceModeLabel(value)}
                    role="radio"
                    selected={mode === value}
                    phLabel={`community_recruit_mode_${value}`}
                    onPress={() => setMode(value)}
                  />
                ))}
              </View>
              <Text style={styles.notice}>{t('communityNew.recruitProfileNotice')}</Text>
            </View>
          ) : (
            <CommunityImageRow
              drafts={images.drafts}
              onAdd={() => void addImages()}
              onRemove={(key) => {
                images.remove(key);
                clearPhotoFailure();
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
          {failure && failure !== 'contact' ? <InlineErrorLine message={t(SUBMIT_FAIL[failure])} /> : null}
          {origin.kind === 'partner' ? <Text style={styles.hint}>{t('communityNew.partnerHint')}</Text> : null}
          <Text style={styles.hint}>{t('communityNew.contactHint')}</Text>
          <PrimaryButton
            label={t(photos === 'uploading' ? 'communityNew.imagesUploading' : editing ? 'communityNew.save' : 'communityNew.submit')}
            loading={submitting}
            loadingLabel={t(editing ? 'loadingText.saving' : 'loadingText.uploading')}
            disabled={!ready}
            phLabel={editing ? 'community_edit_submit' : 'community_new_submit'}
            onPress={() => void submit()}
          />
        </CtaBar>
      </KeyboardLift>
      {dialog}
    </Screen>
  );
}

const styles = StyleSheet.create({
  scroll: { flex: 1 },
  body: { paddingHorizontal: space.gutter, paddingTop: space[3], paddingBottom: space[6], gap: space[2] },
  label: { ...type.body2Bold, color: palette.text },
  gapTop: { marginTop: space[1] },
  chips: { flexDirection: 'row', flexWrap: 'wrap', gap: space[2] },
  recruitChip: { alignSelf: 'flex-start' },
  recruit: { gap: space[2] },
  notice: { ...type.caption, color: palette.textMeta },
  bodyInput: { height: 140, paddingVertical: space[3] },
  counter: { ...type.caption, color: palette.textMeta, textAlign: 'right' },
  counterOver: { color: palette.danger },
  linked: { ...type.body2, color: palette.textSub },
  hint: { ...type.caption, color: palette.textMeta, textAlign: 'center' },
});
