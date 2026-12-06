package com.yris.admin.glossary;

import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 글로서리 탭이 읽는 계약 뷰가 서 있는 <strong>raw 테이블</strong>에 픽스처를 심는다.
 *
 * <p>운영에서 어드민은 이 테이블들에 권한이 없다 — 읽기는 뷰, 쓰기는 계약 함수뿐이다. 그런데 이 탭이 읽는 상태 대부분에는 대응하는 쓰기 계약이 없다(등재 산출·첫
 * 등장·정본 모순은 파이프라인이 만든다). 그 상태를 만들 수 있는 경로가 <strong>테스트 커넥션의 직접 삽입</strong> 하나다.
 *
 * <p>쓰기 계약이 있는 상태(철회·수기 사전)도 조회 케이스에서는 직접 심는다. 조회가 보는 것은 「그 상태의 행이 어떻게 실리는가」이지 그 상태를 만드는 경로가 아니고,
 * 계약 함수를 태우는 것은 쓰기 케이스의 몫이다.
 */
public final class GlossaryFixtures {

  /** 자동 산출 표기 — 검수 필요 갈래를 켜는 유래다. */
  public static final String PROVENANCE_LLM = "llm-generated";

  /** 정확 대조로 얻은 표기 — 검수 대상이 아니다. */
  public static final String PROVENANCE_EXACT = "exact-match";

  /** 사람이 고친 표기 — 재생성이 덮지 못하는 보호 표지다. */
  public static final String PROVENANCE_MANUAL = "manual";

  /** 음차 단계. 자동 산출 표기가 흔히 나오는 자리다. */
  public static final String STAGE_TRANSLITERATION = "transliteration";

  /** 정확 키 대조 단계. */
  public static final String STAGE_EXACT_KEY = "exact-key";

  /** 첫 등장 산출식이 훑는 블록 — 어느 블록이든 상관없어 하나로 고정한다. */
  private static final String BLOCK = "episode-summary";

  private GlossaryFixtures() {}

  /** 등재 한 줄 — 표기를 확보한 정상 행. */
  public static void insertEntry(
      JdbcClient client,
      long animeId,
      String entityId,
      String surfaceEn,
      String displayKo,
      boolean person,
      String provenance,
      String matchStage,
      int exposureCount) {
    insertEntry(
        client,
        animeId,
        entityId,
        surfaceEn,
        displayKo,
        person,
        provenance,
        matchStage,
        exposureCount,
        List.of());
  }

  /**
   * 등재 한 줄 — 옛 표기 목록까지.
   *
   * @param displayKo {@code null}이면 표기 미확보 행이다. 임의 값으로 채우지 않는 것이 계약의 규율이다
   * @param superseded 교정으로 밀려난 옛 표기. 현 표기와 같은 값은 계약이 제약으로 막는다
   */
  public static void insertEntry(
      JdbcClient client,
      long animeId,
      String entityId,
      String surfaceEn,
      String displayKo,
      boolean person,
      String provenance,
      String matchStage,
      int exposureCount,
      List<String> superseded) {
    client
        .sql(
            """
            INSERT INTO glossary_entry
                   (anime_id, entity_id, surface_en, display_ko, is_person, provenance,
                    match_stage, exposure_count, superseded_display_ko)
            VALUES (:animeId, :entityId, :surfaceEn, :displayKo, :person, :provenance,
                    :matchStage, :exposureCount, :superseded::text[])
            """)
        .param("animeId", animeId)
        .param("entityId", entityId)
        .param("surfaceEn", surfaceEn)
        .param("displayKo", displayKo)
        .param("person", person)
        .param("provenance", provenance)
        .param("matchStage", matchStage)
        .param("exposureCount", exposureCount)
        .param("superseded", arrayLiteral(superseded))
        .update();
  }

  /**
   * 철회 스탬프를 직접 찍는다 — 조회 케이스가 「철회분도 목록에 남는가」를 보는 자리다.
   *
   * <p>철회 시각과 철회자를 함께 넣는다. 계약이 «둘은 함께 서거나 함께 빈다»를 제약으로 걸어 두어 한쪽만 넣으면 갱신이 거부된다.
   */
  public static void withdrawEntry(
      JdbcClient client, long animeId, String entityId, String actorName, String reason) {
    client
        .sql(
            """
            UPDATE glossary_entry
               SET withdrawn_at = now(), withdrawn_by = :actorName, withdraw_reason = :reason
             WHERE anime_id = :animeId AND entity_id = :entityId
            """)
        .param("animeId", animeId)
        .param("entityId", entityId)
        .param("actorName", actorName)
        .param("reason", reason)
        .update();
  }

  /**
   * 그 표기에 걸린 정본 모순 관측 — 뷰가 수렴본을 실어 주는 조건을 만든다.
   *
   * <p>대조 축이 표기 문자열이다. 뷰의 LATERAL이 «관측된 비정본 표기»와 등재의 현 표기를 값으로 맞춰 보므로, 여기 넣는 {@code displayKo}는 그
   * 등재의 표기와 글자 단위로 같아야 한다.
   */
  public static void insertCanonConflict(
      JdbcClient client, long animeId, String displayKo, String converged) {
    client
        .sql(
            """
            INSERT INTO view_review_reason
                   (anime_id, boundary_n, lang, block_type, reason_kind, reason_code, detail)
            VALUES (:animeId, 1, 'ko', :block, 'canon', 'canon_conflict',
                    jsonb_build_object('conflicts',
                        jsonb_build_array(jsonb_build_object(
                            'canon', :displayKo::text, 'converged', :converged::text))))
            """)
        .param("animeId", animeId)
        .param("block", BLOCK)
        .param("displayKo", displayKo)
        .param("converged", converged)
        .update();
  }

  /**
   * 그 엔티티가 처음 등장한 통산 회차를 만든다 — 델타 체인 세 표가 함께 서야 산출식이 값을 낸다.
   *
   * <p>활성 포인터까지 넣는 것이 핵심이다. 산출식이 <strong>활성 판만</strong> 세므로 포인터가 없으면 등장 자체가 없던 일이 된다 — 철회된 옛 판의 등장이
   * 첫 등장으로 잡히지 않게 하려는 계약의 규율이다.
   */
  public static void insertFirstAppearance(
      JdbcClient client, long animeId, String entityId, int episodeOrdinal) {
    long versionId =
        client
            .sql(
                """
                INSERT INTO delta_version
                       (anime_id, episode_ordinal, block, lane, version, max_episode_touched)
                VALUES (:animeId, :episodeOrdinal, :block, 'canon', 1, :episodeOrdinal)
                RETURNING delta_version_id
                """)
            .param("animeId", animeId)
            .param("episodeOrdinal", episodeOrdinal)
            .param("block", BLOCK)
            .query(Long.class)
            .single();
    client
        .sql(
            """
            INSERT INTO delta_fact (delta_version_id, fold_key, kind)
            VALUES (:versionId, :entityId, 'new')
            """)
        .param("versionId", versionId)
        .param("entityId", entityId)
        .update();
    client
        .sql(
            """
            INSERT INTO delta_active_pointer (anime_id, episode_ordinal, block, active_version)
            VALUES (:animeId, :episodeOrdinal, :block, 1)
            """)
        .param("animeId", animeId)
        .param("episodeOrdinal", episodeOrdinal)
        .param("block", BLOCK)
        .update();
  }

  /**
   * 수기 사전 한 줄.
   *
   * <p>최종 시각을 인자로 받는 것은 정렬 케이스 때문이다 — 같은 시각의 두 행이 정규화 표면으로 끊기는지 보려면 그 시각을 지정할 수 있어야 한다.
   */
  public static void insertManualTerm(
      JdbcClient client,
      long animeId,
      String surfaceEn,
      String displayKo,
      String actorName,
      String updatedAt) {
    client
        .sql(
            """
            INSERT INTO glossary_manual_term
                   (anime_id, surface_en, display_ko, actor_name, created_at, updated_at)
            VALUES (:animeId, :surfaceEn, :displayKo, :actorName,
                    :updatedAt::timestamptz, :updatedAt::timestamptz)
            """)
        .param("animeId", animeId)
        .param("surfaceEn", surfaceEn)
        .param("displayKo", displayKo)
        .param("actorName", actorName)
        .param("updatedAt", updatedAt)
        .update();
  }

  /**
   * 이 슬라이스가 심은 것을 걷어 낸다.
   *
   * <p>델타 세 표만 {@code TRUNCATE}다. 그 표들은 append-only 트리거가 {@code DELETE}를 거부하는데, 행 트리거는 {@code
   * TRUNCATE}에 붙지 않는다 — 그리고 정리하지 않으면 다음 테스트가 <strong>같은 작품 번호를 다시 발급받아</strong> 남의 첫 등장을 읽는다(공용 정리가
   * 식별자를 되돌린다).
   */
  public static void clear(JdbcClient client) {
    client.sql("DELETE FROM review_command").update();
    client.sql("DELETE FROM glossary_entry").update();
    client.sql("DELETE FROM glossary_manual_term").update();
    client.sql("DELETE FROM view_review_reason").update();
    client.sql("TRUNCATE TABLE delta_fact, delta_version, delta_active_pointer").update();
  }

  /** {@code TEXT[]} 바인딩 — 배열 리터럴 문자열로 넘기고 SQL에서 캐스팅한다(드라이버가 타입을 추론하지 못한다). */
  private static String arrayLiteral(List<String> values) {
    StringBuilder literal = new StringBuilder("{");
    for (int index = 0; index < values.size(); index++) {
      if (index > 0) {
        literal.append(',');
      }
      literal.append('"').append(values.get(index).replace("\"", "\\\"")).append('"');
    }
    return literal.append('}').toString();
  }
}
