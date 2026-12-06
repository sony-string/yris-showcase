package com.yris.admin.review;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 원천 사실 목록이 읽는 계약 뷰가 서 있는 <strong>raw 테이블</strong>에 픽스처를 심는다.
 *
 * <p>사실·채점·엔티티·근거 원천은 파이프라인만 쓰는 표라 계약 함수가 없고, 테스트 커넥션의 직접 삽입이 그 상태를 만드는 유일한 경로다. 항목 지문은 자바에서 계산하지
 * 않는다 — 계약 뷰가 정본 산식이라, 기대값은 뷰에서 다시 읽는다({@link #itemDigest}). 명령은 실제 적재 함수로 넣어 계약의 형태 검사를 그대로 탄다.
 */
public final class FactFixtures {

  public static final String EXTRACTED = "extracted";
  public static final String CORRECTED = "corrected";
  public static final String COLLECTED = "collected";

  private FactFixtures() {}

  /**
   * 사실 한 줄.
   *
   * @param foldKey 저장 키
   * @param kind 사실 종류
   * @param payload 본문 JSON
   * @param citations 인용 줄 JSON 배열
   */
  public record Fact(String foldKey, String kind, String payload, String citations) {

    /** 인용 없는 신규 사실. */
    public static Fact of(String foldKey, String payload) {
      return new Fact(foldKey, "new", payload, "[]");
    }
  }

  /**
   * 판 하나와 그 사실들 — 포인터를 옮기면 활성 판이 된다.
   *
   * @param bodyHash 묶음 해시. {@code null}이면 묶음 해시가 없는 옛 판이다
   * @return 판 행 식별자
   */
  public static long insertVersion(
      JdbcClient client,
      long animeId,
      int episode,
      String block,
      int version,
      String provenance,
      String bodyHash,
      List<Fact> facts,
      boolean activate) {
    Long versionId =
        client
            .sql(
                """
                INSERT INTO delta_version
                       (anime_id, episode_ordinal, block, lane, version, max_episode_touched,
                        provenance, body_hash)
                VALUES (:animeId, :episode, :block, 'canon', :version, :episode, :provenance,
                        CAST(:bodyHash AS text))
                RETURNING delta_version_id
                """)
            .param("animeId", animeId)
            .param("episode", episode)
            .param("block", block)
            .param("version", version)
            .param("provenance", provenance)
            .param("bodyHash", bodyHash)
            .query(Long.class)
            .single();
    for (Fact fact : facts) {
      client
          .sql(
              """
              INSERT INTO delta_fact (delta_version_id, fold_key, kind, payload, citations)
              VALUES (:versionId, :foldKey, :kind, CAST(:payload AS jsonb), CAST(:citations AS jsonb))
              """)
          .param("versionId", versionId)
          .param("foldKey", fact.foldKey())
          .param("kind", fact.kind())
          .param("payload", fact.payload())
          .param("citations", fact.citations())
          .update();
    }
    if (activate) {
      client
          .sql(
              """
              INSERT INTO delta_active_pointer (anime_id, episode_ordinal, block, active_version)
              VALUES (:animeId, :episode, :block, :version)
              ON CONFLICT (anime_id, episode_ordinal, block)
              DO UPDATE SET active_version = EXCLUDED.active_version
              """)
          .param("animeId", animeId)
          .param("episode", episode)
          .param("block", block)
          .param("version", version)
          .update();
    }
    return versionId;
  }

  /**
   * 활성 사실들 — 그 체인의 다음 판으로 추출 판을 쌓고 포인터를 옮긴다.
   *
   * @return 그 판의 묶음 해시
   */
  public static String insertActiveFacts(
      JdbcClient client, long animeId, int episode, String block, List<Fact> facts) {
    int version =
        client
            .sql(
                """
                SELECT COALESCE(max(version), 0) + 1 FROM delta_version
                 WHERE anime_id = :animeId AND episode_ordinal = :episode AND block = :block
                """)
            .param("animeId", animeId)
            .param("episode", episode)
            .param("block", block)
            .query(Integer.class)
            .single();
    String bodyHash = "bh-" + UUID.randomUUID();
    insertVersion(client, animeId, episode, block, version, EXTRACTED, bodyHash, facts, true);
    return bodyHash;
  }

  /** 활성 사실 하나. */
  public static String insertActiveFact(
      JdbcClient client, long animeId, int episode, String block, String foldKey, String payload) {
    return insertActiveFacts(client, animeId, episode, block, List.of(Fact.of(foldKey, payload)));
  }

  /** 파이프라인 delta id 규칙 — 작품:회차:블록:접기 키:묶음 해시. */
  public static String deltaId(
      long animeId, int episode, String block, String foldKey, String bodyHash) {
    return "%d:%d:%s:%s:%s".formatted(animeId, episode, block, foldKey, bodyHash);
  }

  /** 채점 행 하나 — 위험 상태의 재료. */
  public static void insertScore(
      JdbcClient client,
      long animeId,
      String deltaId,
      boolean forwardBleed,
      boolean hallucination,
      boolean incomplete) {
    client
        .sql(
            """
            INSERT INTO reliability_score
                   (anime_id, delta_id, target_kind, confidence_score, forward_bleed, hallucination,
                    scoring_incomplete_isolated, hallucination_claims)
            VALUES (:animeId, :deltaId, 'delta', 0.9, :forwardBleed, :hallucination, :incomplete,
                    CASE WHEN :hallucination THEN '["unsupported claim"]'::jsonb ELSE '[]'::jsonb END)
            """)
        .param("animeId", animeId)
        .param("deltaId", deltaId)
        .param("forwardBleed", forwardBleed)
        .param("hallucination", hallucination)
        .param("incomplete", incomplete)
        .update();
  }

  /** 엔티티 하나 — 식별자 첫 마디가 작품, 둘째 마디가 종류여야 한다. */
  public static void insertEntity(JdbcClient client, long animeId, String entityId, String kind) {
    client
        .sql(
            """
            INSERT INTO entity (entity_id, anime_id, kind, origin_lane)
            VALUES (:entityId, :animeId, :kind, 'canon')
            """)
        .param("entityId", entityId)
        .param("animeId", animeId)
        .param("kind", kind)
        .update();
  }

  /** 병합 간선 — {@code from}이 {@code into}로 접힌다. */
  public static void merge(JdbcClient client, String from, String into) {
    client
        .sql("UPDATE entity SET merged_into = :into WHERE entity_id = :from")
        .param("from", from)
        .param("into", into)
        .update();
  }

  /** 등재 한 줄 — 이름표의 재료. */
  public static void insertGlossary(
      JdbcClient client, long animeId, String entityId, String surfaceEn, String displayKo) {
    client
        .sql(
            """
            INSERT INTO glossary_entry
                   (anime_id, entity_id, surface_en, display_ko, is_person, provenance, match_stage)
            VALUES (:animeId, :entityId, :surfaceEn, :displayKo, true, 'exact-match', 'exact-key')
            """)
        .param("animeId", animeId)
        .param("entityId", entityId)
        .param("surfaceEn", surfaceEn)
        .param("displayKo", displayKo)
        .update();
  }

  /** 다시 만들어질 뷰 기록 한 행. */
  public static void insertRebuildPending(
      JdbcClient client, long animeId, int boundaryN, String lang, String blockType) {
    client
        .sql(
            """
            INSERT INTO view_rebuild_pending
                   (anime_id, boundary_n, lang, block_type, recorded_job_id, recorded_at)
            VALUES (:animeId, :boundaryN, :lang, :blockType, gen_random_uuid(),
                    TIMESTAMPTZ '2026-10-20 03:00:00+00')
            """)
        .param("animeId", animeId)
        .param("boundaryN", boundaryN)
        .param("lang", lang)
        .param("blockType", blockType)
        .update();
  }

  /** 회차 축 한 줄 — 위키 페이지 제목의 재료. */
  public static void insertEpisodeAxis(JdbcClient client, long animeId, int episode, String title) {
    client
        .sql(
            """
            INSERT INTO episode_axis (anime_id, episode_ordinal, title, source_revision)
            VALUES (:animeId, :episode, :title, 'r1')
            """)
        .param("animeId", animeId)
        .param("episode", episode)
        .param("title", title)
        .update();
  }

  /** 위키 살균 본문 — 위키 근거 줄의 재료. */
  public static void insertChunk(
      JdbcClient client, long animeId, int episode, String revision, String text) {
    client
        .sql(
            """
            INSERT INTO source_chunk (anime_id, episode_ordinal, source_revision, sanitized_text)
            VALUES (:animeId, :episode, :revision, :text)
            """)
        .param("animeId", animeId)
        .param("episode", episode)
        .param("revision", revision)
        .param("text", text)
        .update();
  }

  /** 회차 줄거리 판정. */
  public static void insertPlotBasis(JdbcClient client, long animeId, int episode, String basis) {
    client
        .sql(
            """
            INSERT INTO episode_plot_basis
                   (anime_id, episode_ordinal, basis, reason, wiki_english_chars, threshold_chars,
                    decided_at)
            VALUES (:animeId, :episode, :basis,
                    CASE WHEN :basis = 'subtitle' THEN 'thin_wiki_plot' ELSE 'wiki_plot_sufficient' END,
                    0, 0, TIMESTAMPTZ '2026-01-01 00:00:00+00')
            """)
        .param("animeId", animeId)
        .param("episode", episode)
        .param("basis", basis)
        .update();
  }

  /** 자막 줄거리 판 하나와 그 채택 문장들 — 지금 판정과 같은 시각에 묶인다. */
  public static void insertSynopsis(
      JdbcClient client,
      long animeId,
      int episode,
      int version,
      boolean active,
      List<String> sentences) {
    client
        .sql(
            """
            INSERT INTO subtitle_synopsis
                   (anime_id, episode_ordinal, version, status, is_active, input_hash, track,
                    subtitle_digest, basis_decided_at, model, prompt_version, rewrite_prompt_version,
                    verifier_model, verifier_prompt_version, rule_version, created_at)
            VALUES (:animeId, :episode, :version, 'accepted', :active, 'ih', 'plain', 'sd',
                    TIMESTAMPTZ '2026-01-01 00:00:00+00', 'm', 'p', 'rp', 'vm', 'vp', 'rv',
                    TIMESTAMPTZ '2026-01-02 00:00:00+00')
            """)
        .param("animeId", animeId)
        .param("episode", episode)
        .param("version", version)
        .param("active", active)
        .update();
    for (int index = 0; index < sentences.size(); index++) {
      client
          .sql(
              """
              INSERT INTO subtitle_synopsis_sentence
                     (anime_id, episode_ordinal, version, seq, text, line_anchors, state, verdict)
              VALUES (:animeId, :episode, :version, :seq, :text, ARRAY[:seq]::integer[], 'accepted',
                      'supported')
              """)
          .param("animeId", animeId)
          .param("episode", episode)
          .param("version", version)
          .param("seq", index + 1)
          .param("text", sentences.get(index))
          .update();
    }
  }

  /** 판의 원천 판 기록 — 위키 개정 번호 또는 자막 줄거리 판 번호. 판 행은 추가 전용이라 삽입 때만 실을 수 있어 새 판으로 쌓는다. */
  public static long insertSourcedVersion(
      JdbcClient client,
      long animeId,
      int episode,
      String block,
      int version,
      String basis,
      String revision,
      Integer synopsisVersion,
      String foldKey,
      String payload,
      String citations,
      String citedDigest) {
    Long versionId =
        client
            .sql(
                """
                INSERT INTO delta_version
                       (anime_id, episode_ordinal, block, lane, version, max_episode_touched,
                        provenance, body_hash, source_basis, source_revision,
                        source_synopsis_version, created_at)
                VALUES (:animeId, :episode, :block, 'canon', :version, :episode, 'extracted',
                        'bh-' || gen_random_uuid(), :basis, CAST(:revision AS text),
                        CAST(:synopsisVersion AS integer), TIMESTAMPTZ '2026-02-01 00:00:00+00')
                RETURNING delta_version_id
                """)
            .param("animeId", animeId)
            .param("episode", episode)
            .param("block", block)
            .param("version", version)
            .param("basis", basis)
            .param("revision", revision)
            .param("synopsisVersion", synopsisVersion)
            .query(Long.class)
            .single();
    client
        .sql(
            """
            INSERT INTO delta_fact
                   (delta_version_id, fold_key, kind, payload, citations, cited_digest)
            VALUES (:versionId, :foldKey, 'new', CAST(:payload AS jsonb), CAST(:citations AS jsonb),
                    CAST(:citedDigest AS text))
            """)
        .param("versionId", versionId)
        .param("foldKey", foldKey)
        .param("payload", payload)
        .param("citations", citations)
        .param("citedDigest", citedDigest)
        .update();
    client
        .sql(
            """
            INSERT INTO delta_active_pointer (anime_id, episode_ordinal, block, active_version)
            VALUES (:animeId, :episode, :block, :version)
            ON CONFLICT (anime_id, episode_ordinal, block)
            DO UPDATE SET active_version = EXCLUDED.active_version
            """)
        .param("animeId", animeId)
        .param("episode", episode)
        .param("block", block)
        .param("version", version)
        .update();
    return versionId;
  }

  /** 인용 줄 지문 — 파이프라인 산식(인용 줄을 중복 없이 오름차순으로 줄바꿈 이음, UTF-8 sha256)을 SQL로. */
  public static String citedDigest(JdbcClient client, String joinedLines) {
    return client
        .sql("SELECT encode(sha256(convert_to(:text, 'UTF8')), 'hex')")
        .param("text", joinedLines)
        .query(String.class)
        .single();
  }

  /**
   * 그 사실 안 항목의 지금 전체 지문 — 계약 뷰에서 읽는다.
   *
   * @return 그 경로가 없으면 {@code null}
   */
  public static String itemDigest(
      JdbcClient client, long animeId, int episode, String block, String foldKey, String path) {
    return client
        .sql(
            """
            SELECT f.item_digests -> :path ->> 'full'
              FROM contract.v_delta_fact f
             WHERE f.anime_id = :animeId AND f.episode_ordinal = :episode
               AND f.block = :block AND f.fold_key = :foldKey
             ORDER BY f.fact_ordinal
             LIMIT 1
            """)
        .param("path", path)
        .param("animeId", animeId)
        .param("episode", episode)
        .param("block", block)
        .param("foldKey", foldKey)
        .query(String.class)
        .optional()
        .orElse(null);
  }

  /** 명령 하나를 실제 적재 함수로 — 계약의 형태 검사를 탄다. */
  public static UUID enqueue(
      JdbcClient client, String targetKeyJson, String correctionJson, String actorName) {
    return client
        .sql(
            """
            SELECT contract.enqueue_review_command('delta_correct', CAST(:targetKey AS jsonb),
                   CAST(:correction AS jsonb), 'fixture', :actor, CAST(NULL AS text))
            """)
        .param("targetKey", targetKeyJson)
        .param("correction", correctionJson)
        .param("actor", actorName)
        .query(UUID.class)
        .single();
  }

  /** 명령 하나를 원시 삽입으로 — 적재 함수가 받지 않는 옛 모양을 만드는 테스트 전용 경로다. */
  public static UUID insertRawCommand(
      JdbcClient client, long animeId, String targetKeyJson, String correctionJson) {
    UUID commandId = UUID.randomUUID();
    client
        .sql(
            """
            INSERT INTO review_command
                   (command_id, anime_id, command_type, target_key, correction, reason, actor_name,
                    created_at)
            VALUES (:commandId, :animeId, 'delta_correct', CAST(:targetKey AS jsonb),
                    CAST(:correction AS jsonb), 'fixture', 'admin-other', now())
            """)
        .param("commandId", commandId)
        .param("animeId", animeId)
        .param("targetKey", targetKeyJson)
        .param("correction", correctionJson)
        .update();
    return commandId;
  }

  /** 소화 실패 표시 — 파이프라인 소화기만 쓰는 열이라 계약 함수가 없다. */
  public static void markDigestFailure(JdbcClient client, UUID commandId, String kind) {
    client
        .sql(
            """
            UPDATE review_command
               SET last_digest_failure = :kind, last_digest_failed_at = now()
             WHERE command_id = :commandId
            """)
        .param("kind", kind)
        .param("commandId", commandId)
        .update();
  }

  /** 대상 키 JSON. */
  public static String targetKey(long animeId, int boundaryN, String blockType) {
    return ReviewFixtures.targetKey(animeId, boundaryN, "en", blockType);
  }

  /**
   * 이 픽스처가 심은 것 전량 — delta 셋은 추가 전용 트리거가 지켜 {@code TRUNCATE}로 비운다.
   *
   * <p>필드 규칙 표는 비우지 않는다 — 마이그레이션이 적재한 실제 행이고, 비우면 남은 테스트 전부가 빈 규칙을 본다.
   */
  public static void clear(JdbcClient client) {
    client.sql("TRUNCATE TABLE delta_fact, delta_version, delta_active_pointer").update();
    client.sql("DELETE FROM review_command").update();
    client.sql("DELETE FROM view_rebuild_pending").update();
    client.sql("DELETE FROM reliability_score").update();
    client.sql("DELETE FROM glossary_entry").update();
    client.sql("DELETE FROM entity_name").update();
    client.sql("UPDATE entity SET merged_into = NULL WHERE merged_into IS NOT NULL").update();
    client.sql("DELETE FROM entity").update();
    client.sql("DELETE FROM enrichment_candidate").update();
    client.sql("DELETE FROM subtitle_synopsis_sentence").update();
    client.sql("DELETE FROM subtitle_synopsis").update();
    client.sql("DELETE FROM episode_plot_basis").update();
    client.sql("DELETE FROM source_chunk").update();
    client.sql("DELETE FROM episode_axis").update();
  }
}
