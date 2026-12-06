package com.yris.core;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.Assert;

/**
 * 통합 테스트용 공용 정리 수단.
 *
 * <p>컨테이너를 전 테스트가 공유하므로 클래스 간 데이터가 남는다(인메모리 시절엔 없던 실패 모드다). 슬라이스 테스트는 Spring 기본 트랜잭션 롤백으로 닫히지만,
 * HTTP 계층·별도 스레드가 끼어 롤백이 닿지 않는 통합 케이스는 이 헬퍼로 닫는다. 컨테이너를 공유하게 만든 슬라이스가 그 부작용의 처리 수단도 진다 — 각 테스트가 정리
 * 코드를 재발명하지 않는다.
 *
 * <p>테이블 목록은 {@code information_schema}에서 런타임 조회하므로 스키마가 자라도 이 클래스는 수정 대상이 아니다. {@code
 * flyway_schema_history}는 제외한다 — 지우면 다음 컨텍스트가 마이그레이션을 다시 적용하려 든다. 마이그레이션이 심는 설정 한 행 표({@code
 * signup_slack_notify_config}·{@code main_banner_config}·{@code notice_snackbar_config})도 제외한다 —
 * 지우면 다시 심을 길이 없다. 값을 바꾼 테스트는 스스로 되돌린다.
 *
 * <p><strong>트랜잭션 밖에서만 부른다.</strong> PostgreSQL의 {@code TRUNCATE}는 트랜잭션 대상이라, 트랜잭션이 열린 테스트(예:
 * {@code @DataJpaTest}) 안에서 부르면 정리가 테스트 종료 시 함께 롤백된다 — 호출자는 정리된 줄 안다. 그 조용한 실패를 막으려고 진입 시점에 활성
 * 트랜잭션을 단언한다. 트랜잭션이 닿는 테스트는 애초에 이 헬퍼가 필요 없다(롤백이 대신 닫는다).
 */
public class DatabaseCleaner {

  private static final String FLYWAY_HISTORY = "flyway_schema_history";
  private static final String SIGNUP_SLACK_NOTIFY_CONFIG = "signup_slack_notify_config";
  private static final String MAIN_BANNER_CONFIG = "main_banner_config";
  private static final String NOTICE_SNACKBAR_CONFIG = "notice_snackbar_config";

  private final JdbcTemplate jdbcTemplate;

  public DatabaseCleaner(JdbcTemplate jdbcTemplate) {
    this.jdbcTemplate = jdbcTemplate;
  }

  /** public 스키마의 전 테이블을 비운다. 테이블이 0개면 아무 것도 하지 않는다. */
  public void clear() {
    Assert.state(
        !TransactionSynchronizationManager.isActualTransactionActive(),
        """
        DatabaseCleaner.clear() 를 활성 트랜잭션 안에서 호출했다. TRUNCATE 가 그 트랜잭션에 참여해 \
        테스트 종료와 함께 롤백되므로 정리가 실제로 일어나지 않는다. 트랜잭션이 닿는 테스트라면 \
        Spring 기본 롤백이 이미 정리하므로 이 호출을 지워라. 롤백이 닿지 않는 케이스(HTTP 계층·별도 스레드)라면 \
        테스트에서 @Transactional 을 걷어라.\
        """);

    List<String> tables =
        jdbcTemplate.queryForList(
            """
            SELECT table_name
              FROM information_schema.tables
             WHERE table_schema = 'public'
               AND table_type = 'BASE TABLE'
               AND table_name NOT IN (?, ?, ?, ?)
            """,
            String.class,
            FLYWAY_HISTORY,
            SIGNUP_SLACK_NOTIFY_CONFIG,
            MAIN_BANNER_CONFIG,
            NOTICE_SNACKBAR_CONFIG);

    if (tables.isEmpty()) {
      return;
    }

    String targets =
        tables.stream()
            .map(name -> "\"" + name + "\"")
            .reduce((a, b) -> a + ", " + b)
            .orElseThrow();
    // 단일 문장이라 자체 트랜잭션으로 원자적이다 — @Transactional 을 붙이지 않는다.
    jdbcTemplate.execute("TRUNCATE TABLE " + targets + " RESTART IDENTITY CASCADE");
  }
}
