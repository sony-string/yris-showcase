/// <reference types="vitest/config" />
import { fileURLToPath, URL } from 'node:url'
import { loadEnv } from 'vite'
import { defineConfig } from 'vitest/config'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'
import { tanstackRouter } from '@tanstack/router-plugin/vite'
import { watchTypeOgPlugin } from './scripts/event-watch-type-og'
import { eventOgPlugin } from './scripts/event-og/vite-plugin'
import { EVENTS } from './src/routes/-event/events'

/**
 * 같이보기 확장의 고정 테스트 ID — 크롬 확장 ID 형식(a~p 32자)의 가짜 값이다.
 *
 * 테스트·목 dev·E2E가 확장 확인을 이 값으로 부른다. 실제 개발용·스토어 ID는 `.env.live`와 배포
 * 워크플로 env로만 들어온다.
 */
const FIXED_TEST_COWATCH_EXTENSION_ID = 'abcdefghijklmnopabcdefghijklmnop'

/** dev:live의 cowatch 주소 기본값 — cowatch-api 로컬 실행 포트다. */
const LIVE_DEFAULT_COWATCH_API_BASE_URL = 'http://localhost:8082'

/**
 * cowatch 주소·확장 ID를 모드별로 정한다.
 *
 * `loadEnv`는 모드와 상관없이 `.env`와 프로세스 환경의 `VITE_*`를 합쳐 돌려준다. 그대로 쓰면 배포
 * job의 `npm test`나 개발자 PC의 env 파일 값이 Vitest·목 dev·E2E에 섞인다 — 테스트는 요청 오리진으로
 * 대상을 가르고 MSW는 오리진을 가리지 않는 것이 전제라, 값이 섞이면 둘 다 조용히 틀어진다. 그래서
 * `test`·`development`는 env를 읽지 않고 기본값을 강제하고, `live`·`production`만 읽은 값을 쓴다.
 */
function cowatchTarget(mode: string): {
  apiBaseUrl: string
  extensionId: string
} {
  if (mode === 'test') {
    // core(3000)와 다른 오리진이어야 테스트가 요청 오리진으로 대상을 가린다.
    return {
      apiBaseUrl: 'http://localhost:3001',
      extensionId: FIXED_TEST_COWATCH_EXTENSION_ID,
    }
  }
  if (mode === 'development') {
    // 목 dev·E2E — MSW가 오리진을 가리지 않으므로 같은 오리진 상대 경로로 둔다.
    return { apiBaseUrl: '', extensionId: FIXED_TEST_COWATCH_EXTENSION_ID }
  }
  const env = loadEnv(mode, process.cwd(), 'VITE_')
  if (mode === 'live') {
    return {
      apiBaseUrl:
        env.VITE_COWATCH_API_BASE_URL || LIVE_DEFAULT_COWATCH_API_BASE_URL,
      extensionId:
        env.VITE_COWATCH_EXTENSION_ID || FIXED_TEST_COWATCH_EXTENSION_ID,
    }
  }
  // 배포 빌드는 기본값이 없다 — 비어 있으면 배포 워크플로의 인라인 검증이 끊는다.
  return {
    apiBaseUrl: env.VITE_COWATCH_API_BASE_URL ?? '',
    extensionId: env.VITE_COWATCH_EXTENSION_ID ?? '',
  }
}

/**
 * GTM 컨테이너 ID — 배포 빌드만 읽는다.
 *
 * 로컬·목 dev·테스트·E2E가 운영 GA에 방문을 쏘면 통계가 오염되므로, `production` 모드에서 배포
 * 워크플로가 준 값만 쓰고 나머지 모드는 비워 둔다. 비어 있으면 앱은 태그를 싣지 않는다.
 */
function gtmContainerId(mode: string): string {
  if (mode !== 'production') return ''
  return loadEnv(mode, process.cwd(), 'VITE_').VITE_GTM_ID ?? ''
}

/**
 * 채널톡 플러그인 키 — 배포 빌드와 `dev:live`만 읽는다.
 *
 * 목 dev·테스트·E2E가 채널톡을 부팅하면 운영 채널에 가짜 방문자가 쌓이고, 화면 오른쪽 아래에 실제
 * 버튼이 떠 E2E의 클릭을 가로챌 수 있다. 그래서 두 모드만 env 값을 쓰고 나머지는 비워 둔다. 비어 있으면
 * 앱은 채널톡을 싣지 않는다. `dev:live`에서 보려면 `.env.live`에 적는다.
 */
function channelPluginKey(mode: string): string {
  if (mode !== 'production' && mode !== 'live') return ''
  return loadEnv(mode, process.cwd(), 'VITE_').VITE_CHANNEL_PLUGIN_KEY ?? ''
}

/**
 * 카카오 JavaScript 키 — 이벤트 결과의 카카오톡 공유가 쓴다. 채널톡 키와 같은 이유로 배포 빌드와 `dev:live`만
 * 읽는다(목 dev·테스트·E2E가 카카오 SDK를 싣지 않게). 비어 있으면 카카오톡 공유 버튼이 숨는다.
 * 브라우저가 쓰는 공개 값이고, 카카오 앱에 등록한 도메인에서만 동작한다.
 */
function kakaoJsKey(mode: string): string {
  if (mode !== 'production' && mode !== 'live') return ''
  return loadEnv(mode, process.cwd(), 'VITE_').VITE_KAKAO_JS_KEY ?? ''
}

/**
 * 같이보기 「방 링크 복사」 주소의 앞부분 — 확장의 `VITE_SHARE_BASE_URL`과 같은 값이다. 배포 빌드는 공유용 주소
 * `https://yris.moe`(운영에서 yris.live의 같은 경로로 301)이고 `VITE_SHARE_BASE_URL`로 바꿀 수 있다. 나머지
 * 모드는 로컬 웹 `http://localhost:5173`이다.
 */
function shareBaseUrl(mode: string): string {
  if (mode !== 'production') return 'http://localhost:5173'
  return (
    loadEnv(mode, process.cwd(), 'VITE_').VITE_SHARE_BASE_URL ||
    'https://yris.moe'
  )
}

/** 앱 버전 — 배포 빌드만 워크플로가 준 태그를 읽고, 나머지 모드와 값이 없을 때는 `dev`다. */
function appVersion(mode: string): string {
  if (mode !== 'production') return 'dev'
  return loadEnv(mode, process.cwd(), 'VITE_').VITE_APP_VERSION || 'dev'
}

// https://vite.dev/config/
export default defineConfig(({ mode }) => {
  const cowatch = cowatchTarget(mode)
  return {
    plugins: [
      // The TanStack Router plugin must run before the React plugin so it can
      // generate `src/routeTree.gen.ts` from the files in `src/routes/`.
      // 테스트는 소스 옆 co-location이라 `src/routes/*.test.tsx`도 라우트 파일로 잡힌다 —
      // Route를 export 하지 않아 매 실행마다 경고가 나므로 라우트 생성 대상에서 뺀다.
      tanstackRouter({
        target: 'react',
        autoCodeSplitting: true,
        routeFileIgnorePattern: '\\.(test|spec)\\.tsx?$',
      }),
      react(),
      tailwindcss(),
      // 이벤트 「내 애니 시청 유형」 결과마다 공유 미리보기 HTML(`dist/event/watch-type/<유형>`)을 굽는다 — 빌드·preview에서만.
      watchTypeOgPlugin(),
      // 이벤트마다 공유 미리보기 HTML(`dist/event/<slug>`, 아래 화면이 있으면 `dist/event/<slug>/<화면>`)을 굽는다 —
      // 빌드·preview에서만 돈다.
      // 이벤트 목록은 다른 모듈을 import 하지 않는 파일이라 설정에서 그대로 읽는다.
      eventOgPlugin({ events: EVENTS }),
    ],
    resolve: {
      alias: {
        '@': fileURLToPath(new URL('./src', import.meta.url)),
      },
    },
    define: {
      // 목 on/off 스위치를 **전역 상수**로 내리는 이유: TanStack 라우터 플러그인이
      // `import.meta.env`를 고정 객체로 통째 치환해 버려서 그 객체에 `VITE_*`도, `--mode`로 바꾼
      // `MODE`도 실리지 않는다(실측 2026-07-26 — dev 서버가 내려주는 변환 결과에 `MODE`가 `--mode
      // live`에서도 `"development"`로 박혀 있다). `define`은 별개 키라 그 치환과 부딪히지 않는다.
      //
      // 기본값이 '목 켬'인 이유: 백엔드 없이 화면을 만드는 것이 기본 작업 형태이고 E2E 스위트도
      // 목 위에서 돈다. 끄는 것은 `npm run dev:live` 한 경로뿐이다.
      __YRIS_MOCKS_ENABLED__: JSON.stringify(mode !== 'live'),
      // 같이보기 공개 스위치 — dev·dev:live·테스트·E2E는 늘 켜지고, 배포 빌드는 워크플로가
      // `YRIS_COWATCH_ENABLED=true`를 줄 때만 켜진다. 꺼져 있으면 준비중 페이지·배너가 그대로다.
      // 주소 두 값도 위 목 스위치와 같은 이유로 `import.meta.env`가 아니라 define 상수로 내린다.
      __YRIS_COWATCH_ENABLED__: JSON.stringify(
        mode !== 'production' || process.env.YRIS_COWATCH_ENABLED === 'true',
      ),
      __YRIS_COWATCH_API_BASE_URL__: JSON.stringify(cowatch.apiBaseUrl),
      __YRIS_COWATCH_EXTENSION_ID__: JSON.stringify(cowatch.extensionId),
      // 같은 이유로 GTM 컨테이너 ID도 define 상수로 내린다.
      __YRIS_GTM_ID__: JSON.stringify(gtmContainerId(mode)),
      __YRIS_CHANNEL_PLUGIN_KEY__: JSON.stringify(channelPluginKey(mode)),
      __YRIS_KAKAO_JS_KEY__: JSON.stringify(kakaoJsKey(mode)),
      // 앱 버전 — 같이보기 채팅 화면이 실시간 연결 CONNECT `x-client: web/<버전>`에 싣는다
      // (SPEC-FDH-344-chat-web §3.1). 배포 워크플로가 태그(`vX.Y.Z`)를 주고, 없으면 `dev`다.
      __YRIS_APP_VERSION__: JSON.stringify(appVersion(mode)),
      // 같이보기 채팅 화면 「방 링크 복사」 주소의 앞부분.
      __YRIS_SHARE_BASE_URL__: JSON.stringify(shareBaseUrl(mode)),
    },
    server: {
      // 실서버(core-api) 연결용 dev 프록시. `npm run dev:live`와 짝이다.
      //
      // BE에 CORS를 여는 대신 프록시를 쓰는 이유 둘:
      //  ① 허용 오리진·자격증명 정책은 배포 토폴로지에 딸린 결정이라 이 슬라이스가 발명할 것이 아니다.
      //  ② 브라우저가 보는 오리진이 하나로 유지돼 배포 형상(같은 오리진 뒤의 API)과 어긋나지 않는다.
      //     즉 프리플라이트 유무 같은 차이가 로컬에만 존재하는 상태를 만들지 않는다.
      //
      // 목이 켜져 있으면 이 프록시는 잠잠하다 — 서비스 워커가 네트워크 앞단에서 먼저 응답한다.
      //
      // `/auth`가 `/v1`과 **함께** 있어야 한다. 인증 경로는 버저닝 비대상이라 BE에서 `/auth/*`로
      // 갈라져 있고(D-36), 여기 빠지면 `POST /auth/refresh`가 404, `GET /auth/oauth/google`은
      // SPA 폴백 HTML을 받아 **Google로 나가지 못한다** — 로그인·가입·재동의가 통째로 막힌다.
      //
      // `/v1/episode-recall` · `/v1/chat`은 **`/v1`보다 먼저** 둔다 — 프록시는 선언 순서로 첫 일치를 고른다.
      // 두 접두는 chatbot-api 몫이다(ARCH-FDH-112 LD-11 · ARCH-FDH-12 §5.1 — 운영에서는 ALB 규칙이 같은
      // 일을 한다). 로컬 chatbot-api는 8083에서 뜬다 — 8081은 core-api가 내부 포트로 함께 열어(FDH-262)
      // 둘을 같이 띄울 수 없다.
      proxy: {
        '/auth': { target: 'http://localhost:8080', changeOrigin: true },
        '/v1/episode-recall': {
          target: 'http://localhost:8083',
          changeOrigin: true,
        },
        '/v1/chat': { target: 'http://localhost:8083', changeOrigin: true },
        '/v1': { target: 'http://localhost:8080', changeOrigin: true },
      },
    },
    test: {
      globals: false,
      environment: 'jsdom',
      setupFiles: ['./src/test/setup.ts'],
      css: true,
      // 빌드 스크립트(`scripts/`)의 순수 함수 테스트도 같은 실행에 넣는다.
      include: ['src/**/*.{test,spec}.{ts,tsx}', 'scripts/**/*.{test,spec}.ts'],
      exclude: ['e2e/**', 'node_modules/**'],
      // MSW handlers match by pathname; give relative `fetch()` calls an origin.
      env: {
        VITE_API_BASE_URL: 'http://localhost:3000',
      },
    },
  }
})
