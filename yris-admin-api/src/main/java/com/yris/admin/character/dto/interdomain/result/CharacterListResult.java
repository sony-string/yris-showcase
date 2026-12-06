package com.yris.admin.character.dto.interdomain.result;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 등장인물 탭 한 화면 — 인물 행 전량과 출연 목록 전량.
 *
 * <p>좁히기·검색·신호 칩 계수를 서버가 하지 않는다. 전부 이미 받은 배열 위의 계산이라, 한 번 받으면 필터 전환이 네트워크 없이 끝난다.
 *
 * @param castAvailable 출연 목록이 한 행이라도 있는가 — 출연 지정을 열 수 있는 조건이다
 * @param observedAt 신호를 기록한 마지막 반영 실행 시각. 기록 전인 작품은 {@code null}이다
 * @param characters 인물 행 — 무리 사실 수 내림차순, 같으면 대표 엔티티 식별자 오름차순
 * @param cast 출연 목록 행 전량
 */
public record CharacterListResult(
    boolean castAvailable, Instant observedAt, List<Row> characters, List<Cast> cast) {

  public CharacterListResult {
    characters = List.copyOf(characters);
    cast = List.copyOf(cast);
  }

  /**
   * 인물 행 하나 — 대표 엔티티와 그 무리.
   *
   * <p>무리 칸(구성원·사실 수 합)을 뺀 나머지는 <strong>대표 행의 값</strong>이다 — 생성기가 짝·후보·신호·초상을 대표에만 기록한다.
   *
   * @param rootEntityId 대표 엔티티
   * @param confident 대표가 이름이 확실한 인물인가
   * @param nameClass 대표의 이름 분류 — 닫힌 열거가 아니다
   * @param displayKo 대표의 한국어 표기
   * @param factCount 무리 전체의 사실 수 합
   * @param members 대표를 맨 앞에, 나머지는 엔티티 식별자 오름차순
   * @param castDesignation 사람이 정한 출연 목록 짝(번호 또는 {@code none})
   * @param castMatch 마지막 반영 실행의 출연 짝. 없으면 {@code null}이다
   * @param castCandidates 짝이 없을 때 이름이 걸린 출연 목록 행 번호
   * @param signals 정체 신호
   * @param portrait 이 인물에 붙는 초상. 없으면 {@code null}이다
   * @param splitSource 이 인물이 회차 기준 나누기로 생긴 새 인물이면 그 출처 — 무리에서 대표부터 찾는다. 아니면 {@code null}이다
   * @param pending 이 인물 행에 붙는 반영 대기 결정 — 최근 적재순
   */
  public record Row(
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

  /**
   * 무리의 구성원 — 엔티티 하나.
   *
   * @param names 이름 행 전부 — 공개 회차 이른 순. 검수자는 미래 이름까지 보고 판단한다
   * @param mergeOrigin 이 엔티티를 묶은 쪽. 묶이지 않았으면 {@code null}이다
   * @param mergeLocked 정합이 이 묶음을 다시 바꾸지 못하게 잠겼는가
   * @param factCount 저장 키가 이 엔티티인 사실 수
   * @param split 이 엔티티에 걸린 회차 기준 나누기 규칙. 없으면 {@code null}이다
   */
  public record Member(
      String entityId,
      List<Name> names,
      String displayKo,
      String mergeOrigin,
      boolean mergeLocked,
      int factCount,
      Split split) {}

  /**
   * 회차 기준 나누기 규칙 — 기준 회차부터 이 엔티티 이름으로 들어오는 사실이 새 인물로 간다.
   *
   * @param fromEpisode 기준 회차(2 이상)
   * @param intoEntityId 새 인물 엔티티({@code <원래 엔티티>~<기준 회차>})
   */
  public record Split(int fromEpisode, String intoEntityId) {}

  /**
   * 나누기로 생긴 새 인물의 출처.
   *
   * @param entityId 나뉜 원래 엔티티
   * @param fromEpisode 그 규칙의 기준 회차
   */
  public record SplitSource(String entityId, int fromEpisode) {}

  /**
   * 이름 행 하나.
   *
   * @param revealEpisode 이 이름을 보여도 되는 첫 회차
   * @param isRealName 본명인가
   * @param maskOf 이 본명이 가리는 가면 엔티티. 없으면 {@code null}이다
   */
  public record Name(String surface, Integer revealEpisode, boolean isRealName, String maskOf) {}

  /**
   * 출연 짝.
   *
   * @param castId AniList 캐릭터 번호
   * @param kind 짝의 근거 — {@code real}·{@code alias}·{@code admin}. 닫힌 열거가 아니다
   */
  public record CastMatch(String castId, String kind) {}

  /**
   * 정체 신호 네 가지.
   *
   * @param castUnmatched 출연 대조 실패
   * @param castDropped 출연 게이트 탈락
   * @param portraitGap 초상 못 붙임
   * @param suspicionReasons 정합 의심 사유 — 비어 있으면 의심이 없다
   */
  public record Signals(
      boolean castUnmatched,
      boolean castDropped,
      boolean portraitGap,
      List<String> suspicionReasons) {}

  /**
   * 인물에 붙는 초상.
   *
   * @param castId 그 초상의 AniList 캐릭터 번호
   * @param url 초상 절대 주소. 저장 키가 없거나 에셋 도메인이 설정되지 않았으면 {@code null}이다
   * @param revealEpisode 초상이 붙기 시작하는 회차 — 사람 값이 있으면 그 값, 없으면 마지막 반영 실행이 계산한 값. 「안 보임」이거나 정할 수 없었으면
   *     {@code null}이다
   * @param overridden 사람이 정한 값(공개 회차 또는 「안 보임」)이 있는가
   * @param hidden 사람이 「안 보임」으로 정했는가
   */
  public record Portrait(
      String castId, String url, Integer revealEpisode, boolean overridden, boolean hidden) {}

  /**
   * 반영 대기 결정 하나 — 소화도 취소도 안 된 등장인물 결정 명령.
   *
   * @param targetEntityId 대상 인물 엔티티 — 엔티티 대상 6종. 초상 결정이면 {@code null}이다
   * @param castId 대상 AniList 캐릭터 번호 — 초상 2종. 엔티티 결정이면 {@code null}이다
   * @param correction 적재한 교정값의 JSON 원문. 해제류는 {@code null}이다
   * @param lastDigestFailure 마지막 소화 실패 종류. 실패한 적 없으면 {@code null}이다
   */
  public record Pending(
      UUID commandId,
      String commandType,
      String targetEntityId,
      String castId,
      String correction,
      String reason,
      String actorName,
      Instant createdAt,
      String lastDigestFailure) {}

  /**
   * 출연 목록 행 하나.
   *
   * @param castId AniList 캐릭터 번호 — 번호가 결측인 행은 숫자가 아닌 자리 값이라 지정 대상이 될 수 없다
   * @param role 소스의 비중 분류 — 닫힌 열거가 아니다
   * @param portraitUrl 초상 절대 주소. 초상이 없으면 {@code null}이다
   * @param portraitEnabled 초상을 실제로 받아 둔 상태인가
   * @param identitySuspect 초상이 정체를 드러낼 수 있다고 의심되는가
   * @param revealFrom 사람이 정한 초상 공개 회차
   * @param hidden 사람이 「안 보임」으로 정했는가
   * @param pending 이 번호를 대상으로 한 반영 대기 초상 결정 — 최근 적재순
   */
  public record Cast(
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
