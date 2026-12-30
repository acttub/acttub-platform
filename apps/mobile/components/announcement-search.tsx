import Feather from '@expo/vector-icons/Feather';
import { StyleSheet, TextInput, View } from 'react-native';

import { palette } from '@/constants/palette';
import { radius, space, type } from '@/constants/tokens';
import { sanitizeInput } from '@/lib/practice/readable-text';

type Props = {
  value: string;
  onChange: (query: string) => void;
  placeholder: string;
  inline?: boolean;
};

/** 입시에서는 한 줄 전체, 오디션에서는 칩 옆에 놓는다. */
export function BoardSearch({ value, onChange, placeholder, inline }: Props) {
  return (
    <View style={[styles.box, inline && styles.inline]}>
      <Feather name="search" size={15} color={palette.iconFaint} />
      <TextInput
        style={styles.search}
        value={value}
        onChangeText={(text) => onChange(sanitizeInput(text))}
        placeholder={placeholder}
        placeholderTextColor={palette.textMeta}
        {...(inline && { returnKeyType: 'search' as const, clearButtonMode: 'while-editing' as const })}
      />
    </View>
  );
}

const styles = StyleSheet.create({
  box: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: space[2],
    paddingHorizontal: space[4],
    height: 48,
    borderRadius: radius.md,
    backgroundColor: palette.bg,
    borderWidth: 1,
    borderColor: palette.border,
  },
  // 높이는 칩과 맞추고 폭은 「제목·출연료·출처 검색」이 다 보이는 만큼이다.
  inline: { width: 216, height: 40 },
  search: { flex: 1, ...type.body1, lineHeight: undefined, color: palette.text },
});
