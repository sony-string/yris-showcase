package com.yris.admin.character.dto.interdomain.command;

import java.util.Set;

/**
 * 등장인물 결정 하나의 적재 — 본문을 가공 없이 나른다.
 *
 * <p>유형마다 어느 칸이 필수이고 어느 칸이 실리면 안 되는지는 service가 판정한다. 그래서 칸이 비었는지(값이 {@code null}인지)가 곧 «실리지 않았다»이고,
 * 어느 유형의 표에도 없는 필드 이름은 따로 나른다 — 잘못 고른 유형에 실린 값을 조용히 버리지 않으려는 것이다.
 *
 * @param animeId 경로의 작품 — 엔티티가 이 작품 것인지 가리고, 초상 결정의 대상 키에 실린다
 * @param commandType 결정 유형 슬러그
 * @param entityId 대상 인물 엔티티 — 엔티티 대상 6종
 * @param into 묶을 대상 인물 — 묶기만
 * @param castId AniList 캐릭터 번호 — 출연 지정(번호 또는 {@code none})과 초상 2종
 * @param revealFrom 초상이 보이기 시작하는 회차 — 초상 공개 회차만
 * @param hidden 초상을 어느 회차에도 붙이지 않는다 — 초상 공개 회차만
 * @param fromEpisode 이 회차부터 그 엔티티 이름을 새 인물로 보낸다 — 회차 기준 나누기만
 * @param reason 사유 — 모든 유형에 필수다
 * @param unknownFields 본문에 실린 필드 중 어느 유형의 표에도 없는 이름. 없으면 빈 집합이다
 * @param actorName 세션의 어드민 이름 — 계약의 감사 열에 실린다
 */
public record EnqueueCharacterDecisionCommand(
    long animeId,
    String commandType,
    String entityId,
    String into,
    String castId,
    Integer revealFrom,
    Boolean hidden,
    Integer fromEpisode,
    String reason,
    Set<String> unknownFields,
    String actorName) {

  public EnqueueCharacterDecisionCommand {
    unknownFields = unknownFields == null ? Set.of() : Set.copyOf(unknownFields);
  }
}
