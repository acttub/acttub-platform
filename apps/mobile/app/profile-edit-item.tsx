import { Stack, useLocalSearchParams, useRouter } from 'expo-router';
import { useState, type ComponentProps } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';

import { InlineErrorLine } from '@/components/ui/inline-error';
import { Screen } from '@/components/ui/screen';
import { TextField } from '@/components/ui/text-field';
import { palette } from '@/constants/palette';
import { space, type } from '@/constants/tokens';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { useAuth } from '@/lib/auth';
import { LoadingText } from '@/components/ui/loading-text';
import { SelectCard } from '@/components/ui/select-card';
import { translate as t } from '@/lib/i18n';
import {
  BIO_MAX_LENGTH,
  buildProfilePayload,
  checkBirthDate,
  formatBirthDateInput,
  initialProfileForm,
  isBioValid,
  nameProblem,
  profileEventFields,
  profileSaveFailure,
  type ProfileFormState,
} from '@/lib/profile-form';
import { PROFILE_FIELDS, profileChoices } from '@/lib/profile-labels';

/**
 * 프로필 편집 · 항목(pen S5Lz2M, SOMA-748) — 프로필 편집에서 누른 항목 하나만 고치는 화면. 닉네임·소개·생년월일은
 * 글 입력, 나머지는 고르기. 오른쪽 위 「완료」로 저장하고 돌아간다.
 *
 * 서버(PUT /v2/me/profile)는 여섯 항목과 소개를 한 번에 받는다(부분 저장 없음). 그래서 저장 직전에 서버 값을 다시 읽고 고친
 * 항목만 바꿔 통째로 보낸다. 폰이 기억하던 값으로 보내면 다른 기기에서 고친 항목이 옛 값으로 돌아간다.
 */
export default function ProfileEditItemScreen() {
  const router = useRouter();
  const params = useLocalSearchParams<{ field?: string }>();
  const { field, title, key } = PROFILE_FIELDS.find((item) => item.field === params.field) ?? PROFILE_FIELDS[0];
  const { profile, saveProfile } = useAuth();
  const me = profile.me;
  const [form, setForm] = useState<ProfileFormState>(() => initialProfileForm(me?.profile ?? null, null));
  const [bio, setBio] = useState(me?.profile?.bio ?? '');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const update = (patch: Partial<ProfileFormState>) => setForm((prev) => ({ ...prev, ...patch }));

  const nameError = nameProblem(form.name);
  const birthCheck = checkBirthDate(form.birthDate, new Date());
  const valid =
    (field !== 'name' || !nameError) &&
    (field !== 'bio' || isBioValid(bio)) &&
    (field !== 'birth' || birthCheck.kind === 'ok') &&
    (field !== 'directions' || form.directions.length > 0);

  const save = async () => {
    if (!valid || busy) return;
    setBusy(true);
    setError(null);
    const submit = async () => {
      const latest = (await api.me()).profile ?? null;
      await saveProfile(
        buildProfilePayload({ ...initialProfileForm(latest, null), ...(key ? { [key]: form[key] } : {}) }, new Date(), {
          bio: field === 'bio' ? bio : (latest?.bio ?? ''),
        }),
      );
      logEvent('profile_edit', profileEventFields(form));
      router.back();
    };
    try {
      await submit();
    } catch (cause) {
      const failure = profileSaveFailure(cause);
      if (failure.kind === 'under_14') setError(t('profileName.under14'));
      else if (failure.kind === 'client_bug') setError(t('profileName.appBug'));
      else setError(cause instanceof Error ? cause.message : t('profileName.fail'));
    }
    setBusy(false);
  };

  const headerRight = () =>
    busy ? (
      <LoadingText label={t('loadingText.saving')} style={styles.saving} />
    ) : (
      <Pressable onPress={() => void save()} disabled={!valid} hitSlop={10} accessibilityRole="button">
        <Text style={[styles.done, !valid && styles.doneOff]}>{t('profileName.done')}</Text>
      </Pressable>
    );

  const input = (props: ComponentProps<typeof TextField>, note?: string) => (
    <>
      <TextField {...props} autoFocus accessibilityLabel={t(title)} />
      {!props.error && note ? <Text style={styles.fieldHint}>{note}</Text> : null}
    </>
  );

  let hint = t('profileName.hintWrite');
  let body;
  switch (field) {
    case 'name':
      body = input({
        value: form.name,
        onChangeText: (name) => update({ name }),
        placeholder: t('profileName.placeholder'),
        error: nameError === 'name_too_long' ? t('profileName.nameTooLong') : null,
      }, t('profileName.nameHint'));
      break;
    case 'bio':
      body = input({
        style: styles.multiline,
        value: bio,
        onChangeText: setBio,
        placeholder: t('profileName.bioPlaceholder'),
        multiline: true,
        error: valid ? null : t('profileName.bioTooLong'),
      }, t('profileName.bioCount', { count: [...bio.trim()].length, max: BIO_MAX_LENGTH }));
      break;
    case 'birth':
      body = input({
        value: form.birthDate,
        onChangeText: (text) => update({ birthDate: formatBirthDateInput(text) }),
        placeholder: t('profileName.birthPlaceholder'),
        keyboardType: 'number-pad',
        maxLength: 10,
        error: birthCheck.kind === 'invalid' ? t('profileName.birthInvalid')
          : birthCheck.kind === 'under_minimum' ? t('profileName.under14') : null,
      });
      break;
    default:
      hint = field === 'directions' ? t('profileName.hintPickMany') : t('profileName.hintPickOne');
      body = profileChoices(field, form).map(({ key, label, selected, patch }) => (
        <SelectCard
          key={key}
          title={label}
          selected={selected}
          onPress={() => update(patch)}
          role={field === 'directions' ? 'checkbox' : 'radio'}
        />
      ));
  }

  return (
    <Screen edges={['bottom']} header={<Stack.Screen options={{ title: t(title), headerRight }} />}>
      <ScrollView contentContainerStyle={styles.body} keyboardShouldPersistTaps="handled">
        <Text style={styles.hint}>{hint}</Text>
        <View style={styles.field}>{body}</View>
        {error && <InlineErrorLine message={error} />}
      </ScrollView>
    </Screen>
  );
}

const styles = StyleSheet.create({
  body: { paddingHorizontal: space.gutter, paddingTop: space[2], paddingBottom: space[8], gap: space[3] },
  hint: { ...type.caption, color: palette.textMeta },
  field: { gap: space[2] },
  done: { ...type.body2Bold, color: palette.blueDeep },
  doneOff: { color: palette.textDisabled },
  saving: { ...type.body2Bold, color: palette.textMeta },
  multiline: { minHeight: 96, paddingTop: space[3], textAlignVertical: 'top' },
  fieldHint: { ...type.caption, color: palette.textMeta },
});
