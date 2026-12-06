import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { RouterProvider } from '@tanstack/react-router'
import { QueryClientProvider } from '@tanstack/react-query'
import { router } from './router'
import { queryClient } from './lib/query-client'
import { loadGtm } from './lib/gtm'
import { startUserPropertySync } from './lib/analytics-session'
import { startPageViewTracking } from './lib/page-view'
import { startChannelTalk } from './lib/channel-talk'
import './styles.css'

// 라우터가 주소를 넘기기 전의 쿼리 — 첫 페이지 조회에 광고 꼬리표를 되살려 싣는 데 쓴다.
const landingSearch = window.location.search

// 방문 분석은 배포 빌드에서만 GA로 나간다(컨테이너 ID가 그때만 있다). 데이터 영역 push는 늘 하므로
// 로컬에서도 `window.dataLayer`로 이벤트를 확인할 수 있다.
if (__YRIS_GTM_ID__ !== '') loadGtm(__YRIS_GTM_ID__)
startUserPropertySync()
startPageViewTracking(router, landingSearch)
// 상담 채팅(채널톡)도 플러그인 키가 있는 빌드에서만 싣는다 — 배포 빌드와 `dev:live`다.
if (__YRIS_CHANNEL_PLUGIN_KEY__ !== '')
  startChannelTalk(__YRIS_CHANNEL_PLUGIN_KEY__, router)

/**
 * 개발 모드에서만 MSW 워커를 켠다. 렌더링 전에 await 하므로
 * 라우트 로더가 첫 요청을 보낼 때는 워커가 이미 활성 상태다.
 *
 * `npm run dev:live`(= `vite --mode live`)면 건너뛴다 — 실서버(core-api)에 붙여 보는 구간용이다.
 * 이 스위치가 없으면 프록시를 어떻게 걸든 요청이 목에서 끝난다: 서비스 워커가 네트워크 **앞**에
 * 있고 핸들러가 `/v1` 경로를 이미 잡고 있기 때문이다.
 *
 * 기본값이 '켬'인 이유는 두 가지다 — 백엔드 없이 화면을 만드는 것이 기본 작업 형태이고,
 * E2E 스위트도 목 데이터 위에서 돈다.
 */
async function enableMocking() {
  if (!import.meta.env.DEV) return
  if (!__YRIS_MOCKS_ENABLED__) return
  const { worker } = await import('./mocks/browser')
  // 확장 없이도 같이보기 참여·만들기 흐름을 끝까지 볼 수 있게 가짜 확장을 심는다(진짜가 있으면 물러난다).
  const { installFakeCowatchExtension } = await import('./mocks/extension')
  installFakeCowatchExtension()
  return worker.start({ onUnhandledRequest: 'bypass' })
}

enableMocking().then(() => {
  // 세션 확정(auth 3상태 중 '미확정' 탈출)은 이제 **부팅 refresh**가 진다 —
  // `__root`의 `useBootRefresh`가 RT 쿠키로 AT를 받아 오고 성공·실패 어느 쪽이든 확정한다.
  // 여기서 미리 확정해 두면 그 왕복이 끝나기 전에 메인 본문이 비로그인으로 그려진 뒤
  // 로그인 상태로 뒤집히고, 그 사이 이어보기가 빈 채로 한 번 렌더된다.
  const rootElement = document.getElementById('root')
  if (!rootElement) throw new Error('#root 엘리먼트를 찾을 수 없습니다.')

  createRoot(rootElement).render(
    <StrictMode>
      <QueryClientProvider client={queryClient}>
        <RouterProvider router={router} />
      </QueryClientProvider>
    </StrictMode>,
  )
})
