package com.yris.admin.review.dto.api.external.request;

import java.util.Map;

/**
 * 검수 명령 적재 요청 본문 — 블록 재생성·값 교정·재번역 3종.
 *
 * <p>교정값을 열린 객체로 받는다. 카드 구조를 서버가 알기 시작하면 블록 계약이 바뀔 때마다 서버를 다시 짜야 하므로, 서버는 키 표기만 계약 표기로 접고 값은 대조하지
 * 않는다 — 최종 판정은 계약 함수와 소화 시점의 파이프라인 몫이다.
 *
 * @param commandType 명령 유형 — 검증 전 원문이다
 * @param targetKey 대상 뷰
 * @param reason 적재 사유 — 필수다. 감사 기록에만 남고 프롬프트에는 실리지 않는다
 * @param instruction 수리 지침(선택) — 재생성·재번역만 싣는다. 그 재생성 1회의 프롬프트 지정 슬롯에 실리는 유일한 자유 서식 값이다
 * @param correction 값 교정 전용 — 방식({@code mode}: {@code view} 생략 가능·{@code source}·{@code remove})과
 *     게시본 안 카드 경로, 고칠 필드 매핑(카드 삭제는 없음). 근원 두 방식은 번역 뷰에서도 받고(원천 사실 새 값은 영어만) 접기 키는 서버가 카드 대응에서 채운다
 */
public record CommandEnqueueRequest(
    String commandType,
    TargetKey targetKey,
    String reason,
    String instruction,
    Map<String, Object> correction) {

  /**
   * 대상 뷰 지목 — 콜론 4튜플 문자열 하나.
   *
   * @param viewKey 대상 뷰의 콜론 4튜플. 검증 전 원문이다
   */
  public record TargetKey(String viewKey) {}
}
