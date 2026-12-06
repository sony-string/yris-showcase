package com.yris.core.progress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.yris.core.support.ReadingHistoryIntegrationTestSupport;
import com.yris.core.support.ReadingHistoryTestData.Event;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * 동기화 병합 — 이벤트 합집합·중복 흡수·미래 캡·무효 항목 노출 (케이스 18~23, 26~29 · §6 D-4 · D-40).
 *
 * <p>2026-07-25 개정으로 병합은 <b>비교·채택이 아니라 이벤트 합집합</b>이다: 로컬 항목은 오래됐어도 전부 이력으로 남고, "축별 최신 채택"(D-31)은
 * 저장이 아니라 파생 계층에서 성립한다. 그래서 케이스마다 <b>쌓인 행</b>과 <b>파생 현재 값</b>을 함께 단언한다.
 */
class ReadingHistorySyncIntegrationTest extends ReadingHistoryIntegrationTestSupport {

  private static final Instant OLD = Instant.parse("2026-07-20T00:00:00Z");
  private static final Instant NEW = Instant.parse("2026-07-22T00:00:00Z");

  @AfterEach
  void repair() {
    history.repairRecentViewWrite();
  }

  @Nested
  @DisplayName("이벤트 합집합")
  class EventUnion {

    @Test
    @DisplayName("케이스 18 — 로컬이 오래된 축은 이력으로만 남고, 최신인 축은 파생 현재 값이 로컬로 바뀐다")
    void derivesLatestPerAxis() {
      history.progressEvent(userId, frieren, 2, 6, NEW);
      history.recentViewEvent(userId, frieren, 2, 4, OLD);

      MvcTestResult result = sync(snapshot(entry(frieren, 2, 5, OLD), entry(frieren, 2, 2, NEW)));

      assertThat(result).hasStatusOk();
      // 진행도: 로컬(OLD)이 서버(NEW)보다 오래됐다 — 항목은 이력으로 남되 파생 현재 값은 서버 승(D-31).
      assertThat(history.progressRows(userId, frieren)).hasSize(2);
      assertThat(history.latestProgress(userId, frieren))
          .extracting(Event::season, Event::episode)
          .containsExactly(2, 6);
      // 최근 조회: 로컬이 최신이라 파생 현재 값이 로컬로 바뀐다 — 판정은 작품별 × 축별로 따로다(US-5.3).
      assertThat(history.recentViewRows(userId, frieren)).hasSize(2);
      assertThat(history.latestRecentView(userId, frieren))
          .extracting(Event::season, Event::episode)
          .containsExactly(2, 2);
      // 응답도 같은 트랜잭션에서 파생해 조립한 값이다(§6 D-4).
      assertThat(result).bodyJson().extractingPath("$.items[0].progress.episode").isEqualTo(6);
      assertThat(result).bodyJson().extractingPath("$.items[0].recentView.episode").isEqualTo(2);
    }

    @Test
    @DisplayName("케이스 18 — 서버에 이벤트가 없으면 로컬 항목이 그대로 첫 이벤트가 된다")
    void appendsWhenServerHasNoEvent() {
      sync(snapshot(entry(frieren, 1, 3, OLD), ""));

      assertThat(history.progressRows(userId)).containsExactly(new Event(frieren, 1, 3, OLD));
    }

    @Test
    @DisplayName("케이스 19 — 서버에 이미 있는 이벤트와 동일한 항목은 다시 쓰이지 않는다")
    void ignoresDuplicateEvent() {
      history.progressEvent(userId, frieren, 1, 3, OLD);

      MvcTestResult result = sync(snapshot(entry(frieren, 1, 3, OLD), ""));

      assertThat(result).hasStatusOk();
      // (user, episode, created_at)이 같으면 "이미 반영된 이벤트"라 쓰기 0건이다 — 행이 늘지 않는다(§6 D-9).
      assertThat(history.progressRows(userId)).containsExactly(new Event(frieren, 1, 3, OLD));
    }

    @Test
    @DisplayName("케이스 20 — 같은 스냅샷을 다시 보내면 응답이 같고 두 번째 요청은 쓰기가 없다")
    void isIdempotentForSameSnapshot() {
      String snapshot = snapshot(entry(frieren, 1, 3, OLD), entry(konosuba, 2, 5, OLD));

      String first = bodyOf(sync(snapshot));
      List<Event> progressAfterFirst = history.progressRows(userId);
      List<Event> recentViewAfterFirst = history.recentViewRows(userId);

      String second = bodyOf(sync(snapshot));

      assertThat(second).isEqualTo(first);
      // 1회차에 저장된 이벤트와 2회차가 보낸 이벤트가 같은 (user, episode, created_at)이라 쓰기가 없다.
      assertThat(history.progressRows(userId)).containsExactlyElementsOf(progressAfterFirst);
      assertThat(history.recentViewRows(userId)).containsExactlyElementsOf(recentViewAfterFirst);
    }
  }

  @Nested
  @DisplayName("클라이언트 시각")
  class ClientClock {

    @Test
    @DisplayName("케이스 21 — 서버보다 미래인 시각은 저장할 때 서버 시각으로 눌린다")
    void capsFutureTimestamp() {
      Instant future = Instant.now().plusSeconds(86_400);

      sync(snapshot(entry(frieren, 1, 3, future), ""));

      // 항목 자체는 정상 참여하되(값이 저장됨) 시각만 캡된다 — 제외는 곧 유실이다(§6 D-4 · SC-2).
      Event stored = history.latestProgress(userId, frieren);
      assertThat(stored).extracting(Event::season, Event::episode).containsExactly(1, 3);
      assertThat(stored.createdAt())
          .isBefore(future)
          .isCloseTo(Instant.now(), within(1, ChronoUnit.MINUTES));
    }
  }

  @Nested
  @DisplayName("무효 항목")
  class InvalidEntries {

    @Test
    @DisplayName("케이스 22 — 실존하지 않는 항목만 건너뛰고 나머지는 병합하며 제외 사실을 돌려준다")
    void skipsInvalidAndReportsThem() {
      long unknownAnime = history.unknownAnimeId();
      long shirobako = history.anime("시로바코", 1, 12);

      MvcTestResult result =
          sync(
              snapshot(
                  "%s,%s".formatted(entry(frieren, 1, 3, OLD), entry(unknownAnime, 1, 1, OLD)),
                  "%s,%s"
                      .formatted(
                          entry(konosuba, 2, 5, OLD),
                          entry(shirobako, 1, EPISODES_PER_SEASON + 9, NEW))));

      assertThat(result).hasStatusOk();
      // 유효 항목은 그대로 병합된다 — 무효 항목 하나가 전체를 실패시키지 않는다(D-40).
      assertThat(history.progressRows(userId)).containsExactly(new Event(frieren, 1, 3, OLD));
      assertThat(history.recentViewRows(userId)).containsExactly(new Event(konosuba, 2, 5, OLD));
      assertThat(result).bodyJson().extractingPath("$.skipped").asArray().hasSize(2);
      assertThat(result)
          .bodyJson()
          .extractingPath("$.skipped[*].reason")
          .asArray()
          .containsExactlyInAnyOrder("anime-not-found", "episode-not-found");
      assertThat(result)
          .bodyJson()
          .extractingPath("$.skipped[*].axis")
          .asArray()
          .containsExactlyInAnyOrder("progress", "recentView");
    }

    @Test
    @DisplayName("케이스 23 — 모든 항목이 무효여도 200이고 전량이 제외 목록에 담긴다")
    void reportsAllWhenEverythingIsInvalid() {
      long unknownAnime = history.unknownAnimeId();

      MvcTestResult result = sync(snapshot(entry(unknownAnime, 1, 1, OLD), ""));

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.items").asArray().isEmpty();
      assertThat(result).bodyJson().extractingPath("$.skipped").asArray().hasSize(1);
      assertThat(history.progressRows(userId)).isEmpty();
    }
  }

  @Nested
  @DisplayName("트랜잭션 경계")
  class TransactionBoundary {

    @Test
    @DisplayName("케이스 27 — 뒤 축 쓰기가 실패하면 앞 축 이벤트도 남지 않는다")
    void rollsBackEverythingOnFailure() {
      history.breakRecentViewWrite();

      // 응답은 실패로 끝난다(전역 advice가 다루지 않는 예외) — 여기서 볼 것은 상태이므로 결과를 들여다보지 않는다.
      sync(snapshot(entry(frieren, 1, 3, OLD), entry(konosuba, 2, 5, OLD)));

      // 전부-또는-전무다 — 반병합 상태가 남으면 "유실 0건"(SC-2)을 검증할 수 없다(§6 D-4).
      assertThat(history.progressRows(userId)).isEmpty();
      assertThat(history.recentViewRows(userId)).isEmpty();
    }

    @Test
    @DisplayName("케이스 28 — 로컬에 없는 서버 항목은 병합 대상이 아니며 값도 시각도 그대로다")
    void keepsServerOnlyEntries() {
      history.progressEvent(userId, konosuba, 2, 9, OLD);

      MvcTestResult result = sync(snapshot(entry(frieren, 1, 3, NEW), ""));

      assertThat(history.progressRows(userId, konosuba))
          .containsExactly(new Event(konosuba, 2, 9, OLD));
      // 병합 대상이 아닐 뿐 응답 items에는 들어온다 — 병합 후 서버 상태 전량이 응답이다(§3.2).
      assertThat(result)
          .bodyJson()
          .extractingPath("$.items[*].animeId")
          .asArray()
          .contains((int) konosuba);
    }
  }

  @Nested
  @DisplayName("축 독립·규모")
  class IndependenceAndScale {

    @Test
    @DisplayName("케이스 29 — 한 축만 담긴 스냅샷은 다른 축의 이벤트를 만들지 않는다")
    void doesNotCreateOtherAxis() {
      sync(snapshot(entry(frieren, 1, 3, OLD), ""));

      assertThat(history.progressRows(userId)).hasSize(1);
      assertThat(history.recentViewRows(userId)).isEmpty();
    }

    @Test
    @DisplayName("케이스 26 — 유효 항목이 300건이어도 개수를 이유로 거부하지 않고 전량 병합한다")
    void acceptsLargeSnapshot() {
      // 상한을 두지 않는다 — 로컬 이력은 사용자가 쌓은 데이터라 개수 거부가 곧 유실이다(SC-2 · §3.2).
      // 축 하나에 작품당 항목이 하나뿐이라(맵 키 = animeId) 300건을 만들려면 작품 150종이 필요하다.
      List<Long> bulk =
          IntStream.rangeClosed(1, 150)
              .mapToObj(index -> history.anime("대량-%d".formatted(index), 1, 1))
              .toList();
      String entries =
          bulk.stream().map(animeId -> entry(animeId, 1, 1, OLD)).collect(Collectors.joining(","));

      MvcTestResult result = sync(snapshot(entries, entries));

      assertThat(result).hasStatusOk();
      assertThat(result).bodyJson().extractingPath("$.skipped").asArray().isEmpty();
      assertThat(result).bodyJson().extractingPath("$.items").asArray().hasSize(150);
      assertThat(history.progressRows(userId)).hasSize(150);
      assertThat(history.recentViewRows(userId)).hasSize(150);
    }
  }
}
