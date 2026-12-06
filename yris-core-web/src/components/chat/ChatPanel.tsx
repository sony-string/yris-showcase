import { useEffect } from 'react'
import { useTranslation } from 'react-i18next'
import { ChatButton } from '@/components/chat/ChatButton'
import { ChatHeader } from '@/components/chat/ChatHeader'
import { ChatPanelFrame } from '@/components/chat/ChatPanelFrame'
import { ChatPanelSession } from '@/components/chat/ChatPanelSession'
import { ErrorBoundary } from '@/components/ErrorBoundary'
import { useChatPanelStore } from '@/stores/chat-panel-store'
import type { ChatEpisodeRef } from '@/schemas/chat'

/**
 * 가이드 챗봇 패널 (SPEC-FDH-12-fe-panel §3.3) — `current`는 지금 보는 (시즌, 회차)다.
 *
 * 패널 안의 조회 · 전송 · 렌더 실패는 패널 안에만 드러난다(NFR-1) — 렌더 예외는 이 경계가 잡아
 * 패널 자리에만 오류를 그리고 가이드 본문은 그대로 둔다.
 *
 * 작품이 바뀌면 `key`로 세션을 새로 만든다 — 전송 상태가 다른 작품으로 새지 않는다.
 */
export function ChatPanel({
  animeId,
  current,
}: {
  animeId: number
  current: ChatEpisodeRef
}) {
  // 가이드를 떠나거나 다른 작품으로 가면 패널을 닫는다 — 다음 작품은 닫힌 채로 시작한다. 경계 바깥에
  // 둔다: 세션이 렌더 오류로 내려갈 때 패널까지 닫히면 오류 표시가 설 자리가 없다.
  useEffect(() => {
    return () => {
      const { close, setDraft } = useChatPanelStore.getState()
      close()
      setDraft('')
    }
  }, [animeId])

  return (
    <ErrorBoundary
      fallback={(retry) => (
        // 오류 표시는 패널의 틀 · 헤더를 다시 쓴다 — 실패한 것이 그 부품이면 표시도 같이 실패한다.
        // 그때는 패널을 닫는다. 어느 쪽이든 예외가 가이드 라우트까지 올라가지 않는다.
        <ErrorBoundary fallback={() => <ChatPanelGiveUp />}>
          <ChatPanelCrash animeId={animeId} current={current} onRetry={retry} />
        </ErrorBoundary>
      )}
    >
      <ChatPanelSession key={animeId} animeId={animeId} current={current} />
    </ErrorBoundary>
  )
}

/** 오류 표시마저 그리지 못했다 — 패널을 닫아 입력바를 돌려놓는다. 가이드는 그대로다. */
function ChatPanelGiveUp() {
  const close = useChatPanelStore((state) => state.close)
  useEffect(() => {
    close()
  }, [close])
  return null
}

function ChatPanelCrash({
  animeId,
  current,
  onRetry,
}: {
  animeId: number
  current: ChatEpisodeRef
  onRetry: () => void
}) {
  const { t } = useTranslation()
  const isOpen = useChatPanelStore((state) => state.openAnimeId === animeId)
  const close = useChatPanelStore((state) => state.close)
  if (!isOpen) return null
  return (
    <ChatPanelFrame>
      <ChatHeader view="turns" basis={current} onBack={close} onClose={close} />
      <div
        role="alert"
        className="flex flex-1 flex-col items-center justify-center gap-5 p-5 text-center"
      >
        <p className="text-primary text-lg leading-6 font-medium">
          {t('chat.error.generic')}
        </p>
        <ChatButton className="h-11" onClick={onRetry}>
          {t('common.retry')}
        </ChatButton>
      </div>
    </ChatPanelFrame>
  )
}
