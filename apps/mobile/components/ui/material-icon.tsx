import createIconSet from '@expo/vector-icons/createIconSet';

/**
 * MaterialCommunityIcons 가운데 앱이 쓰는 아홉 개. 원래 글꼴(1.3MB)을 통째로 싣지 않으려고 줄인 글꼴을 쓴다.
 * 아이콘을 더할 때는 scripts/build-fonts.py 의 ICONS 에도 넣고 글꼴을 다시 만든다.
 */
export const MaterialIcon = createIconSet(
  {
    'account-outline': 0xf0013,
    'auto-fix': 0xf0068,
    'bookmark-check': 0xf00c1,
    'chevron-right': 0xf0142,
    creation: 0xf0674,
    'crown-outline': 0xf11d0,
    heart: 0xf02d1,
    'star-four-points': 0xf0ae2,
    waveform: 0xf147d,
  },
  'acttub-material-icons',
  require('@/assets/fonts/MaterialCommunityIcons.subset.ttf'),
);
