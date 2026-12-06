package com.yris.admin.dashboard;

import com.yris.admin.job.GuideGenJobFixtures;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 대시보드 조회가 서 있는 상태를 만든다.
 *
 * <p>검수 작업대 뷰에는 대응하는 쓰기 계약이 없어, 그 상태를 만들 수 있는 경로가 <strong>테스트 커넥션의 직접 삽입</strong> 하나다(잡 이력·작품 메타와
 * 같은 사정이다). 활성 판 포인터는 손대지 않는다 — 뷰 행을 넣으면 파이프라인 쪽 트리거가 판 번호를 매기고 포인터를 함께 옮긴다.
 *
 * <p>여기 담긴 «7작품 구성»은 요구 문서가 든 예시 그대로다. 요약 타일·목록 행·화면 내부 정합을 검사하는 테스트가 같은 상태 위에서 돌아야, 셋이 서로 다른 세계를
 * 말하지 않는다.
 *
 * <p>작품 축 행(공개 여부)은 <strong>다른 논리 DB</strong>라 따로 넣는다. 검색 응답이 두 DB를 합쳐 만들어지므로, 그 절반만 있는 상태도 만들 수
 * 있어야 한다.
 */
public final class DashboardFixtures {

  /** 검수 대기로 세어지는 상태 둘. */
  public static final String DRAFT = "draft";

  public static final String VALIDATED = "validated";

  /** 검수가 끝난 상태 — 대기 수치에 들어가면 안 되는 쪽이다. */
  public static final String APPROVED = "approved";

  public static final String PUBLISHED = "published";

  /** 게시했다가 숨긴 상태. */
  public static final String HIDDEN = "hidden";

  /** 실행 중인 작품 — 큐에 잡이 하나 걸려 있다. */
  public static final long RUNNING_ANIME_ID = 21L;

  /** 최근 실행이 실패로 끝난 작품 — 그 앞에 성공 이력이 있다. */
  public static final long FAILED_ANIME_ID = 22L;

  /** 성공으로 끝난 작품. */
  public static final long SUCCEEDED_ANIME_ID = 23L;

  /** 실행 이력이 아예 없는 작품 셋. */
  public static final long IDLE_FIRST_ANIME_ID = 24L;

  public static final long IDLE_SECOND_ANIME_ID = 25L;
  public static final long IDLE_THIRD_ANIME_ID = 26L;

  /** 등록이 철회된 작품 — 모수에서 빠지지 않는다. */
  public static final long WITHDRAWN_ANIME_ID = 27L;

  /** 7작품 구성이 담는 검수 대기 뷰의 총합. */
  public static final long PENDING_REVIEW_TOTAL = 80L;

  private static final OffsetDateTime BASE_TIME =
      OffsetDateTime.of(2026, 8, 1, 0, 0, 0, 0, ZoneOffset.UTC);

  private DashboardFixtures() {}

  /**
   * 요구 문서의 7작품 구성 — 철회 1 · 실행 중 1 · 최근 실행 실패 1 · 검수 대기 뷰 80.
   *
   * <p>검수 대기 80건을 <strong>네 작품에 흩어</strong> 둔다. 한 작품에 몰아 두면 «작품별 집계»와 «전체 합»이 같은 쿼리로 나와도 구분이 안 되고,
   * 목록 행의 합이 타일과 같은지도 확인할 수 없다. 그중 하나는 철회 작품이다 — 철회분이 수치에 그대로 남는다는 것이 이 구성의 요점 하나다.
   *
   * <p>승인·게시 상태의 뷰도 함께 넣는다. 상태로 거르는 조건이 지워져도 개수만 보면 초록일 수 있어서, «세면 안 되는 행»이 실재해야 그 조건이 검사된다.
   */
  public static void insertSevenAnimeComposition(JdbcClient client) {
    registerWithTitle(client, RUNNING_ANIME_ID, "alpha");
    registerWithTitle(client, FAILED_ANIME_ID, "bravo");
    registerWithTitle(client, SUCCEEDED_ANIME_ID, "charlie");
    registerWithTitle(client, IDLE_FIRST_ANIME_ID, "delta");
    registerWithTitle(client, IDLE_SECOND_ANIME_ID, "echo");
    registerWithTitle(client, IDLE_THIRD_ANIME_ID, "foxtrot");
    GuideGenJobFixtures.registerWithdrawnAnime(client, WITHDRAWN_ANIME_ID);
    GuideGenJobFixtures.insertAnimeMeta(client, WITHDRAWN_ANIME_ID, "golf", null, null, null);

    GuideGenJobFixtures.insertJobAt(client, RUNNING_ANIME_ID, "queued", 1, 12, null, at(3));
    GuideGenJobFixtures.insertJobAt(client, FAILED_ANIME_ID, "succeeded", 1, 6, 6, at(1));
    GuideGenJobFixtures.insertJobAt(client, FAILED_ANIME_ID, "failed", 7, 12, null, at(2));
    GuideGenJobFixtures.insertJobAt(client, SUCCEEDED_ANIME_ID, "succeeded", 1, 3, 3, at(4));

    insertPendingViews(client, RUNNING_ANIME_ID, 30);
    insertPendingViews(client, FAILED_ANIME_ID, 25);
    insertPendingViews(client, SUCCEEDED_ANIME_ID, 15);
    insertPendingViews(client, WITHDRAWN_ANIME_ID, 10);

    insertReviewView(client, SUCCEEDED_ANIME_ID, 1, "en", "timeline", APPROVED);
    insertReviewView(client, SUCCEEDED_ANIME_ID, 1, "ko", "timeline", PUBLISHED);
  }

  /** 정상 등록 + 한국어 제목. 표시명이 확정돼 정렬 검사에 쓸 수 있다. */
  public static void registerWithTitle(JdbcClient client, long animeId, String titleKo) {
    GuideGenJobFixtures.registerAnime(client, animeId);
    GuideGenJobFixtures.insertAnimeMeta(client, animeId, titleKo, null, null, null);
  }

  /**
   * 검수 대기 뷰 n건 — 경계 회차와 언어를 갈라 채운다.
   *
   * <p>같은 네 값으로는 판이 쌓일 뿐 뷰 행이 늘지 않으므로(활성 판만 실린다), 건수를 만들려면 키를 실제로 갈라야 한다.
   */
  public static void insertPendingViews(JdbcClient client, long animeId, int count) {
    for (int index = 0; index < count; index++) {
      int boundary = index / 2 + 1;
      String lang = index % 2 == 0 ? "en" : "ko";
      String status = index % 3 == 0 ? VALIDATED : DRAFT;
      insertReviewView(client, animeId, boundary, lang, "episode-summary", status);
    }
  }

  /** 물질화된 뷰 한 판. 판 번호와 활성 포인터는 파이프라인 트리거가 채운다. */
  public static void insertReviewView(
      JdbcClient client,
      long animeId,
      int boundaryN,
      String lang,
      String blockType,
      String status) {
    client
        .sql(
            """
            INSERT INTO materialized_view
                   (anime_id, boundary_n, lang, block_type, status, input_hash)
            VALUES (:animeId, :boundaryN, :lang, :blockType, :status, :inputHash)
            """)
        .param("animeId", animeId)
        .param("boundaryN", boundaryN)
        .param("lang", lang)
        .param("blockType", blockType)
        .param("status", status)
        .param("inputHash", "fixture-%d-%d-%s-%s".formatted(animeId, boundaryN, lang, blockType))
        .update();
  }

  /**
   * 회차 축 한 시즌 — 통산 {@code firstOrdinal}부터 {@code count}화. 앞 {@code collectedCount}화만 수집이 끝났고 나머지는
   * 수집 전이다.
   */
  public static void insertSeasonAxis(
      JdbcClient client,
      long animeId,
      int season,
      int firstOrdinal,
      int count,
      int collectedCount) {
    client
        .sql(
            """
            INSERT INTO episode_axis
                   (anime_id, episode_ordinal, season, in_season_no, source_revision,
                    collection_status)
            SELECT :animeId, :firstOrdinal + number - 1, :season, number, 'fixture',
                   CASE WHEN number <= :collectedCount THEN 'success' ELSE 'pending' END
              FROM generate_series(1, :count) AS number
            """)
        .param("animeId", animeId)
        .param("season", season)
        .param("firstOrdinal", firstOrdinal)
        .param("count", count)
        .param("collectedCount", collectedCount)
        .update();
  }

  /**
   * 사람이 일으킨 상태 전이 한 줄 — 원본 이력 표에 직접 넣는다(계약 뷰 {@code v_view_transition}이 그대로 비춘다).
   *
   * @param actor 어드민 이름. {@code pipeline}이면 파이프라인 자동 전이다
   */
  public static void insertTransition(
      JdbcClient client, long animeId, String actor, OffsetDateTime occurredAt) {
    client
        .sql(
            """
            INSERT INTO view_status_transition
                   (anime_id, boundary_n, lang, block_type, version, from_status, to_status,
                    actor, cause, occurred_at)
            VALUES (:animeId, 1, 'ko', 'episode-summary', 1, 'validated', 'approved',
                    :actor, 'approve', :occurredAt)
            """)
        .param("animeId", animeId)
        .param("actor", actor)
        .param("occurredAt", occurredAt)
        .update();
  }

  /**
   * 작품 축 한 행 — 검색 응답의 공개 여부가 여기서 나온다.
   *
   * <p>제목 번역 행을 함께 만든다. 작품 행이 그 포인터를 필수로 요구하므로, 내용이 비어 있어도 행 자체는 있어야 한다.
   */
  public static void insertCoreAnime(JdbcClient client, long animeId, boolean opened) {
    insertCoreAnime(client, animeId, opened, null);
  }

  /** 작품 축 한 행 — 커버 저장 키까지 넣는다. */
  public static void insertCoreAnime(
      JdbcClient client, long animeId, boolean opened, String coverAssetKey) {
    Long translationId =
        client
            .sql("INSERT INTO translation (ko_text, en_text) VALUES (NULL, NULL) RETURNING id")
            .query(Long.class)
            .single();
    client
        .sql(
            """
            INSERT INTO anime (id, title_translation_id, publish_status, cover_asset_key)
            VALUES (:animeId, :translationId, :publishStatus, :coverAssetKey)
            """)
        .param("animeId", animeId)
        .param("translationId", translationId)
        .param("publishStatus", opened ? "opened" : "closed")
        .param("coverAssetKey", coverAssetKey)
        .update();
  }

  /** 픽스처 전량 삭제 — 컨테이너를 전 테스트가 공유하므로 클래스 사이에 상태가 남는다. */
  public static void clear(JdbcClient client) {
    client.sql("DELETE FROM materialized_view").update();
    client.sql("DELETE FROM materialized_view_active").update();
    // 뷰 행을 넣으면 파이프라인 트리거가 전이 이력도 한 줄씩 남긴다. 그 이력이 남으면 같은 작품
    // 식별자를 쓰는 전이 조회 테스트에 실행 순서에 따라 섞여 든다.
    client.sql("TRUNCATE view_status_transition").update();
    client.sql("DELETE FROM episode_axis").update();
    GuideGenJobFixtures.clear(client);
  }

  private static OffsetDateTime at(int hourOffset) {
    return BASE_TIME.plusHours(hourOffset);
  }
}
