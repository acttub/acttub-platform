import { useRouter } from 'expo-router';
import { StyleSheet } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';

import { AdmissionsBoard } from '@/components/admissions-board';
import { NavHeader, NavIconButton } from '@/components/ui/nav-header';
import { palette } from '@/constants/palette';

/** 연기 입시 정보 — 홈의 「연기 입시」 칸에서 들어온다. 본문은 커뮤니티 탭 「입시」 분류와 같은 AdmissionsBoard 다. */
export default function AdmissionsScreen() {
  const router = useRouter();
  return (
    <SafeAreaView style={styles.safe} edges={['top']}>
      <NavHeader
        title={'연기 입시 정보'}
        left={<NavIconButton icon="chevron-left" label={'뒤로'} phLabel="admissions_back" onPress={() => router.back()} />}
      />
      <AdmissionsBoard bottomSpace={0} />
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safe: { flex: 1, backgroundColor: palette.bg },
});
