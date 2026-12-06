/**
 * Google 태그 관리자(GTM) 적재 — 배포 빌드에서 앱이 뜨기 전에 한 번 부른다.
 *
 * 순서가 계약이다: 동의 기본값을 데이터 영역에 먼저 넣고 나서 GTM 스크립트를 붙인다. 뒤집히면
 * GTM이 기본값 없이 첫 태그를 쏴 유럽 방문자에게도 분석 쿠키가 심긴다.
 */

/**
 * 동의 기본값이 「거부」인 지역 — 유럽 경제 지역(EU 27개국 + 아이슬란드·리히텐슈타인·노르웨이),
 * 영국, 스위스. 이 지역 방문자는 분석 쿠키 없이 익명 신호만 보내고, 그 밖은 첫 진입부터 수집한다.
 * 국내법상 통계 목적 분석 쿠키는 사전 동의 대상이 아니어서 배너를 두지 않는다.
 */
const EU_MEMBER_STATES =
  'AT BE BG HR CY CZ DK EE FI FR DE GR HU IE IT LV LT LU MT NL PL PT RO SK SI ES SE'.split(
    ' ',
  )

export const CONSENT_DENIED_REGIONS: readonly string[] = [
  ...EU_MEMBER_STATES,
  'IS',
  'LI',
  'NO',
  'GB',
  'CH',
]

declare global {
  interface Window {
    dataLayer?: unknown[]
  }
}

/** 데이터 영역 — GTM보다 먼저 쓰는 쪽이 만든다. */
export function dataLayer(): unknown[] {
  window.dataLayer ??= []
  return window.dataLayer
}

/**
 * gtag 명령 한 줄. Google 태그는 데이터 영역에서 `arguments` 객체만 명령으로 읽는다 — 배열이나
 * 일반 객체로 넣으면 조용히 무시되므로 나머지 매개변수로 바꾸지 않는다.
 */
/* eslint-disable prefer-rest-params, @typescript-eslint/no-unused-vars -- 매개변수는 타입 표기용이고 값은 `arguments`로 넣는다 */
function gtag(..._args: unknown[]): void {
  dataLayer().push(arguments)
}
/* eslint-enable prefer-rest-params, @typescript-eslint/no-unused-vars */

export function loadGtm(containerId: string): void {
  // 광고용 저장은 모든 지역에서 거부다 — 광고 태그를 싣지 않고, 처리방침에 맞춤형 광고 항목이 없다.
  const adsDenied = {
    ad_storage: 'denied',
    ad_user_data: 'denied',
    ad_personalization: 'denied',
  }
  // 지역을 지정한 기본값이 지역 없는 기본값보다 우선한다(선언 순서와 무관).
  gtag('consent', 'default', {
    ...adsDenied,
    analytics_storage: 'denied',
    region: [...CONSENT_DENIED_REGIONS],
  })
  gtag('consent', 'default', { ...adsDenied, analytics_storage: 'granted' })

  dataLayer().push({ 'gtm.start': Date.now(), event: 'gtm.js' })
  const script = document.createElement('script')
  script.async = true
  script.src = `https://www.googletagmanager.com/gtm.js?id=${encodeURIComponent(containerId)}`
  document.head.appendChild(script)
}
