import { Component } from 'react'
import type { ReactNode } from 'react'
import { QueryClientProvider } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { ChatButton } from '@/components/chatbot/ChatButton'
import { ChatPanelSession } from '@/components/chatbot/ChatPanelSession'
import { chatbotQueryClient } from '@/lib/chatbot/query-client'
import type { ChatEpisodeRef } from '@/schemas/chatbot'

/**
 * 챗봇 본문 입구(SPEC-ext-chatbot-tab §3.2 · ARCH-ext-chatbot §3) — 방 화면 「챗봇」 탭의 본문 자리에
 * 웹에서 옮겨 온 챗봇 화면을 그린다. 웹의 `ChatPanel` · `ChatPanelFrame`이 하던 일 가운데 익스텐션에
 * 남는 것만 한다:
 *
 * - 조회 캐시 — 챗봇 화면만 `chatbotQueryClient`를 쓴다(LD-4).
 * - 오류 경계 — 렌더 예외를 이 자리에만 그린다. 채팅 · 싱크 바는 그대로다(NFR-2).
 * - 틀 — 「회차 변경」 · 「새 대화」 대화 상자가 이 본문만 덮게 자리를 잡아 주고(`relative`), 대화 상자가
 *   닫힐 때 돌아갈 자리가 없으면 포커스를 받는다(`ChatOverlay`).
 *
 * `current`는 판정(`lib/chatbot/watching.ts`)이 준 지금 보는 가이드 회차다 — 웹에서 가이드 주소의
 * 회차가 하던 자리다.
 */
export function ChatbotTab({
  animeId,
  current,
  animeTitle,
  onLogin,
}: {
  animeId: number
  current: ChatEpisodeRef
  animeTitle: string
  /** 비회원 안내 카드의 「로그인」 — 보던 방의 웹 페이지를 로그인 창과 함께 연다. */
  onLogin: () => void
}) {
  return (
    <div
      data-chatbot-body=""
      tabIndex={-1}
      className="bg-surface relative flex h-full min-h-0 flex-col overflow-hidden outline-none"
    >
      <QueryClientProvider client={chatbotQueryClient}>
        <ChatbotErrorBoundary
          fallback={(retry) => <ChatbotCrash onRetry={retry} />}
        >
          <ChatPanelSession
            animeId={animeId}
            current={current}
            animeTitle={animeTitle}
            onLogin={onLogin}
          />
        </ChatbotErrorBoundary>
      </QueryClientProvider>
    </div>
  )
}

function ChatbotCrash({ onRetry }: { onRetry: () => void }) {
  const { t } = useTranslation()
  return (
    <div
      role="alert"
      className="flex flex-1 flex-col items-center justify-center gap-5 p-5 text-center"
    >
      <p className="text-primary text-lg leading-6 font-medium">
        {t('chatbot.error.generic')}
      </p>
      <ChatButton className="h-11" onClick={onRetry}>
        {t('chatbot.common.retry')}
      </ChatButton>
    </div>
  )
}

interface ChatbotErrorBoundaryProps {
  children: ReactNode
  /** 잡았을 때 그릴 것. 넘겨받은 `retry`를 부르면 경계가 풀려 감싼 트리를 다시 마운트한다. */
  fallback: (retry: () => void) => ReactNode
}

/**
 * 렌더 예외를 잡는 경계 — 잡는 훅이 React에 없어 클래스다(core-web `components/ErrorBoundary.tsx`와 같은
 * 이유). 잡는 일만 하고 문구는 `fallback`에 맡긴다.
 */
class ChatbotErrorBoundary extends Component<
  ChatbotErrorBoundaryProps,
  { hasError: boolean }
> {
  override state = { hasError: false }

  static getDerivedStateFromError() {
    return { hasError: true }
  }

  private readonly handleRetry = () => this.setState({ hasError: false })

  override render() {
    return this.state.hasError
      ? this.props.fallback(this.handleRetry)
      : this.props.children
  }
}
