import { useLayoutEffect, useRef } from 'react'
import type { UIEvent } from 'react'
import { useTranslation } from 'react-i18next'
import { SparkleIcon, SpinnerIcon } from '@/components/chat/ChatIcons'
import { ChatNotice } from '@/components/chat/ChatNotice'
import type { EvidenceLink } from '@/components/chat/ChatEvidenceChips'
import { ChatTurnItem } from '@/components/chat/ChatTurnItem'
import { useDisplayEpisode } from '@/hooks/use-display-episode'
import type { TurnView } from '@/components/chat/chat-turn-view'
import type { ChatEpisodeRef } from '@/schemas/chat'

/** 맨 아래에서 이만큼 안이면 「맨 아래를 보고 있다」로 친다 — 새 문장이 오면 따라 내려간다. */
const STICK_THRESHOLD_PX = 48

/**
 * 턴 목록 (Figma `messages` 2465:56017 · 빈 상태 2464:6 · 이전 대화 불러오기 4058:1316).
 *
 * 최신 턴이 아래다. 맨 위까지 스크롤하면 이전 턴을 불러 위에 잇고(읽던 자리를 지킨다), 새 문장이
 * 오면 맨 아래를 보고 있을 때만 따라 내려간다. 대화의 처음에는 기준 안내 한 줄이 선다.
 */
export function ChatTurnList({
  basis,
  current,
  turns,
  notice,
  isBusy,
  older,
  onAskAgain,
  onResend,
  evidenceLink,
}: {
  /** 실효 기준 — 기준 안내와 빈 상태 문구에 쓴다. */
  basis: ChatEpisodeRef
  current: ChatEpisodeRef
  turns: TurnView[]
  /** 전송이 거절된 사유(다른 창에서 답변 중 · 일반 오류) — 목록 끝에 선다. */
  notice: string | null
  isBusy: boolean
  older: { hasMore: boolean; isFetching: boolean; fetch: () => void }
  onAskAgain: (question: string) => void
  onResend: () => void
  /** 근거 칩을 그 회차 가이드로 가는 링크로 그린다(가이드 밖의 데모). */
  evidenceLink?: EvidenceLink
}) {
  const { t } = useTranslation()
  const toDisplay = useDisplayEpisode()
  const listRef = useRef<HTMLDivElement>(null)
  const isStuckRef = useRef(true)
  /** 이전 턴을 부르기 직전의 전체 높이 — 위에 붙은 만큼 스크롤을 밀어 읽던 자리를 지킨다. */
  const heightBeforeOlderRef = useRef<number | null>(null)

  const last = turns[turns.length - 1]
  const oldestKey = turns[0]?.key
  const growth = `${turns.length}:${last?.text.length ?? 0}:${last?.state ?? ''}:${notice ?? ''}`

  useLayoutEffect(() => {
    const list = listRef.current
    if (list === null) return
    if (heightBeforeOlderRef.current !== null) {
      list.scrollTop += list.scrollHeight - heightBeforeOlderRef.current
      heightBeforeOlderRef.current = null
    } else if (isStuckRef.current) {
      list.scrollTop = list.scrollHeight
    }
  }, [growth, oldestKey])

  function handleScroll(event: UIEvent<HTMLDivElement>) {
    const list = event.currentTarget
    isStuckRef.current =
      list.scrollHeight - list.scrollTop - list.clientHeight <
      STICK_THRESHOLD_PX
    if (list.scrollTop <= 0 && older.hasMore && !older.isFetching) {
      heightBeforeOlderRef.current = list.scrollHeight
      older.fetch()
    }
  }

  return (
    <div
      ref={listRef}
      data-testid="chat-turn-list"
      onScroll={handleScroll}
      className="flex min-h-0 flex-1 flex-col items-start gap-4 overflow-y-auto p-4 lg:gap-5 lg:p-5"
    >
      {older.isFetching ? (
        <p
          role="status"
          className="text-secondary flex w-full items-center justify-center gap-1.5 text-sm leading-5 font-medium"
        >
          <SpinnerIcon className="size-3 motion-safe:animate-spin" />
          {t('chat.loadingOlder')}
        </p>
      ) : older.hasMore ? null : (
        <p className="text-secondary w-full text-center text-sm leading-5 font-medium">
          {t('chat.systemLine', toDisplay(basis))}
        </p>
      )}

      {turns.length === 0 ? (
        <div className="flex w-full flex-1 flex-col items-center justify-center gap-2 p-6 text-center">
          <SparkleIcon className="text-border-strong size-7" />
          <p className="text-primary text-lg leading-6 font-medium">
            {t('chat.empty.title', toDisplay(basis))}
          </p>
          <p className="text-secondary text-sm leading-5 font-medium">
            {t('chat.empty.description')}
          </p>
        </div>
      ) : (
        turns.map((turn) => (
          <ChatTurnItem
            key={turn.key}
            turn={turn}
            current={current}
            isLocked={isBusy}
            onAskAgain={onAskAgain}
            onResend={onResend}
            evidenceLink={evidenceLink}
          />
        ))
      )}

      {notice === null ? null : <ChatNotice message={notice} />}
    </div>
  )
}
