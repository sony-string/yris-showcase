package com.yris.admin.review.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.review.service.FactCommandSummary.Subject;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** 사실 목록 명령의 사유 머리말 — 명령 이력만 읽고도 무엇을 했는지 알 수 있는 꼴. */
class FactCommandSummaryTest {

  private final ObjectMapper objectMapper = new ObjectMapper();
  private final Subject subject = new Subject(7, "인물 관계도", "21:character:eren", "Eren Yeager");

  @Test
  @DisplayName("고치기 — 단위·출처·회차·블록·대상(이름)·항목·필드별 지금 → 새 값·대신한 수·사유")
  void correction() {
    Map<String, JsonNode> current = new LinkedHashMap<>();
    current.put("lineTag", objectMapper.readTree("\"Affinity\""));
    Map<String, JsonNode> next = new LinkedHashMap<>();
    next.put("lineTag", objectMapper.readTree("\"Hostility\""));
    next.put("description", objectMapper.readTree("\"New\""));

    assertThat(
            FactCommandSummary.correction(
                objectMapper, subject, "characters.0.relations.2", current, next, 2, "사유"))
        .isEqualTo(
            "[원천 사실 고치기 · 사실 목록] 7화 · 인물 관계도 · 대상 21:character:eren(Eren Yeager)"
                + " · 항목 characters.0.relations.2 · lineTag: \"Affinity\" → \"Hostility\""
                + " · description: (없음) → \"New\" · 대신한 명령 2건 | 사유: 사유");
  }

  @Test
  @DisplayName("값은 80자에서 자르고, 사유가 없으면 「(없음)」이다")
  void clipsValuesAndMarksMissingReason() {
    String header =
        FactCommandSummary.correction(
            objectMapper,
            new Subject(5, "회차별 요약", "21:summary:5", "21:summary:5"),
            "",
            Map.of(),
            Map.of("synopsisText", objectMapper.readTree("\"" + "x".repeat(200) + "\"")),
            0,
            null);

    assertThat(header)
        .startsWith("[원천 사실 고치기 · 사실 목록] 5화 · 회차별 요약 · 대상 21:summary:5 · 사실 자체 · ")
        .contains("\"" + "x".repeat(79) + "…")
        .endsWith(" | 사유: (없음)")
        .doesNotContain("대신한");
  }

  @Test
  @DisplayName("삭제 셋 — 항목·회차 사실·대상 전체(카드 삭제, 경계 표기)")
  void removals() {
    assertThat(FactCommandSummary.itemRemoval(subject, "characters.0.relations.1", 0, "r"))
        .isEqualTo(
            "[항목 삭제 · 사실 목록] 7화 · 인물 관계도 · 대상 21:character:eren(Eren Yeager)"
                + " · 항목 characters.0.relations.1 | 사유: r");
    assertThat(FactCommandSummary.factRemoval(subject, 1, "r"))
        .isEqualTo(
            "[회차 사실 삭제 · 사실 목록] 7화 · 인물 관계도 · 대상 21:character:eren(Eren Yeager)"
                + " · 대신한 명령 1건 | 사유: r");
    assertThat(FactCommandSummary.subjectRemoval(subject, 15, 0, "r"))
        .isEqualTo(
            "[카드 삭제 · 사실 목록] 인물 관계도 · 대상 21:character:eren(Eren Yeager)"
                + " · 대상 경계 15화까지 | 사유: r");
  }
}
