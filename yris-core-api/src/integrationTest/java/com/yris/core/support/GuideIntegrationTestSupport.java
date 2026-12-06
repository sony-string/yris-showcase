package com.yris.core.support;

import com.yris.core.common.token.AccessTokenProvider;
import com.yris.core.guide.repository.GuideViewRepository;
import com.yris.core.seo.service.WebPageTemplate;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;

/**
 * 가이드 서빙 통합 테스트의 공통 배선 (FDH-116) — 작품 축 + 로그인 세션(부모) 위에 DynamoDB 게시본을 얹는다.
 *
 * <p>부모({@link ReadingHistoryIntegrationTestSupport})가 시즌 2 × 회차 12짜리 작품 두 개(frieren·konosuba)와 실제
 * 가입 세션을 이미 준비한다 — 가이드 테스트는 그 축 위에 게시본만 심으면 된다. 통산 N은 부모 축 기준으로 S1E{k}=k · S2E{k}=12+k다.
 */
@Import(DynamoDbTestcontainersConfiguration.class)
@TestPropertySource(
    properties =
        "yris.dynamodb.guide-table-name=" + DynamoDbTestcontainersConfiguration.GUIDE_TABLE)
public abstract class GuideIntegrationTestSupport extends ReadingHistoryIntegrationTestSupport {

  @Autowired protected DynamoDbAsyncClient dynamoDb;

  /**
   * 게시 상한 조회 실패 주입용 스파이(케이스 73). 스텁이 없으면 실물 그대로 동작하고, 스텁은 테스트마다 초기화된다.
   *
   * <p>실패 케이스 클래스에만 두면 컨텍스트 캐시 키가 갈려 컨텍스트가 하나 더 뜬다. 컨텍스트마다 커넥션 풀(10개)을 쥐고 있어서 PostgreSQL 컨테이너의
   * {@code max_connections}(100)에 닿으면 다음 컨텍스트가 부팅에 실패한다. 이때 공유 컨테이너까지 닫혀 뒤의 테스트가 모두 30초씩 기다리다 실패한다.
   * 그래서 가이드 테스트 전부가 이 컨텍스트 하나를 쓴다.
   */
  @MockitoSpyBean protected GuideViewRepository viewRepository;

  /** 가이드 페이지 첫 HTML의 앱 틀 — 테스트에는 웹이 없어서 틀을 스텁한다. 컨텍스트를 하나로 두려고 위 스파이와 같은 자리에 둔다. */
  @MockitoSpyBean protected WebPageTemplate webPageTemplate;

  protected GuideViewTestData views;

  @BeforeEach
  void prepareGuideViews() {
    views = new GuideViewTestData(dynamoDb, DynamoDbTestcontainersConfiguration.GUIDE_TABLE);
    views.clean();
  }

  protected MvcTestResult getGuide(long animeId, String season, String episode, String lang) {
    return getGuide(animeId, season, episode, lang, null);
  }

  protected MvcTestResult getGuide(
      long animeId, String season, String episode, String lang, String accessToken) {
    var request = mvc.get().uri("/v1/anime/{animeId}/guide", animeId);
    if (season != null) {
      request = request.param("season", season);
    }
    if (episode != null) {
      request = request.param("episode", episode);
    }
    if (lang != null) {
      request = request.param("lang", lang);
    }
    if (accessToken != null) {
      request = request.header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken);
    }
    return request.exchange();
  }

  /**
   * 표준 블록 10종 — 노출 구성이 고를 수 있는 어휘 전량이자, 아래 기본 구성이 세우는 목록이다.
   *
   * <p>순서가 <strong>사전순</strong>인 것은 게시본 저장소의 정렬 키와 같은 순서라야 «구성을 걸어도 순서가 그대로»가 되기 때문이다. 순서 자체를 확인하는
   * 테스트는 자기 구성을 따로 반영한다.
   */
  protected static final List<String> ALL_BLOCK_TYPES =
      List.of(
          "ability-table",
          "battle-record",
          "character-graph",
          "clue-board",
          "deduction-board",
          "episode-summary",
          "music-releases",
          "season-summary",
          "timeline",
          "world-memo");

  /**
   * 두 픽스처 작품에 «10종 전부» 기본 구성을 반영해 둔다 — 노출 구성이 붙기 전과 같은 화면을 만드는 상태다.
   *
   * <p>구성이 없으면 게시본이 있어도 빈 배열이 나가므로(SPEC-FDH-145-serving §2), 구성을 보지 않는 테스트가 이 기본값 위에서 돈다. 구성 자체를
   * 확인하는 테스트는 자기 구성을 다시 반영해 이 값을 덮는다.
   */
  @BeforeEach
  void publishDefaultBlockLayouts() {
    publishAnimeLayout(frieren, ALL_BLOCK_TYPES);
    publishAnimeLayout(konosuba, ALL_BLOCK_TYPES);
  }

  /** 작품 기본 구성을 반영한다 — 쓰기 주체가 어드민(크로스 DB 직접 쓰기)이라 테스트도 SQL로 직접 쓴다. */
  protected void publishAnimeLayout(long animeId, List<String> blockTypes) {
    jdbcTemplate.update("delete from anime_block_layout where anime_id = ?", animeId);
    Long layoutId =
        jdbcTemplate.queryForObject(
            "insert into anime_block_layout (anime_id) values (?) returning id",
            Long.class,
            animeId);
    insertItems("anime_block_layout_item", "layout_id", layoutId, blockTypes);
  }

  /** 그 작품에 반영된 구성을 통째로 없앤다 — 「구성 단계를 빠뜨린 작품」의 모습이다. */
  protected void clearAnimeLayout(long animeId) {
    jdbcTemplate.update("delete from anime_block_layout where anime_id = ?", animeId);
  }

  /** 회차 예외 구성을 반영한다. 빈 목록이면 «구성 행은 있고 항목이 0개»가 된다 — 상속 복귀와 다른 상태다. */
  protected void publishEpisodeLayout(
      long animeId, int season, int episode, List<String> blockTypes) {
    long episodeId = history.episodeId(animeId, season, episode);
    jdbcTemplate.update("delete from episode_block_override where episode_id = ?", episodeId);
    Long overrideId =
        jdbcTemplate.queryForObject(
            "insert into episode_block_override (episode_id) values (?) returning id",
            Long.class,
            episodeId);
    insertItems("episode_block_override_item", "override_id", overrideId, blockTypes);
  }

  /** 상속 복귀 — 그 회차의 구성 «행»을 지운다. 항목은 연쇄 삭제로 함께 사라진다. */
  protected void revertEpisodeToInheritance(long animeId, int season, int episode) {
    jdbcTemplate.update(
        "delete from episode_block_override where episode_id = ?",
        history.episodeId(animeId, season, episode));
  }

  private void insertItems(String table, String ownerColumn, Long ownerId, List<String> blocks) {
    for (int index = 0; index < blocks.size(); index++) {
      jdbcTemplate.update(
          "insert into %s (%s, block_type, display_order) values (?, ?, ?)"
              .formatted(table, ownerColumn),
          ownerId,
          blocks.get(index),
          index + 1);
    }
  }

  /** 노출 제어 조작 — 쓰기 주체가 어드민 SQL 직접 쓰기(D-37 3항)라 테스트도 같은 경로로 바꾼다. */
  protected void setPublishStatus(String table, long id, String status) {
    jdbcTemplate.update("update " + table + " set publish_status = ? where id = ?", status, id);
  }

  /** 회차 제목을 심는다 — 번역 포인터(fresh-mint)와 함께. 픽스처 기본은 제목 없음(null)이다. */
  protected void setEpisodeTitle(long animeId, int season, int episode, String ko, String en) {
    long translationId =
        jdbcTemplate.queryForObject(
            "insert into translation (ko_text, en_text) values (?, ?) returning id",
            Long.class,
            ko,
            en);
    jdbcTemplate.update(
        "update episode set title_translation_id = ? where id = ?",
        translationId,
        history.episodeId(animeId, season, episode));
  }

  /** 서명은 유효하지만 만료된 AT — fail-open(케이스 15)은 "만료 토큰"이 정확히 익명과 같아야 한다는 검증이라 서명 실패 토큰으로 대신하지 않는다. */
  protected String expiredAccessToken() {
    UUID uid =
        UUID.fromString(jdbcTemplate.queryForObject("select uid::text from users", String.class));
    Clock past = Clock.fixed(Instant.now().minus(Duration.ofHours(1)), ZoneOffset.UTC);
    return new AccessTokenProvider(tokenProperties, past).issue(uid);
  }
}
