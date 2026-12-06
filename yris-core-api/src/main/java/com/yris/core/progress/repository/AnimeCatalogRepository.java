package com.yris.core.progress.repository;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 작품 축(`anime`·`season`·`episode`) <b>읽기 전용</b> 접근 — 회차 해석·실존 검증(§6 D-5)과 이어보기 제목(§5).
 *
 * <p><b>엔티티를 만들지 않고 SQL로만 읽는 이유</b>: 작품 축은 이 슬라이스의 소유가 아니다(ARCH §11 외부 의존 — 쓰기 주체는 어드민,
 * decisions.md D-37 3항). 현재 스키마는 착수를 풀기 위한 <b>임시 마이그레이션</b>(V3)이고 확정 권한은 선행 태스크에 있으므로, 엔티티·리포지토리로
 * 소유를 선점하지 않는다. 컬럼명이 바뀌면 고칠 곳이 이 클래스로 묶인다.
 *
 * <p><b>해석(resolve)이 곧 검증</b>이다(§6 D-5): (작품, 시즌, 회차)를 {@code episode_id}로 바꾸지 못하면 그 회차는 실존하지 않는
 * 것이고, 성공하면 그 값이 두 축의 저장 값이다(§4).
 *
 * <p>이 클래스는 <b>어떤 쓰기도 하지 않는다</b> — core-api는 작품 축을 읽기만 한다(D-37 4항).
 */
@Repository
@RequiredArgsConstructor
public class AnimeCatalogRepository {

  private final NamedParameterJdbcTemplate jdbc;

  /** 선언 경로의 단건 작품 실존 검사 — 404/422를 가르는 첫 판정이다(FR-9). */
  public boolean existsAnime(long animeId) {
    return !findExistingAnimeIds(List.of(animeId)).isEmpty();
  }

  /** 선언·훅 경로의 단건 회차 해석 — (작품, 시즌, 회차) 셋이 모두 맞아야 값이 나온다(§6 D-5). */
  public Optional<Long> findEpisodeId(long animeId, int season, int episode) {
    MapSqlParameterSource parameters =
        new MapSqlParameterSource()
            .addValue("animeId", animeId)
            .addValue("season", season)
            .addValue("episode", episode);
    List<Long> found =
        jdbc.queryForList(
            """
            select e.id from episode e
              join season s on s.id = e.season_id
             where s.anime_id = :animeId and s.season_number = :season and e.episode_number = :episode
            """,
            parameters,
            Long.class);
    return found.isEmpty() ? Optional.empty() : Optional.of(found.getFirst());
  }

  /** 병합 경로의 배치 작품 실존 조회 — 항목 수와 무관하게 조회 1회다. */
  public Set<Long> findExistingAnimeIds(Collection<Long> animeIds) {
    if (animeIds.isEmpty()) {
      return Set.of();
    }
    return Set.copyOf(
        jdbc.queryForList(
            "select id from anime where id in (:animeIds)",
            new MapSqlParameterSource("animeIds", animeIds),
            Long.class));
  }

  /**
   * 병합 경로의 배치 회차 해석 — 스냅샷에 걸린 작품들의 (작품, 시즌, 회차) 전량을 한 번에 끌어와 메모리에서 대조한다.
   *
   * <p>회차 튜플별로 조건을 나열하지 않는 것은 의도다: 튜플 IN(row value) 지원이 엔진마다 갈리고, OR 나열은 파라미터가 항목 수의 3배로 늘어 준비된 문장의
   * 재사용을 깬다. 대가는 회차가 많은 작품이 섞이면 읽는 행이 늘어난다는 것인데, 1차 규모(작품 7종 — ARCH §2)에서 수용한다.
   */
  public Map<EpisodeKey, Long> findEpisodeIds(Collection<Long> animeIds) {
    if (animeIds.isEmpty()) {
      return Map.of();
    }
    return jdbc
        .query(
            """
            select e.id as episode_id, s.anime_id as anime_id,
                   s.season_number as season, e.episode_number as episode
              from episode e join season s on s.id = e.season_id
             where s.anime_id in (:animeIds)
            """,
            new MapSqlParameterSource("animeIds", animeIds),
            (rs, rowNum) ->
                Map.entry(
                    new EpisodeKey(
                        rs.getLong("anime_id"), rs.getInt("season"), rs.getInt("episode")),
                    rs.getLong("episode_id")))
        .stream()
        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
  }

  /**
   * 저장된 {@code episode_id}를 다시 (작품, 시즌, 회차)로 편다 — 파생 조회의 응답 조립용(§4).
   *
   * <p>저장은 회차 id 단일인데 와이어는 튜플이라(D-35) 읽기 경계에서 이 역변환이 필요하다.
   */
  public Map<Long, EpisodeKey> findEpisodePositions(Collection<Long> episodeIds) {
    if (episodeIds.isEmpty()) {
      return Map.of();
    }
    return jdbc
        .query(
            """
            select e.id as episode_id, s.anime_id as anime_id,
                   s.season_number as season, e.episode_number as episode
              from episode e join season s on s.id = e.season_id
             where e.id in (:episodeIds)
            """,
            new MapSqlParameterSource("episodeIds", episodeIds),
            (rs, rowNum) ->
                Map.entry(
                    rs.getLong("episode_id"),
                    new EpisodeKey(
                        rs.getLong("anime_id"), rs.getInt("season"), rs.getInt("episode"))))
        .stream()
        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
  }

  /**
   * 이어보기 응답의 제목 2언어 (ARCH §5 — {@code title: {ko, en}}).
   *
   * <p>제목은 작품 행의 인라인 컬럼이 아니라 <b>공통 번역 테이블 포인터</b>({@code anime.title_translation_id} → {@code
   * translation}, D-43)를 해소해 얻는다 — 작품 축의 소유는 큐레이션 쪽이고 이 슬라이스는 그 규약을 따라 읽기만 한다(SPEC §6이 예고한 "선행 태스크가
   * 확정하면 읽기 SQL만 고친다"의 실제 적용분).
   *
   * <p>언어 컬럼은 둘 다 NULL일 수 있다(draft 저작 흐름) — 응답 계약이 두 언어를 함께 내려주므로 결손은 그대로 전달하고 표시 degrade는 소비 화면이
   * 정한다.
   */
  public Map<Long, AnimeTitle> findTitles(Collection<Long> animeIds) {
    if (animeIds.isEmpty()) {
      return Map.of();
    }
    return jdbc
        .query(
            """
            select a.id as anime_id, t.ko_text as ko_text, t.en_text as en_text
              from anime a
              join translation t on t.id = a.title_translation_id
             where a.id in (:animeIds)
            """,
            new MapSqlParameterSource("animeIds", animeIds),
            (rs, rowNum) ->
                Map.entry(
                    rs.getLong("anime_id"),
                    new AnimeTitle(rs.getString("ko_text"), rs.getString("en_text"))))
        .stream()
        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
  }

  /**
   * 회차의 좌표 — (작품, 시즌, 시즌 내 회차) 튜플(decisions.md D-35).
   *
   * <p>해석의 <b>입력 키</b>이자 역변환의 <b>결과 값</b>이다 — 같은 좌표를 양방향으로 쓰기 때문에 타입을 하나로 둔다.
   */
  public record EpisodeKey(long animeId, int season, int episode) {}

  /** 작품 제목 2언어 — 응답 계약이 두 언어를 함께 내려준다(decisions.md D-43). */
  public record AnimeTitle(String ko, String en) {}
}
