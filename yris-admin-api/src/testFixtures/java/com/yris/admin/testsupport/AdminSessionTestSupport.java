package com.yris.admin.testsupport;

import com.yris.admin.common.security.AdminSession;
import java.time.Instant;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.mock.web.MockHttpSession;

/**
 * 보호 컨트롤러의 슬라이스 테스트가 쓰는 인증 우회 수단.
 *
 * <p>인증 인터셉터는 {@code WebMvcConfigurer}를 거쳐 등록되고 그 타입은 컨트롤러 슬라이스에 자동으로 딸려 온다. 그래서 인증과 무관한 컨트롤러를 검사하려
 * 해도 요청이 401로 끝난다. 프로덕션 코드에 테스트 전용 분기를 심는 대신 <strong>유효한 세션을 실어 보내는 수단</strong>을 공용으로 낸다 — 각 스토리가
 * 자기만의 우회 장치를 발명하면 그중 하나가 프로덕션으로 새는 것은 시간 문제다.
 *
 * <p>쓰는 법:
 *
 * <pre>{@code
 * @WebMvcTest(SomeController.class)
 * @Import(AdminSessionTestSupport.class)
 * class SomeControllerTest {
 *   @Autowired MockMvcTester mvc;
 *
 *   @Test
 *   void reads() {
 *     assertThat(mvc.get().uri("/v1/…").session(authenticatedSession())).hasStatusOk();
 *   }
 * }
 * }</pre>
 */
@TestConfiguration(proxyBeanMethods = false)
public class AdminSessionTestSupport {

  /** 세션 발급 시각의 기준. 만료는 여기에 수명을 더한 시각이다. */
  public static final Instant ISSUED_AT = Instant.parse("2026-08-16T00:00:00Z");

  /** 통합 테스트가 실제로 넣는 계정과 같아야 한다 — 슬라이스와 통합이 다른 계정을 가리키면 두 층의 기대가 조용히 갈린다. */
  public static final String ACCOUNT_ID = AdminAccountFixtures.KYP.id();

  /** 슬라이스에는 실제 시계 빈이 올라오지 않는다 — 만료 판정이 실행 시각에 좌우되지 않게 여기서 채운다. */
  @Bean
  public MutableClock clock() {
    return new MutableClock(ISSUED_AT);
  }

  /** 기본 계정으로 방금 발급된 세션. */
  public static MockHttpSession authenticatedSession() {
    return authenticatedSession(ACCOUNT_ID, ISSUED_AT);
  }

  /**
   * 유효한 세션이 실린 요청을 만들기 위한 세션 객체.
   *
   * <p>속성 이름을 테스트가 직접 적지 않는다 — 프로덕션 상수를 그대로 쓰므로, 이름이 바뀌면 컴파일이 깨져 조용히 어긋나지 않는다.
   */
  public static MockHttpSession authenticatedSession(String accountId, Instant issuedAt) {
    MockHttpSession session = new MockHttpSession();
    session.setAttribute(AdminSession.ACCOUNT_ID, accountId);
    session.setAttribute(AdminSession.ISSUED_AT, issuedAt);
    return session;
  }
}
