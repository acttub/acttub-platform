package com.acttub.actingapi.platform.config;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.function.Function;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.deser.std.StdDeserializer;

/**
 * Pydantic의 정수 입력 규칙처럼 소수부가 정확히 0인 JSON float만 정수로 허용한다.
 * Jackson의 {@code ACCEPT_FLOAT_AS_INT} 기본값은 12.5까지 12로 잘라 버리므로 쓸 수 없다.
 *
 * <p>글자 수와 정수부 자릿수를 <b>펼치기 전에</b> 잰다. 지수 표기는 짧은 글자로 아주 긴 정수를 적을 수 있어, 펼친 다음 범위를
 * 견주면 이미 늦다.
 */
final class ExactIntegerDeserializer<T extends Number> extends StdDeserializer<T> {
    /** 숫자 글자의 상한. 숫자 토큰은 Jackson 이 같은 길이로 막고, 문자열로 온 숫자는 여기서 막는다. */
    private static final int MAX_LENGTH = 1000;

    private final BigInteger minimum;
    private final BigInteger maximum;
    private final int maxDigits;
    private final Function<BigInteger, T> converter;

    ExactIntegerDeserializer(
            Class<T> type,
            BigInteger minimum,
            BigInteger maximum,
            Function<BigInteger, T> converter) {
        super(type);
        this.minimum = minimum;
        this.maximum = maximum;
        this.maxDigits = maximum == null ? MAX_LENGTH : maximum.toString().length();
        this.converter = converter;
    }

    @Override
    public T deserialize(JsonParser parser, DeserializationContext context) {
        Object input;
        BigDecimal decimal;
        JsonToken token = parser.currentToken();
        try {
            if (token == JsonToken.VALUE_NUMBER_INT || token == JsonToken.VALUE_NUMBER_FLOAT) {
                decimal = parser.getDecimalValue();
                input = parser.getNumberValue();
            } else if (token == JsonToken.VALUE_STRING) {
                input = parser.getString();
                String text = parser.getString().strip();
                if (text.length() > MAX_LENGTH) {
                    throw invalid(parser, input);
                }
                decimal = new BigDecimal(text);
            } else {
                input = parser.readValueAs(Object.class);
                throw invalid(parser, input);
            }

            BigInteger integer = exact(decimal);
            if ((minimum != null && integer.compareTo(minimum) < 0)
                    || (maximum != null && integer.compareTo(maximum) > 0)) {
                throw invalid(parser, input);
            }
            return converter.apply(integer);
        } catch (ArithmeticException | NumberFormatException exception) {
            input = token == JsonToken.VALUE_STRING ? parser.getString() : parser.getNumberValue();
            throw invalid(parser, input);
        }
    }

    /** @throws ArithmeticException 소수부가 있거나 이 타입이 담을 수 있는 자릿수를 넘는다 */
    private BigInteger exact(BigDecimal decimal) {
        if (decimal.signum() == 0) {
            return BigInteger.ZERO;
        }
        // 1 보다 작으면(0 은 위에서 걸렀다) 소수부가 있다. 자릿수가 이 안이면 펼쳐도 짧다.
        long digits = (long) decimal.precision() - decimal.scale();
        if (digits < 1 || digits > maxDigits) {
            throw new ArithmeticException("not an integer within " + maxDigits + " digits");
        }
        return decimal.toBigIntegerExact();
    }

    private InvalidFormatException invalid(JsonParser parser, Object input) {
        return InvalidFormatException.from(
                parser,
                "Input cannot be represented as an exact " + handledType().getSimpleName(),
                input,
                handledType());
    }

    static ExactIntegerDeserializer<Byte> bytes() {
        return new ExactIntegerDeserializer<>(
                Byte.class,
                BigInteger.valueOf(Byte.MIN_VALUE),
                BigInteger.valueOf(Byte.MAX_VALUE),
                BigInteger::byteValueExact);
    }

    static ExactIntegerDeserializer<Short> shorts() {
        return new ExactIntegerDeserializer<>(
                Short.class,
                BigInteger.valueOf(Short.MIN_VALUE),
                BigInteger.valueOf(Short.MAX_VALUE),
                BigInteger::shortValueExact);
    }

    static ExactIntegerDeserializer<Integer> integers() {
        return new ExactIntegerDeserializer<>(
                Integer.class,
                BigInteger.valueOf(Integer.MIN_VALUE),
                BigInteger.valueOf(Integer.MAX_VALUE),
                BigInteger::intValueExact);
    }

    static ExactIntegerDeserializer<Long> longs() {
        return new ExactIntegerDeserializer<>(
                Long.class,
                BigInteger.valueOf(Long.MIN_VALUE),
                BigInteger.valueOf(Long.MAX_VALUE),
                BigInteger::longValueExact);
    }

    static ExactIntegerDeserializer<BigInteger> bigIntegers() {
        return new ExactIntegerDeserializer<>(BigInteger.class, null, null, Function.identity());
    }
}
