import Feather from '@expo/vector-icons/Feather';
import { Image } from 'expo-image';
import { Stack, useRouter } from 'expo-router';
import { useState } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View, type GestureResponderEvent } from 'react-native';

import { useAppDialog } from '@/components/app-dialog';
import { pt } from '@/components/ui/anchored-menu';
import { Screen } from '@/components/ui/screen';
import { DefaultAvatar } from '@/components/ui/default-avatar';
import { InlineErrorLine } from '@/components/ui/inline-error';
import { StatusScreen } from '@/components/ui/status-screen';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { useAuth } from '@/lib/auth';
import { LoadingText } from '@/components/ui/loading-text';
import { translate as t, translateList } from '@/lib/i18n';
import { DIRECTION_VALUES, EXPERIENCE_VALUES, GOAL_VALUES } from '@/lib/profile-form';
import { DIRECTION_LABEL_KEYS, GENDER_LABEL_KEYS, PROFILE_FIELDS } from '@/lib/profile-labels';
import { pickAndUploadProfilePhoto, removeProfilePhoto } from '@/lib/profile-photo-upload';
import { SkeletonRows } from '@/components/ui/skeleton';
import { signedImage } from '@/lib/signed-image';

/**
 * S6 프로필 편집(pen mGCmI, SOMA-748) — 인스타그램식. 사진 수정 + 항목 줄(이름 · 값), 줄을 누르면 그 항목만 고치는 화면
 * (profile-edit-item)으로 간다. 설정과 프로필 탭의 「편집」이 연다. 가입 게이트 라우트(/profile-name)와 달리 부트스트랩
 * 게이트가 건드리지 않아, 게이트를 지난 회원도 프로필을 고칠 수 있다.
 *
 * 사진 자리는 고정이고 「사진 편집」 하나만 둔다. 사진이 있으면 Menu(사진 바꾸기 · 사진 지우기)를 띄우고, 없으면 바로
 * 고른다. 사진은 고르는 즉시 올린다(긴 변 2048px JPEG 로 줄여서). pen 의 「연습 방식」「이루고 싶은 것」은 서버 필드가 없어
 * 그리지 않고, 출생연도 대신 서버가 받는 생년월일을 보인다. pen 에 없는 「추구하는 방향」(서버 필수)과 포트폴리오
 * 편집 입구는 맨 아래에 남긴다.
 */
export default function ProfileEditScreen() {
  const router = useRouter();
  const { user, profile, reloadProfile, setMe } = useAuth();
  // 'pick' 은 사진 고르기 창이 열린 동안이다 — 고르기 전에는 「올리는 중」을 보이지 않는다.
  const [photoBusy, setPhotoBusy] = useState<'pick' | 'upload' | null>(null);
  const [photoError, setPhotoError] = useState<string | null>(null);
  const { sheet, dialog } = useAppDialog();
  const me = profile.me;
  const p = me?.profile ?? null;

  const changePhoto = async (action: 'pick' | 'remove') => {
    setPhotoBusy(action === 'pick' ? 'pick' : 'upload');
    setPhotoError(null);
    const change = action === 'pick' ? () => pickAndUploadProfilePhoto(() => setPhotoBusy('upload')) : removeProfilePhoto;
    try {
      const next = await change();
      if (next) setMe(next);
    } catch (cause) {
      setPhotoError(cause instanceof Error ? cause.message : t('profileName.photoFail'));
    }
    setPhotoBusy(null);
  };

  const header = <Stack.Screen options={{ title: t('profileName.editTitle') }} />;
  if (!me) {
    return (
      <Screen header={header} edges={['bottom']}>
        {profile.status === 'error' ? (
          <StatusScreen
            title={t('profileName.loadFail')}
            body={t('profileName.loadFailBody')}
            primary={{ label: t('common.retry'), onPress: () => void reloadProfile() }}
          />
        ) : (
          <SkeletonRows count={5} avatar={false} card={false} />
        )}
      </Screen>
    );
  }

  const goals = translateList('profileName.goalOptions');
  const careers = translateList('profileName.careerOptions');
  const values = {
    name: p?.name ?? '',
    bio: p?.bio?.trim() ?? '',
    birth: p?.birth_date ?? '',
    gender: p?.gender ? t(GENDER_LABEL_KEYS[p.gender]) : '',
    goal: p?.goal ? (goals[GOAL_VALUES.indexOf(p.goal)] ?? '') : '',
    career: p?.experience ? (careers[EXPERIENCE_VALUES.indexOf(p.experience)] ?? '') : '',
    directions: DIRECTION_VALUES.filter((d) => p?.directions.includes(d))
      .map((d) => t(DIRECTION_LABEL_KEYS[d]))
      .join(', '),
  };
  const photoUri = p?.photo_url ?? null;

  const editPhoto = (e?: GestureResponderEvent) => {
    if (!photoUri) {
      void changePhoto('pick');
      return;
    }
    void sheet({
      anchor: pt(e),
      title: t('profileName.photoLabel'),
      actions: [
        { label: t('profileName.photoMenuChange'), icon: 'image', onPress: () => void changePhoto('pick') },
        { label: t('profileName.photoRemove'), icon: 'trash-2', destructive: true, onPress: () => void changePhoto('remove') },
      ],
    });
  };

  return (
    <Screen header={header} edges={['bottom']}>
      <ScrollView contentContainerStyle={styles.body}>
        <View style={styles.summary}>
          <View style={styles.summaryTop}>
            <Pressable style={styles.photoBox} onPress={editPhoto} disabled={photoBusy !== null} accessibilityRole="button" accessibilityLabel={t('profileName.editPhoto')}>
              <View style={styles.photo}>
                {photoBusy === 'upload' ? (
                  <LoadingText label={t('loadingText.uploading')} style={styles.photoBusy} />
                ) : photoUri ? (
                  <Image source={signedImage(photoUri)} style={styles.photoImg} contentFit="cover" />
                ) : (
                  <DefaultAvatar size={72} seed={user?.id} />
                )}
              </View>
              <Text style={styles.photoLink}>{t('profileName.editPhoto')}</Text>
            </Pressable>
            <View style={styles.summaryText}>
              <Text style={styles.summaryName} numberOfLines={1}>{values.name}</Text>
              <Text style={[styles.summaryBio, !values.bio && styles.summaryBioEmpty]} numberOfLines={2}>{values.bio || t('profileName.editBioEmpty')}</Text>
              <View style={styles.chipRow}>
                {values.birth ? chip('gift', values.birth.replace(/-/g, '.')) : null}
                {p?.gender ? chip('user', values.gender) : null}
              </View>
            </View>
          </View>
          {photoError && <InlineErrorLine message={photoError} />}
        </View>

        {PROFILE_FIELDS.map(({ field, title }, i) => {
          const label = t(title);
          const value = values[field];
          return (
            <Pressable
              ph-label={`profile_edit_${field}`}
              key={field}
              style={({ pressed }) => [styles.row, i > 0 && styles.divider, pressed && styles.pressed]}
              onPress={() => router.push({ pathname: '/profile-edit-item', params: { field } })}
              accessibilityRole="button"
              accessibilityLabel={`${label} ${value}`}>
              <Text style={styles.rowLabel}>{label}</Text>
              <Text style={[styles.rowValue, field === 'bio' && !value && styles.rowEmpty]} numberOfLines={1}>
                {value || (field === 'bio' ? t('profileName.editBioRowEmpty') : '')}
              </Text>
              <Feather name="chevron-right" size={18} color={palette.iconFaint} />
            </Pressable>
          );
        })}
        {/* 포트폴리오(account.portfolio) — 가입 때 받는 여섯 항목과 다른 기능. 들어갈 길이 여기뿐이다. */}
        <Pressable
          style={({ pressed }) => [styles.row, styles.divider, pressed && styles.pressed]}
          onPress={() => router.push('/portfolio-edit')}
          accessibilityRole="button">
          <Text style={styles.rowLabel}>{t('profileName.rowPortfolio')}</Text>
          <Text style={[styles.rowValue, styles.rowEmpty]}>{t('profileName.editPortfolioRowEmpty')}</Text>
          <Feather name="chevron-right" size={18} color={palette.iconFaint} />
        </Pressable>
      </ScrollView>
      {dialog}
    </Screen>
  );
}

function chip(icon: 'gift' | 'user', value: string) {
  return (
    <View style={styles.chip}>
      <Feather name={icon} size={12} color={palette.iconFaint} />
      <Text style={styles.chipText}>{value}</Text>
    </View>
  );
}

const styles = StyleSheet.create({
  body: { paddingHorizontal: space.gutter, paddingTop: space[4], paddingBottom: space[8] },
  summary: { gap: space[3], padding: space[4], marginBottom: space[2], borderRadius: radius.lg, backgroundColor: palette.bgSubtle },
  summaryTop: { flexDirection: 'row', alignItems: 'flex-start', gap: space[4] },
  summaryText: { flex: 1, gap: space[1.5] },
  summaryName: { ...type.headline, color: palette.text },
  summaryBio: { ...type.body2, color: palette.textSub },
  summaryBioEmpty: { color: palette.textMeta },
  chipRow: { flexDirection: 'row', flexWrap: 'wrap', gap: space[1.5] },
  chip: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[1],
    borderRadius: radius.full,
    borderWidth: 1,
    borderColor: palette.border,
    backgroundColor: palette.bg,
    paddingHorizontal: space[2],
    paddingVertical: space[1],
  },
  chipText: { ...type.micro, color: palette.textSub },
  photoBox: { alignItems: 'center', gap: space[2] },
  photo: {
    width: 72,
    height: 72,
    borderRadius: radius.full,
    backgroundColor: palette.bgSoft,
    alignItems: 'center',
    justifyContent: 'center',
    overflow: 'hidden',
  },
  photoBusy: { ...type.micro, color: palette.textMeta },
  photoImg: { width: '100%', height: '100%' },
  photoLink: { ...type.micro, fontWeight: '700', color: palette.blueDeep },
  row: {
    minHeight: 53,
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[2],
  },
  divider: { borderTopWidth: 1, borderTopColor: palette.border },
  pressed: { opacity: 0.6 },
  rowLabel: { ...type.body2, color: palette.textSub },
  rowEmpty: { ...type.body1, color: palette.textMeta },
  rowValue: { flex: 1, ...type.body1Bold, color: palette.text, textAlign: 'right' },
});
