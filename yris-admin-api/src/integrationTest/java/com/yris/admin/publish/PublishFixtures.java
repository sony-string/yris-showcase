package com.yris.admin.publish;

import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 작품 게시가 읽는 계약 뷰가 서 있는 <strong>raw 테이블</strong>에 픽스처를 심는다.
 *
 * <p>운영에서 어드민은 이 테이블들에 권한이 없다 — 읽기는 뷰, 쓰기는 계약 함수뿐이다. 그런데 이 탭이 읽는 상태 대부분에는 대응하는 쓰기 계약이 없다(뷰 물질화·판
 * 적재·격리 판정은 파이프라인이 만든다). 그 상태를 만들 수 있는 경로가 <strong>테스트 커넥션의 직접 삽입</strong> 하나다.
 *
 * <p><strong>판 번호와 활성 포인터는 손으로 넣지 않는다.</strong> 소유 레포가 표에 트리거를 걸어 두어, 번호 없이 넣으면 다음 번호가 붙고 포인터가 앞으로
 * 따라간다 — 그것이 실제 적재 경로의 모습이라 그대로 탄다. 되돌린 상태만 예외로 포인터를 직접 옮긴다({@link #rollbackActiveVersion}).
 */
public final class PublishFixtures {

  /** 뷰 상태 — 사람 승인 전. */
  public static final String DRAFT = "draft";

  /** 뷰 상태 — 자동 검증 통과, 사람 승인 전. */
  public static final String VALIDATED = "validated";

  /** 뷰 상태 — 승인됨. 이 상태만 승격 큐에 든다. */
  public static final String APPROVED = "approved";

  /** 뷰 상태 — 게시 중. */
  public static final String PUBLISHED = "published";

  /** 뷰 상태 — 내려짐. */
  public static final String HIDDEN = "hidden";

  /** 격리 마커 하나 — 어휘는 계약이 정한 다섯 중 하나여야 한다. */
  public static final String ISOLATION_OVERSIZE = "oversize_400kb";

  /** 픽스처 기본 본문. 무변환 복사를 보는 케이스는 자기 본문을 따로 넘긴다. */
  public static final String DEFAULT_PAYLOAD = "{\"view\": {\"blocks\": []}}";

  private PublishFixtures() {}

  /**
   * 회차 축 한 행 — {@code v_anime_season_axis}의 재료다.
   *
   * <p>{@code collection_status}를 {@code success}로 넣는 것이 조건이다. 그 뷰의 모수가 «파이프라인이 실제로 처리한 회차»라, 기본값
   * {@code pending}으로 두면 시즌 구간이 통째로 비어 정합 검사가 엉뚱한 이유로 걸린다.
   *
   * @param season 시즌 번호. {@code null}이면 시즌 보간에 실패한 회차 — 정합 검사 ①의 대상이다
   * @param inSeasonNo 시즌 내 번호. {@code null}이면 시즌 좌표를 못 얻은 회차 — 검사 ②가 세는 쪽이다
   */
  public static void insertEpisodeAxis(
      JdbcClient client, long animeId, int ordinal, Integer season, Integer inSeasonNo) {
    client
        .sql(
            """
            INSERT INTO episode_axis
                   (anime_id, episode_ordinal, season, in_season_no, source_revision,
                    collection_status)
            VALUES (:animeId, :ordinal, :season, :inSeasonNo, 'fixture', 'success')
            """)
        .param("animeId", animeId)
        .param("ordinal", ordinal)
        .param("season", season)
        .param("inSeasonNo", inSeasonNo)
        .update();
  }

  /** 시즌 하나가 통째로 처리된 상태 — 통산 {@code first}부터 {@code count}화. */
  public static void insertSeasonAxis(
      JdbcClient client, long animeId, int season, int firstOrdinal, int count) {
    for (int index = 0; index < count; index++) {
      insertEpisodeAxis(client, animeId, firstOrdinal + index, season, index + 1);
    }
  }

  /**
   * 시즌 하나가 통째로 수집된 상태를 <strong>한 문장으로</strong> 세운다 — 회차 축과 메타 회차 행 양쪽.
   *
   * <p>천 단위 회차를 한 행씩 넣으면 규모 측정의 준비가 측정 자체보다 오래 걸린다. 제목을 두지 않는 것은 이 준비의 목적이 규모이기 때문이다 — 제목이 실려 오는지는
   * 한 행짜리 픽스처가 본다.
   */
  public static void insertSeasonAxisBulk(
      JdbcClient client, long animeId, int season, int firstOrdinal, int count) {
    client
        .sql(
            """
            INSERT INTO episode_axis
                   (anime_id, episode_ordinal, season, in_season_no, source_revision,
                    collection_status)
            SELECT :animeId, :firstOrdinal + number - 1, :season, number, 'fixture', 'success'
              FROM generate_series(1, :count) AS number
            """)
        .param("animeId", animeId)
        .param("season", season)
        .param("firstOrdinal", firstOrdinal)
        .param("count", count)
        .update();
    client
        .sql(
            """
            INSERT INTO anime_meta_episode (anime_id, episode_ordinal)
            SELECT :animeId, :firstOrdinal + number - 1
              FROM generate_series(1, :count) AS number
            """)
        .param("animeId", animeId)
        .param("firstOrdinal", firstOrdinal)
        .param("count", count)
        .update();
  }

  /**
   * 이미 선 회차 메타 행에 제목을 얹는다.
   *
   * <p>행을 다시 넣지 않는 것은 그 표의 기본키가 (작품, 통산 회차)이기 때문이다. 시즌 구간을 세우는 픽스처가 이미 그 행을 만들어 두므로, 제목을 보는 케이스는 값만
   * 덧칠한다.
   */
  public static void setEpisodeTitles(
      JdbcClient client, long animeId, int ordinal, String titleEn, String titleKo) {
    client
        .sql(
            """
            UPDATE anime_meta_episode
               SET episode_title_en = :titleEn,
                   episode_title_en_provenance = CASE WHEN :titleEn IS NULL THEN NULL ELSE 'collected' END,
                   episode_title_ko = :titleKo,
                   episode_title_ko_provenance = CASE WHEN :titleKo IS NULL THEN NULL ELSE 'collected' END
             WHERE anime_id = :animeId AND episode_ordinal = :ordinal
            """)
        .param("animeId", animeId)
        .param("ordinal", ordinal)
        .param("titleEn", titleEn)
        .param("titleKo", titleKo)
        .update();
  }

  /**
   * 뷰 판 하나 — 판 번호와 활성 포인터는 소유 레포의 트리거가 붙인다.
   *
   * @param status 뷰 상태. {@code approved}·{@code published}면 승인 시각이 함께 선다(승격 큐 술어가 그것을 요구한다)
   * @param versionPublishedAt <strong>이 판이</strong> 나간 시각. {@code null}이면 나간 적 없는 판이다
   * @param isolationMarker 격리 마커. {@code null}이면 정상 대상이다
   */
  public static void insertView(
      JdbcClient client,
      long animeId,
      int boundaryN,
      String lang,
      String blockType,
      String status,
      String payload,
      Instant versionPublishedAt,
      String isolationMarker) {
    client
        .sql(
            """
            INSERT INTO materialized_view
                   (anime_id, boundary_n, lang, block_type, status, input_hash, payload,
                    signal_isolation, isolation_marker, approved_at, published_at,
                    version_published_at)
            VALUES (:animeId, :boundaryN, :lang, :blockType, :status, 'fixture-hash',
                    CAST(:payload AS jsonb), :isolated, :isolationMarker,
                    CASE WHEN :status IN ('approved', 'published') THEN now() ELSE NULL END,
                    CASE WHEN :status = 'published' THEN now() ELSE NULL END,
                    CAST(:versionPublishedAt AS timestamptz))
            """)
        .param("animeId", animeId)
        .param("boundaryN", boundaryN)
        .param("lang", lang)
        .param("blockType", blockType)
        .param("status", status)
        .param("payload", payload)
        .param("isolated", isolationMarker != null)
        .param("isolationMarker", isolationMarker)
        .param(
            "versionPublishedAt", versionPublishedAt == null ? null : versionPublishedAt.toString())
        .update();
  }

  /** 승인된 판 하나 — 승격 큐에 오르는 형태다. */
  public static void insertApproved(
      JdbcClient client, long animeId, int boundaryN, String lang, String blockType) {
    insertView(client, animeId, boundaryN, lang, blockType, APPROVED, DEFAULT_PAYLOAD, null, null);
  }

  /** 승인됐지만 격리된 판 — 표·업로드 목록 양쪽에서 빠져야 한다. */
  public static void insertIsolated(
      JdbcClient client, long animeId, int boundaryN, String lang, String blockType, String code) {
    insertView(
        client,
        animeId,
        boundaryN,
        lang,
        blockType,
        APPROVED,
        DEFAULT_PAYLOAD,
        null,
        ISOLATION_OVERSIZE);
    if (code != null) {
      insertIsolationReason(client, animeId, boundaryN, lang, blockType, code);
    }
  }

  /** 격리 사유 — 활성 판 번호에 붙는다. 그 번호가 아니면 계약 뷰가 사유 칸을 채우지 않는다. */
  public static void insertIsolationReason(
      JdbcClient client, long animeId, int boundaryN, String lang, String blockType, String code) {
    client
        .sql(
            """
            INSERT INTO view_review_reason
                   (anime_id, boundary_n, lang, block_type, reason_kind, reason_code, view_version)
            SELECT :animeId, :boundaryN, :lang, :blockType, 'isolation', :code, ap.active_version
              FROM materialized_view_active ap
             WHERE ap.anime_id = :animeId AND ap.boundary_n = :boundaryN
               AND ap.lang = :lang AND ap.block_type = :blockType
            """)
        .param("animeId", animeId)
        .param("boundaryN", boundaryN)
        .param("lang", lang)
        .param("blockType", blockType)
        .param("code", code)
        .update();
  }

  /** 위험 신호를 켠다 — 표의 신호 셈이 보는 다섯 칸이다(격리는 여기 들지 않는다). */
  public static void turnOnSignals(
      JdbcClient client,
      long animeId,
      int boundaryN,
      String lang,
      String blockType,
      boolean forwardBleed,
      boolean harness,
      boolean enrichedAuto,
      boolean nameAuto,
      boolean maskingFallback) {
    client
        .sql(
            """
            UPDATE materialized_view
               SET signal_forward_bleed = :forwardBleed,
                   signal_harness = :harness,
                   signal_enriched_auto = :enrichedAuto,
                   signal_name_auto = :nameAuto,
                   signal_masking_fallback = :maskingFallback
             WHERE anime_id = :animeId AND boundary_n = :boundaryN
               AND lang = :lang AND block_type = :blockType
            """)
        .param("animeId", animeId)
        .param("boundaryN", boundaryN)
        .param("lang", lang)
        .param("blockType", blockType)
        .param("forwardBleed", forwardBleed)
        .param("harness", harness)
        .param("enrichedAuto", enrichedAuto)
        .param("nameAuto", nameAuto)
        .param("maskingFallback", maskingFallback)
        .update();
  }

  /**
   * 활성 포인터를 옛 판으로 되돌린다 — 되돌리기가 만든 상태다.
   *
   * <p>트리거는 포인터를 <strong>앞으로만</strong> 옮기므로 이 상태는 직접 만들 수밖에 없다. 판 축의 게시 스탬프는 건드리지 않는다 — 되돌려도 그 스탬프가
   * 옮겨 가지 않는 것이 「현재 게시본」 산식이 어긋나는 원인이고, 그 어긋남을 고정하는 것이 그 케이스의 목적이다.
   */
  public static void rollbackActiveVersion(
      JdbcClient client, long animeId, int boundaryN, String lang, String blockType, int version) {
    client
        .sql(
            """
            UPDATE materialized_view_active
               SET active_version = :version, updated_at = now()
             WHERE anime_id = :animeId AND boundary_n = :boundaryN
               AND lang = :lang AND block_type = :blockType
            """)
        .param("animeId", animeId)
        .param("boundaryN", boundaryN)
        .param("lang", lang)
        .param("blockType", blockType)
        .param("version", version)
        .update();
  }

  /** 억제 중인 뷰 — 승격 큐에서 빠지고, 계약이 마킹도 거절한다. */
  public static void suppress(
      JdbcClient client, long animeId, int boundaryN, String lang, String blockType) {
    client
        .sql(
            """
            INSERT INTO view_suppression
                   (anime_id, boundary_n, lang, block_type, suppressed_by, suppress_reason)
            VALUES (:animeId, :boundaryN, :lang, :blockType, 'fixture', 'test')
            """)
        .param("animeId", animeId)
        .param("boundaryN", boundaryN)
        .param("lang", lang)
        .param("blockType", blockType)
        .update();
  }

  /**
   * 서빙 축의 메타 게시 시각을 찍는다 — 블록 게시 차단을 푸는 유일한 값이다.
   *
   * <p>{@code yris_core}에 넣는 유일한 픽스처다. 나머지 core 픽스처는 형제 슬라이스가 이미 소유한다.
   */
  public static void markMetaPublished(JdbcClient core, long animeId) {
    core.sql("UPDATE anime SET meta_published_at = now() WHERE id = :animeId")
        .param("animeId", animeId)
        .update();
  }

  /** 작품의 총 화수 — <strong>경계 상한이 이 값을 쓰지 않는다</strong>는 사실을 보는 케이스가 쓴다. */
  public static void setTotalEpisodes(JdbcClient core, long animeId, int totalEpisodes) {
    core.sql("UPDATE anime SET total_episodes = :totalEpisodes WHERE id = :animeId")
        .param("animeId", animeId)
        .param("totalEpisodes", totalEpisodes)
        .update();
  }

  /** 픽스처 전량 삭제 — 컨테이너를 전 테스트가 공유하므로 클래스 사이에 상태가 남는다. */
  public static void clear(JdbcClient client) {
    client.sql("DELETE FROM view_review_reason").update();
    client.sql("DELETE FROM view_suppression").update();
    client.sql("DELETE FROM materialized_view").update();
    client.sql("DELETE FROM materialized_view_active").update();
    client.sql("DELETE FROM episode_axis").update();
    client.sql("DELETE FROM anime_meta_episode").update();
    client.sql("DELETE FROM anime_meta").update();
    client.sql("DELETE FROM onboarding_config").update();
  }
}
