package com.yris.cowatch.chat.dto.api.external.request;

import jakarta.validation.constraints.NotNull;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * 클린챗 설정 저장 본문 {@code {"enabled": true}}. 모르는 필드는 무시한다.
 *
 * @param enabled 클린챗 켜짐 — JSON {@code true}·{@code false}만. 없음·null은 검증이, 문자열·숫자는 {@link
 *     StrictBoolean}이 {@code invalid-request}로 막는다
 */
public record CleanbotSettingRequest(
    @NotNull @JsonDeserialize(using = CleanbotSettingRequest.StrictBoolean.class) Boolean enabled) {

  /**
   * JSON 불리언만 받는다. Jackson 기본은 문자열 {@code "true"}·숫자 {@code 1}을 불리언으로 바꿔 받는데, 이 필드에서만 끈다 — 전역 설정을
   * 바꾸면 다른 엔드포인트에 번진다.
   */
  static final class StrictBoolean extends ValueDeserializer<Boolean> {

    @Override
    public Boolean deserialize(JsonParser parser, DeserializationContext context) {
      JsonToken token = parser.currentToken();
      if (token == JsonToken.VALUE_TRUE || token == JsonToken.VALUE_FALSE) {
        return token == JsonToken.VALUE_TRUE;
      }
      return (Boolean) context.handleUnexpectedToken(Boolean.class, parser);
    }
  }
}
