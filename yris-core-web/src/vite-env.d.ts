/// <reference types="vite/client" />

interface ImportMetaEnv {
  /** 백엔드 API 베이스 URL. 비어 있으면 상대 경로로 요청한다. */
  readonly VITE_API_BASE_URL?: string
}

/**
 * MSW 목을 켤지 — `vite.config.ts`의 `define`이 빌드 타임에 박는 상수다.
 *
 * `import.meta.env`를 쓰지 않는 이유는 그 객체가 TanStack 라우터 플러그인에 의해 고정 값으로
 * 치환돼 커스텀 키를 실을 수 없기 때문이다(그쪽 주석 참조).
 */
declare const __YRIS_MOCKS_ENABLED__: boolean

/**
 * 같이보기 공개 스위치와 cowatch 주소·확장 ID — `vite.config.ts`의 `define`이 모드별로 박는다.
 *
 * `lib/cowatch-launch.ts` 한 곳만 읽는다. 다른 코드는 그 모듈의 함수·상수를 쓴다.
 */
declare const __YRIS_COWATCH_ENABLED__: boolean
declare const __YRIS_COWATCH_API_BASE_URL__: string
declare const __YRIS_COWATCH_EXTENSION_ID__: string

/**
 * GTM 컨테이너 ID — 배포 빌드에만 값이 있고 나머지 모드는 빈 문자열이다(`vite.config.ts`).
 *
 * `main.tsx` 한 곳만 읽는다. 비어 있으면 태그를 싣지 않는다.
 */
declare const __YRIS_GTM_ID__: string

/**
 * 채널톡 플러그인 키 — 배포 빌드와 `dev:live`에만 값이 있고 나머지 모드는 빈 문자열이다(`vite.config.ts`).
 *
 * `main.tsx` 한 곳만 읽는다. 비어 있으면 채널톡을 싣지 않는다.
 */
declare const __YRIS_CHANNEL_PLUGIN_KEY__: string

/**
 * 카카오 JavaScript 키 — 배포 빌드와 `dev:live`에만 값이 있고 나머지 모드는 빈 문자열이다(`vite.config.ts`).
 *
 * `lib/kakao-share.ts` 한 곳만 읽는다. 비어 있으면 카카오 SDK를 싣지 않고 카카오톡 공유 버튼을 숨긴다.
 */
declare const __YRIS_KAKAO_JS_KEY__: string

/**
 * 앱 버전 — 배포 빌드는 태그(`vX.Y.Z`), 나머지 모드는 `dev`다(`vite.config.ts`).
 *
 * 같이보기 채팅 화면의 실시간 연결(`lib/cowatch/realtime/react.tsx`)만 읽는다.
 */
declare const __YRIS_APP_VERSION__: string

/**
 * 같이보기 「방 링크 복사」 주소의 앞부분 — 배포 빌드는 `https://yris.moe`, 나머지 모드는 `http://localhost:5173`이다
 * (`vite.config.ts`). `lib/cowatch-launch.ts` 한 곳만 읽는다.
 */
declare const __YRIS_SHARE_BASE_URL__: string

interface ImportMeta {
  readonly env: ImportMetaEnv
}
