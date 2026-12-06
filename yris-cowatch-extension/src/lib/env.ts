/**
 * 모드별 주소 셋(SPEC-FDH-234-ext-shell §3.2). 값은 `.env.development`·`.env.production`이 주고,
 * 매니페스트의 host 권한·외부 연결 주소도 같은 변수에서 만든다(`wxt.config.ts`).
 *
 * `webBaseUrl`을 쓰는 곳: P00·P24·P25 버튼과 ext-room 「같이보기 목록으로」의 새 탭,
 * ext-handoff의 `sender.origin` 대조, 이용약관 · 개인정보처리방침 링크(`PolicyLinks`)의 새 탭.
 */
export const env = {
  coreApiBaseUrl: import.meta.env.VITE_API_BASE_URL,
  cowatchApiBaseUrl: import.meta.env.VITE_COWATCH_API_BASE_URL,
  webBaseUrl: import.meta.env.VITE_WEB_BASE_URL,
  /**
   * 채팅 머리줄 「방 링크 복사」 링크의 앞부분(`lib/share-link.ts`). 운영은 `https://yris.moe`다 —
   * `webBaseUrl`은 `sender.origin` 대조에도 쓰여 바꿀 수 없어 따로 둔다.
   */
  shareBaseUrl: import.meta.env.VITE_SHARE_BASE_URL,
  /**
   * 메뉴의 「프로필」 항목을 보일지 — 프로필 화면이 아직 없어 끈 채 낸다. `VITE_PROFILE_MENU_ENABLED=true`로
   * 다시 빌드하면 켜진다. 읽을 때마다 보는 건 시험이 값을 바꿔 볼 수 있게다(빌드에선 상수로 굳는다).
   */
  get profileMenuEnabled(): boolean {
    return import.meta.env.VITE_PROFILE_MENU_ENABLED === 'true'
  },
} as const
