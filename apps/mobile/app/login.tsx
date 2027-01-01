import { Image } from 'expo-image';
import { Stack } from 'expo-router';
import { useCallback, useEffect, useState } from 'react';
import { Platform, Pressable, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { useAppDialog } from '@/components/app-dialog';
import { InlineError, InlineErrorLine } from '@/components/ui/inline-error';
import { useLoad } from '@/hooks/use-load';
import { api } from '@/lib/api';
import { logEvent } from '@/lib/analytics';
import { useAuth } from '@/lib/auth';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { recordHandledError } from '@/lib/crashlytics';
import { translate as t } from '@/lib/i18n';
import { lastProviderStore } from '@/lib/last-provider';
import {
  emailConflictDialog,
  highlightedProvider,
  providerLabel,
  visibleLoginProviders,
  type LoginProvider,
} from '@/lib/login-flow';
import { optionalSdk } from '@/lib/optional-sdk';
import { supportedProviders } from '@/lib/provider-sdk';
import { SkeletonBlock, SkeletonGroup } from '@/components/ui/skeleton';

// 애플 로고는 SF Symbols의 공식 심볼(apple.logo)을 쓴다. 네이티브 모듈이 없는 옛 dev client에서도
// 화면이 뜨도록 가드해서 로드하고, 없으면 시스템 폰트의 애플 글리프로 대체한다.
const SymbolView = optionalSdk(() => (require('expo-symbols') as typeof import('expo-symbols')).SymbolView);

// 구글 로그인 버튼 라이트 테마 규격 색(브랜드 가이드).
const GOOGLE_BORDER = '#DADCE0';
const GOOGLE_TEXT = '#1F1F1F';
// 카카오·네이버 로그인 버튼 규격 색(각 브랜드 가이드).
const KAKAO_YELLOW = '#FEE500';
const KAKAO_TEXT = '#191919';
const NAVER_GREEN = '#03C75A';
// 넓은 로그인 버튼 높이 — 버튼 토큰(48)보다 크게(디자인 시스템 「의도된 차이」).
const WIDE_HEIGHT = 62;

async function loadProviders() {
  const [{ providers: enabled }, supported] = await Promise.all([api.authProviders(), supportedProviders()]);
  return visibleLoginProviders({ enabled, supported, platform: Platform.OS });
}

/**
 * A0 로그인 — 스플래시(흰 배경 + 중앙 로고) 톤을 이어받은 첫 화면.
 *
 * 버튼은 서버가 켜 둔 제공자 중 이 빌드가 지원하는 것만 그린다(안드로이드는 애플 제외).
 * 지난번에 쓴 제공자 버튼에는 "최근 로그인" 표시를 붙인다. 로그인에 성공하면 _layout
 * 게이트가 다음 화면(처음이면 동의, 아니면 홈)으로 보낸다.
 */
export default function LoginScreen() {
  const { signInWith, loginNotice, clearLoginNotice } = useAuth();
  const { data, error, reload, setData } = useLoad('providers', loadProviders);
  const { data: lastProvider } = useLoad('lastProvider', lastProviderStore.read);
  const [busy, setBusy] = useState<LoginProvider | null>(null);
  const [failed, setFailed] = useState(false);
  const { confirm, alert, dialog } = useAppDialog();

  const run = useCallback(
    async (provider: LoginProvider) => {
      setFailed(false);
      clearLoginNotice();
      setBusy(provider);
      logEvent('login_start', { provider });
      try {
        await signInWith(provider);
      } catch (err) {
        // 화면에는 한 문장만 보이므로 원인은 크래시 리포트에 남긴다.
        setFailed(true);
        recordHandledError(err);
        // 꺼 둔 제공자(400)였을 수 있다. 목록을 다시 받아 버튼을 새로 그린다.
        if ((err as { code?: string })?.code === 'unsupported_provider') {
          setData(() => null);
          void reload();
        }
      }
      setBusy(null);
    },
    [clearLoginNotice, reload, setData, signInWith],
  );

  // 이메일 겹침은 로그인·가입 제출 어느 쪽에서 와도 이 화면 위 팝업으로 묻는다.
  const conflictProvider =
    loginNotice?.kind === 'email_conflict' ? loginNotice.provider : undefined;
  useEffect(() => {
    if (conflictProvider === undefined) return;
    clearLoginNotice();
    void (async () => {
      const supported = await supportedProviders();
      const { title, message, continueWith } = emailConflictDialog(conflictProvider, supported);
      if (!continueWith) {
        await alert({ title, message });
        return;
      }
      const accepted = await confirm({
        title,
        message,
        cancelLabel: t('common.close'),
        confirmLabel: t('login.emailConflictContinue', { provider: providerLabel(continueWith) }),
      });
      if (accepted) void run(continueWith);
    })();
  }, [alert, clearLoginNotice, confirm, conflictProvider, run]);

  const providers = data ?? [];
  const highlighted = highlightedProvider(providers, lastProvider);

  // pen S3.4 · S3.10 — 제공자가 둘 이하면 넓은 버튼을 쌓고, 셋 이상이면 큰 버튼 하나(최근에 쓴 것, 없으면 Google)
  // 아래에 「다른 방법으로 계속하기」 줄과 지름 56 동그라미를 둔다.
  const renderLogo = (provider: LoginProvider, size: 'wide' | 'circle') => {
    if (provider === 'apple') {
      return SymbolView ? (
        <SymbolView name="apple.logo" tintColor={palette.onAccent} size={size === 'wide' ? 22 : 24} />
      ) : (
        <Text style={styles.appleGlyph} />
      );
    }
    const logo = BUTTON_LOOK[provider];
    return <Image source={logo.source()} style={logo[size]} contentFit="contain" />;
  };

  const renderProvider = (provider: LoginProvider, size: 'wide' | 'circle') => {
    const label = t(`login.${provider}`);
    const isLast = highlighted === provider;
    const look = BUTTON_LOOK[provider];
    const button = (
      <Pressable
        key={provider}
        style={({ pressed }) => [styles[size], look.button, pressed && styles.pressed, busy !== null && styles.dim]}
        onPress={() => void run(provider)}
        disabled={busy !== null}
        accessibilityRole="button"
        accessibilityLabel={isLast ? t('login.lastUsedA11y', { label }) : label}>
        {renderLogo(provider, size)}
        {size === 'wide' && <Text style={[styles.wideLabel, look.text]}>{label}</Text>}
      </Pressable>
    );
    if (size === 'circle') return button;
    return (
      <View key={provider}>
        {button}
        {isLast && (
          <View style={styles.recentBadge} pointerEvents="none">
            <Text style={styles.recentBadgeText}>{t('login.lastUsed')}</Text>
          </View>
        )}
      </View>
    );
  };
  const primary: LoginProvider | null =
    providers.length > 2 ? (highlighted ?? (providers.includes('google') ? 'google' : providers[0])) : null;

  return (
    <SafeAreaView style={styles.safe}>
      <Stack.Screen options={{ headerShown: false }} />
      {/* 두 View 를 펼치지 않는다(collapsable={false}). 「로그인하는 중」 줄의 투명도가 바뀔 때 안드로이드 새 구조(Fabric)가 이 줄을
          SafeAreaView 바로 아래로 펼쳤다 다시 묶다가 「View already has a parent」로 앱이 꺼졌다(10/28 새 계정 Google 로그인 직후). */}
      <View style={styles.hero} collapsable={false}>
        <Image
          source={require('@/assets/images/logo-wordmark.png')}
          style={styles.logo}
          contentFit="contain"
        />
        <Text style={styles.tagline}>{t('login.tagline')}</Text>
        <View style={[styles.progress, busy === null && styles.keepSpaceHidden]} collapsable={false} accessibilityRole="progressbar" accessibilityElementsHidden={busy === null} importantForAccessibility={busy === null ? 'no-hide-descendants' : 'auto'}>
          <Text style={styles.progressText}>{t('login.signingIn')}</Text>
        </View>
      </View>

      <View style={styles.bottom}>
        {loginNotice?.kind === 'notice' && (
          <Text style={styles.notice}>{loginNotice.message}</Text>
        )}
        {failed && <InlineErrorLine message={t('login.failed')} />}

        {!data && !error ? (
          <SkeletonGroup style={styles.wideStack}>
            <SkeletonBlock height={WIDE_HEIGHT} radius={radius.lg} />
            <SkeletonBlock height={WIDE_HEIGHT} radius={radius.lg} />
          </SkeletonGroup>
        ) : error ? (
          <InlineError message={t('login.providersFail')} onRetry={() => void reload()} />
        ) : providers.length === 0 ? (
          <Text style={styles.empty}>{t('login.providersEmpty')}</Text>
        ) : (
          <View style={styles.providerBox}>
            {primary === null ? (
              <View style={styles.wideStack}>{providers.map((p) => renderProvider(p, 'wide'))}</View>
            ) : (
              <>
                {renderProvider(primary, 'wide')}
                <View style={styles.divider}>
                  <View style={styles.dividerLine} />
                  <Text style={styles.dividerText}>{t('login.otherMethods')}</Text>
                  <View style={styles.dividerLine} />
                </View>
                <View style={styles.circleRow}>{providers.filter((p) => p !== primary).map((p) => renderProvider(p, 'circle'))}</View>
              </>
            )}
          </View>
        )}
      </View>
      {dialog}
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1, backgroundColor: palette.bg, paddingHorizontal: space.gutter },
  hero: { flex: 1, justifyContent: 'center', alignItems: 'center', gap: space[4] },
  logo: { width: 220, height: 74 },
  tagline: { ...type.body1, color: palette.textSub, textAlign: 'center' },
  progress: { paddingTop: space[10] },
  keepSpaceHidden: { opacity: 0 },
  progressText: { ...type.body2, color: palette.textMeta },
  bottom: { minHeight: 168, justifyContent: 'flex-end', paddingBottom: space[8], gap: space[4] },
  // 켜진 제공자 수(2~4개)와 상관없이 가운데에 모은다 — 둘일 때 양 끝으로 벌어지지 않게.
  circleRow: { flexDirection: 'row', justifyContent: 'center', gap: space[5] },
  providerBox: { gap: space[4] },
  wideStack: { gap: space[3] },
  wide: { height: WIDE_HEIGHT, paddingHorizontal: space[5], borderRadius: radius.lg, flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: space[2] },
  wideLabel: type.headline,
  googleLogoWide: { width: 20, height: 20 },
  recentBadge: {
    position: 'absolute',
    top: -space[2],
    right: space[4],
    height: 20,
    justifyContent: 'center',
    paddingHorizontal: space[2],
    borderRadius: radius.full,
    backgroundColor: palette.blue,
  },
  recentBadgeText: { ...type.micro, color: palette.onAccent },
  divider: { flexDirection: 'row', alignItems: 'center', gap: space[3], paddingTop: space[1], paddingHorizontal: space[2] },
  dividerLine: { flex: 1, height: 1, backgroundColor: palette.border },
  dividerText: { ...type.caption, color: palette.textMeta },
  circle: { width: 56, height: 56, borderRadius: radius.full, alignItems: 'center', justifyContent: 'center' },
  googleLogo: { width: 24, height: 24 },
  naverLogo: { width: 56, height: 56 },
  naverLogoWide: { width: 28, height: 28 },
  kakaoLogo: { width: 26, height: 26 },
  kakaoLogoWide: { width: 22, height: 22 },
  pressed: { opacity: 0.7 },
  dim: { opacity: 0.5 },
  appleGlyph: { fontFamily: 'System', fontSize: 26, color: palette.onAccent },
  notice: {
    ...type.caption,
    color: palette.text,
    backgroundColor: palette.bgSubtle,
    borderRadius: radius.md,
    paddingHorizontal: space[4],
    paddingVertical: space[3],
    textAlign: 'center',
  },
  empty: { ...type.caption, color: palette.textMeta, textAlign: 'center' },
});

/** 제공자별 버튼 모양. 각 브랜드 가이드의 규격 색을 지킨다. */
// GoogleSignIn SDK·카카오 디벨로퍼스·네이버 로그인 공식 로고를 그대로 쓴다. 실제로 그리는 것만 불러온다.
const BUTTON_LOOK = {
  google: {
    source: () => require('@/assets/images/google-logo.png'),
    wide: styles.googleLogoWide,
    circle: styles.googleLogo,
    button: { backgroundColor: '#FFFFFF', borderWidth: 1, borderColor: GOOGLE_BORDER },
    text: { color: GOOGLE_TEXT },
  },
  apple: {
    button: { backgroundColor: '#000000' },
    text: { color: '#FFFFFF' },
  },
  kakao: {
    source: () => require('@/assets/images/kakao-symbol.png'),
    wide: styles.kakaoLogoWide,
    circle: styles.kakaoLogo,
    button: { backgroundColor: KAKAO_YELLOW },
    text: { color: KAKAO_TEXT },
  },
  naver: {
    source: () => require('@/assets/images/naver-login-icon.png'),
    wide: styles.naverLogoWide,
    circle: styles.naverLogo,
    button: { backgroundColor: NAVER_GREEN },
    text: { color: '#FFFFFF' },
  },
};
