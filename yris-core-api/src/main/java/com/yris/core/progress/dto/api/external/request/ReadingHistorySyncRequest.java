package com.yris.core.progress.dto.api.external.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.util.Map;

/**
 * {@code POST /v1/users/me/reading-history/sync} 요청 본문 — 로컬 스토리지 JSON 그대로 (FR-11 · §6 D-6).
 *
 * <p><b>FE가 들고 있던 값을 변환 없이 그대로 싣는다</b>: 로컬 스토리지 계약(ARCH §5)과 같은 모양이라 FE에 변환 계층이 없고, 그래서 키는 작품 id
 * <b>문자열</b>이고 {@code updatedAt}은 <b>epoch ms</b>다(JSON 객체 키는 문자열일 수밖에 없고, 로컬은 시각을 그렇게 들고 있다). 서버가
 * 경계에서 각각 {@code Long}·{@code Instant}로 바꾼다.
 *
 * <p>{@code v}는 스키마 버전이다 — 구버전 로컬 데이터는 FE가 폐기하므로(§6 D-6) 서버는 지원 버전만 받고 나머지는 400으로 끊는다.
 */
public record ReadingHistorySyncRequest(
    @NotNull Integer v,
    @NotNull Map<String, @NotNull @Valid AxisEntryRequest> progress,
    @NotNull Map<String, @NotNull @Valid AxisEntryRequest> recentView) {

  /** 서버가 받는 로컬 스키마 버전 — 이 값 외에는 거부한다. */
  public static final int SUPPORTED_VERSION = 1;

  /** 한 축의 한 작품 항목 — 로컬이 마지막으로 들고 있던 값. */
  public record AxisEntryRequest(
      @NotNull @Positive Integer season,
      @NotNull @Positive Integer episode,
      @NotNull @Positive Long updatedAt) {}
}
