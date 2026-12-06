package com.yris.admin.overview.dto.interdomain.result;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * 미소화 명령 카드가 그리는 값 전부.
 *
 * <p>활성 잡 여부를 목록과 함께 싣는 것은 <strong>잠기는 버튼이 이 카드에 있기 때문</strong>이다. 명령이 0건이어도 그 판정은 실어야 한다 — 카드는 목록이
 * 비어도 반영 실행 버튼의 상태를 유지해야 한다.
 *
 * @param items 미소화 명령 — 시간 역순이다
 * @param hasActiveJob 그 작품에 큐 대기·실행 중인 잡이 있는가. 참이면 화면이 발주 트리거를 잠그고 사유를 표시한다
 */
public record PendingCommandsResult(List<Item> items, boolean hasActiveJob) {

  public PendingCommandsResult {
    items = items == null ? List.of() : List.copyOf(items);
  }

  /**
   * 미소화 명령 한 줄.
   *
   * @param commandId 명령 식별자 — 취소가 지목하는 값이다
   * @param commandType 명령 유형. 계약이 값을 늘릴 수 있어 문자열로 나른다
   * @param targetLabel 사람이 읽는 대상 이름 — 서버가 조립한다. 빈 문자열이 되지 않는다
   * @param createdAt 적재 시각
   * @param actorName 적재자
   * @param sourceFact 원천 사실 교정이면 그 사실 좌표와 닿는 단위, 아니면 {@code null}
   * @param digestFailure 마지막 소화 실패. 없으면 {@code null}
   */
  public record Item(
      UUID commandId,
      String commandType,
      String targetLabel,
      Instant createdAt,
      String actorName,
      SourceFact sourceFact,
      DigestFailure digestFailure) {}

  /**
   * 원천 사실 교정 명령의 사실 좌표 — 사실 목록이 같은 사실의 대기 명령으로 잇는 재료다.
   *
   * @param blockType 블록 종류
   * @param foldKey 접기 키(저장 키)
   * @param episodeOrdinal 회차. 대상 전체·회차 없는 옛 명령은 {@code null}
   * @param factPath 사실 안 경로. 없으면 {@code null}
   * @param itemDigest 항목 지문. 없으면 {@code null}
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
