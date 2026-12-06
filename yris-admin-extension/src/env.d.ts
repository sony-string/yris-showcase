/// <reference types="vite/client" />

/**
 * 빌드가 모드별로 박는 값(`vite.config.ts`의 `define`).
 * 운영 빌드의 허용 목록에는 개발 출처가 없다(SPEC-FDH-230-ext 케이스 3).
 */

/** 포트를 받아 줄 화면 출처 — `allowedOrigins(mode)`. */
declare const __YRIS_ALLOWED_ORIGINS__: readonly string[]

/** 빌드 모드 — 팝업 바닥의 「· 개발」 표시에 쓴다. */
declare const __YRIS_EXTENSION_MODE__: 'production' | 'development'
