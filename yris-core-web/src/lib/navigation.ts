/**
 * 브라우저 전체 이동 어댑터.
 *
 * OAuth 시작(`GET /auth/oauth/google`)은 302 리다이렉트 체인이라 fetch로 부를 수 없다 —
 * 부르면 Google 인가 화면이 XHR 응답으로 돌아와 아무 일도 일어나지 않는다(§2 · 케이스 2).
 *
 * jsdom에는 실제 내비게이션이 없으므로 이 한 겹을 두고 테스트는 이 객체를 관찰한다.
 * 페이지 코드가 `window.location`을 직접 만지지 않는 것이 규약이다.
 */
export const browserNavigation = {
  assign(url: string): void {
    window.location.assign(url)
  },
  /** 지금 페이지를 새로고침한다 — 웹이 뒤처진 설치 안내의 「새로고침」(주소가 그대로라 대상이 남는다). */
  reload(): void {
    window.location.reload()
  },
}
