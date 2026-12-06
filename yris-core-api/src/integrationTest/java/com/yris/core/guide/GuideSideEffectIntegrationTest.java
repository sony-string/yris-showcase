package com.yris.core.guide;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.core.support.GuideIntegrationTestSupport;
import com.yris.core.support.ReadingHistoryTestData.Event;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 익명 강등·최근 조회 부수효과 (FDH-116 · SPEC-FDH-7-serving §4 케이스 15~17).
 *
 * <p>부수효과 실패(케이스 17)는 스텁이 아니라 <b>실제 쓰기를 깨서</b> 본다 — best-effort 삼킴의 소유가 피호출자(progress)라는 계약까지 함께
 * 검증된다(SPEC §6은 스텁을 예고했으나 실경로 검증이 더 강하다).
 */
class GuideSideEffectIntegrationTest extends GuideIntegrationTestSupport {

  @AfterEach
  void repair() {
    history.repairRecentViewWrite();
  }

  @Nested
  @DisplayName("익명 강등 (fail-open)")
  class AnonymousDowngrade {

    @Test
    @DisplayName("케이스 15 — 만료 토큰은 401 없이 익명과 동일한 200이고 기록만 생략된다")
    void expiredTokenDowngradesToAnonymous() {
      views.putMeta(frieren, 24);
      views.putSimpleBlock(frieren, "ko", 5, "episode-summary");

      MvcTestResult withExpired = getGuide(frieren, "1", "5", "ko", expiredAccessToken());
      MvcTestResult anonymous = getGuide(frieren, "1", "5", "ko");

      assertThat(withExpired).hasStatus(HttpStatus.OK);
      assertThat(bodyOf(withExpired)).isEqualTo(bodyOf(anonymous));
      assertThat(history.recentViewRows(userId)).isEmpty();
    }

    @Test
    @DisplayName("토큰 없음 — 익명 조회는 기록 자체를 시도하지 않는다")
    void anonymousLeavesNoRows() {
      views.putMeta(frieren, 24);

      assertThat(getGuide(frieren, "1", "1", "ko")).hasStatus(HttpStatus.OK);

      assertThat(history.recentViewRows(userId)).isEmpty();
    }
  }

  @Nested
  @DisplayName("최근 조회 부수효과")
  class RecentViewHook {

    @Test
    @DisplayName("케이스 16 — 200이면 기록이 성립하고(준비 중 포함) 저장 값은 해석된 episode_id다")
    void recordsOnAnySuccessfulView() {
      views.putMeta(frieren, 24);
      views.putSimpleBlock(frieren, "ko", 17, "episode-summary");

      // 게시본 있는 회차
      assertThat(getGuide(frieren, "2", "5", "ko", session.accessToken())).hasStatus(HttpStatus.OK);
      // 준비 중(빈 blocks)도 200 = 조회 성립이다(ARCH-FDH-28 §6 D-7)
      assertThat(getGuide(frieren, "1", "2", "ko", session.accessToken())).hasStatus(HttpStatus.OK);
      // 404는 기록하지 않는다
      assertThat(getGuide(frieren, "9", "99", "ko", session.accessToken()))
          .hasStatus(HttpStatus.NOT_FOUND);

      assertThat(history.recentViewRows(userId)).hasSize(2);
      // 저장이 튜플 재해석 없이 조회가 해석한 episode_id로 이뤄졌다(§6 D-7) —
      // 행의 episode_id를 축으로 되편 값이 요청 튜플과 일치한다.
      assertThat(history.latestRecentView(userId, frieren))
          .extracting(Event::season, Event::episode)
          .containsExactly(1, 2);
    }

    @Test
    @DisplayName("케이스 17 — 기록 실패는 삼켜지고 200이 유지된다")
    void recordingFailureNeverBreaksTheView() {
      views.putMeta(frieren, 24);
      views.putSimpleBlock(frieren, "ko", 5, "episode-summary");
      history.breakRecentViewWrite();

      MvcTestResult result = getGuide(frieren, "1", "5", "ko", session.accessToken());

      assertThat(result).hasStatus(HttpStatus.OK);
      assertThat(history.recentViewRows(userId)).isEmpty();
    }
  }
}
