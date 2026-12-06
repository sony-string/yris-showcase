import { useEffect, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import { Link, createFileRoute, useRouter } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import { z } from 'zod'
import { chatbotConversationQueryOptions } from '@/api/chatbot'
import { AreaError } from '@/components/AreaError'
import { ApiError } from '@/lib/fetch-client'
import type { ChatbotConversationDetail } from '@/schemas/chatbot'
import { ConversationTurnCard } from './-chatbot/ConversationTurnCard'
import {
  animeName,
  formatCost,
  formatCount,
  formatKstFull,
  ownerKindLabel,
} from './-chatbot/format'
import { CARD, MESSAGES, MONO, OUTLINE_BUTTON, TEXT_LINK } from './-chatbot/ui'

/**
 * 대화 화면 — 턴 카드(시간순) · 대화 정보 · 「이 사용자의 다른 기록 보기」(SPEC-FDH-356-admin-web §2
 * 대화 화면). 필터 띠·탭은 두지 않는다 — 필터가 대화 하나에 걸리지 않는다.
 *
 * `turn`이 그 대화에 있으면 그 카드를 강조하고 펼친 채로 그려 화면 가운데로 한 번 스크롤한다.
 */
export const Route = createFileRoute('/chatbot/conversations/$conversationId')({
  validateSearch: z.object({
    turn: z.coerce.number().int().positive().optional().catch(undefined),
  }),
  component: ConversationPage,
})

function ConversationPage() {
  const { conversationId } = Route.useParams()
  const { turn } = Route.useSearch()
  const router = useRouter()
  const navigate = Route.useNavigate()
  const conversation = useQuery(chatbotConversationQueryOptions(conversationId))

  /** 앱 안에서 온 기록이 있으면 뒤로, 없으면(새 탭 등) 기본 7일 목록으로. */
  function goBack() {
    if (router.history.canGoBack()) router.history.back()
    else void navigate({ to: '/chatbot' })
  }

  let body: ReactNode
  if (conversation.isError) {
    const error = conversation.error
    body =
      error instanceof ApiError && error.status === 404 ? (
        <div
          role="status"
          className={`${CARD} flex flex-col items-center gap-4 py-16`}
        >
          <p className="text-primary text-[16px] font-bold">
            {MESSAGES.conversationNotFound}
          </p>
          <Link to="/chatbot" className={OUTLINE_BUTTON}>
            {MESSAGES.backToTurns}
          </Link>
        </div>
      ) : (
        <div className={CARD}>
          <AreaError
            area="대화"
            message={
              error instanceof ApiError && error.type === 'chatbot-unavailable'
                ? MESSAGES.unavailable
                : undefined
            }
            onRetry={() => void conversation.refetch()}
          />
        </div>
      )
  } else if (!conversation.data) {
    body = (
      <p className="text-secondary py-16 text-center text-[13px]">
        {MESSAGES.loading}
      </p>
    )
  } else {
    body = (
      <ConversationBody conversation={conversation.data} highlightTurn={turn} />
    )
  }

  return (
    <section className="flex flex-col gap-5">
      <h1 className="text-primary text-[26px] leading-[34px] font-bold">
        {MESSAGES.title}
      </h1>
      <div className="flex items-center gap-2.5">
        <button type="button" onClick={goBack} className={OUTLINE_BUTTON}>
          ← {MESSAGES.backToTurns}
        </button>
        {conversation.data && (
          <h2 className="text-primary truncate text-[15px] font-bold">
            {conversation.data.title}
          </h2>
        )}
      </div>
      {body}
    </section>
  )
}

function ConversationBody({
  conversation,
  highlightTurn,
}: {
  conversation: ChatbotConversationDetail
  highlightTurn: number | undefined
}) {
  const highlighted = conversation.turns.some(
    (item) => item.turnId === highlightTurn,
  )
    ? highlightTurn
    : undefined
  const [openIds, setOpenIds] = useState<ReadonlySet<number>>(
    () => new Set(highlighted === undefined ? [] : [highlighted]),
  )
  const highlightRef = useRef<HTMLElement>(null)

  // 처음 그릴 때 한 번만 — 카드를 펼치고 접어도 다시 끌려가지 않는다.
  useEffect(() => {
    highlightRef.current?.scrollIntoView({ block: 'center' })
  }, [])

  function toggle(turnId: number) {
    setOpenIds((current) => {
      const next = new Set(current)
      if (next.has(turnId)) next.delete(turnId)
      else next.add(turnId)
      return next
    })
  }

  return (
    <div className="grid grid-cols-[minmax(0,1fr)_260px] items-start gap-4">
      <div className="flex flex-col gap-3.5">
        {conversation.turns.map((item) => (
          <ConversationTurnCard
            key={item.turnId}
            ref={item.turnId === highlighted ? highlightRef : undefined}
            turn={item}
            isHighlighted={item.turnId === highlighted}
            isOpen={openIds.has(item.turnId)}
            onToggle={() => toggle(item.turnId)}
          />
        ))}
      </div>

      <aside
        aria-label="대화 정보"
        className={`${CARD} flex flex-col gap-3 p-3.5 text-[13px]`}
      >
        <h3 className="text-primary text-[15px] font-bold">대화 정보</h3>
        <dl className="grid grid-cols-[auto_minmax(0,1fr)] gap-x-5 gap-y-2">
          <InfoRow label="작품">
            {animeName(conversation.animeId, conversation.animeTitle)}
          </InfoRow>
          <InfoRow label="사용자">
            <span className={`${MONO} block break-all`}>
              {conversation.owner.id}
            </span>
            <span className="text-secondary text-[12px]">
              {ownerKindLabel(conversation.owner)}
            </span>
          </InfoRow>
          <InfoRow label="시작">
            <span className={MONO}>
              {formatKstFull(conversation.createdAt)}
            </span>
          </InfoRow>
          <InfoRow label="마지막">
            <span className={MONO}>
              {formatKstFull(conversation.lastTurnAt)}
            </span>
          </InfoRow>
          <InfoRow label="턴">
            <span className={MONO}>{conversation.turnCount}</span>
          </InfoRow>
          <InfoRow label="토큰 합">
            <span className={MONO}>
              {formatCount(conversation.totalTokens)}
            </span>
          </InfoRow>
          <InfoRow label="비용 합">
            <span className={MONO}>
              {formatCost(conversation.costUsdMicro)}
            </span>
          </InfoRow>
        </dl>
        {/* 다른 기록은 전체 기간이다 — 작품·처리 결과는 비운다(사용자 택일). */}
        <Link
          to="/chatbot"
          search={{
            tab: 'turns',
            ownerId: conversation.owner.id,
            range: 'all',
          }}
          className={`${TEXT_LINK} self-start`}
        >
          이 사용자의 다른 기록 보기
        </Link>
      </aside>
    </div>
  )
}

function InfoRow({ label, children }: { label: string; children: ReactNode }) {
  return (
    <>
      <dt className="text-secondary">{label}</dt>
      <dd className="text-primary">{children}</dd>
    </>
  )
}
