package com.boaz.backend.domain.member.dto.request;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.BeanProperty;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.deser.ContextualDeserializer;
import org.openapitools.jackson.nullable.JsonNullable;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;

/** 회원 요청 필드의 JSON 타입을 변환 전에 검사한다. */
final class MemberRequestValueDeserializer extends JsonDeserializer<Object> implements ContextualDeserializer {

    private static final Pattern DATE_FORMAT = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");

    private final JavaType valueType;
    private final boolean nullablePatch;

    MemberRequestValueDeserializer() {
        this(null, false);
    }

    private MemberRequestValueDeserializer(JavaType valueType, boolean nullablePatch) {
        this.valueType = valueType;
        this.nullablePatch = nullablePatch;
    }

    @Override
    public JsonDeserializer<?> createContextual(DeserializationContext context, BeanProperty property) {
        JavaType fieldType = property.getType();
        if (fieldType.hasRawClass(JsonNullable.class)) {
            return new MemberRequestValueDeserializer(fieldType.getReferencedType(), true);
        }
        return new MemberRequestValueDeserializer(fieldType, false);
    }

    @Override
    public Object deserialize(JsonParser parser, DeserializationContext context) throws IOException {
        Object value = readValue(parser, context);
        return nullablePatch ? JsonNullable.of(value) : value;
    }

    @Override
    public Object getNullValue(DeserializationContext context) {
        return nullablePatch ? JsonNullable.of(null) : null;
    }

    private Object readValue(JsonParser parser, DeserializationContext context) throws IOException {
        Class<?> type = valueType.getRawClass();
        if (type == LocalDate.class) {
            return readDate(parser, context);
        }
        if (parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
            if (type == Integer.class) {
                return parser.getIntValue();
            }
            if (type == Long.class) {
                return parser.getLongValue();
            }
        }
        if (type.isEnum() && parser.hasToken(JsonToken.VALUE_STRING)) {
            String name = parser.getText();
            for (Object constant : type.getEnumConstants()) {
                if (((Enum<?>) constant).name().equals(name)) {
                    return constant;
                }
            }
        }
        return context.reportInputMismatch(valueType, "Expected an integer or a supported enum name for %s",
                type.getSimpleName());
    }

    private LocalDate readDate(JsonParser parser, DeserializationContext context) throws IOException {
        if (parser.hasToken(JsonToken.VALUE_STRING)) {
            String date = parser.getText();
            if (DATE_FORMAT.matcher(date).matches()) {
                try {
                    return LocalDate.parse(date);
                } catch (DateTimeParseException e) {
                    return context.reportInputMismatch(valueType, "Expected a valid date in YYYY-MM-DD format");
                }
            }
        }
        return context.reportInputMismatch(valueType, "Expected a date string in YYYY-MM-DD format");
    }
}
