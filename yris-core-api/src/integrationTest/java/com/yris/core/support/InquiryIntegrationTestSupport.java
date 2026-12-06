package com.yris.core.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 문의 통합 테스트의 공통 배선 — 인증 플로(부모)에 Slack 스텁과 문의 데이터 정리를 더한다.
 *
 * <p>정리 순서가 요점이다: 문의는 카테고리·회차를 RESTRICT 로 가리키므로 작품 축을 지우기 전에 문의부터 지운다. 레이트리밋 버킷은 DB 밖(Redis)이라 여기서
 * 따로 비운다 — 앞 테스트가 쓴 토큰이 뒤 테스트의 한도를 깎으면 순서 의존 실패가 난다.
 */
public abstract class InquiryIntegrationTestSupport extends AuthIntegrationTestSupport {

  /**
   * 시드 구문의 정본 — 문구를 옮겨 적는 대신 이 파일을 읽어 다시 실행한다.
   *
   * <p><b>가장 최근 시드를 들고 있는 마이그레이션</b>을 가리킨다 — 앞의 것들은 그 뒤에 지워진 열을 이름으로 불러 더는 실행할 수 없다. 열을 바꾸는 마이그레이션은
   * 시드 구문도 함께 옮겨 적고, 이 상수도 그때 같이 옮긴다. 시드는 표가 비어 있을 때만 도는 형태라 여기서 그대로 다시 실행할 수 있다.
   */
  private static final String SEED_MIGRATION =
      "db/migration/V20__inquiry_category_visitor_email_required.sql";

  /** 비동기 발송을 기다리는 상한 — 넘으면 「안 보냈다」로 본다. */
  private static final Duration ASYNC_TIMEOUT = Duration.ofSeconds(5);

  @Autowired protected StringRedisTemplate redisTemplate;

  protected ReadingHistoryTestData animeAxis;

  @DynamicPropertySource
  static void slackStub(DynamicPropertyRegistry registry) {
    SlackWebhookStub.register(registry);
  }

  @BeforeEach
  void prepareInquiryData() {
    jdbcTemplate.update("delete from inquiry");
    resetCategorySeed();
    animeAxis = new ReadingHistoryTestData(jdbcTemplate);
    animeAxis.clean();
    Set<String> buckets = redisTemplate.keys("rl:*");
    if (!buckets.isEmpty()) {
      redisTemplate.delete(buckets);
    }
    SlackWebhookStub.reset();
  }

  /**
   * 카테고리를 시드 상태로 되돌린다 — 정리 헬퍼의 TRUNCATE 가 행을 지우고, 테스트들은 숨김·문구를 흔든다.
   *
   * <p>문구·순서·개방 여부를 테스트에 옮겨 적지 않고 <b>마이그레이션 파일의 시드 구문을 그대로 실행</b>한다. 옮겨 적으면 시드의 정본이 두 벌이 되고, 그때부터 이
   * 테스트는 마이그레이션이 아니라 자기 사본을 검증한다.
   *
   * <p>삭제가 번역 회수 트리거를 타므로 라벨·안내 번역 행도 함께 걷힌다 — 되돌리기가 고아 번역을 쌓지 않는다.
   */
  private void resetCategorySeed() {
    jdbcTemplate.update("delete from inquiry_category");
    seedStatements().forEach(jdbcTemplate::execute);
  }

  private static List<String> seedStatements() {
    try {
      String migration =
          new String(
              new ClassPathResource(SEED_MIGRATION).getInputStream().readAllBytes(),
              StandardCharsets.UTF_8);
      return Arrays.stream(migration.split(";"))
          .filter(statement -> statement.contains("INSERT INTO inquiry_category"))
          .toList();
    } catch (IOException e) {
      throw new UncheckedIOException("시드 구문을 읽지 못했다", e);
    }
  }

  /** 회원 접수 — 세션을 실제 가입 플로로 얻는다(현재 이메일 행이 있어야 접수가 선다). */
  protected MvcTestResult submitAsMember(String slug, String body, String accessToken) {
    return mvc.post()
        .uri("/v1/inquiries/{slug}", slug)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  /** 비회원 접수 — 레이트리밋 키를 테스트마다 가르려고 호출자 IP 를 지정할 수 있다. */
  protected MvcTestResult submitAsVisitor(String slug, String body, String forwardedFor) {
    var request =
        mvc.post()
            .uri("/v1/visitors/inquiries/{slug}", slug)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body);
    if (forwardedFor != null) {
      request = request.header("X-Forwarded-For", forwardedFor);
    }
    return request.exchange();
  }

  protected String memberAccessToken() {
    return authenticate(registeredSession()).accessToken();
  }

  protected List<Map<String, Object>> inquiryRows() {
    return jdbcTemplate.queryForList("select * from inquiry order by id");
  }

  protected Map<String, Object> singleInquiryRow() {
    return jdbcTemplate.queryForMap("select * from inquiry");
  }

  protected List<Map<String, Object>> visitorEmailRows() {
    return jdbcTemplate.queryForList("select * from visitor_email order by id");
  }

  protected long categoryIdOf(String slug) {
    return jdbcTemplate.queryForObject(
        "select id from inquiry_category where slug = ?", Long.class, slug);
  }

  /** 접수 3년보다 오래된 회신 이메일을 심는다 — 파기 대상의 유일한 조건이 시각이다. */
  protected void insertVisitorEmail(long inquiryId, String email, Instant createdAt) {
    jdbcTemplate.update(
        "insert into visitor_email (inquiry_id, email, created_at) values (?, ?, ?)",
        inquiryId,
        email,
        OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC));
  }

  /** 비회원 회신 이메일 저장을 강제로 실패시킨다 — 접수 원자성을 보는 유일한 수단이다. */
  protected void breakVisitorEmailInsert() {
    jdbcTemplate.execute(
        "alter table visitor_email add constraint tmp_force_failure check (false)");
  }

  protected void repairVisitorEmailInsert() {
    jdbcTemplate.execute("alter table visitor_email drop constraint if exists tmp_force_failure");
  }

  /** 비동기 결과를 기다린다 — 조건이 서면 즉시 돌아오고, 상한을 넘기면 그대로 단언에 맡긴다. */
  protected void waitFor(BooleanSupplier condition) {
    Instant deadline = Instant.now().plus(ASYNC_TIMEOUT);
    while (Instant.now().isBefore(deadline)) {
      if (condition.getAsBoolean()) {
        return;
      }
      try {
        Thread.sleep(50);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return;
      }
    }
  }
}
