import { useState } from 'react'
import { Link } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import { Badge } from '@astryxdesign/core/Badge'
import { Button } from '@astryxdesign/core/Button'
import { factUsageQueryOptions } from '@/api/fact-list'
import { describeBlockType } from '@/components/review/block-types'
import { viewSearchOfKey } from '@/components/review/fact-link'
import { statusBadgeVariant } from '@/components/review/status-display'
import type { Fact } from '@/schemas/fact-list'
import { describeUseKind } from './fact-display'
import {
  FACT_LIST_MESSAGES,
  usageSummary,
  usageUnknownSummary,
} from './messages'

interface FactUsageProps {
  animeId: number
  block: string
  fact: Fact
  /** 반복 단추 이름의 앞머리 — 「7화 Eren Yeager」(같은 키 사실은 순번까지). */
  factName: string
}

/** 블록 뷰 안의 쓰임이 있으면 첫 경계를 그 블록 뷰로 잇는다(시즌 제목만이면 링크 없음). */
function linksFirstBoundary(fact: Fact) {
  return fact.usage.useKinds.some(
    (kind) => kind === 'card' || kind === 'compacted',
  )
}

/**
 * 쓰인 뷰 — 요약 줄은 목록 응답으로 늘 그리고, 펼치면 그때 쓰인 뷰를 읽어 뷰마다 블록 뷰로
 * 가는 링크를 그린다. 출처 기록이 없는 뷰가 있으면 「미노출」이라 말하지 않는다.
 */
export function FactUsage({ animeId, block, fact, factName }: FactUsageProps) {
  const [isOpen, setIsOpen] = useState(false)
  const { viewCount, firstBoundary, useKinds, unknownViewCount } = fact.usage
  const kinds = useKinds.map(describeUseKind).join(', ')
  const animeIdParam = String(animeId)

  return (
    <div className="flex flex-col gap-1.5 text-[12.5px]">
      {viewCount > 0 && (
        <div className="flex flex-wrap items-center gap-2">
          <p className="text-secondary">
            {linksFirstBoundary(fact) && firstBoundary !== null ? (
              <>
                {`뷰 ${viewCount}개 · `}
                <Link
                  to="/anime/$animeId/blocks/views"
                  params={{ animeId: animeIdParam }}
                  search={{ boundary: firstBoundary, block }}
                  className="text-brand-coral font-bold"
                >
                  첫 경계 {firstBoundary}화
                </Link>
                {kinds && ` · ${kinds}`}
              </>
            ) : (
              usageSummary(viewCount, firstBoundary, kinds)
            )}
          </p>
          <Button
            variant="secondary"
            size="sm"
            label={isOpen ? '쓰인 뷰 접기' : '쓰인 뷰 보기'}
            aria-label={`${factName} 쓰인 뷰 ${isOpen ? '접기' : '보기'}`}
            aria-expanded={isOpen}
            onClick={() => setIsOpen((previous) => !previous)}
          />
        </div>
      )}
      {viewCount === 0 && unknownViewCount === 0 && (
        <p className="text-secondary">
          {FACT_LIST_MESSAGES.unusedChatbotReads}
        </p>
      )}
      {unknownViewCount > 0 && (
        <p className="text-secondary">
          {usageUnknownSummary(unknownViewCount)}
        </p>
      )}
      {isOpen && (
        <UsageList
          animeId={animeId}
          block={block}
          fact={fact}
          factName={factName}
        />
      )}
    </div>
  )
}

function UsageList({ animeId, block, fact, factName }: FactUsageProps) {
  const { data, isPending, isError, refetch } = useQuery(
    factUsageQueryOptions(animeId, {
      episode: fact.episode,
      block,
      foldKey: fact.foldKey,
    }),
  )
  const animeIdParam = String(animeId)

  if (isPending) {
    return <p className="text-secondary">{FACT_LIST_MESSAGES.loadingShort}</p>
  }
  if (isError) {
    return (
      <div className="flex items-center gap-2">
        <p className="text-secondary">{FACT_LIST_MESSAGES.usageLoadFailed}</p>
        <Button
          variant="secondary"
          size="sm"
          label="다시 시도"
          aria-label={`${factName} 사실 쓰인 뷰 다시 시도`}
          onClick={() => {
            void refetch()
          }}
        />
      </div>
    )
  }

  return (
    <div className="flex flex-col gap-1.5">
      <ul aria-label={`${factName} 쓰인 뷰`} className="flex flex-col gap-1">
        {data.items.map((item) => {
          const lang = item.lang.toUpperCase()
          const blockName = describeBlockType(item.blockType)
          return (
            <li
              key={item.viewKey}
              className="flex flex-wrap items-center gap-2"
            >
              {/* 사실 블록이 아니라 그 뷰의 블록으로 간다 — 시즌 제목은 시즌 요약에 놓인다. */}
              <Link
                to="/anime/$animeId/blocks/views"
                params={{ animeId: animeIdParam }}
                search={{
                  boundary: item.boundary,
                  lang: item.lang,
                  block: item.blockType,
                }}
                aria-label={`${item.boundary}화 ${lang} ${blockName} 뷰 열기`}
                className="text-brand-coral font-bold"
              >
                {`${item.boundary}화 · ${lang} · ${blockName}`}
              </Link>
              <Badge
                variant={statusBadgeVariant(item.status)}
                label={item.status}
              />
              {item.adminEdited && (
                <Badge variant="info" label={FACT_LIST_MESSAGES.adminEdited} />
              )}
              <span className="text-secondary">
                {item.useKinds.map(describeUseKind).join(', ')}
              </span>
            </li>
          )
        })}
      </ul>
      {data.unknownViews.length > 0 && (
        <div className="flex flex-col gap-1">
          <p className="text-secondary">{FACT_LIST_MESSAGES.usageUnrecorded}</p>
          <ul className="flex flex-col gap-1">
            {data.unknownViews.map((view) => {
              const search = viewSearchOfKey(view.viewKey)
              return (
                <li key={view.viewKey} className="flex items-center gap-2">
                  {search ? (
                    <Link
                      to="/anime/$animeId/blocks/views"
                      params={{ animeId: animeIdParam }}
                      search={search}
                      className="text-brand-coral"
                    >
                      {view.viewKey}
                    </Link>
                  ) : (
                    <span className="text-primary">{view.viewKey}</span>
                  )}
                  <Badge
                    variant={statusBadgeVariant(view.status)}
                    label={view.status}
                  />
                </li>
              )
            })}
          </ul>
        </div>
      )}
    </div>
  )
}
