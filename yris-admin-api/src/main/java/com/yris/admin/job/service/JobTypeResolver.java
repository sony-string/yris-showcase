package com.yris.admin.job.service;

/**
 * 잡 유형 판별 — <strong>(요청 구간, 진행 상태)의 순수 함수</strong>다.
 *
 * <p>요청 본문에 유형이 없다. 화면의 유형 택일은 입력 모드일 뿐이고, 계약에 실리는 유형은 서버가 정한다 — 화면이 보낸 유형을 그대로 믿으면 «1화부터 다시 만들기»와
 * «이어붙이기»가 화면 버그 하나로 뒤바뀐다.
 *
 * <p>결과 문자열을 닫힌 enum으로 두지 않는다(계약 열거값은 문자열로 다룬다).
 */
final class JobTypeResolver {

  /** 1화부터 다시 만드는 잡. 진행 이력이 있어도 시작이 1이면 재온보딩이라 이쪽이다. */
  static final String ONBOARDING = "onboarding";

  /** 이어붙이거나 검수 명령을 소화하는 잡. */
  static final String INCREMENTAL = "incremental";

  /**
   * 열린 원천 사실 명령만 소화하는 잡 — 사실을 고치고 그 사실이 닿는 뷰를 «다시 만들어질 예정»으로 남긴다.
   *
   * <p>판별식의 결과가 아니다. 화면이 명시할 때만 이 유형이고, 구간·명령 범위를 받지 않는다(소화 대상은 그 작품의 열린 원천 사실 명령 전부다).
   */
  static final String FACT_APPLY = "fact_apply";

  private JobTypeResolver() {}

  /**
   * 유형을 판별한다.
   *
   * <p>구간을 생략한 요청은 진행 상태가 갈림길이다 — 성공 이력이 없으면 만들 것이 처음부터라 온보딩이고, 있으면 파이프라인이 시작점을 산출하는 증분이다. 구간을 지정한
   * 요청은 시작이 1인지만 본다.
   *
   * <p>«시작 > 1인데 성공 이력이 없는» 조합은 여기 오지 않는다 — 상한 검증(상한 1)이 먼저 거절한다.
   *
   * @param requestedStart 요청 시작 회차. {@code null}이면 구간 생략
   * @param progressedThrough 진행 회차 총합. {@code null}이면 성공 이력 없음
   */
  static String resolve(Integer requestedStart, Integer progressedThrough) {
    if (requestedStart == null) {
      return progressedThrough == null ? ONBOARDING : INCREMENTAL;
    }
    return requestedStart == 1 ? ONBOARDING : INCREMENTAL;
  }
}
