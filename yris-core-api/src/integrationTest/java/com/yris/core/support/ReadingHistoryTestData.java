package com.yris.core.support;

import com.yris.core.curation.CurationFixtures;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

/**
 * 작품 축·읽음 이력 테스트 데이터 (FDH-104).
 *
 * <p>작품 축은 운영에서도 어드민이 SQL로 직접 쓰는 원본이고(decisions.md D-37 3항) 이 서비스엔 엔티티조차 없다 — 테스트도 같은 경로(SQL)로 심는다.
 * 두 축을 직접 넣는 헬퍼가 있는 이유는 병합·조회의 <b>서버측 선행 이벤트</b>를 만들기 위해서다(서비스로 만들면 검증 대상 코드로 검증 데이터를 만드는 셈이 된다).
 *
 * <p><b>작품·제목 삽입은 {@link CurationFixtures}에 위임한다</b>(FDH-99 이후 작품 축의 소유가 큐레이션으로 넘어갔다). 제목이 인라인 컬럼이
 * 아니라 {@code translation} 포인터라 저작 규약(fresh-mint 1:1 — 부모 생성 트랜잭션 안에서 새 번역 행을 만들어 즉시 배정)이 붙는데, 그 규약이
 * 그 헬퍼에 박혀 있다. 여기서 INSERT를 다시 쓰면 실제 저작 경로에 없는 형태가 하나 더 생겨 GC 트리거·감사 뷰가 검증하는 대상 자체가 어긋난다.
 *
 * <p><b>두 축은 누적 이벤트 로그다</b>(2026-07-25 개정 — ARCH §4): 컬럼은 {@code (user_id, episode_id,
 * created_at)}뿐이고 UPDATE 경로가 없다. 그래서 "현재 값을 심는" 헬퍼가 아니라 <b>이벤트를 한 건 추가하는</b> 헬퍼를 두고, 현재 값은 읽을 때
 * {@link #latestProgress}처럼 <b>작품별 최신 행에서 파생</b>한다 — 프로덕션 코드가 하는 일과 같은 규칙이다.
 *
 * <p>회차는 저장 시 {@code episode_id} 단일로 접히므로(D-35 튜플은 와이어 표현) 심을 때는 (작품, 시즌, 회차)를 받아 해석하고, 읽을 때는
 * {@code episode→season} 조인으로 되편다.
 */
public final class ReadingHistoryTestData {

  /** {@code timestamptz}는 {@code Timestamp}로 읽어 {@code Instant}로 되돌린다 — 절대 시각이라 존 해석이 개입하지 않는다. */
  private static final RowMapper<Event> EVENT_MAPPER =
      (rs, rowNum) ->
          new Event(
              rs.getLong("anime_id"),
              rs.getInt("season"),
              rs.getInt("episode"),
              rs.getTimestamp("created_at").toInstant());

  private final JdbcTemplate jdbc;
  private final CurationFixtures curation;

  public ReadingHistoryTestData(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
    this.curation = new CurationFixtures(jdbc);
  }

  /**
   * 두 축은 {@link AuthTestData#clean()}이 이미 지웠다 — 여기서는 작품 축만 FK 역순으로 지운다.
   *
   * <p>제목 번역 행은 <b>손으로 지우지 않는다</b>: {@code anime} 삭제가 회수 트리거({@code
   * anime_title_translation_gc_delete})를 돌려 그 행을 함께 가져간다(V1). 여기서 {@code translation}까지 지우면 트리거가
   * 실제로 도는지가 픽스처에 가려지고, 순서에 따라서는 아직 참조가 살아 있는 행을 지우려 들어 FK로 깨진다.
   */
  public void clean() {
    jdbc.execute("delete from episode");
    jdbc.execute("delete from season");
    jdbc.execute("delete from anime");
  }

  /**
   * 시즌 1..seasons, 각 시즌 회차 1..episodesPerSeason을 갖는 <b>게시된</b> 작품을 만든다.
   *
   * <p>영문 제목을 {@code -en} 접미로 짓는 것은 이어보기 응답의 {@code title: {ko, en}} 2언어 해소(§5)가 실제로 도는지 보기 위해서다 —
   * 두 언어가 같은 문자열이면 서버가 컬럼을 잘못 골라도 단언이 통과한다.
   *
   * <p>회차에는 제목 컬럼이 없다(V3) — 이 슬라이스가 소비하는 제목은 작품 제목뿐이라 선행 태스크가 저작 규약과 함께 정할 때까지 컬럼을 미리 파 두지 않는다.
   */
  public long anime(String titleKo, int seasons, int episodesPerSeason) {
    long animeId = curation.insertOpenedAnime(titleKo, titleKo + "-en");

    int absoluteNumber = 0;
    for (int season = 1; season <= seasons; season++) {
      Long seasonId =
          jdbc.queryForObject(
              "insert into season (anime_id, season_number) values (?, ?) returning id",
              Long.class,
              animeId,
              season);
      for (int episode = 1; episode <= episodesPerSeason; episode++) {
        absoluteNumber++;
        jdbc.update(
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

  /** (작품, 시즌, 회차) → {@code episode_id} — 두 축의 저장 값이다(ARCH §4). */
  public long episodeId(long animeId, int season, int episode) {
    List<Long> found =
        jdbc.queryForList(
            """
            select e.id from episode e
              join season s on s.id = e.season_id
             where s.anime_id = ? and s.season_number = ? and e.episode_number = ?
            """,
            Long.class,
            animeId,
            season,
            episode);
    if (found.isEmpty()) {
      throw new IllegalArgumentException(
          "작품 축에 없는 회차입니다: animeId=%d, season=%d, episode=%d".formatted(animeId, season, episode));
    }
    return found.getFirst();
  }

  /** 진행도 이벤트 1건 추가 — 기존 행을 갱신하지 않는다(append-only). */
  public void progressEvent(long userId, long animeId, int season, int episode, Instant createdAt) {
    insertEvent("guide_progress", userId, animeId, season, episode, createdAt);
  }

  /** 최근 조회 이벤트 1건 추가. */
  public void recentViewEvent(
      long userId, long animeId, int season, int episode, Instant createdAt) {
    insertEvent("guide_recent_view", userId, animeId, season, episode, createdAt);
  }

  /** 진행도 이벤트 전량 — {@code created_at} 오름차순(동률이면 id 오름차순)이라 마지막 원소가 곧 최신이다. */
  public List<Event> progressRows(long userId) {
    return events("guide_progress", userId, null);
  }

  public List<Event> progressRows(long userId, long animeId) {
    return events("guide_progress", userId, animeId);
  }

  public List<Event> recentViewRows(long userId) {
    return events("guide_recent_view", userId, null);
  }

  public List<Event> recentViewRows(long userId, long animeId) {
    return events("guide_recent_view", userId, animeId);
  }

  /**
   * 작품별 <b>파생 현재 진행도</b> — 저장된 값이 아니라 최신 이벤트에서 나온 값이다(ARCH §4).
   *
   * @return 그 작품의 이벤트가 없으면 {@code null}
   */
  public Event latestProgress(long userId, long animeId) {
    return latest("guide_progress", userId, animeId);
  }

  /** 작품별 파생 현재 최근 조회. */
  public Event latestRecentView(long userId, long animeId) {
    return latest("guide_recent_view", userId, animeId);
  }

  /** 존재하지 않는 작품 id — 실존 검증이 실제로 거부하는지 보는 데 쓴다. */
  public long unknownAnimeId() {
    Long max = jdbc.queryForObject("select coalesce(max(id), 0) from anime", Long.class);
    return max + 1_000L;
  }

  /**
   * 최근 조회 쓰기를 강제로 실패시킨다 — 병합 트랜잭션 원자성(케이스 27)과 훅 실패 삼킴(케이스 12)의 유일한 수단이다.
   *
   * <p>진행도가 먼저 쓰이고 최근 조회가 뒤에 쓰이므로, 이 제약이 걸리면 "앞 축은 성공, 뒤 축은 실패" 상황이 실제로 만들어진다.
   *
   * <p>제약을 붙이는 시점에 그 테이블이 비어 있어야 한다 — PostgreSQL이 기존 행을 즉시 검증하기 때문이다.
   */
  public void breakRecentViewWrite() {
    jdbc.execute("alter table guide_recent_view add constraint tmp_force_failure check (false)");
  }

  public void repairRecentViewWrite() {
    jdbc.execute("alter table guide_recent_view drop constraint if exists tmp_force_failure");
  }

  private void insertEvent(
      String table, long userId, long animeId, int season, int episode, Instant createdAt) {
    jdbc.update(
        "insert into %s (user_id, episode_id, created_at) values (?, ?, ?)".formatted(table),
        userId,
        episodeId(animeId, season, episode),
        utc(createdAt));
  }

  /** {@code animeId}가 {@code null}이면 사용자 전량이다 — 축 독립 케이스가 "행 수 불변"을 보려면 전량이 필요하다. */
  private List<Event> events(String table, long userId, Long animeId) {
    String sql =
        """
        select s.anime_id as anime_id, s.season_number as season, e.episode_number as episode,
               ev.created_at as created_at
          from %s ev
          join episode e on e.id = ev.episode_id
          join season s on s.id = e.season_id
         where ev.user_id = ?%s
         order by ev.created_at, ev.id
        """
            .formatted(table, animeId == null ? "" : " and s.anime_id = ?");
    return animeId == null
        ? jdbc.query(sql, EVENT_MAPPER, userId)
        : jdbc.query(sql, EVENT_MAPPER, userId, animeId);
  }

  /** 파생 규칙은 프로덕션과 같다 — 최신 {@code created_at}, 동률이면 나중에 쓰인 행(id 큰 쪽). */
  private Event latest(String table, long userId, long animeId) {
    List<Event> events = events(table, userId, animeId);
    return events.isEmpty() ? null : events.getLast();
  }

  /** PostgreSQL JDBC 드라이버는 Instant를 직접 바인딩하지 못한다 — timestamptz로 바꿔 넘긴다. */
  private OffsetDateTime utc(Instant instant) {
    return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }

  /**
   * 저장된 이벤트 한 건 — 회차는 저장 형태({@code episode_id})가 아니라 <b>와이어와 같은 좌표</b>로 편다(D-35).
   *
   * <p>그래야 케이스가 "무엇이 저장됐나"를 API 계약과 같은 어휘로 단언한다.
   */
  public record Event(long animeId, int season, int episode, Instant createdAt) {}
}
