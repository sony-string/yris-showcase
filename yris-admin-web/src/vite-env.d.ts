/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** 백엔드 API 베이스 URL. 비어 있으면 상대 경로로 요청한다. */
  readonly VITE_API_BASE_URL?: string
  /**
   * 사용자 웹 주소. 신고 맥락에서 그 회차의 가이드 페이지를 새 탭으로 여는 데만 쓴다.
   * 비어 있으면 그 링크만 사라지고 나머지 화면은 그대로다.
   */
  readonly VITE_WEB_BASE_URL?: string
  /**
   * 어드민 넷플릭스 수집 확장 ID. 비어 있으면 매니페스트 `key`가 정한 기본값을 쓴다
   * (`lib/netflix-extension.ts`). 다른 key로 로드한 확장에 붙여 볼 때만 덮는다.
   */
  readonly VITE_NETFLIX_EXTENSION_ID?: string
  /**
   * cowatch-api 주소. 메인 배너 순서 설정 미리보기가 1위 방(공개 로비 조회)을 읽는 데만 쓴다.
   * 비어 있으면 같은 오리진 상대 경로로 나간다 — 개발 중에는 MSW가 받는다.
   */
  readonly VITE_COWATCH_API_BASE_URL?: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}
