package com.yris.admin.job;

import static org.assertj.core.api.Assertions.assertThat;

import com.yris.admin.job.dto.interdomain.result.RegisteredAnimeResult;
import com.yris.admin.job.service.AnimeJobService;
import com.yris.admin.testsupport.PostgresSpringBootTest;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 등록 작품 목록 조회를 <strong>실제 계약 뷰 위에서</strong> 돌린다.
 *
 * <p>이 조회의 값은 세 뷰의 조인·산출·정렬에 얹혀 있어 목으로는 아무것도 확인되지 않는다. 뷰가 raw 테이블 위에 서 있으므로 픽스처는 테스트 커넥션으로 그 테이블에
 * 직접 넣는다 — 운영에서는 불가능한 경로이고, 잡 진행·작품 메타에는 대응하는 쓰기 계약이 아예 없다.
 *
 * <p>정렬 케이스의 표시명을 ASCII로 두는 것은 의도다. 정렬 기준을 검사하는 자리에서 <strong>DB 콜레이션</strong>까지 변수로 끌어들이면, 실패했을 때
 * «정렬식이 틀렸나 로케일이 다른가»를 가릴 수 없다.
 */
@PostgresSpringBootTest
class RegisteredAnimeQueryIT {

  @Autowired private AnimeJobService animeJobService;

  @Autowired
  @Qualifier("guideGenDataSource")
  private DataSource guideGenDataSource;

  @AfterEach
  void clearFixtures() {
    GuideGenJobFixtures.clear(guideGen());
  }

  @Nested
  @DisplayName("정렬")
  class Ordering {

    /** 실행 가능 여부가 첫 정렬 키다 — 어드민이 «지금 태울 수 있는 것»부터 보게 하는 것이 이 목록의 용도다. */
    @Test
    @DisplayName("정적 부적격 작품이 뒤 무리로 밀리고 각 무리 안은 이름순이다")
    void movesStaticallyIneligibleAnimeToTheBack() {
      register(1L, "bravo");
      register(2L, "alpha");
      withdrawn(3L, "charlie");
      incomplete(4L, "delta");

      assertThat(displayTitles()).containsExactly("alpha", "bravo", "charlie", "delta");
      assertThat(animeIds()).containsExactly(2L, 1L, 3L, 4L);
    }

    /** 활성 잡은 «지금은 안 된다»일 뿐 설정이 잘못된 것이 아니라, 무리를 가르지 않고 잠금 재료로만 나른다. */
    @Test
    @DisplayName("활성 잡 보유는 무리를 옮기지 않는다")
    void keepsAnimeWithActiveJobInTheFrontGroup() {
      register(1L, "bravo");
      GuideGenJobFixtures.insertJob(guideGen(), 1L, "queued", 1, 10, null);
      register(2L, "alpha");

      assertThat(displayTitles()).containsExactly("alpha", "bravo");
    }

    /** 동률 규칙이 없으면 같은 이름 두 작품의 순서가 실행마다 흔들린다. */
    @Test
    @DisplayName("표시명이 같으면 작품 식별자 오름차순이다")
    void breaksNameTiesByIdentifier() {
      register(7L, "same");
      register(3L, "same");

      assertThat(animeIds()).containsExactly(3L, 7L);
    }
  }

  @Nested
  @DisplayName("표시명")
  class DisplayTitle {

    /** 폴백 사슬의 끝이 식별자 문자열이라 이름이 빈 행이 나오지 않는다. */
    @Test
    @DisplayName("확보된 축을 순서대로 고르고 넷 다 없으면 식별자 문자열로 접힌다")
    void fallsBackThroughTitleAxes() {
      register(1L, null);
      GuideGenJobFixtures.insertAnimeMeta(guideGen(), 1L, null, "Romaji", "English", "Native");
      register(2L, null);
      GuideGenJobFixtures.insertAnimeMeta(guideGen(), 2L, null, null, "English", "Native");
      register(3L, null);
      GuideGenJobFixtures.insertAnimeMeta(guideGen(), 3L, null, null, null, "Native");
      register(4L, null);

      assertThat(byAnimeId(1L).displayTitle()).isEqualTo("Romaji");
      assertThat(byAnimeId(2L).displayTitle()).isEqualTo("English");
      assertThat(byAnimeId(3L).displayTitle()).isEqualTo("Native");
      assertThat(byAnimeId(4L).displayTitle()).as("메타 행이 아예 없어도 이름이 빈 행은 나오지 않는다").isEqualTo("4");
    }

    /** 빈 문자열로 저장된 한국어 제목은 «미확보»다 — 그렇게 취급하지 않으면 목록에 빈 줄이 그려진다. */
    @Test
    @DisplayName("빈 한국어 제목은 미확보로 보고 다음 축으로 넘어간다")
    void treatsBlankKoreanTitleAsMissing() {
      register(1L, null);
      GuideGenJobFixtures.insertAnimeMeta(guideGen(), 1L, "   ", "Romaji", null, null);

      assertThat(byAnimeId(1L).displayTitle()).isEqualTo("Romaji");
    }
  }

  @Nested
  @DisplayName("행 값")
  class RowValues {

    @Test
    @DisplayName("철회 작품은 철회 표시를 싣는다")
    void carriesWithdrawnFlag() {
      withdrawn(1L, "alpha");

      assertThat(byAnimeId(1L).withdrawn()).isTrue();
      assertThat(byAnimeId(1L).incompleteReasons()).isEmpty();
    }

    @Test
    @DisplayName("진입점·블록 선택이 둘 다 비면 결손 사유가 2건이다")
    void carriesBothIncompleteReasons() {
      incomplete(1L, "alpha");

      assertThat(byAnimeId(1L).incompleteReasons())
          .containsExactly("wiki_entrypoint_missing", "block_selection_empty");
    }

    /** 화면이 기본값을 지어내지 않게 «없음»을 그대로 나른다 — 온보딩 안내가 이 세 값에서 나온다. */
    @Test
    @DisplayName("잡 이력이 없는 작품은 진행·누적 요청이 비고 활성 잡이 없다")
    void reportsAbsentHistoryAsNulls() {
      register(1L, "alpha");

      RegisteredAnimeResult anime = byAnimeId(1L);
      assertThat(anime.progressedThrough()).isNull();
      assertThat(anime.requestedRange()).isNull();
      assertThat(anime.hasActiveJob()).isFalse();
    }

    /** 벌어진 정도가 «이어붙일 상황인가 막힌 상황인가»의 신호라 두 값을 함께 낸다. */
    @Test
    @DisplayName("누적 요청과 진행 총합을 나란히 낸다")
    void carriesRequestedRangeAndProgress() {
      register(1L, "alpha");
      GuideGenJobFixtures.insertJob(guideGen(), 1L, "succeeded", 1, 12, 7);

      RegisteredAnimeResult anime = byAnimeId(1L);
      assertThat(anime.requestedRange()).isEqualTo(new RegisteredAnimeResult.EpisodeRange(1, 12));
      assertThat(anime.progressedThrough()).isEqualTo(7);
    }

    @Test
    @DisplayName("활성 잡 판정은 큐 대기·실행 중만 참이다")
    void marksOnlyQueuedOrRunningAsActive() {
      register(1L, "alpha");
      GuideGenJobFixtures.insertJob(guideGen(), 1L, "queued", 1, 10, null);
      register(2L, "bravo");
      GuideGenJobFixtures.insertJob(guideGen(), 2L, "succeeded", 1, 10, 10);
      GuideGenJobFixtures.insertJob(guideGen(), 2L, "failed", 11, 20, null);

      assertThat(byAnimeId(1L).hasActiveJob()).isTrue();
      assertThat(byAnimeId(2L).hasActiveJob()).as("종단 잡만 있으면 활성이 아니다").isFalse();
    }
  }

  /** 0건은 오류가 아니다 — 화면이 이 응답으로 시작 안내를 그린다. */
  @Test
  @DisplayName("등록 작품이 없으면 빈 목록이다")
  void returnsEmptyListWhenNothingIsRegistered() {
    assertThat(animeJobService.listRegistered()).isEmpty();
  }

  private void register(long animeId, String displayTitle) {
    GuideGenJobFixtures.registerAnime(guideGen(), animeId);
    if (displayTitle != null) {
      GuideGenJobFixtures.insertAnimeMeta(guideGen(), animeId, displayTitle, null, null, null);
    }
  }

  private void withdrawn(long animeId, String displayTitle) {
    GuideGenJobFixtures.registerWithdrawnAnime(guideGen(), animeId);
    GuideGenJobFixtures.insertAnimeMeta(guideGen(), animeId, displayTitle, null, null, null);
  }

  private void incomplete(long animeId, String displayTitle) {
    GuideGenJobFixtures.registerIncompleteAnime(guideGen(), animeId);
    GuideGenJobFixtures.insertAnimeMeta(guideGen(), animeId, displayTitle, null, null, null);
  }

  private List<String> displayTitles() {
    return animeJobService.listRegistered().stream()
        .map(RegisteredAnimeResult::displayTitle)
        .toList();
  }

  private List<Long> animeIds() {
    return animeJobService.listRegistered().stream().map(RegisteredAnimeResult::animeId).toList();
  }

  private RegisteredAnimeResult byAnimeId(long animeId) {
    return animeJobService.listRegistered().stream()
        .filter(anime -> anime.animeId() == animeId)
        .findFirst()
        .orElseThrow();
  }

  private JdbcClient guideGen() {
    return JdbcClient.create(guideGenDataSource);
  }
}
