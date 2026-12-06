package com.yris.admin.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.testsupport.AdminAccountFixtures;
import com.yris.admin.testsupport.MutableClock;
import com.yris.admin.testsupport.PostgresWebSpringBootTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;
import org.springframework.test.context.bean.override.convention.TestBean;

/**
 * 하루가 지나면 끊기는가 — 그리고 그 "하루"가 어디서 오는가.
 *
 * <p>만료는 마지막 접근이 아니라 <strong>발급 시각</strong>에서 잰다. 세션 저장소의 유휴 만료에 맡기면 요청이 올 때마다 뒤로 밀려, 화면을 열어 두는
 * 것만으로 로그인이 무한히 연장된다.
 */
@PostgresWebSpringBootTest
class SessionExpiryIT {

  private static final Instant ISSUED_AT = Instant.parse("2026-08-16T00:00:00Z");
  private static final Duration TTL = Duration.ofDays(1);
  private static final MutableClock TEST_CLOCK = new MutableClock(ISSUED_AT);

  @TestBean private Clock clock;

  @LocalServerPort private int port;

  @Autowired private DataSource dataSource;
  @Autowired private Environment environment;

  private AdminApiClient api;

  static Clock clock() {
    return TEST_CLOCK;
  }

  @BeforeEach
  void setUp() {
    TEST_CLOCK.setInstant(ISSUED_AT);
    api = new AdminApiClient(port);
    AdminAccountFixtures.insertAll(dataSource);
  }

  @Nested
  @DisplayName("절대 만료")
  class AbsoluteExpiry {

    @Test
    @DisplayName("응답이 내려준 만료 시각은 발급 시각의 하루 뒤다")
    void reportsIssuedAtPlusOneDay() {
      assertThat(login().body()).contains("\"expiresAt\":\"" + ISSUED_AT.plus(TTL) + "\"");
    }

    @Test
    @DisplayName("내려준 만료 시각 1초 전까지는 통과한다")
    void passesUntilOneSecondBeforeExpiry() {
      String cookie = loginCookie();
      TEST_CLOCK.setInstant(ISSUED_AT.plus(TTL).minusSeconds(1));

      assertThat(api.session(cookie).status()).isEqualTo(200);
    }

    @Test
    @DisplayName("내려준 만료 시각이 되면 거부한다 — 표시와 거부 시점이 갈리지 않는다")
    void rejectsAtTheReportedExpiry() {
      String cookie = loginCookie();
      TEST_CLOCK.setInstant(ISSUED_AT.plus(TTL));

      assertThat(api.session(cookie).status()).isEqualTo(401);
    }

    @Test
    @DisplayName("만료 요청은 401 unauthenticated와 삭제 쿠키를 함께 받는다")
    void rejectsWithExpiredCookie() {
      String cookie = loginCookie();
      TEST_CLOCK.setInstant(ISSUED_AT.plus(TTL).plusSeconds(1));

      AdminApiClient.Response response = api.session(cookie);

      assertThat(response.status()).isEqualTo(401);
      assertThat(response.body()).contains("\"type\":\"unauthenticated\"");
      assertThat(response.setCookies()).anyMatch(value -> value.contains("Max-Age=0"));
    }

    @Test
    @DisplayName("만료로 거부된 세션은 되살아나지 않는다")
    void neverResurrects() {
      String cookie = loginCookie();
      TEST_CLOCK.setInstant(ISSUED_AT.plus(TTL).plusSeconds(1));
      assertThat(api.session(cookie).status()).isEqualTo(401);

      // 시계를 만료 이전으로 되돌려도 그 식별자는 이미 없다.
      TEST_CLOCK.setInstant(ISSUED_AT.plusSeconds(1));
      assertThat(api.session(cookie).status()).isEqualTo(401);
    }

    @Test
    @DisplayName("요청을 처리해도 만료가 뒤로 밀리지 않는다")
    void doesNotSlide() {
      String cookie = loginCookie();

      TEST_CLOCK.setInstant(ISSUED_AT.plus(Duration.ofHours(23)));
      assertThat(api.session(cookie).status()).isEqualTo(200);

      TEST_CLOCK.setInstant(ISSUED_AT.plus(TTL));
      assertThat(api.session(cookie).status()).isEqualTo(401);
    }
  }

  @Nested
  @DisplayName("수명이 적힌 두 자리")
  class LifetimeSettings {

    @Test
    @DisplayName("쿠키 수명과 서버가 쥔 수명이 같다")
    void cookieAndServerAgree() {
      assertThat(environment.getProperty("yris.admin.session.ttl", Duration.class)).isEqualTo(TTL);
      assertThat(environment.getProperty("server.servlet.session.cookie.max-age", Duration.class))
          .isEqualTo(TTL);
    }
  }

  private AdminApiClient.Response login() {
    return api.login(AdminAccountFixtures.KYP.id(), AdminAccountFixtures.KYP.password());
  }

  private String loginCookie() {
    return login().sessionCookie().orElseThrow();
  }
}
