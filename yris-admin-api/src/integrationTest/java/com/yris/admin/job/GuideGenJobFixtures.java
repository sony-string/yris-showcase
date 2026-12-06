package com.yris.admin.job;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 계약 뷰가 서 있는 <strong>raw 테이블</strong>에 픽스처를 심는다.
 *
 * <p>운영에서 어드민은 이 테이블들에 권한이 없다 — 읽기는 뷰, 쓰기는 함수뿐이다. 그런데 잡 발주가 읽는 세 뷰 중 둘(잡 진행·작품 메타)에는 대응하는 쓰기 계약이
 * 없으므로, 그 상태를 만들 수 있는 경로가 <strong>테스트 커넥션의 직접 삽입</strong> 하나다. 작품 등록 통합 테스트가 잡 이력을 심는 방식과 같다.
 *
 * <p>등록 설정만은 쓰기 계약(등록 함수)이 있지만 여기서도 직접 넣는다 — 이 슬라이스가 만들어야 하는 상태에 «위키 진입점이 빈 미완성 등록»이 있고, 그것은 계약 함수가
 * 받아 주지 않는 조합이 아니라 <em>화면을 거치지 않고 만들 수 없는</em> 조합이라 등록 경로를 태우면 부수 조건(작품 행·외부 식별자)까지 함께 만들어야 한다.
 */
public final class GuideGenJobFixtures {

  private GuideGenJobFixtures() {}

  /** 정상 등록 — 위키 진입점과 블록 선택이 갖춰져 실행 가능한 상태. */
  public static void registerAnime(JdbcClient client, long animeId) {
    insertRegistration(client, animeId, "onepiece.fandom.com", List.of("episode-summary"), false);
  }

  /**
   * 철회된 등록 — 행 삭제가 아니라 스탬프다.
   *
   * <p>철회 시각과 철회자를 함께 넣는다. 계약이 «둘은 함께 서거나 함께 빈다»를 제약으로 걸어 두어 한쪽만 넣으면 삽입이 거부된다.
   */
  public static void registerWithdrawnAnime(JdbcClient client, long animeId) {
    insertRegistration(client, animeId, "onepiece.fandom.com", List.of("episode-summary"), true);
  }

  /** 미완성 등록 — 위키 진입점과 블록 선택이 둘 다 비어 결손 사유가 2건이다. */
  public static void registerIncompleteAnime(JdbcClient client, long animeId) {
    insertRegistration(client, animeId, null, List.of(), false);
  }

  public static void insertRegistration(
      JdbcClient client,
      long animeId,
      String wikiEntrypoint,
      List<String> blocks,
      boolean withdrawn) {
    client
        .sql(
            """
            INSERT INTO onboarding_config
                   (anime_id, wiki_entrypoint, block_selection, music_source,
                    withdrawn_at, withdrawn_by)
            VALUES (:animeId, :wikiEntrypoint, :blocks::text[], 'none',
                    CASE WHEN :withdrawn THEN now() ELSE NULL END,
                    CASE WHEN :withdrawn THEN 'admin-example' ELSE NULL END)
            """)
        .param("animeId", animeId)
        .param("wikiEntrypoint", wikiEntrypoint)
        .param("blocks", arrayLiteral(blocks))
        .param("withdrawn", withdrawn)
        .update();
  }

  /**
   * 등록 설정 전 항목이 채워진 행 — 등록 설정 카드가 그리는 축까지 심는다.
   *
   * <p>위의 삽입은 실행 가능 판정에 필요한 만큼(진입점·블록 선택·철회)만 채운다. 카드는 그보다 넓은 값을 그리므로 외부 식별자·소스 토글·삽입곡 원천을 여기서 연다.
   *
   * @param sourceTogglesJson 수집 채널 스위치의 계약 원문. {@code null}이면 등록에 실린 적이 없는 상태다
   * @param anilistMediaIdsJson 시즌별 외부 식별자 목록의 계약 원문. {@code null}이면 미등록이다
   * @param musicSource 삽입곡 원천 선언 — 계약이 값을 셋으로 닫아 두었다
   */
  public static void insertRegistrationSettings(
      JdbcClient client,
      long animeId,
      String wikiEntrypoint,
      List<String> blocks,
      boolean withdrawn,
      String sourceTogglesJson,
      String anilistMediaIdsJson,
      Long tmdbSeriesId,
      String musicSource) {
    client
        .sql(
            """
            INSERT INTO onboarding_config
                   (anime_id, wiki_entrypoint, block_selection, source_toggles,
                    anilist_media_ids, tmdb_series_id, music_source, withdrawn_at, withdrawn_by)
            VALUES (:animeId, :wikiEntrypoint, :blocks::text[], :sourceToggles::jsonb,
                    :anilistMediaIds::jsonb, :tmdbSeriesId, :musicSource,
                    CASE WHEN :withdrawn THEN now() ELSE NULL END,
                    CASE WHEN :withdrawn THEN 'admin-example' ELSE NULL END)
            """)
        .param("animeId", animeId)
        .param("wikiEntrypoint", wikiEntrypoint)
        .param("blocks", arrayLiteral(blocks))
        .param("sourceToggles", sourceTogglesJson)
        .param("anilistMediaIds", anilistMediaIdsJson)
        .param("tmdbSeriesId", tmdbSeriesId)
        .param("musicSource", musicSource)
        .param("withdrawn", withdrawn)
        .update();
  }

  /**
   * 작품 제목 축 — 표시명 조립식의 재료다.
   *
   * <p>한국어 제목에 출처를 함께 넣는다. 계약이 «값과 출처는 함께 서거나 함께 빈다»를 제약으로 걸어 두어 하나만 넣으면 삽입이 거부된다.
   */
  public static void insertAnimeMeta(
      JdbcClient client,
      long animeId,
      String titleKo,
      String titleRomaji,
      String titleEnglish,
      String titleNative) {
    client
        .sql(
            """
            INSERT INTO anime_meta
                   (anime_id, title_ko, title_ko_provenance, title_romaji, title_english,
                    title_native)
            VALUES (:animeId, :titleKo, :provenance, :titleRomaji, :titleEnglish, :titleNative)
            """)
        .param("animeId", animeId)
        .param("titleKo", titleKo)
        .param("provenance", titleKo == null ? null : "collected")
        .param("titleRomaji", titleRomaji)
        .param("titleEnglish", titleEnglish)
        .param("titleNative", titleNative)
        .update();
  }

  /** 회차 메타 행 — 이 행 때문에 작품 메타 뷰에 같은 작품 식별자가 여러 번 실린다. */
  public static void insertEpisodeMeta(JdbcClient client, long animeId, int episodeOrdinal) {
    client
        .sql(
            """
            INSERT INTO anime_meta_episode (anime_id, episode_ordinal)
            VALUES (:animeId, :episodeOrdinal)
            """)
        .param("animeId", animeId)
        .param("episodeOrdinal", episodeOrdinal)
        .update();
  }

  /**
   * 잡 이력 한 건.
   *
   * @param status {@code queued}·{@code running}이면 활성 잡이고, {@code succeeded} + 실효 끝이 있으면 진행 총합에 든다
   * @param requestedStart 요청 구간 시작. {@code null}이면 구간을 말하지 않은 잡이라 누적 요청 합성에서 빠진다
   * @param effectiveEnd 실효 구간 끝. 성공 잡의 이 값 최댓값이 진행 총합이다
   */
  public static void insertJob(
      JdbcClient client,
      long animeId,
      String status,
      Integer requestedStart,
      Integer requestedEnd,
      Integer effectiveEnd) {
    client
        .sql(
            """
            INSERT INTO pipeline_job
                   (job_id, anime_id, job_type, status, requested_start, requested_end,
                    requested_is_empty, effective_start, effective_end, effective_is_empty,
                    created_at, updated_at)
            VALUES (gen_random_uuid(), :animeId, 'onboarding', :status, :requestedStart,
                    :requestedEnd, :requestedIsEmpty, :effectiveStart, :effectiveEnd,
                    :effectiveIsEmpty, now(), now())
            """)
        .param("animeId", animeId)
        .param("status", status)
        .param("requestedStart", requestedStart)
        .param("requestedEnd", requestedEnd)
        .param("requestedIsEmpty", requestedStart == null)
        .param("effectiveStart", effectiveEnd == null ? null : 1)
        .param("effectiveEnd", effectiveEnd)
        .param("effectiveIsEmpty", effectiveEnd == null ? null : false)
        .update();
  }

  /**
   * 발주 시각을 지정한 잡 이력 한 건.
   *
   * <p>같은 작품에 잡을 여러 건 넣고 «어느 것이 최신인가»를 검사할 때 쓴다. 시각을 데이터베이스 현재 시각에 맡기면 연속 삽입이 같은 마이크로초에 떨어질 수 있고,
   * 그때 최신 판정이 식별자 동률 규칙으로 넘어가 실행마다 결과가 달라진다.
   *
   * @param queuedAt 발주 시각. 최신 잡 판정과 목록 정렬이 이 값을 본다
   */
  public static void insertJobAt(
      JdbcClient client,
      long animeId,
      String status,
      Integer requestedStart,
      Integer requestedEnd,
      Integer effectiveEnd,
      OffsetDateTime queuedAt) {
    client
        .sql(
            """
            INSERT INTO pipeline_job
                   (job_id, anime_id, job_type, status, requested_start, requested_end,
                    requested_is_empty, effective_start, effective_end, effective_is_empty,
                    created_at, updated_at)
            VALUES (gen_random_uuid(), :animeId, 'onboarding', :status, :requestedStart,
                    :requestedEnd, :requestedIsEmpty, :effectiveStart, :effectiveEnd,
                    :effectiveIsEmpty, :queuedAt, :queuedAt)
            """)
        .param("animeId", animeId)
        .param("status", status)
        .param("requestedStart", requestedStart)
        .param("requestedEnd", requestedEnd)
        .param("requestedIsEmpty", requestedStart == null)
        .param("effectiveStart", effectiveEnd == null ? null : 1)
        .param("effectiveEnd", effectiveEnd)
        .param("effectiveIsEmpty", effectiveEnd == null ? null : false)
        .param("queuedAt", queuedAt)
        .update();
  }

  /**
   * 실행 이력 카드가 그리는 축을 전부 지정한 잡 한 건.
   *
   * <p>위의 두 삽입은 «작품 축 집계»를 만드는 데 필요한 만큼만 채운다. 실행 이력은 그보다 넓은 값을 그리므로(트레이스·공집합 표식·취소 스탬프) 그 축을 여기서
   * 연다.
   *
   * @param jobId 잡 식별자. 취소 검사가 이 값을 지목해야 해서 호출부가 정한다
   * @param detail 잡의 축 전부
   */
  public static void insertDetailedJob(
      JdbcClient client, UUID jobId, long animeId, JobDetail detail) {
    client
        .sql(
            """
            INSERT INTO pipeline_job
                   (job_id, anime_id, job_type, status, requested_start, requested_end,
                    requested_is_empty, effective_start, effective_end, effective_is_empty,
                    trace_id, failure_reason, cancel_requested_at, cancel_requested_by,
                    created_at, updated_at)
            VALUES (:jobId, :animeId, :jobType, :status, :requestedStart, :requestedEnd,
                    :requestedIsEmpty, :effectiveStart, :effectiveEnd, :effectiveIsEmpty,
                    :traceId, :failureReason, :cancelRequestedAt, :cancelRequestedBy,
                    :queuedAt, :queuedAt)
            """)
        .param("jobId", jobId)
        .param("animeId", animeId)
        .param("jobType", detail.jobType())
        .param("status", detail.status())
        .param("requestedStart", detail.requestedStart())
        .param("requestedEnd", detail.requestedEnd())
        .param("requestedIsEmpty", detail.requestedIsEmpty())
        .param("effectiveStart", detail.effectiveStart())
        .param("effectiveEnd", detail.effectiveEnd())
        .param("effectiveIsEmpty", detail.effectiveIsEmpty())
        .param("traceId", detail.traceId())
        .param("failureReason", detail.failureReason())
        .param("cancelRequestedAt", detail.cancelRequestedAt())
        .param("cancelRequestedBy", detail.cancelRequestedBy())
        .param("queuedAt", detail.queuedAt())
        .update();
  }

  /**
   * 잡 하나의 축 전부.
   *
   * <p>취소 스탬프 둘은 계약이 «함께 서거나 함께 빈다»를 제약으로 걸어 두어 한쪽만 넣으면 삽입이 거부된다.
   *
   * @param jobType 잡 종류
   * @param status 잡 상태
   * @param requestedStart 요청 구간 시작
   * @param requestedEnd 요청 구간 끝
   * @param requestedIsEmpty 신규 회차 0 발주 표식 — 구간 {@code null}과 뜻이 다르다
   * @param effectiveStart 실효 구간 시작
   * @param effectiveEnd 실효 구간 끝
   * @param effectiveIsEmpty 실효 공집합 표식. 미종료 잡은 {@code null}
   * @param traceId 관측 트레이스 식별자. {@code null}이면 열어 볼 트레이스가 없는 잡이다
   * @param failureReason 실패 사유
   * @param cancelRequestedAt 취소 요청 접수 시각
   * @param cancelRequestedBy 취소 요청자
   * @param queuedAt 발주 시각 — 실행 이력 정렬 축이다
   */
  public record JobDetail(
      String jobType,
      String status,
      Integer requestedStart,
      Integer requestedEnd,
      boolean requestedIsEmpty,
      Integer effectiveStart,
      Integer effectiveEnd,
      Boolean effectiveIsEmpty,
      String traceId,
      String failureReason,
      OffsetDateTime cancelRequestedAt,
      String cancelRequestedBy,
      OffsetDateTime queuedAt) {}

  /**
   * 단계 진행 기록 한 줄.
   *
   * <p>잡 상태 표면의 단계 사전은 저장 컬럼이 아니라 이 행들을 접어 만드는 값이다 — 단계별 수치를 검사하려면 원천을 심어야 한다.
   *
   * @param unitKey 단위 키. 예약 키 {@code __stage__}는 단계 판정 행이고 그 값이 단위 집계보다 우선한다
   */
  public static void insertStepState(
      JdbcClient client,
      UUID jobId,
      long animeId,
      String node,
      String unitKey,
      String status,
      boolean isolated) {
    client
        .sql(
            """
            INSERT INTO pipeline_step_state
                   (job_id, anime_id, node, unit_key, status, isolated, updated_at)
            VALUES (:jobId, :animeId, :node, :unitKey, :status, :isolated, now())
            """)
        .param("jobId", jobId)
        .param("animeId", animeId)
        .param("node", node)
        .param("unitKey", unitKey)
        .param("status", status)
        .param("isolated", isolated)
        .update();
  }

  /** 성공 잡 하나로 «1화부터 n화까지 만들어 뒀다»는 상태를 만든다. */
  public static void insertSucceededJob(JdbcClient client, long animeId, int progressedThrough) {
    insertJob(client, animeId, "succeeded", 1, progressedThrough, progressedThrough);
  }

  /** 픽스처 전량 삭제 — 컨테이너를 전 테스트가 공유하므로 클래스 사이에 상태가 남는다. */
  public static void clear(JdbcClient client) {
    client.sql("DELETE FROM pipeline_step_state").update();
    client.sql("DELETE FROM pipeline_job").update();
    client.sql("DELETE FROM onboarding_config").update();
    client.sql("DELETE FROM anime_meta_episode").update();
    client.sql("DELETE FROM anime_meta").update();
  }

  /** {@code TEXT[]} 바인딩 — 배열 리터럴 문자열로 넘기고 SQL에서 캐스팅한다(드라이버가 타입을 추론하지 못한다). */
  private static String arrayLiteral(List<String> values) {
    StringBuilder literal = new StringBuilder("{");
    for (int index = 0; index < values.size(); index++) {
      if (index > 0) {
        literal.append(',');
      }
      literal.append('"').append(values.get(index)).append('"');
    }
    return literal.append('}').toString();
  }
}
