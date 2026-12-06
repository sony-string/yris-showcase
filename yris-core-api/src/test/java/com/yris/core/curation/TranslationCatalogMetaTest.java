package com.yris.core.curation;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.testsupport.PostgresDataJpaTest;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * GC 트리거·감사 뷰의 <strong>카탈로그 대조 메타테스트</strong>.
 *
 * <p>새 저작 필드를 추가할 때의 비용은 "포인터 컬럼 + FK + UNIQUE(공통) + {@code CREATE TRIGGER} 2개"인데, 마지막 하나를 빠뜨려도
 * <strong>아무 증상이 없다</strong> — 조회는 멀쩡하고 번역 행만 조용히 샌다. 그래서 데이터 모델 결정이 이렇게 못박아 뒀다: "트리거 등록 누락은 무증상이
 * 유일한 약점이라, 카탈로그 대조 메타테스트가 이 슬라이스의 산출물 중 트리거보다 중요하다."
 *
 * <p>그 요구를 지키려고 이 테스트는 트리거 목록을 손으로 나열하지 않는다. <strong>카탈로그에서 포인터 컬럼(= {@code translation}을 참조하는 FK
 * 컬럼)을 먼저 뽑고</strong>, 그 목록을 트리거·뷰 정의와 대조한다. 포인터 컬럼이 늘면 이 테스트가 저절로 그것까지 요구한다.
 *
 * <p><strong>트리거 인자 규약</strong>: GC 트리거는 대상 포인터 컬럼명을 트리거 인자로 받는다. 인자로 실려 있어야 {@code
 * pg_get_triggerdef}만으로 "이 컬럼이 실제로 회수 대상인가"를 기계가 대조할 수 있다 — 트리거 이름 규칙에만 기대면 이름을 잘못 지은 순간 대조가 조용히 눈이
 * 먼다.
 */
@PostgresDataJpaTest
class TranslationCatalogMetaTest {

  /**
   * {@code translation}을 참조하는 FK 컬럼 = 포인터 컬럼.
   *
   * <p>{@code conkey}는 제약을 구성하는 컬럼 번호 배열이라 {@code unnest} 후 {@code pg_attribute}로 이름을 되짚는다. 복합 FK가
   * 생겨도 컬럼 단위로 풀린다.
   */
  private static final String POINTER_COLUMNS =
      """
      SELECT c.conrelid::regclass::text AS table_name, a.attname AS column_name
        FROM pg_constraint c
        JOIN LATERAL unnest(c.conkey) AS k(attnum) ON true
        JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = k.attnum
       WHERE c.contype = 'f'
         AND c.confrelid = 'translation'::regclass
       ORDER BY 1, 2
      """;

  /** {@code tgisinternal}은 FK가 내부적으로 만드는 트리거다 — 사람이 쓴 트리거만 남긴다. */
  private static final String USER_TRIGGERS =
      """
      SELECT t.tgrelid::regclass::text AS table_name, pg_get_triggerdef(t.oid) AS definition
        FROM pg_trigger t
       WHERE NOT t.tgisinternal
      """;

  /** {@code pg_get_triggerdef} 출력에서 컬럼 목록이 시작되는 지점(소문자 기준). */
  private static final String UPDATE_OF = "update of ";

  @Autowired private JdbcTemplate jdbcTemplate;

  /**
   * <strong>센티널</strong> — 아래 대조 테스트들은 포인터 컬럼 목록을 순회하므로, 목록이 비면 전부 공허하게 통과한다.
   *
   * <p>1차 대상 4개(작품 제목 · 섹션 제목 · 섹션 부제 · 항목 추천 이유)를 명시적으로 요구해 그 상태를 막는다. {@code contains}라 포인터 컬럼이
   * 늘어나는 것은 막지 않는다.
   */
  @Test
  @DisplayName("포인터 컬럼이 카탈로그에 실재한다")
  void pointerColumnsAreDiscoverable() {
    assertThat(pointerColumns())
        .as("translation을 참조하는 FK 컬럼이 하나도 없다 — V1 마이그레이션이 포인터 컬럼을 만들지 않았다")
        .contains(
            new PointerColumn("anime", "title_translation_id"),
            new PointerColumn("curation_section", "title_translation_id"),
            new PointerColumn("curation_section", "section_subtitle_translation_id"),
            new PointerColumn("curation_item", "recommendation_reason_translation_id"));
  }

  /**
   * 회수 계기 ①(부모 DELETE)의 <strong>등록 여부</strong>를 컬럼 단위로 요구한다.
   *
   * <p>{@link TranslationGarbageCollectionTest}가 거동을 보지만 그쪽은 케이스에 등장하는 컬럼만 훑는다 — 새 포인터 컬럼이 늘었을 때 그
   * 스위트는 조용히 통과한다. 이 테스트가 그 사각지대를 덮는다.
   */
  @Test
  @DisplayName("모든 포인터 컬럼에 부모 삭제 회수 트리거가 등록돼 있다")
  void everyPointerColumnHasDeleteTrigger() {
    Map<String, List<String>> triggersByTable = triggerDefinitionsByTable();

    for (PointerColumn pointer : pointerColumns()) {
      assertThat(triggersByTable.getOrDefault(pointer.tableName(), List.of()))
          .as("%s 의 부모 삭제 회수 트리거", pointer)
          .anyMatch(definition -> isDeleteTriggerFor(definition, pointer.columnName()));
    }
  }

  /**
   * 회수 계기 ②·③(포인터 교체·NULL화)의 등록 여부.
   *
   * <p>{@code UPDATE OF <컬럼>}으로 한정돼 있는지까지 본다 — 컬럼 한정이 없으면 무관한 UPDATE마다 트리거가 발화해 정상 연산이 FK 에러로 끊긴다.
   */
  @Test
  @DisplayName("모든 포인터 컬럼에 포인터 변경 회수 트리거가 등록돼 있다")
  void everyPointerColumnHasUpdateTrigger() {
    Map<String, List<String>> triggersByTable = triggerDefinitionsByTable();

    for (PointerColumn pointer : pointerColumns()) {
      assertThat(triggersByTable.getOrDefault(pointer.tableName(), List.of()))
          .as("%s 의 포인터 교체·NULL화 회수 트리거", pointer)
          .anyMatch(definition -> isUpdateTriggerFor(definition, pointer.columnName()));
    }
  }

  /** 감사 뷰가 아예 없는 상태를 막는다 — 뷰 이름은 데이터 모델이 트립와이어로 지목한 것 그대로다. */
  @Test
  @DisplayName("감사 뷰 translation_orphan·translation_shared가 존재한다")
  void auditViewsExist() {
    assertThat(viewNames()).contains("translation_orphan", "translation_shared");
  }

  /**
   * 뷰가 <strong>모든</strong> 포인터 컬럼을 훑는지 — 트리거와 같은 무증상 누락이 뷰에도 있다.
   *
   * <p>포인터 컬럼 하나를 빠뜨린 고아 뷰는 살아 있는 행을 고아로 <em>오탐</em>하고, 같은 누락이 공유 뷰에 있으면 그 컬럼과의 공유를 <em>놓친다</em> —
   * 방향이 반대라 둘 다 확인한다.
   */
  @Test
  @DisplayName("감사 뷰가 모든 포인터 컬럼을 훑는다")
  void auditViewsCoverEveryPointerColumn() {
    String orphanDefinition = viewDefinition("translation_orphan");
    String sharedDefinition = viewDefinition("translation_shared");

    for (PointerColumn pointer : pointerColumns()) {
      assertThat(orphanDefinition)
          .as("고아 감사 뷰가 %s 를 세지 않는다 — 그 컬럼만 가리키던 행이 영원히 고아로 안 잡힌다", pointer)
          .contains(pointer.columnName());
      assertThat(sharedDefinition)
          .as("공유 감사 뷰가 %s 를 세지 않는다 — 그 컬럼과의 공유가 탐지되지 않는다", pointer)
          .contains(pointer.columnName());
    }
  }

  private List<PointerColumn> pointerColumns() {
    return jdbcTemplate.query(
        POINTER_COLUMNS,
        (rs, rowNum) -> new PointerColumn(rs.getString("table_name"), rs.getString("column_name")));
  }

  /** 테이블별 트리거 정의 문장 목록. 대조는 "그 테이블의 트리거 중 하나라도 이 컬럼을 처리하는가"로 이뤄진다. */
  private Map<String, List<String>> triggerDefinitionsByTable() {
    return jdbcTemplate
        .query(
            USER_TRIGGERS,
            (rs, rowNum) -> new TriggerRow(rs.getString("table_name"), rs.getString("definition")))
        .stream()
        .collect(
            Collectors.groupingBy(
                TriggerRow::tableName,
                Collectors.mapping(TriggerRow::definition, Collectors.toList())));
  }

  private List<String> viewNames() {
    return jdbcTemplate.queryForList(
        "SELECT table_name FROM information_schema.views WHERE table_schema = 'public'",
        String.class);
  }

  /** {@code pg_get_viewdef}는 파싱 후 재출력이라 원본 SQL 포맷과 무관하게 컬럼명이 그대로 남는다. */
  private String viewDefinition(String viewName) {
    String definition =
        jdbcTemplate.queryForObject(
            "SELECT pg_get_viewdef(?::regclass, true)", String.class, viewName);
    return definition == null ? "" : definition;
  }

  private static boolean isDeleteTriggerFor(String definition, String columnName) {
    String normalized = definition.toLowerCase(Locale.ROOT);
    return normalized.contains(" delete ") && carriesColumnArgument(normalized, columnName);
  }

  private static boolean isUpdateTriggerFor(String definition, String columnName) {
    String normalized = definition.toLowerCase(Locale.ROOT);
    return updateColumnsOf(normalized).contains(columnName)
        && carriesColumnArgument(normalized, columnName);
  }

  /**
   * {@code UPDATE OF} 뒤의 컬럼 목록을 토큰으로 쪼갠다.
   *
   * <p>{@code pg_get_triggerdef}는 컬럼 목록을 <strong>{@code UPDATE OF a, b} 한 덩어리</strong>로 출력한다. 문자열
   * {@code "update of " + 컬럼명}을 통째로 찾으면 <strong>목록의 첫 컬럼만 매치되고 둘째부터는 트리거가 없는 것으로 오판</strong>한다 —
   * 포인터 2개를 한 트리거로 묶은 구현(정당하다)이 위양성 실패한다. 회수 커버리지를 보는 것이 이 테스트의 목적이지 트리거를 몇 개로 쪼갰는지는 자유다. 그래서 목록을
   * 쪼개 비교한다.
   *
   * <p>{@code DELETE} 쪽은 애초에 컬럼 목록이 없어 이 문제가 없다 — 두 판정의 강도를 같게 맞추는 것이기도 하다.
   */
  private static List<String> updateColumnsOf(String normalizedDefinition) {
    int listStart = normalizedDefinition.indexOf(UPDATE_OF);
    if (listStart < 0) {
      return List.of();
    }
    listStart += UPDATE_OF.length();
    int listEnd = normalizedDefinition.indexOf(" on ", listStart);
    if (listEnd < 0) {
      return List.of();
    }
    return Arrays.stream(normalizedDefinition.substring(listStart, listEnd).split(","))
        .map(String::trim)
        .filter(column -> !column.isEmpty())
        .toList();
  }

  /** 회수 대상 컬럼명이 트리거 인자로 실려 있는가 — 이름 규칙이 아니라 인자를 본다(클래스 주석의 트리거 인자 규약). */
  private static boolean carriesColumnArgument(String normalizedDefinition, String columnName) {
    return normalizedDefinition.contains("'" + columnName + "'");
  }

  /** {@code translation}을 참조하는 FK 컬럼 하나. */
  private record PointerColumn(String tableName, String columnName) {
    @Override
    public String toString() {
      return tableName + "." + columnName;
    }
  }

  /** 사용자 정의 트리거 하나의 소속 테이블과 정의 문장. */
  private record TriggerRow(String tableName, String definition) {}
}
