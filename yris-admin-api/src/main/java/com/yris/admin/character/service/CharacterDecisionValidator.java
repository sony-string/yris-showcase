package com.yris.admin.character.service;

import static com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql.CAST_DESIGNATE;
import static com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql.CAST_DESIGNATE_CLEAR;
import static com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql.CHARACTER_DECISION_TYPES;
import static com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql.ENTITY_MERGE;
import static com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql.ENTITY_SPLIT;
import static com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql.ENTITY_SPLIT_CLEAR;
import static com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql.ENTITY_UNMERGE;
import static com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql.PORTRAIT_REVEAL;
import static com.yris.admin.crossdb.guidegen.repository.ContractFunctionSql.PORTRAIT_REVEAL_CLEAR;

import com.yris.admin.character.dto.interdomain.command.EnqueueCharacterDecisionCommand;
import com.yris.admin.character.exception.CharacterException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 결정 적재 본문의 검사 — 위반은 전부 {@code invalid-request}이고 계약을 부르지 않는다.
 *
 * <p>여기서 보는 것은 <strong>계약을 부르기 전에 갈라야 하는 것</strong>뿐이다 — 사유 공백, 다른 작품의 엔티티, 유형별 필수 값, 유형에 없는 필드. 값의
 * 형태(번호 모양·회차 하한·「안 보임」은 참뿐)와 대상 상태는 계약이 판정하고, 그 거절 머리말을 게이트웨이가 응답 갈래로 옮긴다. 같은 규칙을 여기 옮겨 적으면 두 벌이
 * 조용히 갈린다.
 *
 * <p>검사를 통과한 본문은 계약 인자({@link CharacterDecision})로 바꿔 돌려준다. 대상 키·교정값의 키 이름은 계약 표기 그대로다.
 */
final class CharacterDecisionValidator {

  private static final String ENTITY_ID = "entityId";
  private static final String INTO = "into";
  private static final String CAST_ID = "castId";
  private static final String REVEAL_FROM = "revealFrom";
  private static final String HIDDEN = "hidden";
  private static final String FROM_EPISODE = "fromEpisode";

  /** 유형마다 실을 수 있는 필드 — 사유를 뺀 나머지. 이 밖의 필드가 실리면 조용히 버리지 않고 거절한다. */
  private static final Map<String, Set<String>> FIELDS =
      Map.of(
          ENTITY_MERGE, Set.of(ENTITY_ID, INTO),
          ENTITY_UNMERGE, Set.of(ENTITY_ID),
          CAST_DESIGNATE, Set.of(ENTITY_ID, CAST_ID),
          CAST_DESIGNATE_CLEAR, Set.of(ENTITY_ID),
          ENTITY_SPLIT, Set.of(ENTITY_ID, FROM_EPISODE),
          ENTITY_SPLIT_CLEAR, Set.of(ENTITY_ID),
          PORTRAIT_REVEAL, Set.of(CAST_ID, REVEAL_FROM, HIDDEN),
          PORTRAIT_REVEAL_CLEAR, Set.of(CAST_ID));

  private CharacterDecisionValidator() {}

  /**
   * 본문 → 계약 인자.
   *
   * @throws CharacterException 위반이면 {@code invalid-request} — 어느 항목인지 {@code detail}이 말한다
   */
  static CharacterDecision validate(EnqueueCharacterDecisionCommand command) {
    String type = command.commandType();
    Set<String> allowed = type == null ? null : FIELDS.get(type);
    if (allowed == null) {
      throw CharacterException.invalidRequest(
          "commandType must be one of %s: %s".formatted(CHARACTER_DECISION_TYPES, type));
    }
    Set<String> stray = new TreeSet<>(command.unknownFields());
    presentFields(command).stream().filter(field -> !allowed.contains(field)).forEach(stray::add);
    if (!stray.isEmpty()) {
      throw CharacterException.invalidRequest("%s does not take %s".formatted(type, stray));
    }
    String reason = reason(command.reason());
    long animeId = command.animeId();

    return switch (type) {
      case ENTITY_MERGE ->
          entityDecision(
              type,
              entityId(command.entityId(), ENTITY_ID, type, animeId),
              Map.of("into", entityId(command.into(), INTO, type, animeId)),
              reason);
      case ENTITY_UNMERGE, CAST_DESIGNATE_CLEAR, ENTITY_SPLIT_CLEAR ->
          entityDecision(
              type, entityId(command.entityId(), ENTITY_ID, type, animeId), null, reason);
      case ENTITY_SPLIT ->
          entityDecision(
              type,
              entityId(command.entityId(), ENTITY_ID, type, animeId),
              Map.of("from_episode", fromEpisode(command)),
              reason);
      case CAST_DESIGNATE ->
          entityDecision(
              type,
              entityId(command.entityId(), ENTITY_ID, type, animeId),
              Map.of("cast_id", required(command.castId(), CAST_ID, type)),
              reason);
      case PORTRAIT_REVEAL ->
          portraitDecision(
              type,
              animeId,
              required(command.castId(), CAST_ID, type),
              revealValue(command),
              reason);
      case PORTRAIT_REVEAL_CLEAR ->
          portraitDecision(type, animeId, required(command.castId(), CAST_ID, type), null, reason);
      default -> throw new IllegalStateException("field table and switch disagree: " + type);
    };
  }

  /**
   * 사유 — 앞뒤 공백을 걷은 값. 결정·해제·취소 모두 필수다.
   *
   * @throws CharacterException 비었거나 공백뿐이면 {@code invalid-request}
   */
  static String reason(String raw) {
    if (raw == null || raw.isBlank()) {
      throw CharacterException.invalidRequest("reason must not be blank");
    }
    return raw.strip();
  }

  /** 본문에 값이 실린 필드 이름 — {@code null}은 실리지 않은 것으로 본다. */
  private static Set<String> presentFields(EnqueueCharacterDecisionCommand command) {
    Set<String> present = new TreeSet<>();
    if (command.entityId() != null) {
      present.add(ENTITY_ID);
    }
    if (command.into() != null) {
      present.add(INTO);
    }
    if (command.castId() != null) {
      present.add(CAST_ID);
    }
    if (command.revealFrom() != null) {
      present.add(REVEAL_FROM);
    }
    if (command.hidden() != null) {
      present.add(HIDDEN);
    }
    if (command.fromEpisode() != null) {
      present.add(FROM_EPISODE);
    }
    return present;
  }

  /**
   * 인물 엔티티 칸 — 경로의 작품 인물이어야 한다({@code <작품>:character:} 머리).
   *
   * <p>다른 작품의 엔티티는 계약도 거절하지만 그때는 «지금 상태로는 할 수 없다»로 온다. 요청 자체가 틀린 것이라 여기서 400으로 가른다.
   */
  private static String entityId(String value, String field, String type, long animeId) {
    String entityId = required(value, field, type);
    String prefix = animeId + ":character:";
    if (!entityId.startsWith(prefix)) {
      throw CharacterException.invalidRequest(
          "%s must be a character of anime %d (%s…): %s".formatted(field, animeId, prefix, value));
    }
    return entityId;
  }

  private static String required(String value, String field, String type) {
    if (value == null || value.isBlank()) {
      throw CharacterException.invalidRequest("%s is required for %s".formatted(field, type));
    }
    return value;
  }

  /** 나누기 기준 회차 — 값이 있어야 한다. 2화 하한은 계약이 형태 위반으로 거절한다. */
  private static int fromEpisode(EnqueueCharacterDecisionCommand command) {
    if (command.fromEpisode() == null) {
      throw CharacterException.invalidRequest(
          "%s is required for %s".formatted(FROM_EPISODE, ENTITY_SPLIT));
    }
    return command.fromEpisode();
  }

  /**
   * 초상 공개 회차의 교정값 — 회차와 「안 보임」 중 하나가 있어야 한다.
   *
   * <p>실린 칸은 전부 그대로 넘긴다. 둘이 함께 오거나 「안 보임」이 거짓이거나 회차가 1보다 작으면 계약이 형태 위반으로 거절한다.
   */
  private static Map<String, Object> revealValue(EnqueueCharacterDecisionCommand command) {
    if (command.revealFrom() == null && !Boolean.TRUE.equals(command.hidden())) {
      throw CharacterException.invalidRequest(
          "%s requires revealFrom (1 or more) or hidden: true".formatted(PORTRAIT_REVEAL));
    }
    Map<String, Object> correction = new LinkedHashMap<>();
    if (command.revealFrom() != null) {
      correction.put("reveal_from", command.revealFrom());
    }
    if (command.hidden() != null) {
      correction.put("hidden", command.hidden());
    }
    return correction;
  }

  private static CharacterDecision entityDecision(
      String type, String entityId, Map<String, Object> correction, String reason) {
    return new CharacterDecision(type, Map.of("entity_id", entityId), correction, reason);
  }

  private static CharacterDecision portraitDecision(
      String type, long animeId, String castId, Map<String, Object> correction, String reason) {
    return new CharacterDecision(
        type, Map.of("anime_id", animeId, "cast_id", castId), correction, reason);
  }

  /**
   * 계약 함수 인자 — 키 이름이 계약 표기 그대로인 대상 키와 교정값.
   *
   * @param correction 해제류는 {@code null}이다 — 계약이 해제에 교정값을 금지한다
   * @param reason 앞뒤 공백을 걷은 사유
   */
  record CharacterDecision(
      String commandType,
      Map<String, Object> targetKey,
      Map<String, Object> correction,
      String reason) {}
}
