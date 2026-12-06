import { QueryClient } from '@tanstack/react-query'

/**
 * 챗봇 코드만 쓰는 조회 캐시(ARCH-ext-chatbot LD-4). 패널 뿌리에 Provider를 두지 않는다 — 챗봇 본문은
 * `ChatbotTab`이 Provider로 감싸고, 판정 훅 `useWatching`은 이 클라이언트를 직접 넘겨 쓴다.
 * 기본값은 core-web `lib/query-client.ts`와 같다(옮겨 온 챗봇 화면이 그 값에 기댄다).
 */
export const chatbotQueryClient = new QueryClient({
  defaultOptions: {
    queries: {
      staleTime: 60_000,
      retry: 1,
    },
  },
})
