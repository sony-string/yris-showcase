package com.yris.core.notify;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.DatabaseCleaner;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 알림 신청 {@code POST /v1/notify-signups} 통합 테스트 — SPEC-FDH-26-cowatch-teaser §4 케이스 1~11.
 *
 * <p>이 엔드포인트가 지는 계약은 "정규화 → 평문 저장 → {@code ON CONFLICT DO NOTHING} upsert → 신규·중복 무차별 202 본문 없음"이다.
 * 단언은 HTTP 응답과 <strong>DB 실저장값</strong> 양쪽이다 — 응답이 균일(202)이라 응답만 봐서는 저장 계약(정규화형·purpose 고정·dedup)을
 * 전혀 구분할 수 없기 때문이다.
 */
@NotifyIntegrationTest
class NotifySignupIT {

  @Autowired private MockMvcTester mvc;
  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private DatabaseCleaner databaseCleaner;
  @Autowired private StringRedisTemplate redisTemplate;

  @BeforeEach
  void resetRateLimit() {
    // 버킷은 DB 밖 Redis 상태라 DatabaseCleaner가 닿지 않는다 — 테스트 간 격리를 여기서 직접 진다.
    // 이게 없으면 앞 테스트의 POST 횟수가 뒤 테스트의 한도를 소진해 순서 의존 실패가 난다.
    Set<String> buckets = redisTemplate.keys("rl:*");
    if (!buckets.isEmpty()) {
      redisTemplate.delete(buckets);
    }
  }

  @AfterEach
  void tearDown() {
    databaseCleaner.clear();
  }

  @Test
  @DisplayName("유효한 이메일의 첫 알림 신청은 202 본문 없음으로 접수되고 한 행이 생성된다")
  void firstSignupIsAcceptedAndStored() {
    MvcTestResult result = post("{\"email\":\"fan@example.com\"}");

    assertThat(result).hasStatus(HttpStatus.ACCEPTED);
    assertThat(result.getResponse().getContentAsByteArray())
        .as("202는 본문 없음이 계약이다 — 본문이 생기는 순간 존재 여부가 실릴 자리가 생긴다")
        .isEmpty();
    assertThat(rows()).containsExactly("cowatch:fan@example.com");
  }

  @Test
  @DisplayName("동일 이메일 재전송은 중복 행을 만들지 않고 최초 created_at을 보존한다")
  void duplicateSignupIsIdempotent() {
    post("{\"email\":\"fan@example.com\"}");
    Instant firstCreatedAt = createdAtOf("fan@example.com");

    MvcTestResult result = post("{\"email\":\"fan@example.com\"}");

    assertThat(result).hasStatus(HttpStatus.ACCEPTED);
    assertThat(rows()).containsExactly("cowatch:fan@example.com");
    assertThat(createdAtOf("fan@example.com"))
        .as("DO NOTHING이라 재전송이 최초 신청 시각을 덮어쓰지 않는다")
        .isEqualTo(firstCreatedAt);
  }

  @Test
  @DisplayName("대소문자·공백 변형은 같은 정규화 이메일로 접혀 중복 흡수된다")
  void normalizationVariantsAreDeduplicated() {
    post("{\"email\":\" User@Example.com \"}");
    post("{\"email\":\"user@example.com\"}");

    assertThat(rows()).containsExactly("cowatch:user@example.com");
  }

  @Test
  @DisplayName("빈 이메일은 400 ProblemDetail로 거부되고 저장되지 않는다")
  void blankEmailIsRejected() {
    MvcTestResult result = post("{\"email\":\"\"}");

    assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
    assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
    assertThat(rows()).isEmpty();
  }

  @Test
  @DisplayName("이메일 형식이 아닌 값은 400 ProblemDetail로 거부되고 저장되지 않는다")
  void nonEmailIsRejected() {
    MvcTestResult result = post("{\"email\":\"not-an-email\"}");

    assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
    assertThat(rows()).isEmpty();
  }

  @Test
  @DisplayName("254자를 초과하는 이메일은 400 ProblemDetail로 거부되고 저장되지 않는다")
  void overlongEmailIsRejected() {
    // 로컬파트를 늘려 전체 255자로 만든다 — @Size(max = 254) 상한 바로 위 경계값이다.
    String overlong = "a".repeat(243) + "@example.com";
    assertThat(overlong).hasSize(255);

    MvcTestResult result = post("{\"email\":\"" + overlong + "\"}");

    assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
    assertThat(rows()).isEmpty();
  }

  /**
   * 케이스 7 — 한도 초과 429. 임계값(버스트 용량 10)은 필터 소유 상수다 — 여기 11이라는 숫자는 "용량 + 1"이지 독립 계약이 아니다.
   *
   * <p>테스트가 밀리초 안에 돌아 리필(분당 5)이 사실상 0이므로, 첫 10건 통과 후 11번째가 결정적으로 막힌다.
   */
  @Test
  @DisplayName("동일 IP가 1분 내 임계를 초과하면 429 ProblemDetail로 거부된다")
  void rateLimitExceededIsRejected() {
    for (int i = 0; i < 10; i++) {
      assertThat(post("{\"email\":\"burst" + i + "@example.com\"}")).hasStatus(HttpStatus.ACCEPTED);
    }

    MvcTestResult result = post("{\"email\":\"burst-over@example.com\"}");

    assertThat(result).hasStatus(HttpStatus.TOO_MANY_REQUESTS);
    assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
    assertThat(result).bodyJson().extractingPath("$.status").isEqualTo(429);
    // 범용 레이트리밋으로 옮겨 오면서 type 이 카탈로그 슬러그가 됐다(종전 about:blank).
    assertThat(result).bodyJson().extractingPath("$.type").isEqualTo("rate-limited");
    assertThat(result.getResponse().getHeader("Retry-After")).isNotNull();
  }

  @Test
  @DisplayName("신규 이메일과 기존 이메일의 응답은 상태·본문이 동일하다")
  void responseIsUniformForNewAndExistingEmail() {
    MvcTestResult first = post("{\"email\":\"probe@example.com\"}");
    MvcTestResult second = post("{\"email\":\"probe@example.com\"}");

    assertThat(second.getResponse().getStatus()).isEqualTo(first.getResponse().getStatus());
    assertThat(second.getResponse().getContentAsByteArray())
        .as("본문까지 같아야 한다 — 어느 필드로든 갈리는 순간 이메일 존재 여부 조회 수단이 된다")
        .isEqualTo(first.getResponse().getContentAsByteArray());
  }

  /**
   * 케이스 9 — 저장 형태. 값이 평문인 것은 다른 케이스들이 이미 정규화형 문자열 일치로 찍고 있으므로, 여기서는 <strong>컬럼 집합</strong>을 고정한다 —
   * 암호문·blind index 컬럼이 소리 없이 되돌아오는 것(2026-07-24 취소 결정의 번복)을 스키마 수준에서 막는다.
   */
  @Test
  @DisplayName("이메일은 평문 단일 컬럼으로 저장되고 암호문·blind index 컬럼은 존재하지 않는다")
  void storageIsPlainEmailWithoutCipherColumns() {
    List<String> columns =
        jdbcTemplate.queryForList(
            """
            SELECT column_name
              FROM information_schema.columns
             WHERE table_schema = 'public'
               AND table_name = 'notify_subscription'
            """,
            String.class);

    assertThat(columns).containsExactlyInAnyOrder("id", "purpose", "email", "created_at");
  }

  @Test
  @DisplayName("요청 본문의 purpose는 무시되고 서버가 cowatch로 고정 저장한다")
  void clientSuppliedPurposeIsIgnored() {
    MvcTestResult result = post("{\"email\":\"fan@example.com\",\"purpose\":\"hack\"}");

    assertThat(result).hasStatus(HttpStatus.ACCEPTED);
    assertThat(rows()).containsExactly("cowatch:fan@example.com");
  }

  @Test
  @DisplayName("저장값은 trim·NFC·lowercase 정규화형이다")
  void storedValueIsNormalized() {
    post("{\"email\":\" User@Example.com \"}");

    assertThat(jdbcTemplate.queryForObject("SELECT email FROM notify_subscription", String.class))
        .isEqualTo("user@example.com");
  }

  private MvcTestResult post(String body) {
    return mvc.post()
        .uri("/v1/notify-signups")
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  /** {@code purpose:email} 쌍으로 접은 전 행 — 행 수와 저장값을 한 단언으로 본다. */
  private List<String> rows() {
    return jdbcTemplate.queryForList(
        "SELECT purpose || ':' || email FROM notify_subscription ORDER BY id", String.class);
  }

  private Instant createdAtOf(String email) {
    return jdbcTemplate.queryForObject(
        "SELECT created_at FROM notify_subscription WHERE email = ?", Instant.class, email);
  }
}
