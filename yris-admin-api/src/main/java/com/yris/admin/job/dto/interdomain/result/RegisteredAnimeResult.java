package com.yris.admin.job.dto.interdomain.result;

import java.util.List;

/**
 * 등록 작품 한 줄 — 발주 폼이 서는 데 필요한 재료 전부.
 *
 * <p>화면이 작품을 고를 때마다 다른 조회를 부르지 않도록 배지(철회·결손)·잠금(활성 잡)·프리필(진행 총합)·카드 표시(누적 요청)를 한 행에 담는다. 증분 시작 프리필과
 * 상한을 따로 싣지 않는 것은 산식이 «진행 총합 + 1»로 고정돼 있어 중복이기 때문이다.
 *
 * <p>같은 행이 <strong>발주 검증의 재료</strong>이기도 하다 — 화면이 선차단하는 근거와 서버가 거절하는 근거가 같은 사실에서 나온다.
 *
 * @param animeId 작품 식별자
 * @param displayTitle 표시명 — 조립식이 폴백까지 처리하므로 비어 있지 않다
 * @param withdrawn 철회 상태. 철회는 행 삭제가 아니라 표시라 목록에 그대로 실린다
 * @param incompleteReasons 필수 재료 결손 사유. 비어 있으면 결손이 없다는 뜻이다
 * @param hasActiveJob 큐 대기·실행 중인 잡 보유 여부 — 정렬 무리를 가르지 않고 잠금 재료로만 쓴다
 * @param progressedThrough 진행 회차 총합. {@code null}이면 성공 이력이 없다 — 화면도 서버도 기본값을 지어내지 않는다
 * @param requestedRange 누적 요청 구간. {@code null}이면 구간을 말한 요청 이력이 없다
 */
public record RegisteredAnimeResult(
    long animeId,
    String displayTitle,
    boolean withdrawn,
    List<String> incompleteReasons,
    boolean hasActiveJob,
    Integer progressedThrough,
    EpisodeRange requestedRange) {

  public RegisteredAnimeResult {
    incompleteReasons = incompleteReasons == null ? List.of() : List.copyOf(incompleteReasons);
  }

  /** 회차 구간. 시작과 끝이 함께 서거나 함께 빈다. */
  public record EpisodeRange(int start, int end) {}

  /** 정적 부적격 — 철회됐거나 필수 재료가 결손이다. 활성 잡 보유는 여기 들어가지 않는다. */
  public boolean ineligible() {
    return withdrawn || !incompleteReasons.isEmpty();
  }
}
