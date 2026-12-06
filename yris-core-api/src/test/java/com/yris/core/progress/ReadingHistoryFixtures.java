package com.yris.core.progress;

import com.yris.core.curation.CurationFixtures;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 슬라이스 테스트용 선행 데이터 — 사용자와 작품 축.
 *
 * <p>엔티티가 아니라 SQL로 심는다: 작품 축은 이 슬라이스의 소유가 아니라 엔티티 자체가 없고({@code AnimeCatalogRepository}가 읽기 전용
 * SQL로만 접근한다), {@code users}는 다른 도메인 소유라 여기서 끌어오면 도메인 경계를 테스트가 먼저 깬다.
 *
 * <p>두 축은 {@code users}·{@code episode}에 물리 FK를 건다(V4) — 이벤트를 심으려면 사용자와 회차가 먼저 있어야 한다.
 *
 * <p><strong>작품 행은 직접 만들지 않고 {@link CurationFixtures}에 넘긴다.</strong> {@code anime}의 소유가 큐레이션(V1)이라
 * 제목이 인라인 컬럼이 아니라 {@code translation} 포인터이고, 그 저작 규약(fresh-mint 1:1)을 이 슬라이스가 따로 재현하면 규약이 바뀔 때 두 벌이
 * 갈라진다.
 *
 * <p><strong>주입받은 {@code JdbcTemplate}만 쓴다.</strong> 컨테이너는 JVM당 1개라 {@code new
 * JdbcTemplate(dataSource)}로 만들면 테스트 트랜잭션 밖의 커넥션에서 자동 커밋되어 심은 데이터가 다음 클래스로 샌다. 주입분은 진행 중인 트랜잭션에
 * 참여하므로 슬라이스 기본 롤백이 그대로 정리한다.
 */
public final class ReadingHistoryFixtures {

  private static final Instant EPOCH = Instant.parse("2026-01-01T00:00:00Z");

  private final JdbcTemplate jdbcTemplate;
  private final CurationFixtures curation;

  public ReadingHistoryFixtures(JdbcTemplate jdbcTemplate) {
    this.jdbcTemplate = jdbcTemplate;
    this.curation = new CurationFixtures(jdbcTemplate);
  }

  /**
   * 활성 사용자 1명.
   *
   * <p>{@code uid}(대외 노출 식별자)는 NOT NULL·UNIQUE라 반드시 채운다 — 이 슬라이스는 그 값을 읽지 않으므로 무작위면 된다.
   */
  public long user() {
    Long id =
        jdbcTemplate.queryForObject(
            """
            insert into users (uid, name, created_at, updated_at)
            values (?, ?, ?, ?)
            returning id
            """,
            Long.class,
            UUID.randomUUID(),
            "테스터",
            utc(EPOCH),
            utc(EPOCH));
    return requireId(id, "users");
  }

  /**
   * 작품 한 벌 — 시즌 {@code 1..seasons}, 시즌마다 회차 {@code 1..episodesPerSeason}.
   *
   * <p>회차를 여러 개 만들어 두는 것은 <b>누적 이벤트</b> 검증 때문이다: 같은 작품 안에서 회차를 바꿔 가며 이벤트를 쌓아야 "작품별 최신 1건" 파생이 실제로
   * 걸러 내는지 드러난다.
   *
   * <p>제목은 {@code anime}의 컬럼이 아니라 {@code translation} 행이다 — 게시 상태·커버 키 같은 나머지 필수 컬럼과 함께 {@link
   * CurationFixtures#insertOpenedAnime(String, String)}이 채운다. 이 슬라이스가 읽는 제목은 그 조인 결과뿐이라 en은 ko에서
   * 파생한 값이면 충분하다.
   *
   * <p>{@code episode}에는 제목 컬럼이 없다(V3) — 회차 제목은 소비처가 생길 때 선행 태스크가 저작 규약과 함께 정한다.
   */
  public long anime(String titleKo, int seasons, int episodesPerSeason) {
    long animeId = curation.insertOpenedAnime(titleKo, titleKo + "-en");

    int absoluteNumber = 0;
    for (int season = 1; season <= seasons; season++) {
      long seasonId =
          requireId(
              jdbcTemplate.queryForObject(
                  "insert into season (anime_id, season_number) values (?, ?) returning id",
                  Long.class,
                  animeId,
                  season),
              "season");
      for (int episode = 1; episode <= episodesPerSeason; episode++) {
        absoluteNumber++;
        jdbcTemplate.update(
            "insert into episode (season_id, anime_id, episode_number, absolute_number)"
                + " values (?, ?, ?, ?)",
            seasonId,
            animeId,
            episode,
            absoluteNumber);
      }
    }
    return animeId;
  }

  /**
   * (작품, 시즌, 회차)의 회차 id — 두 축이 실제로 저장하는 값이다(ARCH §4 — 저장은 {@code episode_id} 단일).
   *
   * <p>테스트가 이 해석을 직접 하는 것은 의도다: 리포지토리 슬라이스는 해석 코드({@code AnimeCatalogRepository})가 아니라 이벤트 저장·파생만
   * 본다.
   */
  public long episodeId(long animeId, int season, int episode) {
    Long id =
        jdbcTemplate.queryForObject(
            """
            select e.id from episode e
              join season s on s.id = e.season_id
             where s.anime_id = ? and s.season_number = ? and e.episode_number = ?
            """,
            Long.class,
            animeId,
            season,
            episode);
    return requireId(id, "episode");
  }

  private static long requireId(Long id, String table) {
    if (id == null) {
      throw new IllegalStateException("%s 행의 id를 얻지 못했다".formatted(table));
    }
    return id;
  }

  /** PostgreSQL JDBC 드라이버는 Instant를 직접 바인딩하지 못한다 — timestamptz로 바꿔 넘긴다. */
  private static OffsetDateTime utc(Instant instant) {
    return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }
}
