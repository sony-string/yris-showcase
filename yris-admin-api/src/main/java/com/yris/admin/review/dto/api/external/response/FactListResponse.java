package com.yris.admin.review.dto.api.external.response;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * 사실 목록 한 쪽 — 대상(블록 × 대표 키)마다 그 활성 사실들.
 *
 * <p>값의 뜻은 조회 결과와 같다. 화면은 커서를 읽지 않고 그대로 되돌려 보낸다.
 *
 * @param subjects 이 쪽의 대상
 * @param entityNames 식별자 → 이름표
 * @param requiredBlockFacts {@code 회차:블록} → 남은 사실 수
 * @param summary 작품 단위 요약
 * @param nextCursor 다음 쪽 커서. 마지막 쪽이면 {@code null}
 */
public record FactListResponse(
    List<Subject> subjects,
    Map<String, EntityName> entityNames,
    Map<String, RequiredBlockCount> requiredBlockFacts,
    Summary summary,
    String nextCursor) {

  /** 대상 하나. */
  public record Subject(
      String block,
      String subjectKey,
      String labelEn,
      String labelKo,
      List<String> foldKeys,
      boolean hasRisk,
      int firstEpisode,
      List<Fact> facts) {}

  /** 활성 사실 하나. */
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

  /** 사실 출처. */
  public record Origin(String kind, Integer version, Instant extractedAt) {}

  /** 위험 상태. */
  public record Risk(
      String state, boolean forwardBleed, boolean hallucination, JsonNode hallucinationClaims) {}

  /** 단위별 지울 수 있는가. */
  public record Removable(boolean item, boolean fact, boolean subject) {}

  /** 사용처 요약. */
  public record Usage(
      long viewCount, Integer firstBoundary, List<String> useKinds, long unknownViewCount) {}

  /** 사실에 붙은 대기 명령. */
  public record PendingCommand(
      String commandId,
      String scope,
      String action,
      String factPath,
      JsonNode correctedFields,
      String actorName,
      Instant createdAt,
      DigestFailure digestFailure) {}

  /** 소화 실패. */
  public record DigestFailure(String kind, Instant failedAt) {}

  /** 이름표. */
  public record EntityName(String en, String ko) {}

  /** 필수 블록 한 회차의 남은 사실 수. */
  public record RequiredBlockCount(long active, long pendingRemoval) {}

  /** 작품 단위 요약. */
  public record Summary(
      long pendingSourceCommandCount, long failedSourceCommandCount, long readOnlyHiddenCount) {}
}
