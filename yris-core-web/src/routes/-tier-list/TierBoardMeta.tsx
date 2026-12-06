import { useEffect, useState, type Ref } from 'react'
import { josa } from 'es-hangul'
import { Trans, useTranslation } from 'react-i18next'
import { formatLastTurnTime } from '@/components/chat/chat-time'
import { useLanguage } from '@/hooks/use-language'
import type { Lane, TierItem } from '@/schemas/tier-list'
import type { LastMove, LiveStatus } from './tier-live'
import { ArrowRightIcon } from './TierListIcons'

/** 마지막 이동 줄의 지난 시간을 다시 재는 간격. */
const TICK_MS = 30_000

interface ViewerCountProps {
  count: number
  status: LiveStatus
}

/** 지금 보는 사람 수 — 1명 이상이면 강조색 점. 끊겨 다시 잇는 중이면 그 안내로 바꾼다. */
export function ViewerCount({ count, status }: ViewerCountProps) {
  const { t } = useTranslation()
  if (status === 'disconnected') {
    return (
      <span className="text-secondary flex items-center gap-1.5 font-medium">
        <span aria-hidden className="bg-border-strong size-2 rounded-full" />
        {t('tierList.board.reconnecting')}
      </span>
    )
  }
  return (
    <span className="text-primary flex items-center gap-1.5 font-medium">
      <span
        aria-hidden
        className={`size-2 rounded-full ${count > 0 ? 'bg-brand-coral' : 'bg-border-strong'}`}
      />
      {count > 0
        ? t('tierList.board.viewers', { count })
        : t('tierList.board.noViewers')}
    </span>
  )
}

/** 30초마다 다시 재는 「지금」 — 처음 값은 기준 시각이라 렌더 중에 시계를 읽지 않는다. */
function useNowSince(since: number): number {
  const [now, setNow] = useState(since)
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), TICK_MS)
    return () => clearInterval(timer)
  }, [])
  return Math.max(now, since)
}

interface MoveSentenceProps {
  by: string | null
  title: string
  lane: Lane
}

/** 이동 문장 — 「졸린펭귄님이 「체인소 맨」을 B로 옮겼어요」. */
export function MoveSentence({ by, title, lane }: MoveSentenceProps) {
  const { t } = useTranslation()
  return (
    <Trans
      i18nKey={
        lane === 'U'
          ? 'tierList.activity.toUnranked'
          : 'tierList.activity.toTier'
      }
      values={{
        by: by ?? t('tierList.board.someone'),
        title,
        eul: josa.pick(title, '을/를'),
        tier: lane,
      }}
      components={{ b: <b className="font-bold" /> }}
    />
  )
}

interface ActivityLineProps {
  lastMove: LastMove | null
  items: readonly TierItem[]
  /** PC는 지난 시간을 붙이고 판 모양으로 그린다(시안 Main), 휴대폰은 글줄 하나(BoardMobile). */
  isPhone: boolean
  /** 이 줄이 화면 밖으로 나갔는지 보는 자리 — 나가면 이동을 화면 위에 띄운다. */
  lineRef?: Ref<HTMLParagraphElement>
}

/** 마지막 이동 한 줄 — 「졸린펭귄님이 「체인소 맨」을 B로 옮겼어요」. 알림 영역은 늘 둔다. */
export function ActivityLine({
  lastMove,
  items,
  isPhone,
  lineRef,
}: ActivityLineProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const now = useNowSince(lastMove?.at ?? 0)
  const item =
    lastMove === null
      ? undefined
      : items.find((candidate) => candidate.id === lastMove.itemId)

  if (lastMove === null || item === undefined) {
    return <p ref={lineRef} role="status" className="sr-only" />
  }
  const sentence = (
    <MoveSentence by={lastMove.by} title={item.title} lane={lastMove.lane} />
  )
  if (isPhone) {
    return (
      <p
        ref={lineRef}
        role="status"
        className="text-secondary truncate text-sm"
      >
        {sentence}
      </p>
    )
  }
  const time =
    formatLastTurnTime(new Date(lastMove.at).toISOString(), now, language) ??
    t('tierList.time.justNow')
  return (
    <p
      ref={lineRef}
      role="status"
      className="bg-surface text-primary flex items-center gap-2 rounded-md px-4 py-2.5 text-base"
    >
      <ArrowRightIcon className="text-secondary size-4 shrink-0" />
      <span className="min-w-0">
        {sentence} · {time}
      </span>
    </p>
  )
}
