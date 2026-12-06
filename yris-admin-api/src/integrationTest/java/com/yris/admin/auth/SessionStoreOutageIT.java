package com.yris.admin.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.testsupport.AdminAccountFixtures;
import com.yris.admin.testsupport.PostgresWebSpringBootTest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Redis가 응답하지 않는 동안에도 어드민에 다시 로그인해 조치할 수 있는가(SD-5).
 *
 * <p>공유 Redis 컨테이너를 멈추지 않는다 — 다른 테스트가 함께 쓴다. 대신 <strong>연결은 받되 아무 응답도 하지 않는 소켓</strong>을 Redis 주소로
 * 준다. 접속 거부보다 나쁜 장애(패킷이 사라지는 쪽)라 타임아웃 설정까지 함께 검사된다. {@code url}은 공용 설정이 주는 host·port를 덮는다.
 */
@PostgresWebSpringBootTest
class SessionStoreOutageIT {

  private static final ServerSocket SILENT_REDIS = openSilentSocket();

  @LocalServerPort private int port;

  @Autowired private DataSource dataSource;

  private AdminApiClient api;

  @DynamicPropertySource
  static void unreachableRedis(DynamicPropertyRegistry registry) {
    registry.add("spring.data.redis.url", () -> "redis://127.0.0.1:" + SILENT_REDIS.getLocalPort());
  }

  @AfterAll
  static void closeSocket() throws IOException {
    SILENT_REDIS.close();
  }

  @BeforeEach
  void setUp() {
    api = new AdminApiClient(port);
    AdminAccountFixtures.insertAll(dataSource);
  }

  @Test
  @DisplayName("장애 중에도 로그인하고 그 세션으로 계속 요청한다")
  void loginWorksDuringOutage() {
    String cookie = loginCookie();

    assertThat(api.session(cookie).status()).isEqualTo(200);
  }

  @Test
  @DisplayName("장애 중 로그아웃도 200이고 그 뒤 세션은 끊긴다")
  void logoutWorksDuringOutage() {
    String cookie = loginCookie();

    assertThat(api.logout(cookie).status()).isEqualTo(200);
    assertThat(api.session(cookie).status()).isEqualTo(401);
  }

  @Test
  @DisplayName("헬스가 Redis에 묶이지 않는다 — 장애에 태스크가 교체되면 메모리 세션까지 사라진다")
  void healthStaysUp() {
    assertThat(api.get("/actuator/health", null).status()).isEqualTo(200);
  }

  @Test
  @DisplayName("요청 지연이 타임아웃 설정에 묶인다 — Lettuce 기본값(60초)이 아니다")
  void latencyIsBoundedByTimeout() {
    long started = System.nanoTime();

    assertThat(
            api.login(AdminAccountFixtures.KYP.id(), AdminAccountFixtures.KYP.password()).status())
        .isEqualTo(200);

    // 저장 시도 몇 번(각 500ms)과 bcrypt 검증이 들어간다. 기본값이면 분 단위로 늘어진다.
    assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(10));
  }

  private String loginCookie() {
    return api.login(AdminAccountFixtures.KYP.id(), AdminAccountFixtures.KYP.password())
        .sessionCookie()
        .orElseThrow();
  }

  /** 연결을 받아 두기만 하고 읽지도 쓰지도 않는다 — 커널 대기열이 연결을 받아 주므로 accept도 하지 않는다. */
  private static ServerSocket openSilentSocket() {
    try {
      return new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
