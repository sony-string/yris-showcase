package com.yris.admin.overview;

import com.yris.admin.job.GuideGenJobFixtures;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 개요 탭이 읽는 계약 뷰가 서 있는 <strong>raw 테이블</strong>에 픽스처를 심는다.
 *
 * <p>운영에서 어드민은 이 테이블들에 권한이 없다 — 읽기는 뷰, 쓰기는 계약 함수뿐이다. 그런데 이 탭이 읽는 표면 대부분에는 어드민이 쓸 수 있는 계약이 없으므로(명령
 * 적재는 검수 화면 몫이고, 자막·표기 축은 파이프라인이 만든다), 그 상태를 만들 수 있는 경로가 <strong>테스트 커넥션의 직접 삽입</strong> 하나다.
 *
 * <p>잡과 등록 축은 {@link GuideGenJobFixtures}가 이미 소유하므로 여기서 다시 만들지 않는다.
 */
public final class OverviewFixtures {

  /** 명령 유형 어휘를 강제하는 제약의 이름 — 미지 유형 폴백을 재현할 때만 잠시 걷는다. */
  private static final String COMMAND_TYPE_CONSTRAINT = "review_command_command_type_ck";

  /** 걷어 낸 제약의 정의 원문. 되돌릴 때 문면을 지어내지 않으려고 걷는 시점에 그대로 보관한다. */
  private static String stashedCommandTypeConstraint;

  private OverviewFixtures() {}

  /**
   * 아직 소화되지 않은 명령 한 건.
   *
   * @param commandId 명령 식별자 — 취소 검사가 지목해야 해서 호출부가 정한다
   * @param commandType 명령 유형 슬러그
   * @param targetKeyJson 대상 키의 계약 원문
   * @param createdAt 적재 시각 — 카드 정렬 축이다
   */
  public static void insertOpenCommand(
      JdbcClient client,
      UUID commandId,
      long animeId,
      String commandType,
      String targetKeyJson,
      OffsetDateTime createdAt) {
    insertCommand(client, commandId, animeId, commandType, targetKeyJson, createdAt, false, false);
  }

  /** 파이프라인이 이미 집어 간 명령 — 취소 통로가 닫힌 쪽이다. */
  public static void insertFulfilledCommand(
      JdbcClient client,
      UUID commandId,
      long animeId,
      String commandType,
      String targetKeyJson,
      OffsetDateTime createdAt) {
    insertCommand(client, commandId, animeId, commandType, targetKeyJson, createdAt, true, false);
  }

  /** 이미 취소된 명령 — 재취소가 성공으로 끝나는지 보는 자리다. */
  public static void insertCanceledCommand(
      JdbcClient client,
      UUID commandId,
      long animeId,
      String commandType,
      String targetKeyJson,
      OffsetDateTime createdAt) {
    insertCommand(client, commandId, animeId, commandType, targetKeyJson, createdAt, false, true);
  }

  /**
   * 계약이 유형을 하나 늘린 상태를 재현한다.
   *
   * <p>어휘 제약을 잠시 걷고 넣는다 — 지금 스키마로는 «표에 없는 유형»을 다른 방법으로 만들 수 없고, 그 상태에서 목록이 서는지가 이 슬라이스의 약속이기 때문이다.
   * 제약 정의는 걷는 시점에 보관해 두었다가 {@link #clear(JdbcClient)}가 원문 그대로 되세운다(테스트끼리 컨테이너를 공유하므로 걷어 둔 채로 두면 다음
   * 테스트가 다른 스키마 위에서 돈다).
   */
  public static void insertCommandWithUnknownType(
      JdbcClient client,
      UUID commandId,
      long animeId,
      String commandType,
      String targetKeyJson,
      OffsetDateTime createdAt) {
    stashedCommandTypeConstraint =
        client
            .sql(
                """
                SELECT pg_get_constraintdef(oid) FROM pg_constraint
                 WHERE conrelid = 'review_command'::regclass AND conname = :name
                """)
            .param("name", COMMAND_TYPE_CONSTRAINT)
            .query(String.class)
            .optional()
            .orElse(null);
    client
        .sql("ALTER TABLE review_command DROP CONSTRAINT IF EXISTS " + COMMAND_TYPE_CONSTRAINT)
        .update();
    insertCommand(client, commandId, animeId, commandType, targetKeyJson, createdAt, false, false);
  }

  /** 회차를 확정하지 못한 자막 파일 — 차단 신호의 첫째 숫자를 만든다. */
  public static void insertUnresolvedSubtitleMapping(
      JdbcClient client, long animeId, String source, String entry, String file) {
    client
        .sql(
            """
            INSERT INTO subtitle_mapping_issue
                   (anime_id, source, entry, file, entry_url, file_url, is_resolved)
            VALUES (:animeId, :source, :entry, :file,
                    'https://example.test/entry', 'https://example.test/file', false)
            """)
        .param("animeId", animeId)
        .param("source", source)
        .param("entry", entry)
        .param("file", file)
        .update();
  }

  /**
   * 이미 회차에 붙은 자막 파일.
   *
   * <p>이 행도 자막 매핑 표면에 실린다 — 그 표면이 대기 큐가 아니라 매핑 상태 전체이기 때문이다. 차단 신호가 이것을 세지 <strong>않는다</strong>는 것이
   * 갈래 필터가 살아 있다는 증거다.
   *
   * <p>저장은 엔트리와 파일을 제어문자로 이어 붙인 한 키다 — 표면이 그것을 되갈라 두 컬럼으로 낸다.
   */
  public static void insertAutoMappedSubtitle(
      JdbcClient client,
      long animeId,
      String source,
      String entry,
      String file,
      int episodeOrdinal) {
    client
        .sql(
            """
            INSERT INTO episode_source_mapping
                   (anime_id, source_id, episode_ordinal, source_key, provenance)
            VALUES (:animeId, :source, :episodeOrdinal, :entry || chr(31) || :file, 'auto')
            """)
        .param("animeId", animeId)
        .param("source", source)
        .param("episodeOrdinal", episodeOrdinal)
        .param("entry", entry)
        .param("file", file)
        .update();
  }

  /** 부재 확인을 기다리는 회차 — 차단 신호의 둘째 숫자를 만든다. */
  public static void insertUnconfirmedAbsence(
      JdbcClient client, long animeId, String source, int episodeOrdinal) {
    client
        .sql(
            """
            INSERT INTO subtitle_absence_issue
                   (anime_id, source, episode_ordinal, is_confirmed, candidate_count, marker)
            VALUES (:animeId, :source, :episodeOrdinal, false, 0, '배정 자막 0건')
            """)
        .param("animeId", animeId)
        .param("source", source)
        .param("episodeOrdinal", episodeOrdinal)
        .update();
  }

  /**
   * 한국어 표기 등재 한 건 — 표기 교정 명령의 대상 라벨이 여기서 이름을 얻는다.
   *
   * @param displayKo 확정된 한국어 표기. {@code null}이면 표기를 확보하지 못한 상태다
   */
  public static void insertGlossaryEntry(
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

  /** 픽스처 전량 삭제 — 컨테이너를 전 테스트가 공유하므로 클래스 사이에 상태가 남는다. */
  public static void clear(JdbcClient client) {
    client.sql("DELETE FROM review_command").update();
    restoreCommandTypeVocabulary(client);
    client.sql("DELETE FROM subtitle_mapping_issue").update();
    client.sql("DELETE FROM subtitle_absence_issue").update();
    client.sql("DELETE FROM episode_source_mapping").update();
    client.sql("DELETE FROM glossary_entry").update();
    GuideGenJobFixtures.clear(client);
  }

  private static void restoreCommandTypeVocabulary(JdbcClient client) {
    if (stashedCommandTypeConstraint == null) {
      return;
    }
    client
        .sql(
            "ALTER TABLE review_command ADD CONSTRAINT "
                + COMMAND_TYPE_CONSTRAINT
                + " "
                + stashedCommandTypeConstraint)
        .update();
    stashedCommandTypeConstraint = null;
  }

  private static void insertCommand(
      JdbcClient client,
      UUID commandId,
      long animeId,
      String commandType,
      String targetKeyJson,
      OffsetDateTime createdAt,
      boolean fulfilled,
      boolean canceled) {
    client
        .sql(
            """
            INSERT INTO review_command
                   (command_id, anime_id, command_type, target_key, actor_name, fulfilled,
                    created_at, fulfilled_at, canceled_at, canceled_by, cancel_reason)
            VALUES (:commandId, :animeId, :commandType, :targetKey::jsonb, 'admin-example', :fulfilled,
                    :createdAt,
                    CASE WHEN :fulfilled THEN :createdAt ELSE NULL END,
                    CASE WHEN :canceled THEN :createdAt ELSE NULL END,
                    CASE WHEN :canceled THEN 'admin-example' ELSE NULL END,
                    CASE WHEN :canceled THEN '픽스처 취소' ELSE NULL END)
            """)
        .param("commandId", commandId)
        .param("animeId", animeId)
        .param("commandType", commandType)
        .param("targetKey", targetKeyJson)
        .param("fulfilled", fulfilled)
        .param("canceled", canceled)
        .param("createdAt", createdAt)
        .update();
  }
}
