package com.yris.cowatch.common.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** 본문 파싱 실패의 detail에 싣는 칸 경로 — 요청 DTO의 속성 이름 모양일 때만 싣는다. */
class GlobalExceptionHandlerFieldTest {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  /**
   * 안쪽 목록이 있는 본문.
   *
   * @param items 목록
   */
  record Outer(List<Inner> items) {}

  /**
   * 목록 항목.
   *
   * @param count 정수 칸
   */
  record Inner(Long count) {}

  @Test
  @DisplayName("안쪽 목록 항목의 칸이면 점과 대괄호로 이은 경로다")
  void joinsNestedPath() {
    Throwable failure =
        catchThrowable(() -> JSON.readValue("{\"items\": [{\"count\": {}}]}", Outer.class));

    assertThat(GlobalExceptionHandler.mismatchedField(failure)).isEqualTo("items[0].count");
  }

  @Test
  @DisplayName("경로에 속성 이름 모양이 아닌 키(보낸 쪽이 정한 맵 키)가 있으면 칸 이름을 싣지 않는다")
  void dropsClientChosenKeys() {
    Throwable failure =
        catchThrowable(
            () ->
                JSON.readValue(
                    "{\"<b>secret key</b>\": {}}", new TypeReference<Map<String, Long>>() {}));

    assertThat(GlobalExceptionHandler.mismatchedField(failure)).isNull();
  }

  @Test
  @DisplayName("값 불일치가 아닌 실패(문법 오류)면 칸 이름이 없다")
  void noFieldForSyntaxError() {
    Throwable failure = catchThrowable(() -> JSON.readValue("{\"items\": ", Outer.class));

    assertThat(GlobalExceptionHandler.mismatchedField(failure)).isNull();
  }
}
