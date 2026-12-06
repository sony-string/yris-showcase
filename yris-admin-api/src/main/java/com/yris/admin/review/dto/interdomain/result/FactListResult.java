package com.yris.admin.review.dto.interdomain.result;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * 사실 목록 한 쪽 — 대상(블록 × 대표 키)마다 그 활성 사실들.
 *
 * @param subjects 이 쪽의 대상 — 위험 있는 대상 먼저, 그다음 첫 회차·블록 순서·대표 키
 * @param entityNames 대표 키·저장 키·본문 참조 값의 이름표(식별자 → 영어·한국어)
 * @param requiredBlockFacts 필수 블록의 쪽 회차별 남은 사실 수 — 키는 {@code 회차:블록}
 * @param summary 작품 단위 대기·소화 실패 명령 수와 목록에서 뺀 읽기 전용 사실 수
 * @param nextCursor 다음 쪽 커서. 마지막 쪽이면 {@code null}
 */
public record FactListResult(
    List<Subject> subjects,
    Map<String, EntityName> entityNames,
    Map<String, RequiredBlockCount> requiredBlockFacts,
    Summary summary,
    String nextCursor) {

  public FactListResult {
    subjects = subjects == null ? List.of() : List.copyOf(subjects);
    entityNames = entityNames == null ? Map.of() : Map.copyOf(entityNames);
    requiredBlockFacts = requiredBlockFacts == null ? Map.of() : Map.copyOf(requiredBlockFacts);
  }

  /**
   * 대상 하나.
   *
   * @param block 블록 종류
   * @param subjectKey 대표 키
   * @param labelEn 대상 이름표(파이프라인이 싣는 표지)
   * @param labelKo 한국어 이름표 — 엔티티 대상에서 등재 표기를 확보했을 때만, 아니면 {@code null}
   * @param foldKeys 이 대상으로 묶인 저장 키
   * @param hasRisk 미래 누출·환각·채점 미완인 사실이 하나라도 있는가
   * @param firstEpisode 대상의 첫 회차
   * @param facts 회차·저장 키·순번 순 사실
   */
  public record Subject(
      String block,
      String subjectKey,
      String labelEn,
      String labelKo,
      List<String> foldKeys,
      boolean hasRisk,
      int firstEpisode,
      List<Fact> facts) {}

  /**
   * 활성 사실 하나.
   *
   * @param episode 회차
   * @param foldKey 저장 키
   * @param ordinal 같은 키 안 순번(1부터)
   * @param sameKeyCount 같은 회차·블록에 같은 키인 사실 수
   * @param kind 사실 종류
   * @param lane 레인
   * @param fillerArcId 필러 구간. 캐논이면 {@code null}
   * @param payload 사실 본문
   * @param itemDigests 항목 경로 → 지금 원소의 전체 지문
   * @param origin 사실 출처
   * @param risk 위험 상태
   * @param editable 고칠 수 있는가
   * @param removable 단위별 지울 수 있는가
   * @param nonRemovableItemPaths 하한 때문에 항목 단위로 지울 수 없는 원소 경로
   * @param usage 사용처 요약
   * @param pendingCommands 이 사실에 붙은 대기 원천 사실 명령
   */
  public record Fact(
      int episode,
      String foldKey,
      int ordinal,
      int sameKeyCount,
      String kind,
      String lane,
      String fillerArcId,
      JsonNode payload,
      Map<String, String> itemDigests,
      Origin origin,
      Risk risk,
      boolean editable,
      Removable removable,
      List<String> nonRemovableItemPaths,
      Usage usage,
      List<PendingCommand> pendingCommands) {}

  /**
   * 사실 출처 — 그 값이 처음 지금 모양이 된 판.
   *
   * @param kind 그 판의 묶음 출처
   * @param version 그 판 번호
   * @param extractedAt 같은 체인의 최근 추출 시각. 추출 판이 없으면 {@code null}
   */
  public record Origin(String kind, Integer version, Instant extractedAt) {}

  /**
   * 위험 상태.
   *
   * @param state 채점됨·채점 미완·채점 전·알 수 없음
   * @param forwardBleed 미래 누출
   * @param hallucination 환각
   * @param hallucinationClaims 환각으로 지목된 서술
   */
  public record Risk(
      String state, boolean forwardBleed, boolean hallucination, JsonNode hallucinationClaims) {}

  /**
   * 단위별 지울 수 있는가.
   *
   * @param item 항목 단위
   * @param fact 회차 사실 단위
   * @param subject 대상 전체
   */
  public record Removable(boolean item, boolean fact, boolean subject) {}

  /**
   * 사용처 요약.
   *
   * @param viewCount 쓰인 뷰 수(경계·언어 쌍)
   * @param firstBoundary 처음 쓰인 경계. 쓰인 뷰가 없으면 {@code null}
   * @param useKinds 쓰임 종류
   * @param unknownViewCount 출처를 알 수 없는 같은 블록·경계 ≥ 회차 뷰 수
   */
  public record Usage(
      long viewCount, Integer firstBoundary, List<String> useKinds, long unknownViewCount) {}

  /**
   * 사실에 붙은 대기 명령.
   *
   * @param commandId 명령 식별자
   * @param scope 범위(대상 전체·회차 사실·항목)
   * @param action 고치기·지우기
   * @param factPath 사실 안 경로. 없으면 {@code null}
   * @param correctedFields 고칠 값. 지우기면 {@code null}
   * @param actorName 적재자
   * @param createdAt 적재 시각
   * @param digestFailure 마지막 소화 실패. 없으면 {@code null}
   */
  public record PendingCommand(
      UUID commandId,
      String scope,
      String action,
      String factPath,
      JsonNode correctedFields,
      String actorName,
      Instant createdAt,
      DigestFailure digestFailure) {}

  /**
   * 소화 실패.
   *
   * @param kind 실패 종류
   * @param failedAt 실패 시각
   */
  public record DigestFailure(String kind, Instant failedAt) {}

  /**
   * 이름표.
   *
   * @param en 영어 표기
   * @param ko 한국어 표기. 확보하지 못했으면 {@code null}
   */
  public record EntityName(String en, String ko) {}

  /**
   * 필수 블록 한 회차의 남은 사실 수.
   *
   * @param active 활성 사실 수
   * @param pendingRemoval 그중 회차 사실 삭제·대상 전체 삭제가 걸린 수
   */
  public record RequiredBlockCount(long active, long pendingRemoval) {}

  /**
   * 작품 단위 요약.
   *
   * @param pendingSourceCommandCount 열린 원천 사실 명령 수
   * @param failedSourceCommandCount 그중 마지막 소화가 실패한 수
   * @param readOnlyHiddenCount 목록에서 뺀 읽기 전용 사실 수
   */
  public record Summary(
      long pendingSourceCommandCount, long failedSourceCommandCount, long readOnlyHiddenCount) {}
}
