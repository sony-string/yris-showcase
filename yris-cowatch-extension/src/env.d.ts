/** `.env.<모드>`가 주는 주소 셋(SPEC-FDH-234-ext-shell §3.2)과 기능 스위치. */
interface ImportMetaEnv {
  readonly VITE_API_BASE_URL: string
  readonly VITE_COWATCH_API_BASE_URL: string
  readonly VITE_WEB_BASE_URL: string
  /** 「방 링크 복사」 링크의 앞부분(`roomShareUrl`). */
  readonly VITE_SHARE_BASE_URL: string
  /** `'true'`일 때만 메뉴에 「프로필」 항목을 보인다. */
  readonly VITE_PROFILE_MENU_ENABLED?: string
}
