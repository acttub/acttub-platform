import Feather from '@expo/vector-icons/Feather';
import Constants from 'expo-constants';
import * as Haptics from 'expo-haptics';
import { useEffect, useRef, useState } from 'react';
import { Platform, Share, StyleSheet, Text, View } from 'react-native';

import { ActyMotion } from '@/components/ui/acty-motion';
import { Button, TextButton } from '@/components/ui/buttons';
import { MASCOT, MASCOT_SIZE } from '@/components/ui/mascot';
import { TextField } from '@/components/ui/text-field';
import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { useFocusLoad } from '@/hooks/use-focus-load';
import { logEvent } from '@/lib/analytics';
import { api } from '@/lib/api';
import { useAuth } from '@/lib/auth';
import { formatKoreanDate } from '@/lib/format';
import { translate as t } from '@/lib/i18n';
import {
  cleanInviteCode,
  inviteShareMessage,
  isInviteCode,
  newRewardsSinceSeen,
  redeemFailReason,
  takePendingInviteCode,
  type InviteMe,
  type RedeemFailReason,
} from '@/lib/invite';

/**
 * 친구 초대(SOMA-865, account.invite). 서버가 기능을 닫았거나(404) 상태를 못 읽으면 아무것도 그리지 않는다 — 꺼진 서버에서는
 * 화면이 예전과 같다. 팝업·바텀시트 없이 칸 안에서 끝나고, 처리 중에는 스피너 대신 짧은 문구를 보인다.
 */

/**
 * 초대 줄이 놓인 자리. 공유(`invite_share`)와 보임(`invite_card_view`) 기록의 from 이다. profile_top 은 프로필 탭 「내 정보」 아래
 * 칸이고(SOMA-1270 에서 위로 옮김), 나머지 넷은 Pro 에 막히는 순간의 줄이다.
 */
export type InviteSpot = 'pro' | 'reading_voice' | 'coaching_limit' | 'script_limit' | 'profile_top';
type ShareFrom = InviteSpot | 'reading_done';

const FAIL_COPY: Record<RedeemFailReason, string> = {
  not_found: 'invite.failNotFound',
  own_code: 'invite.failOwnCode',
  already: 'invite.failAlready',
  window_closed: 'invite.failWindowClosed',
  rate_limited: 'invite.failRateLimited',
  network: 'invite.failNetwork',
  unknown: 'invite.failUnknown',
};

/**
 * `invite_share` 의 result. 안드로이드 Share.share 는 사용자가 공유 창을 닫아도 sharedAction 으로 끝나므로(SOMA-1286)
 * 안드로이드에서는 창이 열렸다는 것(sheet_opened)만 남기고 실제 공유(shared)로 세지 않는다. shared·dismissed 는 iOS 만 낸다.
 */
export type InviteShareResult = 'shared' | 'dismissed' | 'sheet_opened' | 'failed';

function inviteShareResult(action: string): InviteShareResult {
  if (action !== Share.sharedAction) return 'dismissed';
  return Platform.OS === 'android' ? 'sheet_opened' : 'shared';
}

/** OS 공유 시트로 스토어 주소·코드·보상 조건을 보낸다. 공유 결과만 남기고 코드는 계측에 싣지 않는다. */
async function shareInvite(code: string, from: ShareFrom): Promise<void> {
  const message = inviteShareMessage({
    code,
    intro: t('invite.shareIntro'),
    codeLine: t('invite.shareCode', { code }),
    reward: t('invite.shareReward'),
    androidPackage: Constants.expoConfig?.android?.package,
    iosAppStoreUrl: process.env.EXPO_PUBLIC_IOS_APP_STORE_URL ?? '',
  });
  try {
    const result = await Share.share({ message });
    logEvent('invite_share', { from, result: inviteShareResult(result.action) });
  } catch {
    logEvent('invite_share', { from, result: 'failed' satisfies InviteShareResult });
  }
}

/** 내 초대 상태. 어떤 실패(404 기능 꺼짐 포함)도 거절된 약속으로 돌려 부르는 쪽이 칸을 숨기게 한다. */
function loadInviteMe(): Promise<InviteMe> {
  return Promise.resolve()
    .then(() => api.inviteMe())
    .then((me) => {
      if (!me || typeof me.code !== 'string') throw new Error('invite_unavailable');
      return me;
    });
}

/** 이미 Pro 인가. 결제 기능이 닫혔거나 못 읽으면 Pro 가 아닌 것으로 본다 — 그 서버에서는 지급 기간이 있어도 Pro 가 아니다. */
function loadIsPro(): Promise<boolean> {
  return Promise.resolve()
    .then(() => api.billingMe())
    .then((billing) => billing?.pro === true)
    .catch(() => false);
}

/**
 * Pro 에 막히는 자리의 초대 줄이 쓸 코드. 초대를 못 받는 사람(게스트 403)·초대가 닫힌 서버(404)·이미 Pro 면 null 이라 줄을 그리지
 * 않는다. 줄이 처음 보일 때 `invite_card_view` 를 한 번 남긴다.
 */
function useInviteOffer(spot: InviteSpot, { checkPro = true }: { checkPro?: boolean } = {}): string | null {
  const [code, setCode] = useState<string | null>(null);
  const viewed = useRef(false);

  useEffect(() => {
    let alive = true;
    Promise.all([loadInviteMe(), checkPro ? loadIsPro() : false])
      .then(([me, pro]) => alive && !pro && setCode(me.code))
      .catch(() => undefined);
    return () => {
      alive = false;
    };
  }, [checkPro]);

  useEffect(() => {
    if (!code || viewed.current) return;
    viewed.current = true;
    logEvent('invite_card_view', { from: spot });
  }, [code, spot]);

  return code;
}

/**
 * 보상 수가 늘었으면 지급 이벤트를 남기고(받은 사람·초대한 사람 모두) 늘어난 수를 돌려준다. 본 수는 기기에 계정별로 적어 두므로
 * (`acttub.invite.rewardSeen.<id>`, 탈퇴 때 함께 지워진다) 같은 보상으로는 한 번만 0 보다 크다.
 */
async function takeNewRewards(userId: string | undefined, me: InviteMe): Promise<number> {
  if (!userId) return 0;
  const count = await newRewardsSinceSeen(userId, me.reward_count);
  if (count > 0) logEvent('invite_reward_granted', { count });
  return count;
}

/** 프로필 탭 「내 정보」 아래의 「친구 초대」 칸(SOMA-1270에서 위로 옮김) — 보상 조건 한 줄, 내 코드, [친구 초대하기], 가입 7일 안이면 「초대 코드 입력」. */
export function InviteCard() {
  const { user } = useAuth();
  const [me, setMe] = useState<InviteMe | null>(null);
  const [code, setCode] = useState('');
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<RedeemFailReason | null>(null);
  const viewed = useRef(false);
  // 보상을 이 기기·계정에서 처음 본 순간에만 액티가 폴짝 뛴다(SOMA-1257). 탭은 내려가지 않으므로 포커스마다 새로 정한다.
  const [celebrate, setCelebrate] = useState(false);

  useEffect(() => {
    if (!celebrate) return;
    // 미지원 기기·햅틱 모듈 없음은 조용히 넘어간다. then 안에서 불러 동기 오류도 같은 catch 가 받는다.
    void Promise.resolve()
      .then(() => Haptics.notificationAsync(Haptics.NotificationFeedbackType.Success))
      .catch(() => {});
  }, [celebrate]);

  useFocusLoad((alive) => {
    // 다시 돌아왔을 때 지난 축하가 답을 기다리는 동안 남아 있지 않게 먼저 내린다.
    setCelebrate(false);
    void loadInviteMe()
      .then(async (next) => {
        if (!alive()) return;
        setMe(next);
        if (!viewed.current) {
          viewed.current = true;
          logEvent('invite_card_view', { from: 'profile_top' });
        }
        void takeNewRewards(user?.id, next).then((count) => {
          if (alive()) setCelebrate(count > 0);
        });
        // 딥링크로 받은 코드가 있으면 넣기 칸에 채워 둔다(넣기는 배우가 누른다).
        if (next.can_redeem) {
          const pending = await takePendingInviteCode();
          if (pending && alive()) setCode(pending);
        }
      })
      .catch(() => alive() && setMe(null));
  }, [user?.id]);

  if (!me) return null;

  const submit = async () => {
    if (!isInviteCode(code) || busy) return;
    setBusy(true);
    setFailure(null);
    try {
      const next = await api.redeemInviteCode(code);
      setMe(next);
      logEvent('invite_redeem_success');
    } catch (e) {
      const reason = redeemFailReason(e);
      setFailure(reason);
      logEvent('invite_redeem_fail', { reason });
    } finally {
      setBusy(false);
    }
  };

  // 초대받은 쪽 보상을 기다리는 중이면 그 문구를 먼저 보이고, 초대한 쪽 보상(reward_count)을 받았으면 받은 문구를 같이 보인다.
  const waiting = me.redeemed && !me.rewarded;
  const gotReward = me.rewarded || me.reward_count > 0;
  const statusLines = [waiting && t('invite.redeemed'), gotReward && t('invite.rewarded')].filter(
    (line): line is string => Boolean(line),
  );
  const statusText = statusLines.map((line) => (
    <Text key={line} style={[styles.status, celebrate && styles.celebrateText]}>
      {line}
    </Text>
  ));

  return (
    <View style={styles.card}>
      <View style={styles.head}>
        <Text style={styles.title}>{t('invite.title')}</Text>
        <Text style={styles.reward}>{t('invite.reward')}</Text>
        <Text style={styles.code} selectable>
          {t('invite.myCode', { code: me.code })}
        </Text>
      </View>
      <Button
        size="md"
        label={t('invite.share')}
        icon={<Feather name="user-plus" size={16} color={palette.onAccent} />}
        phLabel="invite_share_profile"
        onPress={() => void shareInvite(me.code, 'profile_top')}
      />
      {statusLines.length > 0 &&
        (celebrate ? (
          // 「동작 줄이기」를 켜 두면 ActyMotion 이 멈춘 그림으로 그린다.
          <View style={styles.celebrate}>
            <ActyMotion testID="invite-reward-acty" source={MASCOT.jump} size={MASCOT_SIZE.sm} kind="celebrate" />
            <View style={styles.celebrateLines}>{statusText}</View>
          </View>
        ) : (
          statusText
        ))}
      {me.can_redeem && (
        <View style={styles.redeem}>
          <TextField
            label={t('invite.redeemLabel')}
            placeholder={t('invite.redeemPlaceholder')}
            value={code}
            onChangeText={(text) => {
              setCode(cleanInviteCode(text));
              setFailure(null);
            }}
            charset="off"
            autoCapitalize="characters"
            autoCorrect={false}
            maxLength={12}
            editable={!busy}
            returnKeyType="done"
            onSubmitEditing={() => void submit()}
            error={failure ? t(FAIL_COPY[failure]) : null}
          />
          <View style={styles.redeemRow}>
            {me.redeem_until && (
              <Text style={styles.until}>
                {t('invite.redeemUntil', { date: formatKoreanDate(me.redeem_until, { month: 'long', day: 'numeric' }) })}
              </Text>
            )}
            <Button
              size="sm"
              label={t('invite.redeemSubmit')}
              loading={busy}
              loadingLabel={t('invite.redeemChecking')}
              disabled={!isInviteCode(code)}
              phLabel="invite_redeem_submit"
              onPress={() => void submit()}
            />
          </View>
        </View>
      )}
    </View>
  );
}

/** 리딩 끝 화면의 「친구 초대」 줄 — 보상 조건 한 줄과 [친구 초대하기]. */
export function InviteShareRow() {
  const [me, setMe] = useState<InviteMe | null>(null);

  useEffect(() => {
    let alive = true;
    loadInviteMe()
      .then((next) => alive && setMe(next))
      .catch(() => undefined);
    return () => {
      alive = false;
    };
  }, []);

  if (!me) return null;
  return (
    <View style={styles.row}>
      <Text style={styles.reward}>{t('invite.reward')}</Text>
      <TextButton
        tone="accent"
        label={t('invite.share')}
        icon={<Feather name="user-plus" size={16} color={palette.blueDeep} />}
        phLabel="invite_share_reading_done"
        onPress={() => void shareInvite(me.code, 'reading_done')}
      />
    </View>
  );
}

/**
 * Pro 화면 결제 버튼 위의 연한 파랑 띠(SOMA-1270) — 「돈 안 내고 써 보려면」, 보상 조건, 작은 [친구 초대하기]. 누르면 바로 공유 시트다.
 * Pro 화면이 이미 받은 구독 상태로 「아직 Pro 가 아님」을 확인한 뒤에만 그리므로(`proChecked`) 구독 상태를 다시 묻지 않는다.
 */
export function InviteProStrip({ proChecked = false }: { proChecked?: boolean }) {
  const code = useInviteOffer('pro', { checkPro: !proChecked });
  if (!code) return null;
  return (
    <View style={styles.strip}>
      <View style={styles.stripText}>
        <Text style={styles.stripTitle}>{t('invite.proStripTitle')}</Text>
        <Text style={styles.stripSub}>{t('invite.reward')}</Text>
      </View>
      <Button
        size="md"
        label={t('invite.share')}
        phLabel="invite_share_pro"
        style={styles.pill}
        onPress={() => void shareInvite(code, 'pro')}
      />
    </View>
  );
}

const LINE_COPY: Record<'reading_voice' | 'coaching_limit' | 'script_limit', string> = {
  reading_voice: 'invite.lineVoice',
  coaching_limit: 'invite.lineLimit',
  script_limit: 'invite.lineLimit',
};

/**
 * 가운데 글자 버튼 한 줄(SOMA-1270) — 리딩 Pro 목소리 안내 아래, 무료 코칭·대본 한도 확인창 버튼 아래. 누르면 Pro 화면 대신 바로
 * 공유 시트를 연다. 확인창 안에서는 `onShare`(useAfterDialog 의 closeThen)를 받아 확인창을 닫은 뒤에 연다.
 */
export function InviteLine({
  spot,
  disabled,
  onShare = (share) => share(),
}: {
  spot: keyof typeof LINE_COPY;
  disabled?: boolean;
  onShare?: (share: () => void) => void;
}) {
  const code = useInviteOffer(spot);
  if (!code) return null;
  return (
    <TextButton
      tone="accent"
      label={t(LINE_COPY[spot])}
      phLabel={`invite_share_${spot}`}
      disabled={disabled}
      onPress={() => onShare(() => void shareInvite(code, spot))}
    />
  );
}

const styles = StyleSheet.create({
  card: {
    gap: space[3],
    padding: space[4],
    borderRadius: radius.lg,
    borderWidth: 1,
    borderColor: palette.border,
    backgroundColor: palette.bg,
  },
  head: { gap: space[1] },
  title: { ...type.body1Bold, color: palette.text },
  reward: { ...type.body2, color: palette.textSub },
  code: { ...type.captionBold, color: palette.textMeta },
  status: { ...type.caption, color: palette.textSub },
  celebrate: { flexDirection: 'row', alignItems: 'center', gap: space[2] },
  celebrateLines: { flex: 1, gap: space[1] },
  celebrateText: { flexShrink: 1 },
  redeem: { gap: space[2] },
  redeemRow: { flexDirection: 'row', alignItems: 'center', justifyContent: 'flex-end', gap: space[2] },
  until: { flex: 1, ...type.caption, color: palette.textMeta },
  row: { alignItems: 'center', gap: space[1] },
  strip: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[3],
    paddingVertical: space[3],
    paddingHorizontal: space[4],
    borderRadius: radius.lg,
    backgroundColor: palette.blueSoft,
  },
  stripText: { flex: 1, gap: 2 },
  stripTitle: { ...type.body2Bold, color: palette.blueDeep },
  stripSub: { ...type.caption, color: palette.textSub },
  // 띠 안의 작은 알약 — 연한 파랑 위라 sm(같은 연한 파랑) 대신 파랑을 쓰고 높이만 32로 줄인다.
  pill: { height: 32, borderRadius: radius.full, paddingHorizontal: space[3] },
});
