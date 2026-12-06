package com.yris.admin.song;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 삽입곡 탭이 읽는 계약 뷰가 서 있는 <strong>raw 테이블</strong>에 픽스처를 심는다.
 *
 * <p>운영에서 어드민은 이 테이블들에 권한이 없다 — 읽기는 뷰, 쓰기는 계약 함수뿐이다. 후보 링크·등록 실패 항목은 파이프라인 수집이 만드는 상태라, 그것을 만들 수 있는
 * 경로가 <strong>테스트 커넥션의 직접 삽입</strong> 하나다({@code GlossaryFixtures}와 같은 규율).
 */
public final class SongFixtures {

  private SongFixtures() {}

  /** 곡 자산 한 줄 — 수집분({@code collected})은 등재자가 없다. */
  public static void insertSong(
      JdbcClient client,
      long animeId,
      String title,
      String kind,
      String artist,
      int startOrdinal,
      Integer endOrdinal,
      String episodeRange) {
    client
        .sql(
            """
            INSERT INTO anime_song
                   (anime_id, title, kind, artist, start_ordinal, end_ordinal,
                    episode_range, provenance)
            VALUES (:animeId, :title, :kind, :artist, :startOrdinal, :endOrdinal,
                    :episodeRange, 'collected')
            """)
        .param("animeId", animeId)
        .param("title", title)
        .param("kind", kind)
        .param("artist", artist)
        .param("startOrdinal", startOrdinal)
        .param("endOrdinal", endOrdinal)
        .param("episodeRange", episodeRange)
        .update();
  }

  /** 카탈로그 미해석 줄 — 곡이 되지 못한 항목이다. 등록 실패 항목 수정 케이스의 출발 상태다. */
  public static void insertIssue(
      JdbcClient client,
      long animeId,
      String title,
      String kind,
      String artist,
      String episodeRange,
      String reason) {
    client
        .sql(
            """
            INSERT INTO anime_song_issue (anime_id, title, kind, artist, episode_range, reason)
            VALUES (:animeId, :title, :kind, :artist, :episodeRange, :reason)
            """)
        .param("animeId", animeId)
        .param("title", title)
        .param("kind", kind)
        .param("artist", artist)
        .param("episodeRange", episodeRange)
        .param("reason", reason)
        .update();
  }

  /**
   * 링크 한 줄 — 후보({@code candidate})가 기본 형태다.
   *
   * <p>검증 시각 두 축을 항상 채운다 — 계약이 «행이 만들어진 시점 자체가 첫 확인»이라 모든 행에 값이 서는 것을 강제한다.
   */
  public static void insertLink(
      JdbcClient client,
      UUID linkId,
      long animeId,
      String songKey,
      String songTitle,
      String platform,
      String status,
      String url) {
    client
        .sql(
            """
            INSERT INTO song_link
                   (link_id, anime_id, song_key, song_title, artist, platform, external_id,
                    url, match_score, status, last_verified_at, verify_due_at)
            VALUES (:linkId, :animeId, :songKey, :songTitle, '', :platform, :externalId,
                    :url, 7.5, :status, now(), now() + interval '21 days')
            """)
        .param("linkId", linkId)
        .param("animeId", animeId)
        .param("songKey", songKey)
        .param("songTitle", songTitle)
        .param("platform", platform)
        .param("externalId", url == null ? null : "ext-" + linkId)
        .param("url", url)
        .param("status", status)
        .update();
  }

  /**
   * 명령 전량을 소화 완료로 스탬프한다 — 회수·소화 경합 케이스가 «파이프라인이 먼저 집어 갔다»를 만드는 수단이다.
   *
   * <p>운영에서 이 스탬프는 파이프라인 소화기 몫이라 계약 함수가 없다.
   */
  public static void markCommandsFulfilled(JdbcClient client) {
    client.sql("UPDATE review_command SET fulfilled = true, fulfilled_at = now()").update();
  }

  /**
   * 활성 06(music-releases) delta 한 판 — 검수 뷰의 {@code song_key}가 여기서 나온다(계약 개정 0162).
   *
   * <p>운영에서 이 fold 키는 물질화가 곡명에서 민팅하고, 링크 행의 {@code song_key}와 같은 원천이다. 물질화 전 곡(수기 등재 직후)을 만들려면 이
   * 헬퍼를 <strong>부르지 않으면</strong> 된다 — 그 곡의 {@code song_key}가 NULL로 선다.
   */
  public static void insertActiveMusicDelta(
      JdbcClient client, long animeId, int episodeOrdinal, String foldKey, String title) {
    Long versionId =
        client
            .sql(
                """
                INSERT INTO delta_version
                       (anime_id, episode_ordinal, block, lane, version, max_episode_touched)
                VALUES (:animeId, :ordinal, 'music-releases', 'canon', 1, :ordinal)
                RETURNING delta_version_id
                """)
            .param("animeId", animeId)
            .param("ordinal", episodeOrdinal)
            .query(Long.class)
            .single();
    client
        .sql(
            """
            INSERT INTO delta_fact (delta_version_id, fold_key, kind, payload)
            VALUES (:versionId, :foldKey, 'new', CAST(:payload AS jsonb))
            """)
        .param("versionId", versionId)
        .param("foldKey", foldKey)
        .param("payload", "{\"music\":[{\"title\":\"%s\"}]}".formatted(title.replace("\"", "\\\"")))
        .update();
    client
        .sql(
            """
            INSERT INTO delta_active_pointer (anime_id, episode_ordinal, block, active_version)
            VALUES (:animeId, :ordinal, 'music-releases', 1)
            """)
        .param("animeId", animeId)
        .param("ordinal", episodeOrdinal)
        .update();
  }

  /** 이 슬라이스가 심은 것을 걷어 낸다. delta 두 표는 append-only 트리거가 지키고 있어 잠시 내리고 지운다(테스트 전용 우회). */
  public static void clear(JdbcClient client) {
    client.sql("DELETE FROM review_command").update();
    client.sql("DELETE FROM song_link").update();
    client.sql("DELETE FROM anime_song").update();
    client.sql("DELETE FROM anime_song_issue").update();
    client.sql("DELETE FROM delta_active_pointer").update();
    client.sql("ALTER TABLE delta_fact DISABLE TRIGGER delta_fact_append_only").update();
    client.sql("ALTER TABLE delta_version DISABLE TRIGGER delta_version_append_only").update();
    client.sql("DELETE FROM delta_fact").update();
    client.sql("DELETE FROM delta_version").update();
    client.sql("ALTER TABLE delta_fact ENABLE TRIGGER delta_fact_append_only").update();
    client.sql("ALTER TABLE delta_version ENABLE TRIGGER delta_version_append_only").update();
  }
}
