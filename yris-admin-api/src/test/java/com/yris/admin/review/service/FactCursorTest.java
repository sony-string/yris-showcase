package com.yris.admin.review.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yris.admin.common.exception.ErrorCode;
import com.yris.admin.review.exception.ReviewException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

/**
 * 사실 목록 커서·대상 순서 — 쪽을 넘겨도 대상이 빠지거나 겹치지 않는가.
 *
 * <p>커서는 순서의 한 자리라 둘을 함께 본다. 커서가 순서의 축 하나라도 잃으면 다음 쪽이 엉뚱한 자리에서 시작한다.
 */
class FactCursorTest {

  private final ObjectMapper objectMapper = new ObjectMapper();

  @Test
  @DisplayName("싼 커서를 풀면 같은 자리다 — 한글 키 포함")
  void roundTrips() {
    FactSubjectOrder position = new FactSubjectOrder(0, 7, "character-graph", "21:character:미카사");

    String cursor = FactCursor.encode(objectMapper, position);

    assertThat(cursor).doesNotContain("=", "+", "/");
    assertThat(FactCursor.decode(objectMapper, cursor)).isEqualTo(position);
  }

  @Test
  @DisplayName("생략은 첫 쪽이다")
  void blankIsFirstPage() {
    assertThat(FactCursor.decode(objectMapper, null)).isNull();
    assertThat(FactCursor.decode(objectMapper, " ")).isNull();
  }

  /** 정렬 축이 바뀐 옛 커서를 조용히 받으면 다른 자리에서 이어진다 — 판본이 다르면 거절한다. */
  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {
        "***",
        "bm90LWpzb24",
        "{\"v\": 2, \"r\": 0, \"e\": 1, \"bk\": \"timeline\", \"k\": \"k\"}",
        "{\"v\": 1, \"r\": \"0\", \"e\": 1, \"bk\": \"timeline\", \"k\": \"k\"}",
        "{\"v\": 1, \"r\": 0, \"e\": 1, \"bk\": \"timeline\"}",
        "[1]"
      })
  @DisplayName("풀 수 없으면 400 invalid-query다")
  void rejectsUndecodable(String raw) {
    String cursor =
        raw.startsWith("{") || raw.startsWith("[")
            ? Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(raw.getBytes(StandardCharsets.UTF_8))
            : raw;

    assertThatThrownBy(() -> FactCursor.decode(objectMapper, cursor))
        .isInstanceOfSatisfying(
            ReviewException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_QUERY));
  }

  @Test
  @DisplayName("순서 — 위험 먼저, 그다음 첫 회차·블록 계약 순서·대표 키")
  void ordersSubjects() {
    FactSubjectOrder riskyLate = new FactSubjectOrder(0, 9, "timeline", "a");
    FactSubjectOrder safeEarly = new FactSubjectOrder(1, 1, "episode-summary", "a");
    FactSubjectOrder summary = new FactSubjectOrder(1, 2, "episode-summary", "z");
    FactSubjectOrder graph = new FactSubjectOrder(1, 2, "character-graph", "a");
    FactSubjectOrder graphB = new FactSubjectOrder(1, 2, "character-graph", "b");
    FactSubjectOrder unknown = new FactSubjectOrder(1, 2, "zz-future", "a");
    List<FactSubjectOrder> subjects =
        new ArrayList<>(List.of(unknown, graphB, summary, safeEarly, graph, riskyLate));

    subjects.sort(FactSubjectOrder.COMPARATOR);

    assertThat(subjects).containsExactly(riskyLate, safeEarly, summary, graph, graphB, unknown);
  }
}
