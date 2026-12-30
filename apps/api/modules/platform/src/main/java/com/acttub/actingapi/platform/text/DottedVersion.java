package com.acttub.actingapi.platform.text;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.OptionalInt;
import java.util.regex.Pattern;

/** {@code 1.2.3} 처럼 점으로 이은 숫자 버전. 숫자끼리 견준다({@code 0.1.10 > 0.1.9}). */
public final class DottedVersion {

    /** 유효한 버전보다 넉넉한 길이. 긴 값은 정규식에 넘기지 않는다. */
    private static final int MAX_LENGTH = 64;
    private static final Pattern PATTERN = Pattern.compile("[0-9]++(?:\\.[0-9]++)*+");

    private DottedVersion() {
    }

    public static boolean valid(String value) {
        return value != null && value.length() <= MAX_LENGTH && PATTERN.matcher(value).matches();
    }

    /** {@code left} 가 낮으면 음수, 같으면 0, 높으면 양수. 모자란 자리는 0 이다. 하나라도 버전이 아니면 비어 있다. */
    public static OptionalInt compare(String left, String right) {
        if (!valid(left) || !valid(right)) {
            return OptionalInt.empty();
        }
        BigInteger[] a = parts(left);
        BigInteger[] b = parts(right);
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int compared = (i < a.length ? a[i] : BigInteger.ZERO).compareTo(i < b.length ? b[i] : BigInteger.ZERO);
            if (compared != 0) {
                return OptionalInt.of(compared);
            }
        }
        return OptionalInt.of(0);
    }

    private static BigInteger[] parts(String value) {
        return Arrays.stream(value.split("\\.")).map(BigInteger::new).toArray(BigInteger[]::new);
    }
}
