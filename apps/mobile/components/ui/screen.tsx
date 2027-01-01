import { useRouter } from 'expo-router';
import type { ComponentProps, ReactNode } from 'react';
import { StyleSheet } from 'react-native';
import { SafeAreaView, type Edge } from 'react-native-safe-area-context';

import { NavBackButton, NavHeader } from '@/components/ui/nav-header';
import { palette } from '@/constants/palette';

/**
 * 화면 껍데기 — 안전 영역과 바탕색, 머리(NavHeader). 왼쪽 꺾쇠는 앞 화면으로 돌아가고, 다르게 할 것만 `back` 에 적는다.
 * 머리가 NavHeader 가 아니면 `header` 로 넘긴다(머리가 없는 화면은 null).
 */
export function Screen({
  title,
  right,
  back,
  header,
  edges = ['top', 'bottom'],
  children,
}: {
  title?: string;
  right?: ReactNode;
  back?: Partial<ComponentProps<typeof NavBackButton>>;
  header?: ReactNode;
  edges?: readonly Edge[];
  children: ReactNode;
}) {
  const router = useRouter();
  return (
    <SafeAreaView style={styles.safe} edges={edges}>
      {header === undefined ? (
        <NavHeader title={title} left={<NavBackButton onPress={() => router.back()} {...back} />} right={right} />
      ) : (
        header
      )}
      {children}
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({ safe: { flex: 1, backgroundColor: palette.bg } });
