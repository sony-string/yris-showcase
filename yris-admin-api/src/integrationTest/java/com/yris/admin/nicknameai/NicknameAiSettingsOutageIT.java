package com.yris.admin.nicknameai;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.DatabaseCleaner;
import com.yris.admin.testsupport.AdminSessionTestSupport;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Redis 가 응답하지 않을 때 판정 설정 둘(기준값·거절 시도 한도)의 조회·변경이 500 이 아니라 503 {@code upstream-unavailable}로 끝나는가
 * — 실제 Lettuce 예외가 저장소의 변환에 걸리는지를 가짜 없이 본다(SPEC-FDH-327-admin-api 케이스 18·19).
 *
 * <p>{@code SessionStoreOutageIT}와 같은 방식이다 — 공유 Redis 컨테이너를 멈추지 않고 <strong>연결은 받되 아무 응답도 하지 않는
 * 소켓</strong>을 Redis 주소로 준다. 세션은 그동안 메모리 폴백이 들고 있으므로 로그인한 요청이 설정 경로까지 닿는다. 두 설정을 한 컨텍스트에서 본다 — 닿지
 * 않는 주소를 쓰는 컨텍스트를 둘로 늘리지 않는다.
 */
@PostgresSpringBootTest
@AutoConfigureMockMvc
class NicknameAiSettingsOutageIT {

  private static final String PATH = "/v1/nickname-ai/thresholds";
  private static final String ATTEMPT_LIMIT_PATH = "/v1/nickname-ai/attempt-limit";
  private static final ServerSocket SILENT_REDIS = openSilentSocket();

  @Autowired private MockMvcTester mvc;
  @Autowired private DatabaseCleaner databaseCleaner;
  @Autowired private DataSource adminDataSource;

  @DynamicPropertySource
  static void unreachableRedis(DynamicPropertyRegistry registry) {
    registry.add("spring.data.redis.url", () -> "redis://127.0.0.1:" + SILENT_REDIS.getLocalPort());
  }

  @AfterAll
  static void closeSocket() throws IOException {
    SILENT_REDIS.close();
  }

  @BeforeEach
  @AfterEach
  void clear() {
    databaseCleaner.clear();
  }

  @Test
  @DisplayName("케이스 18 — 기준값 조회는 503 upstream-unavailable(threshold store), 지연은 타임아웃 설정에 묶인다")
  void readFailsWith503() {
    long started = System.nanoTime();

    MvcTestResult result = mvc.get().uri(PATH).session(session()).exchange();

    assertUnavailable(result, "threshold store unavailable: ");
    // 세션 저장 시도·조회 시도·기준값 읽기가 각각 500ms 에 끊긴다. 기본값(60초)이면 분 단위로 늘어진다.
    assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(10));
  }

  @Test
  @DisplayName("케이스 18 — 시도 한도 조회는 503 upstream-unavailable(attempt limit store), 지연은 타임아웃 설정에 묶인다")
  void attemptLimitReadFailsWith503() {
    long started = System.nanoTime();

    MvcTestResult result = mvc.get().uri(ATTEMPT_LIMIT_PATH).session(session()).exchange();

    assertUnavailable(result, "attempt limit store unavailable: ");
    assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(10));
  }

  @Test
  @DisplayName("케이스 19 — 기준값 변경은 지금 값을 읽지 못해 503 이고 기록은 0줄이다")
  void changeFailsWith503WithoutRecord() {
    MvcTestResult result =
        mvc.put()
            .uri(PATH)
            .session(session())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"inappropriate\":0.65,\"political\":0.7,\"impersonation\":0.8}")
            .exchange();

    assertUnavailable(result, "threshold store unavailable: ");
    assertThat(auditRows()).isZero();
  }

  @Test
  @DisplayName("케이스 19 — 시도 한도 변경은 지금 값을 읽지 못해 503 이고 기록은 0줄이다")
  void attemptLimitChangeFailsWith503WithoutRecord() {
    MvcTestResult result =
        mvc.put()
            .uri(ATTEMPT_LIMIT_PATH)
            .session(session())
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"maxRejections\":5,\"windowMinutes\":30}")
            .exchange();

    assertUnavailable(result, "attempt limit store unavailable: ");
    assertThat(auditRows()).isZero();
  }

  private long auditRows() {
    return JdbcClient.create(adminDataSource)
        .sql("SELECT count(*) FROM admin_audit_log")
        .query(Long.class)
        .single();
  }

  private static void assertUnavailable(MvcTestResult result, String detailPrefix) {
    assertThat(result)
        .hasStatus(HttpStatus.SERVICE_UNAVAILABLE)
        .bodyJson()
        .extractingPath("$.type")
        .isEqualTo("upstream-unavailable");
    assertThat(result).bodyJson().extractingPath("$.detail").asString().startsWith(detailPrefix);
  }

  private static MockHttpSession session() {
    return AdminSessionTestSupport.authenticatedSession(
        AdminSessionTestSupport.ACCOUNT_ID, Instant.now());
  }

  /** 연결을 받아 두기만 하고 읽지도 쓰지도 않는다 — 커널 대기열이 연결을 받아 주므로 accept 도 하지 않는다. */
  private static ServerSocket openSilentSocket() {
    try {
      return new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
