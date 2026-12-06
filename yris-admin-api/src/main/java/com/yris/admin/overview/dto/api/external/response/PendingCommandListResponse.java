package com.yris.admin.overview.dto.api.external.response;

import java.time.Instant;
import java.util.List;

/**
 * 미소화 명령 카드 — 목록과 발주 잠금 판정.
 *
 * <p>목록이 비어도 잠금 판정은 실린다. 카드는 명령이 0건이어도 반영 실행 버튼을 그리고, 그 버튼의 상태는 명령 수가 아니라 활성 잡 존재가 정한다.
 *
 * @param items 미소화 명령 — 시간 역순이다
 * @param hasActiveJob 참이면 화면이 발주 트리거를 잠그고 사유를 표시한다
 */
public record PendingCommandListResponse(List<PendingCommand> items, boolean hasActiveJob) {

  /**
   * 미소화 명령 한 줄.
   *
   * <p>명령 유형을 닫힌 타입이 아니라 문자열로 나른다. 어휘의 소유자는 파이프라인이고, 값이 하나 늘어나는 순간 어드민이 정상 데이터를 읽다가 터지는 쪽으로 실패한다 —
   * 표시 매핑은 화면이 하고 미지값은 슬러그 그대로 그린다.
   *
   * @param commandId 명령 식별자 — 취소가 지목하는 값이다
   * @param commandType 명령 유형 슬러그
   * @param targetLabel 사람이 읽는 대상 이름 — 서버가 조립하므로 화면은 이름 사전을 따로 읽지 않는다
   * @param createdAt 적재 시각
   * @param actorName 적재자 — 화면이 세션 계정과 견줘 «내 명령»을 가른다
   * @param sourceFact 원천 사실 교정이면 그 사실 좌표와 닿는 단위, 아니면 {@code null}
   * @param digestFailure 마지막 소화 실패 — 파이프라인이 다시 시도하지만 사람이 취소해야 풀리는 경우가 많다. 없으면 {@code null}
   */
  public record PendingCommand(
      String commandId,
      String commandType,
      String targetLabel,
      Instant createdAt,
      String actorName,
      SourceFact sourceFact,
      DigestFailure digestFailure) {}

  /**
   * 원천 사실 교정 명령의 사실 좌표.
   *
   * @param blockType 블록 종류
   * @param foldKey 접기 키(저장 키)
   * @param episodeOrdinal 회차 — 대상 전체·회차 없는 옛 명령은 {@code null}
   * @param factPath 사실 안 경로 — 없으면 {@code null}
   * @param itemDigest 항목 지문 — 없으면 {@code null}
   * @param action {@code correct}·{@code remove}
   * @param scope {@code subject}·{@code fact}·{@code item}
   */
  public record SourceFact(
      String blockType,
      String foldKey,
      Integer episodeOrdinal,
      String factPath,
      String itemDigest,
      String action,
      String scope) {}

  /**
   * 소화 실패 한 건.
   *
   * @param kind 실패 종류
   * @param failedAt 실패 시각
   */
  public record DigestFailure(String kind, Instant failedAt) {}
}
