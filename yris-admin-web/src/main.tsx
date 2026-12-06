import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { RouterProvider } from '@tanstack/react-router'
import { QueryClientProvider } from '@tanstack/react-query'
import { router } from './router'
import { queryClient } from './lib/query-client'
import { setSessionEndTarget } from './lib/session-end'
import './styles.css'

// 세션 종료(캐시 비움 → `/login`)가 손댈 인스턴스를 등록한다. 공용 fetch 래퍼의 401 처리는
// React 밖에서 돌아 훅으로 받을 수 없다(`lib/session-end.ts`).
setSessionEndTarget({ queryClient, router })

/**
 * 개발 모드에서만 MSW 워커를 켠다. 렌더링 전에 await 하므로
 * 라우트 로더가 첫 요청을 보낼 때는 워커가 이미 활성 상태다.
 *
 * 어드민 넷플릭스 수집 확장도 가짜로 꽂는다 — 같이보기 ②가 목 넷플릭스 픽스처로 끝까지 돈다.
 * 목을 끄면 가짜도 꽂지 않아 관리자 크롬에 로드한 실물 확장에 붙는다.
 */
async function enableMocking() {
  if (!import.meta.env.DEV) return
  // 로컬 백엔드에 붙여 볼 때는 끈다 — `.env.local`에 `VITE_USE_MOCKS=false`.
  if (import.meta.env.VITE_USE_MOCKS === 'false') return
  const { installFakeNetflixExtension } =
    await import('./mocks/netflix-extension')
  installFakeNetflixExtension()
  const { worker } = await import('./mocks/browser')
  return worker.start({ onUnhandledRequest: 'bypass' })
}

enableMocking().then(() => {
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
