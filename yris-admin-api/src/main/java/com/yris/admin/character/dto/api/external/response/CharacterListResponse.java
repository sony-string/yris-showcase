package com.yris.admin.character.dto.api.external.response;

import com.fasterxml.jackson.annotation.JsonRawValue;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 등장인물 탭 한 화면 — 필드 뜻의 정본은 {@link
 * com.yris.admin.character.dto.interdomain.result.CharacterListResult}다.
 *
 * <p>좁히기·검색·칩 계수에 쓰는 값을 따로 내리지 않는다 — 전부 이 배열 위의 계산이라 세는 자리도 화면 하나여야 칩 숫자와 행 수가 어긋나지 않는다.
 *
 * @param castAvailable 출연 목록이 한 행이라도 있는가
 * @param observedAt 신호를 기록한 마지막 반영 실행 시각. 기록 전이면 {@code null}이다
 * @param characters 인물 행 — 서버가 정한 순서 그대로이며 화면이 다시 정렬하지 않는다
 * @param cast 출연 목록 행 전량
 */
public record CharacterListResponse(
    boolean castAvailable, Instant observedAt, List<CharacterRow> characters, List<CastRow> cast) {

  /** 인물 행 하나 — 대표 엔티티와 그 무리. 무리 칸을 뺀 나머지는 대표 행의 값이다. */
  public record CharacterRow(
      String rootEntityId,
      boolean confident,
      String nameClass,
      String displayKo,
      int factCount,
      List<Member> members,
      String castDesignation,
      CastMatch castMatch,
      List<String> castCandidates,
      Signals signals,
      Portrait portrait,
      SplitSource splitSource,
      List<Pending> pending) {}

  public record Member(
      String entityId,
      List<Name> names,
      String displayKo,
      String mergeOrigin,
      boolean mergeLocked,
      int factCount,
      Split split) {}

  public record Split(int fromEpisode, String intoEntityId) {}

  public record SplitSource(String entityId, int fromEpisode) {}

  public record Name(String surface, Integer revealEpisode, boolean isRealName, String maskOf) {}

  public record CastMatch(String castId, String kind) {}

  public record Signals(
      boolean castUnmatched,
      boolean castDropped,
      boolean portraitGap,
      List<String> suspicionReasons) {}

  public record Portrait(
      String castId, String url, Integer revealEpisode, boolean overridden, boolean hidden) {}

  /**
   * 반영 대기 결정 하나.
   *
   * @param correction 적재한 교정값 — JSON 값 그대로 싣는다({@code @JsonRawValue}). 키 이름은 계약 표기 그대로이고 해제류는
   *     {@code null}이다
   */
  public record Pending(
      UUID commandId,
      String commandType,
      String targetEntityId,
      String castId,
      @JsonRawValue String correction,
      String reason,
      String actorName,
      Instant createdAt,
      String lastDigestFailure) {}

  public record CastRow(
      String castId,
      String nameFull,
      String nameNative,
      String role,
      List<String> altNames,
      List<String> altSpoilerNames,
      String portraitUrl,
      boolean portraitEnabled,
      boolean identitySuspect,
      Integer revealFrom,
      boolean hidden,
      List<Pending> pending) {}
}
