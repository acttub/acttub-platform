import { translate as t, translateList } from './i18n.ts';
import {
  DIRECTION_VALUES, EXPERIENCE_VALUES, GOAL_VALUES,
  type Direction, type Gender, type ProfileFormState,
} from './profile-form.ts';

/** 프로필 값 → 화면 문구 키(locales profileName). 가입 위저드와 프로필 편집이 같이 쓴다. */
export const GENDER_LABEL_KEYS: Record<Gender, string> = {
  female: 'profileName.genderFemale',
  male: 'profileName.genderMale',
  unspecified: 'profileName.genderNone',
};

export const DIRECTION_LABEL_KEYS: Record<Direction, string> = {
  media: 'profileName.mediumMedia',
  stage: 'profileName.mediumStage',
};

// 편집 목록과 항목 화면이 같은 순서·제목·저장 칸을 쓴다. 소개는 여섯 가지 필수 입력과 따로 보낸다.
export const PROFILE_FIELDS = [
  { field: 'name', title: 'profileName.nicknameLabel', key: 'name' },
  { field: 'bio', title: 'profileName.rowBio', key: null },
  { field: 'birth', title: 'profileName.birthLabel', key: 'birthDate' },
  { field: 'gender', title: 'profileName.genderLabel', key: 'gender' },
  { field: 'goal', title: 'profileName.rowGoal', key: 'goal' },
  { field: 'career', title: 'profileName.careerLabel', key: 'experience' },
  { field: 'directions', title: 'profileName.rowDirections', key: 'directions' },
] as const;

// pen ①-3 순서 — 남성 · 여성 · 선택 안 함. 값은 서버 그대로(GENDER_VALUES).
const GENDER_ORDER: readonly Gender[] = ['male', 'female', 'unspecified'];

/** 가입과 편집에서 같은 값을 고른다. 누른 뒤 넘어가는 시점과 보이는 카드는 각 화면이 정한다. */
export function profileChoices(field: 'gender' | 'goal' | 'career' | 'directions', form: ProfileFormState) {
  function single<K extends 'gender' | 'goal' | 'experience'>(
    fieldKey: K,
    values: readonly NonNullable<ProfileFormState[K]>[],
    labels: readonly string[],
  ) {
    return values.map((key, i) => ({
      key, label: labels[i] ?? key, selected: form[fieldKey] === key, patch: { [fieldKey]: key },
    }));
  }

  switch (field) {
    case 'gender':
      return single('gender', GENDER_ORDER, GENDER_ORDER.map((gender) => t(GENDER_LABEL_KEYS[gender])));
    case 'goal':
      return single('goal', GOAL_VALUES, translateList('profileName.goalOptions'));
    case 'career':
      return single('experience', EXPERIENCE_VALUES, translateList('profileName.careerOptions'));
    case 'directions':
      return DIRECTION_VALUES.map((key) => {
        const selected = form.directions.includes(key);
        const directions = selected ? form.directions.filter((d) => d !== key) : [...form.directions, key];
        return { key, label: t(DIRECTION_LABEL_KEYS[key]), selected, patch: { directions } };
      });
  }
}
