package com.yris.core.schema;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.testsupport.PostgresDataJpaTest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 시간 컬럼 규약의 <strong>카탈로그 대조 메타테스트</strong>.
 *
 * <p>지키는 규약은 둘이다(스토리 장부 SD-11):
 *
 * <ol>
 *   <li><strong>DB에 저장되는 모든 시각은 UTC+0이다</strong> — 그 수단이 {@code timestamptz}다. 이 타입은 값을 절대시각으로 저장하고
 *       세션 타임존은 <em>표시</em>에만 관여한다(실측: 같은 행을 UTC 세션과 {@code Asia/Seoul} 세션에서 읽으면 표시는 다르지만 {@code
 *       extract(epoch)}가 동일하다). 반대로 무영역 {@code timestamp}는 벽시계 숫자만 담아 <strong>어느 순간인지 복원할 수
 *       없다</strong> — 그래서 규약의 실질은 "무영역 시간 타입 금지"다.
 *   <li><strong>{@code created_at}의 원천은 DB다</strong> — {@code NOT NULL DEFAULT now()}. 앱이 값을 만들지
 *       않으므로 쓰기 경로가 어드민(크로스 DB)·시드·psql로 갈려도 원천이 하나로 남는다.
 * </ol>
 *
 * <p><strong>왜 카탈로그를 보나</strong>: 두 규약 다 어겨도 <strong>증상이 없다</strong>. 무영역 컬럼은 개발 장비와 서버 타임존이 같은 동안
 * 멀쩡히 동작하다 배포 환경이 갈리는 순간 9시간 어긋난 값을 조용히 쌓고, {@code DEFAULT}를 빠뜨린 {@code created_at}은 그 컬럼을 채워 주는
 * 코드가 있는 동안에만 초록이다. 컬럼을 손으로 나열하지 않고 <strong>카탈로그에서 대상을 먼저 뽑아</strong> 대조하므로, 테이블이 늘면 이 테스트가 저절로
 * 그것까지 요구한다({@link com.yris.core.curation.TranslationCatalogMetaTest}와 같은 형태).
 *
 * <p><strong>이 테스트 밖</strong>: 엔티티 필드 타입({@code Instant})과 {@code insertable=false} 매핑은 DB 카탈로그에
 * 흔적이 없어 여기서 볼 수 없다 — 그쪽은 {@code CurationArchitectureRulesTest} 룰 ⑤·⑥이 진다.
 */
@PostgresDataJpaTest
class TimestampCatalogMetaTest {

  /**
   * 이름이 규약 대상인 컬럼 — <strong>타입을 거르지 않는다</strong>.
   *
   * <p>타입으로 먼저 좁히면 {@code created_at text}처럼 타입부터 틀린 선언이 대상 목록에서 통째로 빠져 공허하게 통과한다.
   */
  private static final String AUDIT_COLUMNS =
      """
      SELECT c.relname                            AS table_name,
             a.attname                            AS column_name,
             format_type(a.atttypid, a.atttypmod) AS data_type,
             a.attnotnull                         AS not_null,
             pg_get_expr(d.adbin, d.adrelid)      AS default_expression
        FROM pg_class c
        JOIN pg_namespace n ON n.oid = c.relnamespace
        JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped
        LEFT JOIN pg_attrdef d ON d.adrelid = c.oid AND d.adnum = a.attnum
       WHERE n.nspname = 'public'
         AND c.relkind = 'r'
         AND a.attname IN ('created_at', 'updated_at', 'deleted_at')
       ORDER BY 1, 2
      """;

  /**
   * 시간 타입 컬럼 전수 — <strong>이름을 거르지 않는다</strong>.
   *
   * <p>위와 반대 방향이다. 이름으로 좁히면 {@code published_at}·{@code expires_at}처럼 규약 이름이 아닌 새 시간 컬럼이 무영역으로 들어와도
   * 잡히지 않는다. {@code date}는 제외한다 — 달력 날짜는 애초에 시점이 아니라 타임존을 물을 대상이 아니다.
   */
  private static final String TEMPORAL_COLUMNS =
      """
      SELECT c.relname                            AS table_name,
             a.attname                            AS column_name,
             format_type(a.atttypid, a.atttypmod) AS data_type,
             a.attnotnull                         AS not_null,
             pg_get_expr(d.adbin, d.adrelid)      AS default_expression
        FROM pg_class c
        JOIN pg_namespace n ON n.oid = c.relnamespace
        JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped
        LEFT JOIN pg_attrdef d ON d.adrelid = c.oid AND d.adnum = a.attnum
       WHERE n.nspname = 'public'
         AND c.relkind = 'r'
         AND c.relname <> ALL (?::text[])
         AND a.atttypid = ANY (ARRAY['timestamptz', 'timestamp', 'time', 'timetz']::regtype[])
       ORDER BY 1, 2
      """;

  /**
   * 규약 대상 밖 — <strong>도구가 소유한 테이블</strong>.
   *
   * <p>{@code flyway_schema_history.installed_on}은 무영역 {@code timestamp}인데 그 DDL은 Flyway가 만든다. 우리가
   * 고칠 수 없고 고쳐도 다음 부팅에 되돌아간다. 목록을 상수로 두는 이유는 <strong>제외가 선언적으로 남게 하려는 것</strong>이다 — 쿼리 안에 조건으로 숨기면
   * "왜 이 테이블만 빠졌나"가 사라지고, 나중에 우리 테이블 하나를 같은 방식으로 조용히 빼내는 길이 열린다.
   */
  private static final String[] TOOL_OWNED_TABLES = {"flyway_schema_history"};

  /**
   * 규약 ②({@code created_at} DEFAULT) 대상 밖 — <strong>도메인 이벤트 시각 테이블</strong>.
   *
   * <p>progress 계열(FDH-33)의 {@code created_at}은 행 생성 audit이 아니라 <em>사건의 시각 그 자체</em>다: UNIQUE 제약의
   * 구성원({@code user_id, episode_id, created_at})이고 병합·미래 캡(D-4) 산출이 앱 로직이라 원천이 DB DEFAULT일 수 없다. 규약
   * ①(timestamptz)은 이 테이블들에도 그대로 적용된다 — 예외는 DEFAULT 검사 하나다. SD-11 전역화가 {@code /merge-decisions}에서
   * 합의되면 이 구분(audit vs 도메인 이벤트)도 그 문면에 실려야 한다.
   */
  // TODO: 이 예외 구분(audit vs 도메인 이벤트)이 SD-11 문면에 아직 없다 ·
  // 회수조건: /merge-decisions가 SD-11을 전역화하면 그 문면에 이 구분을 싣고 TODO를 걷는다.
  private static final List<String> DOMAIN_EVENT_TIME_TABLES =
      List.of("guide_progress", "guide_recent_view");

  /**
   * 규약 ② 대상 밖 — <strong>클록 주입 설계 슬라이스의 테이블</strong>(FDH-28 · V2).
   *
   * <p>SD-11은 FDH-26 스토리 장부 결정이라 아직 전역 정본이 아니다. develop에서 병렬로 진행된 users·policy 슬라이스는 시각의 원천을 DB가
   * 아니라 <em>주입된 클록</em>(엔티티 생성자 {@code Instant now} 파라미터)에 둔다 — 엔티티가 항상 값을 실어 보내므로 {@code DEFAULT}는
   * 죽은 장식이 되고, 두 설계는 원천이 달라 양립하지 않는다. 머지 해소에서 남의 슬라이스를 개조하는 것은 월권이라 명시 예외로 두고, SD-11 전역화 여부는 {@code
   * /merge-decisions} 합의에서 재론한다 — 합의가 SD-11 쪽이면 이 목록은 비워져야 한다. {@code
   * CurationArchitectureRulesTest} 룰 ⑤의 예외 명단과 같은 근거·같은 운명이다.
   */
  // TODO: SD-11 전역화 미합의로 남은 임시 예외다 ·
  // 회수조건: /merge-decisions가 SD-11 쪽으로 확정하면 이 명단을 비우고 V2 테이블에
  // DEFAULT now()를 붙이는 마이그레이션을 추가하며, 클록 주입 쪽이면 규약 ② 문면을 재서술한다.
  private static final List<String> CLOCK_INJECTED_SLICE_TABLES =
      List.of("users", "user_profiles", "policy", "policy_document");

  /** {@code format_type} 출력. {@code timestamptz}의 정식 표기이며 정밀도 없는 선언에는 수식이 붙지 않는다. */
  private static final String TIMESTAMPTZ = "timestamp with time zone";

  /** {@code pg_get_expr}는 {@code CURRENT_TIMESTAMP}도 이 형태로 정규화해 돌려준다 — 두 표기를 따로 받아 줄 필요가 없다. */
  private static final String NOW_DEFAULT = "now()";

  @Autowired private JdbcTemplate jdbcTemplate;

  /**
   * <strong>센티널</strong> — 아래 두 대조는 목록을 순회하므로 목록이 비면 전부 공허하게 통과한다.
   *
   * <p>{@code curation_published}의 두 컬럼을 명시적으로 요구해 그 상태를 막는다. {@code contains}라 시간 컬럼이 늘어나는 것은 막지
   * 않는다.
   */
  @Test
  @DisplayName("시간 컬럼이 카탈로그에 실재한다")
  void temporalColumnsAreDiscoverable() {
    assertThat(auditColumns())
        .extracting(TemporalColumn::qualifiedName)
        .as("created_at·updated_at 컬럼이 하나도 없다 — V1 마이그레이션이 시간 컬럼을 만들지 않았다")
        .contains("curation_published.created_at", "curation_published.updated_at");
  }

  /**
   * 규약 ① — 저장되는 시각은 전부 UTC+0, 그 수단이 {@code timestamptz}다.
   *
   * <p>무영역 {@code timestamp}는 "2026-01-01 09:00"이 서울 오전 9시인지 UTC 오전 9시인지 값 안에 담지 않는다. 두 프로세스의 기본
   * 타임존이 갈리는 순간(로컬 개발 = KST · 컨테이너 = UTC가 흔한 조합) 같은 컬럼에 서로 다른 기준의 숫자가 섞여 들어가고, 그 뒤로는 어느 행이 어느 기준인지
   * 되짚을 방법이 없다 — 마이그레이션으로도 복구가 불가능한 종류의 손상이다.
   *
   * <p>{@code time}·{@code timetz}도 함께 막는다. {@code timetz}는 날짜 없는 오프셋이라 DST 경계에서 의미가 무너져 PostgreSQL
   * 문서 자신이 사용을 권하지 않는다.
   */
  @Test
  @DisplayName("시간 타입 컬럼은 전부 timestamptz다 — 무영역 타입 금지")
  void everyTemporalColumnCarriesTimeZone() {
    for (TemporalColumn column : temporalColumns()) {
      assertThat(column.dataType())
          .as("%s 가 무영역 시간 타입이다 — 저장된 값이 어느 순간인지 복원할 수 없다(UTC 저장 규약 위반)", column.qualifiedName())
          .isEqualTo(TIMESTAMPTZ);
    }
  }

  /**
   * 규약 ② — {@code created_at}은 {@code NOT NULL DEFAULT now()}다.
   *
   * <p>{@code DEFAULT}가 원천이므로 앱은 값을 실어 보내지 않는다. {@code NOT NULL}이 짝을 이뤄야 그 규약이 강제된다 — nullable이면
   * 엔티티가 NULL을 보내도 그대로 들어가 "생성 시각 없는 행"이 조용히 생긴다. 반대로 {@code NOT NULL}인데 {@code DEFAULT}가 없으면
   * INSERT가 값을 요구해 앱이 시각을 만들게 되고, 그 순간 원천이 둘로 갈린다.
   *
   * <p>{@code updated_at}·{@code deleted_at}에는 {@code DEFAULT}를 요구하지 않는다 — 갱신·삭제 시각의 소유는 쓰기 주체이고
   * PostgreSQL에는 UPDATE 자동 갱신이 없다(SD-11).
   */
  @Test
  @DisplayName("created_at은 NOT NULL DEFAULT now()다")
  void createdAtIsDefaultedByTheDatabase() {
    for (TemporalColumn column : auditColumns()) {
      if (!"created_at".equals(column.columnName())
          || DOMAIN_EVENT_TIME_TABLES.contains(column.tableName())
          || CLOCK_INJECTED_SLICE_TABLES.contains(column.tableName())) {
        continue;
      }
      assertThat(column.notNull())
          .as("%s 가 nullable이다 — 엔티티가 NULL을 보내면 생성 시각 없는 행이 그대로 들어간다", column.qualifiedName())
          .isTrue();
      assertThat(column.defaultExpression())
          .as(
              "%s 에 DEFAULT now()가 없다 — INSERT가 값을 요구하게 되어 생성 시각의 원천이 앱으로 새어 나간다",
              column.qualifiedName())
          .isEqualTo(NOW_DEFAULT);
    }
  }

  /**
   * {@code updated_at}은 {@code NOT NULL}이되 값 생산 주체는 쓰기 주체다.
   *
   * <p>INSERT 시점에는 {@code created_at}과 같아야 하므로 {@code DEFAULT now()}가 편의로 붙어 있지만, 이 테스트는 그것을 요구하지
   * 않고 <strong>{@code NOT NULL}만</strong> 요구한다 — "갱신된 적 없음"을 NULL로 표현하기 시작하면 읽는 쪽이 매번 {@code
   * COALESCE}를 써야 한다.
   */
  @Test
  @DisplayName("updated_at은 NOT NULL이다")
  void updatedAtIsNotNull() {
    for (TemporalColumn column : auditColumns()) {
      if (!"updated_at".equals(column.columnName())) {
        continue;
      }
      assertThat(column.notNull())
          .as(
              "%s 가 nullable이다 — '갱신된 적 없음'을 NULL로 표현하면 읽는 쪽마다 COALESCE가 붙는다",
              column.qualifiedName())
          .isTrue();
    }
  }

  private List<TemporalColumn> auditColumns() {
    return jdbcTemplate.query(AUDIT_COLUMNS, TimestampCatalogMetaTest::mapColumn);
  }

  private List<TemporalColumn> temporalColumns() {
    return jdbcTemplate.query(
        TEMPORAL_COLUMNS,
        TimestampCatalogMetaTest::mapColumn,
        (Object) ("{" + String.join(",", TOOL_OWNED_TABLES) + "}"));
  }

  private static TemporalColumn mapColumn(java.sql.ResultSet rs, int rowNum)
      throws java.sql.SQLException {
    return new TemporalColumn(
        rs.getString("table_name"),
        rs.getString("column_name"),
        rs.getString("data_type"),
        rs.getBoolean("not_null"),
        rs.getString("default_expression"));
  }

  /** 카탈로그에서 뽑은 시간 컬럼 하나의 선언. */
  private record TemporalColumn(
      String tableName,
      String columnName,
      String dataType,
      boolean notNull,
      String defaultExpression) {

    String qualifiedName() {
      return tableName + "." + columnName;
    }
  }
}
