package com.boaz.backend.domain.attendance.dto.request;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.BeanProperty;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.deser.ContextualDeserializer;
import org.openapitools.jackson.nullable.JsonNullable;

import java.io.IOException;

/**
 * 출결 요청 필드의 JSON 타입을 변환 전에 검사한다. Jackson 기본 동작은 {@code "100"}을 Long으로,
 * {@code "true"}를 Boolean으로, 숫자를 enum 순번으로 바꿔 받아들이는데, 이런 값을 400으로 거부한다.
 */
final class AttendanceRequestValueDeserializer extends JsonDeserializer<Object> implements ContextualDeserializer {

    private final JavaType valueType;
    private final boolean nullablePatch;

    AttendanceRequestValueDeserializer() {
        this(null, false);
    }

    private AttendanceRequestValueDeserializer(JavaType valueType, boolean nullablePatch) {
        this.valueType = valueType;
        this.nullablePatch = nullablePatch;
    }

    @Override
    public JsonDeserializer<?> createContextual(DeserializationContext context, BeanProperty property) {
        JavaType fieldType = property.getType();
        if (fieldType.hasRawClass(JsonNullable.class)) {
            return new AttendanceRequestValueDeserializer(fieldType.getReferencedType(), true);
        }
        return new AttendanceRequestValueDeserializer(fieldType, false);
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
        if (type == Long.class && parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
            return parser.getLongValue();
        }
        if (type == Boolean.class && parser.currentToken().isBoolean()) {
            return parser.getBooleanValue();
        }
        if (type.isEnum() && parser.hasToken(JsonToken.VALUE_STRING)) {
            String name = parser.getText();
            for (Object constant : type.getEnumConstants()) {
                if (((Enum<?>) constant).name().equals(name)) {
                    return constant;
                }
            }
        }
        return context.reportInputMismatch(valueType, "Expected a %s value", type.getSimpleName());
    }
}
