package com.yris.admin.character.dto.api.external.request;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import java.util.Map;

/**
 * 등장인물 결정 적재 본문 — 여덟 유형의 필드를 한 모양에 모았다. 유형마다 어느 칸이 필수이고 어느 칸이 실리면 안 되는지는 service가 판정한다.
 *
 * <p><strong>모르는 필드를 버리지 않는다.</strong> 이 서버의 직렬화 설정은 모르는 필드를 조용히 무시하는데, 그러면 잘못 고른 유형에 실린 값이 사라진 채
 * 적재된다. 그래서 어느 칸에도 맞지 않는 필드를 {@link #unknownFields}로 받아 service가 거절하게 넘긴다.
 *
 * <p>검증 애노테이션을 붙이지 않는다 — 프레임워크가 만든 4xx는 {@code detail}에 어느 항목인지가 실리지 않는다. 행위자 이름은 받지 않는다 — 세션에서
 * 꺼낸다.
 *
 * @param commandType 결정 유형 슬러그
 * @param entityId 대상 인물 엔티티 — 묶기·풀기·출연 지정·지정 해제·나누기·나누기 해제
 * @param into 묶을 대상 인물 — 묶기만
 * @param castId AniList 캐릭터 번호 — 출연 지정(번호 또는 {@code none})·초상 2종
 * @param revealFrom 초상이 보이기 시작하는 회차(1 이상) — 초상 공개 회차만
 * @param hidden {@code true}면 초상을 어느 회차에도 붙이지 않는다 — 초상 공개 회차만
 * @param fromEpisode 이 회차(2 이상)부터 그 엔티티 이름을 새 인물로 보낸다 — 나누기만
 * @param reason 사유 — 모든 유형에 필수다
 * @param unknownFields 어느 칸에도 맞지 않는 필드. 없으면 {@code null}일 수 있다
 */
public record CharacterDecisionRequest(
    String commandType,
    String entityId,
    String into,
    String castId,
    Integer revealFrom,
    Boolean hidden,
    Integer fromEpisode,
    String reason,
    @JsonAnySetter Map<String, Object> unknownFields) {}
