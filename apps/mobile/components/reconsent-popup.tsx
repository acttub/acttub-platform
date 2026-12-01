import { useEffect, useMemo, useState } from 'react';
import {
  Modal,
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  useWindowDimensions,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { ConsentRow } from '@/components/consent-row';
import { Markdown } from '@/components/markdown';
import { PrimaryButton, SecondaryButton, TextButton } from '@/components/ui/buttons';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { InlineError, InlineErrorLine } from '@/components/ui/inline-error';
import { SkeletonBlock, SkeletonGroup } from '@/components/ui/skeleton';
import { api, type ConsentEntryDocument } from '@/lib/api';
import { useAuth } from '@/lib/auth';
import {
  canSubmitConsentDecisions,
  MARKETING_TYPES,
  documentsForConsentEntry,
  submitConsentDecisions,
  type ConsentChoice,
} from '@/lib/consent-entry-submission';
import { translate as t } from '@/lib/i18n';
import {
  entryMarketingDecisions,
  marketingDecisionNotice,
  shouldNoticeEntryDecisions,
} from '@/lib/marketing-consent';
import { showMarketingNotice } from '@/lib/marketing-notice';

function errorMessage(error: unknown, fallback: string): string {
  return error instanceof Error ? error.message : fallback;
}

/** 줄 끝 표시(pen S4.8) — 필수는 「(바뀜)」, 광고성 정보는 「(광고)」. */
function consentSuffix(document: ConsentEntryDocument): string {
  if (MARKETING_TYPES.includes(document.type)) return ` ${t('consent.adSuffix')}`;
  return document.required ? ` ${t('consent.changedSuffix')}` : '';
}

function requiredFirst(documents: ConsentEntryDocument[]): ConsentEntryDocument[] {
  return [...documents.filter((d) => d.required), ...documents.filter((d) => !d.required)];
}

/**
 * 재동의 팝업 — 이미 있는 계정에 새 버전 문서가 나왔을 때 홈에서 뜬다. 다른 화면에서는 홈에 올 때까지 미루고,
 * 그 화면의 요청이 동의 때문에 막히면 그 자리에서 뜬다(app/_layout).
 *
 * 미결정 문서가 있으면 서버가 보호 API를 403 consent_required로 막아 뒤 화면은 데이터를 못
 * 불러온다. 그래서 닫기·뒤로 가기·탈퇴 링크 없이 결정해야만 사라진다(출구 없음은 결정이다).
 * 문서는 하나씩 기록한다(consent-entry-submission). 일부만 저장되면 저장된 줄은 잠그고
 * 실패한 줄의 체크만 풀어 다시 누르게 한다.
 */
export function ReconsentPopup({ visible }: { visible: boolean }) {
  const { consentEntry, refreshConsentEntry, signOut } = useAuth();
  const insets = useSafeAreaInsets();
  const { height } = useWindowDimensions();
  const entry = consentEntry.entry;
  // 저장 결과를 다시 읽는 사이 entry가 비어도 목록은 마지막 것을 보여 준다.
  const [documents, setDocuments] = useState<ConsentEntryDocument[]>(() =>
    entry ? requiredFirst(documentsForConsentEntry(entry)) : [],
  );
  const [choices, setChoices] = useState<Record<string, ConsentChoice>>({});
  const [completedDocumentIds, setCompletedDocumentIds] = useState<Set<string>>(new Set());
  const [busy, setBusy] = useState(false);
  const [verificationOnly, setVerificationOnly] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [openDocument, setOpenDocument] = useState<ConsentEntryDocument | null>(null);

  useEffect(() => {
    if (!entry) return;
    setDocuments(requiredFirst(documentsForConsentEntry(entry)));
    setChoices({});
    setCompletedDocumentIds(new Set());
    setVerificationOnly(false);
    setError(null);
  }, [entry]);

  const choiceMap = useMemo(() => new Map(Object.entries(choices)), [choices]);
  const canProceed = canSubmitConsentDecisions(documents, choiceMap);
  const locked = (id: string) => busy || completedDocumentIds.has(id);

  const toggleDocument = (document: ConsentEntryDocument) => {
    if (locked(document.id)) return;
    setChoices((current) => {
      const next = { ...current };
      if (current[document.id] === 'granted') delete next[document.id];
      else next[document.id] = 'granted';
      return next;
    });
  };

  const verifyAgain = () => {
    refreshConsentEntry().catch((cause) => setError(errorMessage(cause, t('consent.verifyFail'))));
  };

  const proceed = async () => {
    setBusy(true);
    setError(null);
    const result = await submitConsentDecisions({
      documents,
      choices: choiceMap,
      completedDocumentIds,
      recordDecision: (documentId, action) => api.recordConsent(documentId, action),
      refreshEntry: refreshConsentEntry,
    });
    setCompletedDocumentIds(new Set(result.completedDocumentIds));
    if (result.kind === 'partial') {
      setError(t('consent.partialFail'));
      setChoices((current) => {
        const next = { ...current };
        for (const failed of result.failedDocuments) delete next[failed.id];
        return next;
      });
    } else if (result.kind === 'verified') {
      // 광고성 정보 수신에 동의했으면 처리 결과를 알린다(정보통신망법 제50조 제7항). 저장이 확인되면 팝업이
      // 닫히므로 앱 전체 자리로 보내 S5.13 팝업으로 띄운다.
      const decisions = entryMarketingDecisions(documents, choiceMap);
      const notice = shouldNoticeEntryDecisions(decisions)
        ? marketingDecisionNotice(decisions, new Date())
        : null;
      if (notice) showMarketingNotice(notice);
    } else if (result.kind === 'verification_failed') {
      setVerificationOnly(true);
      setError(errorMessage(result.cause, t('consent.verifyFail')));
    }
    setBusy(false);
  };

  const loadFailed = consentEntry.status === 'error' && !verificationOnly;

  const renderBody = () => {
    if (consentEntry.status === 'checking') {
      return (
        <SkeletonGroup style={styles.checking}>
          <SkeletonBlock width="100%" height={14} radius={radius.xs} />
          <SkeletonBlock width={240} height={14} radius={radius.xs} />
          <SkeletonBlock width={200} height={14} radius={radius.xs} />
        </SkeletonGroup>
      );
    }
    if (loadFailed) {
      return (
        <View style={styles.loadFailed}>
          <InlineError message={t('consent.docFail')} onRetry={() => void refreshConsentEntry().catch(() => undefined)} />
          {/* 다시 불러와도 풀리지 않는 경우(끊긴 세션 등)에도 로그인으로 나갈 길을 남긴다(SOMA-925). */}
          <TextButton label={t('settings.logout')} phLabel="reconsent_logout" onPress={() => void signOut()} />
        </View>
      );
    }
    const ctaDisabled = !canProceed && !verificationOnly;
    return (
      <>
        <ScrollView style={styles.list}>
          {documents.map((document) => (
            <ConsentRow
              key={document.id}
              label={`${t(document.required ? 'consent.requiredTag' : 'consent.optionalTag')} ${document.title}${consentSuffix(document)}`}
              checked={choices[document.id] === 'granted'}
              locked={locked(document.id)}
              onToggle={() => toggleDocument(document)}
              inPopup
              arrow={{
                icon: 'chevron-right',
                onPress: () => setOpenDocument(document),
                accessibilityLabel: t('common.view'),
              }}
            />
          ))}
        </ScrollView>
        <View style={styles.footer}>
          {error && <InlineErrorLine message={error} />}
          <PrimaryButton
            label={
              verificationOnly
                ? t('consent.verifyAgain')
                : documents.some((d) => d.required)
                  ? t('consent.cta')
                  : t('consent.ctaOptionalOnly')
            }
            onPress={() => (verificationOnly ? verifyAgain() : void proceed())}
            disabled={ctaDisabled}
            loading={busy}
            loadingLabel={t('consent.saving')}
          />
        </View>
      </>
    );
  };

  return (
    <Modal
      statusBarTranslucent
      visible={visible}
      animationType="fade"
      // 문서 시트만 닫는다. 팝업 자체는 결정해야만 사라진다.
      onRequestClose={() => setOpenDocument(null)}>
      <View style={[styles.backdrop, { paddingTop: insets.top + space[3], paddingBottom: insets.bottom + space[3] }]}>
        <View style={styles.card}>
          <View style={styles.head}>
            {/* 동의 상태를 못 읽은 것(대개 인터넷 끊김)은 문서가 바뀐 것이 아니다 — 제목을 끊김 안내로 바꾼다(11/2 폰 QA). */}
            <Text style={styles.title}>{loadFailed ? t('consent.loadFailTitle') : t('consent.reconsentTitle')}</Text>
            {!loadFailed && documents.some((d) => d.required) && (
              <Text style={styles.reason}>{t('consent.reconsentHint')}</Text>
            )}
            <Text style={styles.subtitle}>
              {loadFailed
                ? t('consent.loadFailSubtitle')
                : documents.some((d) => d.required)
                  ? t('consent.reconsentRequiredHint')
                  : t('consent.reconsentSubtitle')}
            </Text>
          </View>
          {renderBody()}
        </View>
      </View>
      {openDocument && (
        <View style={styles.sheetLayer}>
          <Pressable style={StyleSheet.absoluteFill} onPress={() => setOpenDocument(null)} />
          <View
            style={[styles.sheet, { maxHeight: height * 0.8 }]}>
            <Text style={styles.sheetTitle}>{openDocument.title}</Text>
            <ScrollView style={styles.sheetBody}>
              <Markdown source={openDocument.body} />
            </ScrollView>
            <SecondaryButton label={t('common.close')} onPress={() => setOpenDocument(null)} />
          </View>
        </View>
      )}
    </Modal>
  );
}

const styles = StyleSheet.create({
  backdrop: { flex: 1, backgroundColor: palette.scrim, justifyContent: 'center', alignItems: 'center', paddingHorizontal: space.gutter },
  card: { width: '100%', maxWidth: 362, maxHeight: '100%', gap: space[4], padding: space[6], borderRadius: radius.xl, backgroundColor: palette.bg },
  head: { gap: space[1.5] },
  loadFailed: { gap: space[2], alignItems: 'center' },
  title: { ...type.headline, color: palette.text },
  reason: { ...type.body2, color: palette.textSub },
  subtitle: { ...type.captionBold, color: palette.blueDeep },
  list: { flexShrink: 1 },
  checking: { paddingVertical: space[2], gap: space[3] },
  footer: { gap: space[3] },

  sheetLayer: {
    ...StyleSheet.absoluteFillObject,
    backgroundColor: palette.scrim,
    // 하단 시트를 쓰지 않는다(10/24 규칙) — 문서 본문도 가운데 칸으로 띄운다.
    justifyContent: 'center',
    paddingHorizontal: space.gutter,
  },
  sheet: { backgroundColor: palette.bg, borderRadius: radius.xl, padding: space[6], gap: space[4] },
  sheetTitle: { ...type.headline, color: palette.text },
  sheetBody: { flexGrow: 0, flexShrink: 1 },
});
