import Constants from 'expo-constants';
import { Stack, useRouter, type Href } from 'expo-router';
import { useState, type ComponentProps } from 'react';
import { Linking, ScrollView, StyleSheet, Text, View, type GestureResponderEvent } from 'react-native';

import { AdSlot } from '@/components/ad-slot';
import { Screen } from '@/components/ui/screen';
import { useAppDialog } from '@/components/app-dialog';
import { pt } from '@/components/ui/anchored-menu';
import { SecondaryButton, TextButton } from '@/components/ui/buttons';
import { SettingsProCard } from '@/components/settings-pro-card';
import { SettingsCard, SettingsSection } from '@/components/ui/settings-card';
import { KAKAO_CHANNEL_CHAT_URL } from '@/lib/contact-channels';
import { palette } from '@/constants/palette';
import { space, type } from '@/constants/tokens';
import { useAuth } from '@/lib/auth';
import { useBillingMe } from '@/hooks/use-billing-me';
import { proVisible, settingsSub, settingsTarget } from '@/lib/billing';
import { languagePreference, saveLanguagePreference, translate as t, type LanguagePreference } from '@/lib/i18n';
import { openStoreReviewPage } from '@/lib/store-review';

/**
 * S15 설정(pen S15.3 · S15.17) — 프로필 오른쪽 위 ⚙ 로 들어온다. 한 줄로 이어지는 목록이고, 묶음은
 * 프로필 · 연습과 기록 · 의견 · 계정 순서다. 줄은 테두리 없이 아이콘 · 제목 · 설명 · 꺾쇠만 둔다.
 * 영상 모아 보기 줄은 없다(영상은 연습 기록에 남는다). 결제 줄은 결제 화면을 미뤄서 두지 않는다.
 * 회원 탈퇴는 깊이 숨기지 않는다 — 앱스토어 심사가 계정 삭제를 앱 안에서 찾을 수 있는지 본다.
 */
export default function SettingsScreen() {
  const router = useRouter();
  const { signOut } = useAuth();
  const { confirm, alert, sheet, dialog } = useAppDialog();
  // 표시 언어(SOMA-827 후속). 지금 줄에는 고른 값을 보인다.
  const [language, setLanguage] = useState<LanguagePreference>(languagePreference());
  const LANGUAGE_LABEL: Record<LanguagePreference, string> = {
    system: t('settings.languageSystem'),
    ko: '한국어',
    en: 'English',
  };
  const chooseLanguage = (next: LanguagePreference) => {
    if (next === language) return;
    void saveLanguagePreference(next)
      // 저장하면 앱 뿌리가 새 언어로 다시 그린다(lib/i18n onLanguageChange). 이 화면도 함께 내려가므로 안내 창은 띄우지 않는다.
      .then(() => setLanguage(next))
      .catch(() => void alert({ title: t('settings.languageTitle'), message: t('settings.languageSaveFail') }));
  };
  // Pro 구독 줄(SOMA-818) — 서버가 결제 기능을 닫아 두었으면(404)·앱 스위치가 꺼져 있고 Pro 도 아니면 숨긴다.
  // 들어올 때·앱이 돌아올 때 새로 받고, 받는 동안은 이전 값을 확정처럼 보이지 않는다(SOMA-851).
  const { me: billing, loading: billingLoading } = useBillingMe();

  const link = (icon: ComponentProps<typeof SettingsCard>['icon'], title: string, sub: string, to: Href) => (
    <SettingsCard icon={icon} title={t(title)} sub={t(sub)} onPress={() => router.push(to)} />
  );

  const confirmLogout = async () => {
    const ok = await confirm({
      title: t('settings.logoutTitle'),
      confirmLabel: t('settings.logout'),
    });
    if (ok) void signOut();
  };

  // 카카오톡 채널이 열리지 않으면 주소를 알려 준다.
  const openContact = async () => {
    try {
      await Linking.openURL(KAKAO_CHANNEL_CHAT_URL);
    } catch {
      void alert({ title: t('settings.contactLinkFail'), message: KAKAO_CHANNEL_CHAT_URL });
    }
  };

  return (
    <Screen title={t('settings.title')}>
      <Stack.Screen options={{ headerShown: false }} />

      <ScrollView contentContainerStyle={styles.list}>
        <AdSlot slot="settings_top" />
        {billing && proVisible(billing) && (
          <SettingsProCard sub={billingLoading ? t('pro.loadingPlan') : settingsSub(billing)} free={!billing.pro} onPress={() => router.push(settingsTarget(billing))} />
        )}

        <SettingsSection title={t('settings.profile')}>
          {link('user', 'settings.profileEditTitle', 'settings.profileEditBody', '/profile-edit')}
          {link('book', 'memory.screenTitle', 'settings.memorySub', '/memory')}
          <SettingsCard
            icon="globe"
            title={t('settings.languageTitle')}
            sub={LANGUAGE_LABEL[language]}
            onPress={(e?: GestureResponderEvent) =>
              void sheet({
                anchor: pt(e),
                title: t('settings.languageTitle'),
                actions: (['system', 'ko', 'en'] as const).map((value) => ({ label: LANGUAGE_LABEL[value], selected: value === language, onPress: () => chooseLanguage(value) })),
              })
            }
          />
          {/* 웹에서 로그인 없이 해 본 연습·대본을 여섯 자리 코드로 이 계정에 가져온다. */}
          {link('download', 'settings.transferTitle', 'settings.transferBody', '/guest-transfer')}
        </SettingsSection>

        <SettingsSection title={t('settings.feedbackSection')}>
          {/* 앱 평가하기 — 스토어의 리뷰 쓰기 화면을 바로 연다. */}
          <SettingsCard icon="star" title={t('settings.storeReviewTitle')} sub={t('settings.storeReviewSub')} onPress={() => void openStoreReviewPage()} />
          {/* 차단은 챌린지에서만 쓰인다(challenge.block). */}
          {link('slash', 'block.settingsLink', 'settings.blockedSub', '/blocked-users')}
          {/* 앱 안 의견 보내기 (SOMA-953) */}
          {link('message-circle', 'feedback.row', 'feedback.rowSub', '/feedback')}
          {/* 카카오톡 채널 문의(11/3, 12/8 오픈채팅→채널) — 메일보다 배우들이 편하게 쓰는 창구. 링크가 있을 때만 보인다. */}
          {!!KAKAO_CHANNEL_CHAT_URL && (
            <SettingsCard
              icon="message-square"
              title={t('settings.contactOpenChat')}
              sub={t('settings.contactOpenChatSub')}
              onPress={openContact}
            />
          )}
          {/* 앱 안 신고 창구(SOMA-499, App Store 1.2). 분류를 고르고 보내면 팀 문의함에 계정과 함께 쌓인다. */}
          {link('alert-circle', 'settings.contactAction', 'settings.contactSub', { pathname: '/feedback', params: { kind: 'support' } })}
        </SettingsSection>

        <SettingsSection title={t('settings.sectionEtc')}>
          {link('bell', 'settings.notifications', 'settings.notificationsSub', '/notification-settings')}
          {link('award', 'settings.challengeRecordRow', 'settings.challengeRecordSub', '/challenge-entries')}
          {link('clipboard', 'settings.notices', 'settings.noticesSub', '/notices')}
          {link('file-text', 'settings.consentHistory', 'settings.consentHistorySub', '/consent-history')}
        </SettingsSection>

        <View style={styles.logout}>
          <SecondaryButton label={t('settings.logout')} onPress={() => void confirmLogout()} />
        </View>
        <TextButton label={t('settings.withdraw')} onPress={() => router.push('/delete-account')} />

        {/* 개발 빌드에서만 보인다. 영상 업로드·분석을 지나지 않고 화면만 확인하는 통로. */}
        {__DEV__ && <TextButton label={t('settings.uiPreview')} onPress={() => router.push('/ui-preview')} />}

        <Text style={styles.version}>{t('settings.version', { version: Constants.expoConfig?.version ?? '' })}</Text>
      </ScrollView>
      {dialog}
    </Screen>
  );
}

const styles = StyleSheet.create({
  list: { flexGrow: 1, paddingHorizontal: space.gutter, paddingTop: space[2], gap: space[4] },
  logout: { paddingTop: space[2] },
  version: { ...type.caption, color: palette.textMeta, textAlign: 'center', paddingTop: space[1], paddingBottom: space[6] },
});
