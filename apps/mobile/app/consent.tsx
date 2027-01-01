import Feather from '@expo/vector-icons/Feather';
import { Image } from 'expo-image';
import { Stack } from 'expo-router';
import { useEffect, useMemo, useState } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { ConsentRow, useConsentChoices } from '@/components/consent-row';
import { Markdown } from '@/components/markdown';
import { PrimaryButton } from '@/components/ui/buttons';
import { Checkbox } from '@/components/ui/checkbox';
import { CtaBar } from '@/components/ui/cta-bar';
import { InlineErrorLine } from '@/components/ui/inline-error';
import { MASCOT, MASCOT_SIZE } from '@/components/ui/mascot';
import { NavBackButton, NavHeader } from '@/components/ui/nav-header';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import type { ConsentDocument } from '@/lib/api';
import { logEvent } from '@/lib/analytics';
import { useAuth } from '@/lib/auth';
import { signupFailureAction, signupScreenLayout } from '@/lib/consent-entry-submission';
import { translate as t } from '@/lib/i18n';

/** 가입 동의 한 줄 — 화면에 보이는 줄 하나가 동의할 문서 0~2개와(만 14세 확인 포함 여부)를 묶는다. */
type ConsentLine = {
  key: string;
  required: boolean;
  label: string;
  documents: ConsentDocument[];
  /** 만 14세 확인을 이 줄이 함께 켠다(「만 14세 이상 · 이용약관」). */
  age?: boolean;
};

/** 문서 종류별 줄 제목(pen S4.1). 모르는 종류는 서버가 준 제목을 쓴다. */
const LINE_LABEL_KEYS: Record<string, string> = {
  terms: 'consent.rowTerms',
  privacy: 'consent.rowPrivacy',
  post_withdrawal_retention: 'consent.rowRetention',
  retention: 'consent.rowRetention',
  data_sharing: 'consent.rowDataSharing',
};

/**
 * A0.1 가입 동의(pen S4.1 「동의 · 가입」) — 처음 온 신원만 본다. 이미 있는 계정의 새 판 동의는 홈 위 재동의 화면이 묻는다.
 *
 * 줄은 넷이다. 필수 「만 14세 이상 · 이용약관」「개인정보 처리 · AI 분석」, 선택 「탈퇴 후 영상·녹음 보관」「혜택·이벤트 소식 받기(광고성 정보,
 * 이메일·앱 푸시)」. 줄마다 동그라미 체크 · 필수/선택 표 · 꺾쇠가 있고 꺾쇠를 누르면 본문이 아래로 펼쳐진다. 아래에 「모두 동의하기」(선택 포함,
 * 기본 꺼짐)와 「동의하고 시작하기」가 있고, 필수를 다 고르기 전에는 버튼이 꺼져 있다.
 * 고품질 목소리·대본 나누기는 개인정보 동의 v9에 들어 있어 따로 보이지 않는다.
 * 제출이 통과하는 순간 계정이 생긴다(POST /v2/auth/signup, 모든 결정을 한 번에). 나가면 아무것도 남지 않는다.
 */
export default function ConsentScreen() {
  const { signup, submitSignup, reloadSignupDocuments, cancelSignup } = useAuth();
  const [ageConfirmed, setAgeConfirmed] = useState(false);
  const [expanded, setExpanded] = useState<Record<string, boolean>>({});
  const [error, setError] = useState<{ kind: 'outdated' } | { kind: 'fail'; message: string } | null>(null);

  const documents = useMemo<ConsentDocument[]>(() => signup?.documents ?? [], [signup?.documents]);
  const { choices, choose, reset, busy, setBusy, canProceed, notifyMarketing } = useConsentChoices(documents);
  const lines = useMemo<ConsentLine[]>(() => {
    const layout = signupScreenLayout(documents);
    const labelOf = (document: ConsentDocument) =>
      LINE_LABEL_KEYS[document.type] ? t(LINE_LABEL_KEYS[document.type]) : document.title;
    // 만 14세 확인은 이용약관 줄에 붙인다. 이용약관 문서가 없으면 확인만 하는 줄을 맨 위에 둔다.
    const termsDocument = layout.required.find((d) => d.type === 'terms');
    const result: ConsentLine[] = [];
    if (!termsDocument) {
      result.push({ key: 'age', required: true, label: t('consent.ageConfirm'), documents: [], age: true });
    }
    // 「개인정보 처리 · AI 분석」은 한 줄이다(pen S4.1). 서버의 AI 분석 문서는 개인정보 줄에 같이 묶어 한 번에 동의받는다.
    const privacyDocument = layout.required.find((d) => d.type === 'privacy');
    const mergedIntoPrivacy = (d: ConsentDocument) => privacyDocument != null && d.type === 'ai_analysis';
    for (const document of layout.required) {
      if (mergedIntoPrivacy(document)) continue;
      const extra = document === privacyDocument ? layout.required.filter(mergedIntoPrivacy) : [];
      result.push({
        key: document.id,
        required: true,
        label: labelOf(document),
        documents: [document, ...extra],
        age: document === termsDocument,
      });
    }
    for (const document of layout.optional) {
      result.push({ key: document.id, required: false, label: labelOf(document), documents: [document] });
    }
    if (layout.marketing.length > 0) {
      result.push({ key: 'marketing', required: false, label: t('consent.rowMarketing'), documents: layout.marketing });
    }
    return result;
  }, [documents]);
  const lineChecked = (line: ConsentLine) =>
    (!line.age || ageConfirmed) && line.documents.every((d) => choices.get(d.id) === 'granted');
  const everythingGranted = lines.length > 0 && lines.every(lineChecked);
  useEffect(() => {
    reset();
    setError(null);
  }, [documents, reset]);

  // 「모두 동의하기」도 보이는 줄과 만 14세 확인만 바꾼다. 기능 안에서 묻는 문서는 그대로 둔다.
  const toggle = (items: ConsentLine[], checked: boolean) => {
    if (busy) return;
    if (items.some((line) => line.age)) setAgeConfirmed(!checked);
    choose(items.flatMap((line) => line.documents), !checked);
  };

  const proceed = async () => {
    setBusy(true);
    setError(null);
    logEvent('consent_submit', {
      optional_consent_granted: documents.some((d) => !d.required && choices.get(d.id) === 'granted'),
    });
    try {
      const created = await submitSignup(choices);
      if (created) notifyMarketing();
    } catch (cause) {
      if (signupFailureAction(cause) === 'reload_documents') {
        // 보는 사이 새 버전이 나왔다. 문서를 다시 받아 화면을 새로 그린다.
        setError({ kind: 'outdated' });
        await reloadSignupDocuments().catch(() => undefined);
      } else {
        setError({ kind: 'fail', message: cause instanceof Error ? cause.message : t('consent.agreeFail') });
      }
    }
    setBusy(false);
  };

  if (!signup) return null;

  const renderLine = (line: ConsentLine) => {
    const open = !!expanded[line.key];
    const hasBody = line.documents.length > 0;
    return (
      <ConsentRow
        key={line.key}
        label={line.label}
        tag={{ text: t(line.required ? 'consent.tagRequired' : 'consent.tagOptional'), required: line.required }}
        checked={lineChecked(line)}
        locked={busy}
        onToggle={() => toggle([line], lineChecked(line))}
        expanded={open}
        onOpen={hasBody ? () => setExpanded((current) => ({ ...current, [line.key]: !current[line.key] })) : undefined}>
        {open && hasBody && (
          <View style={styles.docBody}>
            {line.documents.map((document) => (
              <Markdown key={document.id} source={document.body} />
            ))}
          </View>
        )}
      </ConsentRow>
    );
  };

  return (
    <SafeAreaView style={styles.safe}>
      <Stack.Screen options={{ headerShown: false }} />
      {/* 나가면 아무것도 남지 않는다. 계정도, 제공자가 준 이름도. */}
      <NavHeader left={<NavBackButton label={t('consent.exit')} phLabel="consent_exit" disabled={busy} onPress={() => cancelSignup()} />} />

      <ScrollView contentContainerStyle={styles.list}>
        <Image source={MASCOT.coach} style={MASCOT_SIZE.bubble} contentFit="contain" cachePolicy="memory-disk" accessibilityIgnoresInvertColors />
        <Text style={styles.title} accessibilityRole="header">{t('consent.startHeading')}</Text>
        <Text style={styles.hint}>{t('consent.startHint')}</Text>
        <View style={styles.lines}>{lines.map(renderLine)}</View>
      </ScrollView>

      <CtaBar safeBottom={false} style={styles.cta}>
        {error?.kind === 'outdated' && (
          <View style={styles.outdated} accessibilityRole="alert">
            <Feather name="alert-triangle" size={20} color={palette.amber} />
            <Text style={styles.outdatedText}>{t('consent.outdated')}</Text>
          </View>
        )}
        {error?.kind === 'fail' && <InlineErrorLine message={error.message} />}
        <Pressable
          style={[styles.allRow, everythingGranted && styles.allRowOn, busy && styles.locked]}
          onPress={() => toggle(lines, everythingGranted)}
          disabled={busy}
          accessibilityRole="checkbox"
          accessibilityHint={t('consent.allAgreeHint')}
          accessibilityState={{ checked: everythingGranted }}>
          <Checkbox checked={everythingGranted} />
          <Text style={[styles.allLabel, everythingGranted && styles.allLabelOn]}>{t('consent.allAgreeStart')}</Text>
        </Pressable>
        <PrimaryButton label={t('consent.ctaStart')} onPress={() => void proceed()} disabled={!canProceed || !ageConfirmed} loading={busy} loadingLabel={t('consent.saving')} />
      </CtaBar>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1, backgroundColor: palette.bg },
  list: { paddingHorizontal: space.gutter, paddingTop: space[2], paddingBottom: space[4] },
  title: { marginTop: space[3], ...type.title1, color: palette.text },
  hint: { marginTop: space[2], ...type.body2, color: palette.textMeta },
  lines: { marginTop: space[5] },
  docBody: { paddingLeft: 34, paddingBottom: space[3] },
  cta: { gap: space[3] },
  outdated: { flexDirection: 'row', alignItems: 'center', gap: space[3], padding: space[4], borderRadius: radius.md, backgroundColor: palette.amberSoft },
  outdatedText: { flex: 1, ...type.body2Bold, color: palette.amber },
  allRow: {
    minHeight: 56,
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[3],
    paddingHorizontal: space[4],
    borderRadius: radius.lg,
    borderWidth: 1,
    borderColor: palette.border,
    backgroundColor: palette.bg,
  },
  allRowOn: { borderWidth: 1.5, borderColor: palette.blue, backgroundColor: palette.blueSoft, paddingHorizontal: space[4] - 0.5 },
  locked: { opacity: 0.6 },
  allLabel: { flex: 1, ...type.headline, color: palette.text },
  allLabelOn: { color: palette.blueDeep },
});
