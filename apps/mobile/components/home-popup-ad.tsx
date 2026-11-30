import { useIsFocused } from '@react-navigation/native';
import { Image } from 'expo-image';
import { useEffect, useRef, useState, useSyncExternalStore } from 'react';
import { Linking, Modal, Pressable, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { Button, TextButton } from '@/components/ui/buttons';
import { palette } from '@/constants/palette';
import { radius, space } from '@/constants/tokens';
import {
  AD_LABEL,
  AD_SIZES,
  claimHomePopupRequest,
  isHttpLink,
  posterShownInThisLaunch,
  renderableKind,
  shouldRequestSlot,
  type AdCreative,
} from '@/lib/ads';
import { api } from '@/lib/api';
import { isKorean, translate as t } from '@/lib/i18n';
import { getFirstTimeState, subscribeFirstTimeState } from '@/lib/practice/first-time';

const SLOT = 'home_popup';
const POPUP = AD_SIZES.POPUP;

/**
 * 홈 팝업 광고(SOMA-1191). 홈 탭에 들어왔을 때 서버(GET /v2/ads?slot=home_popup)가 DIRECT 를 주면 화면 가운데 팝업으로 광고 이미지를 띄운다.
 *
 * - 공지 포스터가 띄울 것이 없다고 정해진 뒤(posterDecision 'none')에만, 앱 실행 한 번에 한 번만 묻는다. 이번 실행에서 포스터가 떴으면 묻지 않는다.
 * - 첫 사용자로 확인됐으면 묻지 않는다. 받기 실패·NONE·그릴 수 없는 응답이면 아무것도 띄우지 않는다(스피너 없음).
 * - 이미지가 그려지면 노출, 이미지나 「자세히 보기」를 누르면 클릭을 남기고 광고주 링크를 앱 밖 브라우저로 연다.
 * - 생김새는 공지 포스터(announcement-poster) 카드를 따른다: 어두운 바탕 위 흰 카드, 세로형 이미지 위 「광고」 표시, 아래 버튼.
 */
export function HomePopupAd({ posterDecision, blocked = false, onOpenChange }: {
  posterDecision: 'pending' | 'shown' | 'none';
  /** 홈의 다른 겹침(안내·축하 화면 등)이 떠 있거나 뜰 차례면 true — 그동안 묻지 않는다. */
  blocked?: boolean;
  /** 팝업이 열리고 닫힐 때 알린다 — 홈이 그동안 공지 포스터를 막는 데 쓴다. */
  onOpenChange?: (open: boolean) => void;
}) {
  const insets = useSafeAreaInsets();
  const focused = useIsFocused();
  const firstTime = useSyncExternalStore(subscribeFirstTimeState, getFirstTimeState, getFirstTimeState);
  const [ad, setAd] = useState<AdCreative | null>(null);
  const [visible, setVisible] = useState(false);
  const impressed = useRef(false);
  const mounted = useRef(true);
  useEffect(() => () => { mounted.current = false; }, []);

  useEffect(() => {
    if (posterDecision !== 'none' || blocked || !focused || !shouldRequestSlot(firstTime)) return;
    if (!claimHomePopupRequest()) return;
    api
      .getAdSlot(SLOT)
      .then((pick) => {
        if (!mounted.current || posterShownInThisLaunch()) return;
        if (renderableKind(pick, { korean: isKorean() }) !== 'DIRECT' || !pick.ad) return;
        setAd(pick.ad);
        setVisible(true);
      })
      .catch(() => undefined);
  }, [posterDecision, blocked, focused, firstTime]);

  useEffect(() => {
    onOpenChange?.(visible);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [visible]);

  if (!ad) return null;

  const close = () => setVisible(false);
  const onImpression = () => {
    if (impressed.current) return;
    impressed.current = true;
    api.recordAdEvent(ad.id, SLOT, 'impression').catch(() => undefined);
  };
  const open = () => {
    api.recordAdEvent(ad.id, SLOT, 'click').catch(() => undefined);
    setVisible(false);
    if (isHttpLink(ad.link_url)) Linking.openURL(ad.link_url).catch(() => undefined);
  };

  return (
    <Modal visible={visible} animationType="fade" transparent onRequestClose={close} statusBarTranslucent>
      <View style={styles.backdrop}>
        <View style={[styles.card, { marginTop: insets.top, marginBottom: insets.bottom }]}>
          <Pressable
            onPress={open}
            accessibilityRole="button"
            accessibilityLabel={`광고 ${ad.advertiser_name ?? ad.headline ?? ''}`.trim()}
            ph-label={`ad_${SLOT}`}
            style={styles.art}
          >
            <Image
              source={{ uri: ad.image_url! }}
              style={StyleSheet.absoluteFill}
              contentFit="cover"
              cachePolicy="memory-disk"
              onLoad={onImpression}
              onError={close}
            />
            <View style={styles.label} pointerEvents="none">
              <Text style={styles.labelText}>{t('common.adLabel')}</Text>
            </View>
          </Pressable>
          <View style={styles.content}>
            <Button onPress={open} label={t('common.adDetails')} />
            <View style={styles.footer}>
              <TextButton onPress={close} accessibilityLabel={t('common.close')} phLabel="home_popup_ad_close" label={t('common.close')} />
            </View>
          </View>
        </View>
      </View>
    </Modal>
  );
}

const styles = StyleSheet.create({
  backdrop: { flex: 1, backgroundColor: palette.scrim, justifyContent: 'center', paddingHorizontal: space[6] },
  card: { borderRadius: radius.xl, backgroundColor: palette.bg, overflow: 'hidden' },
  art: { width: '100%', aspectRatio: POPUP.width / POPUP.height, backgroundColor: palette.bgSoft },
  content: { paddingHorizontal: space[6], paddingTop: space[4], paddingBottom: space[2] },
  footer: { flexDirection: 'row', justifyContent: 'flex-end', marginTop: space[1] },
  label: {
    position: 'absolute',
    top: AD_LABEL.inset,
    right: AD_LABEL.inset,
    backgroundColor: AD_LABEL.background,
    borderRadius: AD_LABEL.radius,
    paddingHorizontal: 5,
    paddingVertical: 1,
  },
  labelText: { color: palette.onAccent, fontSize: AD_LABEL.fontSize, fontFamily: 'Pretendard-SemiBold' },
});
