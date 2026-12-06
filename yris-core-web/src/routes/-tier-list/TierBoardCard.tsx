import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { Skeleton } from '@astryxdesign/core/Skeleton'
import { formatLastTurnTime } from '@/components/chat/chat-time'
import { useLanguage } from '@/hooks/use-language'
import type { TierBoardSummary } from '@/schemas/tier-list'
import { TIER_BG } from './TierLanes'
import { EyeIcon, HeartIcon } from './TierListIcons'

/** 카드 미리보기 줄 — S·A·B만(서버가 줄마다 앞에서 최대 4개를 준다). */
const PREVIEW_TIERS = ['S', 'A', 'B'] as const

/** 미리보기 칸 크기 — 휴대폰 폭은 작은 가로 카드(시안 ListMobile), 그 위는 격자 카드(ListPc). */
const CELL = 'h-5.5 w-4 rounded-xs sm:h-8.5 sm:w-6 sm:rounded-sm'

function Preview({ board }: { board: TierBoardSummary }) {
  return (
    <div
      aria-hidden
      className="bg-body flex shrink-0 flex-col gap-0.75 rounded-md p-1 sm:gap-1 sm:p-1.5"
    >
      {PREVIEW_TIERS.map((tier) => {
        const posters =
          board.preview.find((row) => row.tier === tier)?.posterUrls ?? []
        return (
          // 칸 수를 고정한 격자 — 포스터 수와 관계없이 미리보기 폭이 같아 휴대폰 카드의 제목 줄이 가지런하다.
          <div
            key={tier}
            className="grid grid-cols-[repeat(4,1rem)] items-center gap-0.75 sm:grid-cols-[repeat(5,1.5rem)] sm:gap-1"
          >
            <span
              className={`${TIER_BG[tier]} text-on-tier flex items-center justify-center text-[10px] font-bold sm:text-[13px] ${CELL}`}
            >
              {tier}
            </span>
            {posters.slice(0, 4).map((url, index) => (
              <img
                key={`${index}:${url}`}
                src={url}
                alt=""
                loading="lazy"
                className={`bg-cover-under-text object-cover ${CELL} ${index === 3 ? 'max-sm:hidden' : ''}`}
              />
            ))}
          </div>
        )
      })}
    </div>
  )
}

interface TierBoardCardProps {
  board: TierBoardSummary
  /** 지난 시간을 잰 기준 — 목록을 받은 시각이다(렌더 중에 시계를 읽지 않는다). */
  now: number
}

/** 목록 카드 — 카드 전체가 티어표 링크다. 추천순 기준은 화면에 쓰지 않는다(SPEC-FDH-392-board-web §2 「목록」). */
export function TierBoardCard({ board, now }: TierBoardCardProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const time = formatLastTurnTime(board.lastActiveAt, now, language)
  const isWatched = board.viewerCount > 0

  const content = (
    <>
      <Preview board={board} />
      <div className="flex min-w-0 flex-1 flex-col gap-1">
        <span
          data-clarity-mask="true"
          className="text-base leading-snug font-bold wrap-anywhere"
        >
          {board.title}
        </span>
        <span className="text-secondary flex flex-wrap gap-x-2.5 gap-y-0.5 text-xs sm:text-sm">
          {board.isPrivate && (
            <span className="text-primary flex items-center gap-1 font-bold">
              <EyeIcon isCrossed className="size-3.5" />
              {t('tierList.board.privateBadge')}
            </span>
          )}
          <span className="flex items-center gap-1.5">
            <span
              aria-hidden
              className={`size-1.5 rounded-full sm:size-2 ${isWatched ? 'bg-brand-coral' : 'bg-border-strong'}`}
            />
            {isWatched
              ? t('tierList.list.viewers', { count: board.viewerCount })
              : t('tierList.list.noViewers')}
          </span>
          <span className="flex items-center gap-1">
            <HeartIcon className="size-3.5" />
            <span className="sr-only">{t('tierList.list.likes')}</span>
            {board.likeCount}
          </span>
          <span>
            {time === null
              ? t('tierList.list.updatedJustNow')
              : t('tierList.list.updatedAt', { time })}
          </span>
        </span>
      </div>
    </>
  )
  const className =
    'bg-surface text-primary flex items-center gap-3 rounded-xl p-3 sm:flex-col sm:items-stretch sm:p-3.5'

  // 비공개 티어표는 전체 목록에 주소가 오지 않아 들어갈 수 없다 — 보이기만 한다.
  if (board.boardId === null) return <div className={className}>{content}</div>

  return (
    <Link
      to="/event/tierlists/$boardId"
      params={{ boardId: board.boardId }}
      className={`${className} hover:shadow-md`}
    >
      {content}
    </Link>
  )
}

/** 첫 쪽을 기다리는 동안의 카드 자리 8개. */
export function TierBoardCardSkeletons() {
  const { t } = useTranslation()
  return (
    <div role="status" aria-label={t('tierList.list.loading')} className={GRID}>
      {Array.from({ length: 8 }, (_, index) => (
        <div
          key={index}
          aria-hidden
          className="bg-surface flex flex-col gap-3 rounded-xl p-3.5"
        >
          <div className="h-20 sm:h-29">
            <Skeleton index={index} />
          </div>
          <div className="h-5 w-2/3">
            <Skeleton index={index} />
          </div>
        </div>
      ))}
    </div>
  )
}

/** 카드 격자 — 휴대폰 폭은 한 줄씩, 그 위는 260px 이상 칸을 채운다(시안 ListPc). */
export const GRID =
  'grid grid-cols-1 gap-2.5 sm:grid-cols-[repeat(auto-fill,minmax(16.25rem,1fr))] sm:gap-4'
