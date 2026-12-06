import { useEffect, useState } from 'react'
import type { ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import { chatbotTurnQueryOptions } from '@/api/chatbot'
import { AreaError } from '@/components/AreaError'
import { ApiError } from '@/lib/fetch-client'
import type { ChatbotTurnDetail } from '@/schemas/chatbot'
import { datadogLogsUrl } from './datadog'
import {
  NO_ANSWER,
  NO_RECORD,
  episodeBasisText,
  evidenceLine,
  formatCost,
  formatCount,
  formatSeconds,
  tokenParts,
} from './format'
import type { TokenPart } from './format'
import { MESSAGES, MONO, SMALL_BUTTON, ResultChip, TEXT_LINK } from './ui'

/** 막대·범례 색 — 입력 코랄 · 캐시 주황 · 출력 파랑 · 추론 옅은 파랑 · 임베딩 회색(Figma `FDH356/Turn Detail`). */
const TOKEN_COLORS: Record<TokenPart['key'], string> = {
  input: 'bg-brand-coral',
  cached: 'bg-orange-ring',
  output: 'bg-blue-vivid',
  reasoning: 'bg-blue-ring',
  embedding: 'bg-gray-ring',
}

/** 「복사됨」·「복사하지 못했어요」가 머무는 시간. */
const COPY_NOTICE_MS = 2000

/**
 * 턴 자세히 보기(`FDH356/Turn Detail` 5169:102708) — 토큰 · 비용 · 응답 시간 · 근거 · 실행 정보.
 *
 * 처음 펼칠 때 상세를 받고 다시 펼칠 때는 캐시를 쓴다 — 키는 대화 카드와 같다(SPEC §5). 대화 카드
 * 안에서는 카드가 이미 질문·답을 보이므로 숨긴다(`showQa`).
 */
export function TurnDetail({
  turnId,
  showQa = true,
}: {
  turnId: number
  showQa?: boolean
}) {
  const detail = useQuery(chatbotTurnQueryOptions(turnId))

  if (detail.isError) {
    const error = detail.error
    if (error instanceof ApiError && error.status === 404) {
      return (
        <p
          role="status"
          className="text-secondary py-6 text-center text-[13px]"
        >
          {MESSAGES.turnNotFound}
        </p>
      )
    }
    return (
      <AreaError
        area={`#${turnId} 자세히 보기`}
        message={
          error instanceof ApiError && error.type === 'chatbot-unavailable'
            ? MESSAGES.unavailable
            : undefined
        }
        onRetry={() => void detail.refetch()}
      />
    )
  }
  if (!detail.data) {
    return (
      <p className="text-secondary py-6 text-center text-[13px]">
        {MESSAGES.loading}
      </p>
    )
  }
  return <TurnDetailBody turn={detail.data} showQa={showQa} />
}

function TurnDetailBody({
  turn,
  showQa,
}: {
  turn: ChatbotTurnDetail
  showQa: boolean
}) {
  const parts = tokenParts(turn.tokens)
  const partSum = parts.reduce((sum, part) => sum + part.value, 0)

  return (
    <div
      role="region"
      aria-label={`#${turn.turnId} 자세히 보기`}
      className="flex flex-col gap-5 text-[13px]"
    >
      {showQa && (
        <div className="flex flex-col gap-4">
          <Section title="질문">
            <p className="text-primary">{turn.question}</p>
          </Section>
          <Section
            title={
              <span className="flex items-center gap-2">
                답 <ResultChip result={turn.result} />
              </span>
            }
          >
            <p
              className={
                turn.answer === null
                  ? 'text-secondary'
                  : 'text-primary whitespace-pre-line'
              }
            >
              {turn.answer ?? NO_ANSWER}
            </p>
          </Section>
        </div>
      )}

      <div className="grid grid-cols-[minmax(0,1.5fr)_minmax(0,1fr)] gap-x-6 gap-y-4">
        <Section title="토큰">
          <div
            aria-hidden
            className="bg-muted mb-2 flex h-1.5 overflow-hidden rounded-full"
          >
            {partSum > 0 &&
              parts.map((part) => (
                <span
                  key={part.key}
                  className={TOKEN_COLORS[part.key]}
                  style={{ width: `${(part.value / partSum) * 100}%` }}
                />
              ))}
          </div>
          <dl className="flex flex-col gap-1">
            {parts.map((part) => (
              <Row
                key={part.key}
                label={
                  <span className="flex items-center gap-2">
                    <span
                      aria-hidden
                      className={`size-2 rounded-[2px] ${TOKEN_COLORS[part.key]}`}
                    />
                    {part.label}
                  </span>
                }
                value={formatCount(part.value)}
              />
            ))}
            <Row
              label={<span className="font-bold">합계</span>}
              value={formatCount(turn.totalTokens)}
            />
            <Row
              label="비용 (단가표 기준)"
              value={formatCost(turn.costUsdMicro)}
            />
          </dl>
        </Section>

        <div className="flex flex-col gap-4">
          <Section title="응답 시간">
            <dl className="flex flex-col gap-1">
              <Row
                label="첫 문장까지"
                value={formatSeconds(turn.firstSentenceMs)}
              />
              <Row label="답 완료까지" value={formatSeconds(turn.durationMs)} />
            </dl>
          </Section>

          <Section title={`근거 ${turn.evidence.length}건`}>
            {turn.evidence.length > 0 && (
              <ul className="border-border flex flex-col gap-1 border-l-2 pl-2.5">
                {turn.evidence.map((item, index) => (
                  <li key={index} className="text-primary break-all">
                    {evidenceLine(item)}
                  </li>
                ))}
              </ul>
            )}
          </Section>

          <Section title="실행 정보">
            <dl className="grid grid-cols-[auto_minmax(0,1fr)] items-baseline gap-x-6 gap-y-1.5">
              <InfoRow
                label="회차 기준"
                value={episodeBasisText(turn.episodeCut, turn.episodeCutBasis)}
              />
              <InfoRow label="모델" value={turn.model ?? NO_RECORD} />
              <InfoRow
                label="프롬프트 버전"
                value={turn.promptVersion ?? NO_RECORD}
                mono
              />
              <InfoRow label="턴 ID" value={`#${turn.turnId}`} mono />
              <dt className="text-secondary">추적 ID</dt>
              <dd className="flex flex-col items-start gap-1.5">
                {turn.traceId === null ? (
                  <span className="text-secondary">{NO_RECORD}</span>
                ) : (
                  <>
                    <span className={`${MONO} text-primary break-all`}>
                      {turn.traceId}
                    </span>
                    <span className="flex items-center gap-3">
                      <CopyButton value={turn.traceId} />
                      <a
                        href={datadogLogsUrl({
                          traceId: turn.traceId,
                          createdAt: turn.createdAt,
                          durationMs: turn.durationMs,
                        })}
                        target="_blank"
                        rel="noreferrer"
                        className={TEXT_LINK}
                      >
                        Datadog 로그 열기 ↗
                      </a>
                    </span>
                  </>
                )}
              </dd>
            </dl>
          </Section>
        </div>
      </div>
    </div>
  )
}

function Section({
  title,
  children,
}: {
  title: ReactNode
  children: ReactNode
}) {
  return (
    <section className="flex flex-col gap-2">
      <h3 className="text-secondary text-[12px] font-normal">{title}</h3>
      {children}
    </section>
  )
}

/** 이름 왼쪽 · 값 오른쪽 끝 한 줄 — 토큰·응답 시간. 「기록 없음」은 고정폭이 아니다. */
function Row({ label, value }: { label: ReactNode; value: string }) {
  return (
    <div className="flex items-baseline justify-between gap-4">
      <dt className="text-primary">{label}</dt>
      <dd
        className={
          value === NO_RECORD ? 'text-secondary' : `${MONO} text-primary`
        }
      >
        {value}
      </dd>
    </div>
  )
}

function InfoRow({
  label,
  value,
  mono = false,
}: {
  label: string
  value: string
  mono?: boolean
}) {
  return (
    <>
      <dt className="text-secondary">{label}</dt>
      <dd className={mono ? `${MONO} text-primary` : 'text-primary'}>
        {value}
      </dd>
    </>
  )
}

/** 「복사」 — 2초 동안 결과를 단추 글자로 보인다. 권한이 없으면 실패다(비보안 문맥 등). */
function CopyButton({ value }: { value: string }) {
  const [state, setState] = useState<'idle' | 'copied' | 'failed'>('idle')

  useEffect(() => {
    if (state === 'idle') return
    const timer = setTimeout(() => setState('idle'), COPY_NOTICE_MS)
    return () => clearTimeout(timer)
  }, [state])

  async function copy() {
    try {
      await navigator.clipboard.writeText(value)
      setState('copied')
    } catch {
      setState('failed')
    }
  }

  return (
    <button type="button" onClick={() => void copy()} className={SMALL_BUTTON}>
      {state === 'copied'
        ? '복사됨'
        : state === 'failed'
          ? '복사하지 못했어요'
          : '복사'}
    </button>
  )
}
