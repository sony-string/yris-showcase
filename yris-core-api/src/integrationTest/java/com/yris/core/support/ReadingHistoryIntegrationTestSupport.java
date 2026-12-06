package com.yris.core.support;

import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 읽음 이력 통합 테스트의 공통 배선 — 실 PostgreSQL + 로그인 세션 + 작품 축 (D-08 · SPEC §6).
 *
 * <p>세션을 코드로 만들지 않고 <b>실제 가입 플로를 태워</b> 얻는다(부모 클래스의 헬퍼) — 두 축 API는 전부 AT 인증이 전제라, 인증을 흉내 내면 "탈퇴 계정의
 * 잔여 AT가 막히는가"(케이스 7) 같은 케이스가 성립하지 않는다.
 *
 * <p>두 축은 누적 이벤트 로그이므로(ARCH §4) 하위 케이스의 단언 대상은 "행의 값"이 아니라 <b>쌓인 이벤트</b>와 <b>거기서 파생된 현재 값</b> 두 가지다
 * — 조회 헬퍼는 {@link ReadingHistoryTestData}에 있다.
 *
 * <p>정리를 <b>@BeforeEach에 두는</b> 것은 컨테이너가 전 테스트 공유라 클래스 간 데이터가 남기 때문이다(인메모리 시절엔 없던 실패 모드다). 순서는 상속을
 * 그대로 탄다: 부모가 계정·정책과 두 축을 지운 뒤에야 여기서 작품 축을 지울 수 있다({@code episode}를 두 축이 참조한다). 작품 축은 큐레이션 픽스처가
 * 심으므로 제목 번역 행 회수는 삭제 트리거가 맡는다.
 */
public abstract class ReadingHistoryIntegrationTestSupport extends AuthIntegrationTestSupport {

  protected static final int SEASONS = 2;
  protected static final int EPISODES_PER_SEASON = 12;

  protected ReadingHistoryTestData history;
  protected Session session;
  protected long userId;

  /** 시즌 2 × 회차 12를 갖는 작품 둘 — 축 독립·정렬 케이스가 최소 두 작품을 요구한다. */
  protected long frieren;

  protected long konosuba;

  @BeforeEach
  void prepareReadingHistory() {
    history = new ReadingHistoryTestData(jdbcTemplate);
    history.repairRecentViewWrite();
    history.clean();

    frieren = history.anime("장송의 프리렌", SEASONS, EPISODES_PER_SEASON);
    konosuba = history.anime("코노스바", SEASONS, EPISODES_PER_SEASON);

    session = authenticate(registeredSession());
    userId = jdbcTemplate.queryForObject("select id from users", Long.class);
  }

  protected MvcTestResult declare(long animeId, int season, int episode) {
    return mvc.put()
        .uri("/v1/users/me/progress/{animeId}", animeId)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + session.accessToken())
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"season\":%d,\"episode\":%d}".formatted(season, episode))
        .exchange();
  }

  protected MvcTestResult readingHistory() {
    return mvc.get()
        .uri("/v1/users/me/reading-history")
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + session.accessToken())
        .exchange();
  }

  protected MvcTestResult sync(String body) {
    return mvc.post()
        .uri("/v1/users/me/reading-history/sync")
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + session.accessToken())
        .contentType(MediaType.APPLICATION_JSON)
        .content(body)
        .exchange();
  }

  /** 로컬 스냅샷 한 축의 한 항목 — {@code "12": {"season":2,"episode":5,"updatedAt":1753...}} */
  protected String entry(long animeId, int season, int episode, Instant updatedAt) {
    return "\"%d\":{\"season\":%d,\"episode\":%d,\"updatedAt\":%d}"
        .formatted(animeId, season, episode, updatedAt.toEpochMilli());
  }

  protected String snapshot(String progressEntries, String recentViewEntries) {
    return "{\"v\":1,\"progress\":{%s},\"recentView\":{%s}}"
        .formatted(progressEntries, recentViewEntries);
  }

  /** MockMvcTester를 노출해 하위 테스트가 임의 요청을 만들 수 있게 한다. */
  protected MockMvcTester mvc() {
    return mvc;
  }

  /**
   * 연속 쓰기 사이에 시각 간격을 벌린다.
   *
   * <p>이벤트의 유니크 키가 {@code (user_id, episode_id, created_at)}이라(§6 D-9) 같은 회차를 같은 시각에 두 번 쓰면 뒤엣것이
   * 흡수돼 행이 덜 쌓인다 — 같은 회차를 거듭 쓰고 누적 행 수를 정확히 단언하는 케이스(3)가 서버 시계 해상도에 기대지 않도록 명시적으로 벌린다. 실제 요청 왕복은
   * 이보다 훨씬 오래 걸리지만, 그 사실에 의존하는 것과 보장하는 것은 다르다.
   */
  protected void tick() {
    try {
      Thread.sleep(2);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(interrupted);
    }
  }
}
