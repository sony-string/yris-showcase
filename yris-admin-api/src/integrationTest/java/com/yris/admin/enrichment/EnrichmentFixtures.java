package com.yris.admin.enrichment;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 보강 후보 탭이 읽는 계약 뷰가 서 있는 <strong>raw 테이블</strong>에 픽스처를 심는다.
 *
 * <p>운영에서 어드민은 이 테이블에 권한이 없다 — 읽기는 뷰, 쓰기는 계약 함수뿐이다. 그런데 후보를 만드는 것은 파이프라인이고 어드민 쪽에는 그 쓰기 계약이 아예 없다.
 * 그 상태를 만들 수 있는 경로가 <strong>테스트 커넥션의 직접 삽입</strong> 하나다({@code AnimeMetaFixtures}와 같은 규율).
 *
 * <p>판정 명령은 되도록 <strong>실제 계약 함수</strong>로 만든다(HTTP 적재를 한 번 태운다) — 직접 삽입으로 만들면 계약이 강제하는 형태 규칙이 검사되지
 * 않는다. 소화 마킹처럼 어드민 쪽에 쓰기 계약이 없는 상태만 여기서 직접 만든다.
 */
public final class EnrichmentFixtures {

  /** 사람 판단 대기 — 이 상태의 후보만 계약 뷰의 모수다. */
  public static final String STATE_PENDING_HUMAN = "pending_human";

  /** 이미 사람이 채택한 후보 — 대기 모수를 벗어나 목록에서 사라진다. */
  public static final String STATE_MANUAL_PROMOTED = "manual_promoted";

  private EnrichmentFixtures() {}

  /**
   * 후보 한 건의 재료.
   *
   * <p>수용 조건 다섯을 따로 든다 — 미통과 조건 좁히기가 「그 조건이 거짓인 행만」이라 조합이 곧 검사 대상이다.
   *
   * @param confidenceScore 신뢰도. {@code null}이면 점수를 매기지 못한 후보다
   * @param thresholdT 판정 당시 임계값. {@code null}이면 기록이 없다
   * @param harnessStopReason 하네스 정지 사유. {@code null}이면 하네스를 돌리지 않았다
   */
  public record CandidateSeed(
      UUID candidateId,
      long animeId,
      int episodeOrdinal,
      String blockType,
      String deltaPayloadJson,
      String state,
      List<Integer> lineAnchors,
      BigDecimal confidenceScore,
      BigDecimal thresholdT,
      boolean conditionLineCite,
      boolean conditionConfidence,
      boolean conditionNoForwardBleed,
      boolean conditionHarness,
      boolean conditionNoNewEntity,
      String harnessStopReason,
      String harnessFindingsJson) {

    /** 조건 ④만 떨어진 대기 후보 — 값 칸이 전부 찬 기본형. 필요한 칸은 {@code with*}로 바꾼다. */
    public static CandidateSeed waiting(UUID candidateId, long animeId, int episodeOrdinal) {
      return new CandidateSeed(
          candidateId,
          animeId,
          episodeOrdinal,
          "ability-table",
          """
          {"content": "루피는 고무고무 열매를 먹은 고무 인간이다.", "block_type": "ability-table",\
          "entity_refs": ["21:character:luffy"]}""",
          STATE_PENDING_HUMAN,
          List.of(363, 364, 410),
          new BigDecimal("0.910"),
          new BigDecimal("0.850"),
          true,
          true,
          true,
          false,
          true,
          "round0_unsafe",
          """
          [{"reason": "'쇠금봉'은 오기로 보입니다.", "target": "쇠금봉", "criterion": "specificity",\
          "evidence_line": 1}]""");
    }

    public CandidateSeed withBlockType(String value) {
      return new CandidateSeed(
          candidateId,
          animeId,
          episodeOrdinal,
          value,
          deltaPayloadJson,
          state,
          lineAnchors,
          confidenceScore,
          thresholdT,
          conditionLineCite,
          conditionConfidence,
          conditionNoForwardBleed,
          conditionHarness,
          conditionNoNewEntity,
          harnessStopReason,
          harnessFindingsJson);
    }

    public CandidateSeed withState(String value) {
      return new CandidateSeed(
          candidateId,
          animeId,
          episodeOrdinal,
          blockType,
          deltaPayloadJson,
          value,
          lineAnchors,
          confidenceScore,
          thresholdT,
          conditionLineCite,
          conditionConfidence,
          conditionNoForwardBleed,
          conditionHarness,
          conditionNoNewEntity,
          harnessStopReason,
          harnessFindingsJson);
    }

    /** 수용 조건 다섯을 통째로 바꾼다 — 미통과 조건 좁히기가 검사하는 축이다. */
    public CandidateSeed withConditions(
        boolean lineCite,
        boolean confidence,
        boolean noForwardBleed,
        boolean harness,
        boolean noNewEntity) {
      return new CandidateSeed(
          candidateId,
          animeId,
          episodeOrdinal,
          blockType,
          deltaPayloadJson,
          state,
          lineAnchors,
          confidenceScore,
          thresholdT,
          lineCite,
          confidence,
          noForwardBleed,
          harness,
          noNewEntity,
          harnessStopReason,
          harnessFindingsJson);
    }

    /** 빈 값 여덟 갈래 — 신뢰도·임계값·정지 사유가 비고, 본문은 빈 문자열, 인용·참조·지적은 빈 배열이다. */
    public CandidateSeed empty() {
      return new CandidateSeed(
          candidateId,
          animeId,
          episodeOrdinal,
          blockType,
          "{\"block_type\": \"ability-table\"}",
          state,
          List.of(),
          null,
          null,
          conditionLineCite,
          conditionConfidence,
          conditionNoForwardBleed,
          conditionHarness,
          conditionNoNewEntity,
          null,
          "[]");
    }

    /** 계약이 열거를 늘린 뒤에 들어온 행 — 블록 종류와 정지 사유가 서버가 모르는 값이다. */
    public CandidateSeed withUnknownEnums() {
      return new CandidateSeed(
          candidateId,
          animeId,
          episodeOrdinal,
          "eleventh-block",
          deltaPayloadJson,
          state,
          lineAnchors,
          confidenceScore,
          thresholdT,
          conditionLineCite,
          conditionConfidence,
          conditionNoForwardBleed,
          conditionHarness,
          conditionNoNewEntity,
          "brand_new_reason",
          harnessFindingsJson);
    }

    public CandidateSeed withPayload(String json) {
      return new CandidateSeed(
          candidateId,
          animeId,
          episodeOrdinal,
          blockType,
          json,
          state,
          lineAnchors,
          confidenceScore,
          thresholdT,
          conditionLineCite,
          conditionConfidence,
          conditionNoForwardBleed,
          conditionHarness,
          conditionNoNewEntity,
          harnessStopReason,
          harnessFindingsJson);
    }
  }

  /**
   * 후보 한 건을 심는다.
   *
   * <p>블록 종류·정지 사유의 {@code CHECK}는 계약이 아니라 백킹 표의 것이라 미지값을 심으려면 그 제약을 잠시 걷는다. 계약이 열거를 늘린 상태를 재현하는
   * 유일한 수단이고, 제약은 같은 트랜잭션 밖에서 곧바로 되돌린다.
   */
  public static void insert(JdbcClient client, CandidateSeed seed) {
    client
        .sql(
            """
            INSERT INTO enrichment_candidate
                   (candidate_id, anime_id, episode_ordinal, block_type, delta_payload, state,
                    line_anchors, confidence_score, condition_line_cite, condition_confidence,
                    condition_no_forward_bleed, condition_harness, condition_no_new_entity,
                    harness_stop_reason, harness_findings, t_snapshot)
            VALUES (:candidateId, :animeId, :episodeOrdinal, :blockType,
                    CAST(:deltaPayload AS jsonb), :state, CAST(:lineAnchors AS integer[]),
                    :confidenceScore, :lineCite, :confidence, :noForwardBleed, :harness,
                    :noNewEntity, :harnessStopReason, CAST(:harnessFindings AS jsonb),
                    :thresholdT)
            """)
        .param("candidateId", seed.candidateId())
        .param("animeId", seed.animeId())
        .param("episodeOrdinal", seed.episodeOrdinal())
        .param("blockType", seed.blockType())
        .param("deltaPayload", seed.deltaPayloadJson())
        .param("state", seed.state())
        .param("lineAnchors", arrayLiteral(seed.lineAnchors()))
        .param("confidenceScore", seed.confidenceScore())
        .param("lineCite", seed.conditionLineCite())
        .param("confidence", seed.conditionConfidence())
        .param("noForwardBleed", seed.conditionNoForwardBleed())
        .param("harness", seed.conditionHarness())
        .param("noNewEntity", seed.conditionNoNewEntity())
        .param("harnessStopReason", seed.harnessStopReason())
        .param("harnessFindings", seed.harnessFindingsJson())
        .param("thresholdT", seed.thresholdT())
        .update();
  }

  /** 백킹 표가 어휘를 못 박아 둔 두 제약. 계약이 열거를 늘린 상태는 이 제약을 잠시 걷어야 심어진다. */
  private static final List<String> ENUM_CHECKS =
      List.of(
          "enrichment_candidate_block_type_check",
          "enrichment_candidate_harness_stop_reason_check");

  /**
   * 백킹 표의 어휘 제약을 걷고 <strong>원래 정의를 돌려준다</strong>.
   *
   * <p>정의를 손으로 적지 않고 표에서 읽는 것은 그것이 파이프라인 소유라서다 — 여기 옮겨 적으면 소유 레포가 값을 하나 더할 때 이 픽스처가 조용히 옛 어휘를 되세운다.
   * 컨테이너를 전 테스트가 공유하므로 {@link #restoreEnumChecks}로 반드시 되돌린다.
   */
  public static List<String> dropEnumChecks(JdbcClient client) {
    List<String> definitions =
        ENUM_CHECKS.stream()
            .map(
                name ->
                    client
                        .sql(
                            """
                            SELECT 'ALTER TABLE enrichment_candidate ADD CONSTRAINT ' || conname
                                   || ' ' || pg_get_constraintdef(oid)
                              FROM pg_constraint
                             WHERE conrelid = 'enrichment_candidate'::regclass
                               AND conname = :name
                            """)
                        .param("name", name)
                        .query(String.class)
                        .single())
            .toList();
    ENUM_CHECKS.forEach(
        name -> client.sql("ALTER TABLE enrichment_candidate DROP CONSTRAINT " + name).update());
    return definitions;
  }

  /** 걷어 둔 제약을 되세운다. */
  public static void restoreEnumChecks(JdbcClient client, List<String> definitions) {
    definitions.forEach(definition -> client.sql(definition).update());
  }

  /** 회차 제목 한 줄 — 카드의 대상 라벨이 이 값을 읽는다. */
  public static void insertEpisodeTitle(
      JdbcClient client, long animeId, int episodeOrdinal, String titleKo) {
    client
        .sql(
            """
            INSERT INTO anime_meta_episode
                   (anime_id, episode_ordinal, episode_title_ko, episode_title_ko_provenance)
            VALUES (:animeId, :episodeOrdinal, :titleKo, 'collected')
            """)
        .param("animeId", animeId)
        .param("episodeOrdinal", episodeOrdinal)
        .param("titleKo", titleKo)
        .update();
  }

  /**
   * 적재된 판정 명령에 소화 마킹을 찍는다.
   *
   * <p>어드민 쪽에 이 쓰기 계약이 없다 — 소화는 후속 잡이 찍는다. 회수의 「이미 반영됐다」 갈래를 만드는 유일한 수단이다.
   */
  public static void markFulfilled(JdbcClient client, UUID candidateId) {
    client
        .sql(
            """
            UPDATE review_command
               SET fulfilled = true, fulfilled_at = now()
             WHERE target_key->>'candidate_id' = :candidateId
            """)
        .param("candidateId", candidateId.toString())
        .update();
  }

  /** 그 후보에 걸린 판정 명령 전량 — 적재·회수가 남긴 사실을 계약 표면에서 되읽는다. */
  public static List<CommandRow> findDecisions(JdbcClient client, UUID candidateId) {
    return client
        .sql(
            """
            SELECT command_id, command_type, correction::text AS correction, reason, actor_name,
                   canceled_by, cancel_reason, canceled_at, activity_state
              FROM contract.v_admin_activity
             WHERE target_key->>'candidate_id' = :candidateId
             ORDER BY created_at DESC, command_id ASC
            """)
        .param("candidateId", candidateId.toString())
        .query(
            (rs, rowNum) ->
                new CommandRow(
                    UUID.fromString(rs.getString("command_id")),
                    rs.getString("command_type"),
                    rs.getString("correction"),
                    rs.getString("reason"),
                    rs.getString("actor_name"),
                    rs.getString("canceled_by"),
                    rs.getString("cancel_reason"),
                    rs.getObject("canceled_at", OffsetDateTime.class),
                    rs.getString("activity_state")))
        .list();
  }

  /** 계약 표면이 말하는 명령 한 줄 — 감사 열까지 그대로 읽는다. */
  public record CommandRow(
      UUID commandId,
      String commandType,
      String correction,
      String reason,
      String actorName,
      String canceledBy,
      String cancelReason,
      OffsetDateTime canceledAt,
      String activityState) {}

  /** 이 슬라이스가 심은 것을 걷어 낸다 — 컨테이너를 전 테스트가 공유하므로 클래스 사이에 상태가 남는다. */
  public static void clear(JdbcClient client) {
    client.sql("DELETE FROM review_command").update();
    client.sql("DELETE FROM enrichment_candidate").update();
    client.sql("DELETE FROM anime_meta_episode").update();
  }

  /** {@code INTEGER[]} 바인딩 — 배열 리터럴 문자열로 넘기고 SQL에서 캐스팅한다(드라이버가 타입을 추론하지 못한다). */
  private static String arrayLiteral(List<Integer> values) {
    StringBuilder literal = new StringBuilder("{");
    for (int index = 0; index < values.size(); index++) {
      if (index > 0) {
        literal.append(',');
      }
      literal.append(values.get(index));
    }
    return literal.append('}').toString();
  }
}
