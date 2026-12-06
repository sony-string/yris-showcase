package com.yris.admin.character;

import com.yris.admin.review.FactFixtures;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 등장인물 탭이 읽는 계약 뷰 두 개가 서 있는 <strong>raw 테이블</strong>에 픽스처를 심는다.
 *
 * <p>엔티티·이름·출연 목록·초상·신호는 파이프라인만 쓰는 표라 계약 함수가 없고, 테스트 커넥션의 직접 삽입이 그 상태를 만드는 유일한 경로다. 엔티티·등재·사실은 원천
 * 사실 목록 픽스처의 것을 그대로 쓴다 — 같은 표를 두 벌로 심으면 한쪽 스키마 변경에 다른 쪽만 남는다.
 */
public final class CharacterFixtures {

  private CharacterFixtures() {}

  /** 인물 엔티티 하나 — 식별자 첫 마디가 작품이다. */
  public static void character(JdbcClient client, long animeId, String entityId) {
    FactFixtures.insertEntity(client, animeId, entityId, "character");
  }

  /** 묶음 간선 — {@code from}이 {@code into}에 묶인다. 사슬·가면 판정은 실제 병합 간선 트리거가 그대로 본다. */
  public static void merge(
      JdbcClient client, String from, String into, String origin, boolean locked) {
    client
        .sql(
            """
            UPDATE entity
               SET merged_into = :into, merge_origin = :origin, merge_locked = :locked
             WHERE entity_id = :from
            """)
        .param("from", from)
        .param("into", into)
        .param("origin", origin)
        .param("locked", locked)
        .update();
  }

  /** 사람이 정한 출연 목록 짝 — AniList 번호 또는 {@code none}. */
  public static void designate(JdbcClient client, String entityId, String castId) {
    client
        .sql("UPDATE entity SET cast_designation = :castId WHERE entity_id = :entityId")
        .param("entityId", entityId)
        .param("castId", castId)
        .update();
  }

  /** 이름 행 하나. */
  public static void name(
      JdbcClient client, String entityId, String surface, int revealEpisode, boolean realName) {
    client
        .sql(
            """
            INSERT INTO entity_name (entity_id, display_name, reveal_episode, is_real_name)
            VALUES (:entityId, :surface, :revealEpisode, :realName)
            """)
        .param("entityId", entityId)
        .param("surface", surface)
        .param("revealEpisode", revealEpisode)
        .param("realName", realName)
        .update();
  }

  /**
   * 대표 엔티티의 신호 행 — 마지막 반영 실행이 남긴 값.
   *
   * @param candidatesJson 짝 후보 번호 JSON 배열
   */
  public static void castGate(
      JdbcClient client,
      long animeId,
      String entityId,
      String castMatch,
      String matchKind,
      String candidatesJson,
      boolean unmatched,
      String portraitCast,
      Integer portraitReveal) {
    client
        .sql(
            """
            INSERT INTO cast_gate_entity
                   (anime_id, entity_id, cast_match, match_kind, candidates, unmatched,
                    portrait_cast, portrait_reveal)
            VALUES (:animeId, :entityId, :castMatch, :matchKind, CAST(:candidates AS jsonb),
                    :unmatched, :portraitCast, :portraitReveal)
            """)
        .param("animeId", animeId)
        .param("entityId", entityId)
        .param("castMatch", castMatch)
        .param("matchKind", matchKind)
        .param("candidates", candidatesJson)
        .param("unmatched", unmatched)
        .param("portraitCast", portraitCast)
        .param("portraitReveal", portraitReveal)
        .update();
  }

  /** 정합 의심 사유 한 줄. */
  public static void suspicion(JdbcClient client, long animeId, String entityId, String reason) {
    client
        .sql(
            """
            INSERT INTO entity_suspicion (anime_id, subject, reason)
            VALUES (:animeId, :entityId, :reason)
            """)
        .param("animeId", animeId)
        .param("entityId", entityId)
        .param("reason", reason)
        .update();
  }

  /**
   * 출연 목록 한 행.
   *
   * @param castId AniList 캐릭터 번호 — 계약 뷰가 이 값을 지정·초상 명령의 키로 낸다
   */
  public static void cast(
      JdbcClient client, long animeId, String entityRef, String castId, String nameFull) {
    client
        .sql(
            """
            INSERT INTO character_cast
                   (anime_id, entity_ref, name_full, role, alt_names, alt_spoiler_names,
                    provenance_revision)
            VALUES (:animeId, :entityRef, :nameFull, 'MAIN', '["Lia"]'::jsonb, '[]'::jsonb,
                    :castId)
            """)
        .param("animeId", animeId)
        .param("entityRef", entityRef)
        .param("nameFull", nameFull)
        .param("castId", castId)
        .update();
  }

  /** 출연 목록 행에 붙는 초상 — 받아 둔 상태이고 공개 방식은 첫 등장이다. */
  public static void portrait(
      JdbcClient client, long animeId, String entityRef, String castId, String s3Key) {
    client
        .sql(
            """
            INSERT INTO asset_character_image
                   (anime_id, entity_ref, s3_key, reveal, first_seen_ordinal, provenance_revision,
                    state)
            VALUES (:animeId, :entityRef, :s3Key, 'first_seen', 1, :castId, 'collected')
            """)
        .param("animeId", animeId)
        .param("entityRef", entityRef)
        .param("s3Key", s3Key)
        .param("castId", castId)
        .update();
  }

  /**
   * 회차 기준 나누기 규칙 — {@code from}회차부터 {@code entityId}의 이름이 {@code splitEntityId}로 간다. 쓰는 것은 소화기뿐이다.
   */
  public static void split(
      JdbcClient client, long animeId, String entityId, int from, String splitEntityId) {
    client
        .sql(
            """
            INSERT INTO entity_split (anime_id, entity_id, from_episode, split_entity_id)
            VALUES (:animeId, :entityId, :from, :splitEntityId)
            """)
        .param("animeId", animeId)
        .param("entityId", entityId)
        .param("from", from)
        .param("splitEntityId", splitEntityId)
        .update();
  }

  /** 사람이 정한 초상 공개 회차. */
  public static void revealOverride(JdbcClient client, long animeId, String castId, int from) {
    client
        .sql(
            """
            INSERT INTO portrait_reveal_override (anime_id, cast_id, reveal_from)
            VALUES (:animeId, :castId, :from)
            """)
        .param("animeId", animeId)
        .param("castId", castId)
        .param("from", from)
        .update();
  }

  /** 등장인물 결정 하나를 실제 적재 함수로 — 계약의 형태·상태 검사를 탄다. */
  public static UUID enqueue(
      JdbcClient client,
      String commandType,
      String targetKeyJson,
      String correctionJson,
      String reason,
      String actorName) {
    return client
        .sql(
            """
            SELECT contract.enqueue_review_command(:commandType, CAST(:targetKey AS jsonb),
                   CAST(:correction AS jsonb), :reason, :actor, CAST(NULL AS text))
            """)
        .param("commandType", commandType)
        .param("targetKey", targetKeyJson)
        .param("correction", correctionJson)
        .param("reason", reason)
        .param("actor", actorName)
        .query(UUID.class)
        .single();
  }

  /** 소화 완료 표시 — 파이프라인 소화기만 쓰는 열이라 계약 함수가 없다. */
  public static void markFulfilled(JdbcClient client, UUID commandId) {
    client
        .sql(
            """
            UPDATE review_command SET fulfilled = true, fulfilled_at = now()
             WHERE command_id = :commandId
            """)
        .param("commandId", commandId)
        .update();
  }

  /** 이 슬라이스가 심은 것 전량 — 엔티티·등재·사실·명령은 원천 사실 목록 픽스처가 걷는다. */
  public static void clear(JdbcClient client) {
    client.sql("DELETE FROM entity_split").update();
    client.sql("DELETE FROM portrait_reveal_override").update();
    client.sql("DELETE FROM asset_character_image").update();
    client.sql("DELETE FROM character_cast").update();
    client.sql("DELETE FROM entity_suspicion").update();
    client.sql("DELETE FROM cast_gate_entity").update();
    FactFixtures.clear(client);
  }
}
