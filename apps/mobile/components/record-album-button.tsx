import Feather from '@expo/vector-icons/Feather';
import { Image } from 'expo-image';
import { Pressable, StyleSheet } from 'react-native';

import { palette } from '@/constants/palette';
import { radius } from '@/constants/tokens';
import { useLoad } from '@/hooks/use-load';
import { api } from '@/lib/api';
import { translate as t } from '@/lib/i18n';
import { signedImage } from '@/lib/signed-image';

/** 촬영 화면 왼쪽 아래 앨범 버튼(pen record-video 「upload · 최근 영상」). 누르면 사진첩에서 영상을 고른다. */
/** hidden 이면(녹화 중) 자리를 둔 채 보이지 않고 눌리지 않으며 화면 읽기에서도 빠진다. */
export function RecordAlbumButton({ onPress, hidden = false }: { onPress: () => void; hidden?: boolean }) {
  // 사진첩은 권한 확인만으로 iOS 팝업이 뜬다. 보관함의 최근 사진만 쓰고 못 받으면 아이콘을 보인다.
  const { data: poster } = useLoad('all', async () => {
    const { videos } = await api.listVideos('all');
    const uri = videos.find((v) => !v.purged_at && v.poster_url)?.poster_url;
    return uri ? signedImage(uri) : null;
  });
  return (
    <Pressable
      style={[styles.album, hidden && styles.hidden]}
      onPress={onPress}
      disabled={hidden}
      accessibilityElementsHidden={hidden}
      importantForAccessibility={hidden ? 'no-hide-descendants' : 'auto'}
      accessibilityRole="button"
      accessibilityLabel={t('record.album')}
      ph-label="record_gallery">
      {poster ? (
        <Image source={poster} style={styles.thumb} contentFit="cover" accessibilityIgnoresInvertColors />
      ) : (
        <Feather name="image" size={22} color={palette.onAccent} />
      )}
    </Pressable>
  );
}

const styles = StyleSheet.create({
  album: {
    width: 44,
    height: 44,
    borderRadius: radius.md,
    borderWidth: 1,
    borderColor: palette.onAccent,
    backgroundColor: palette.scrim,
    alignItems: 'center',
    justifyContent: 'center',
    overflow: 'hidden',
  },
  thumb: { width: '100%', height: '100%' },
  hidden: { opacity: 0 },
});
