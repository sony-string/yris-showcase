import { useRef } from 'react'
import { useTranslation } from 'react-i18next'
import type { CardTone } from '@/lib/cowatch/chat-screen/playback-card'
import { OpenArrowIcon, RefreshIcon } from './icons'
import { usePlaybackCard, type PlaybackCardView } from './use-playback-card'

/**
 * 재생 카드(SPEC-FDH-344-chat-web §2 「재생 카드」 · §3.3, 시안 CardStates). `full`은 휴대폰 배치·띄운 창의 펼친
 * 카드, `compact`는 입력하는 동안의 한 줄 카드, `large`는 PC 배치 왼쪽 열의 큰 카드다. 점 색과 글자를 함께
 * 쓴다(NFR-3).
 */

const DOT: Record<CardTone, string> = {
  ok: 'bg-success',
  warn: 'bg-warning',
  idle: 'bg-disabled',
}

const SIZE = {
  full: {
    section:
      'bg-elevated mx-3 mt-1 gap-1 rounded-lg py-3 pr-3 pl-4 shadow-[0_6px_20px_var(--color-shadow)]',
    status: 'text-[12.5px] leading-[18px]',
    time: 'text-[30px] leading-[38px]',
    button: 'h-11 gap-1.5 rounded-md pr-3.5 pl-3 text-sm',
    icon: 'size-4',
  },
  large: {
    section: 'bg-surface gap-1.5 rounded-lg px-6 py-[22px]',
    status: 'text-[13.5px] leading-5',
    time: 'text-[56px] leading-[64px]',
    button: 'h-12 gap-2 rounded-md pr-[18px] pl-4 text-[15px]',
    icon: 'size-[17px]',
  },
} as const

function statusColor(card: PlaybackCardView): string {
  if (card.highlighted) return 'text-brand-coral'
  return card.line.tone === 'warn' ? 'text-warning' : 'text-primary'
}

function Dot({ tone }: { tone: CardTone }) {
  return (
    <span aria-hidden className={`size-2 shrink-0 rounded-full ${DOT[tone]}`} />
  )
}

function CardButton({
  card,
  label,
  className,
  iconClassName,
}: {
  card: PlaybackCardView
  label: string
  className: string
  iconClassName: string
}) {
  const { t } = useTranslation()
  const { action } = card
  const base = `flex shrink-0 items-center justify-center font-bold whitespace-nowrap ${className}`
  if (action.kind === 'none') return null
  if (action.kind === 'reconnect') {
    return (
      <button
        type="button"
        onClick={card.reconnect}
        className={`${base} bg-accent-bg text-on-accent`}
      >
        <RefreshIcon className={iconClassName} />
        {t('cowatch.sync.button.reconnect')}
      </button>
    )
  }
  if (action.kind === 'off') {
    return (
      <button
        type="button"
        disabled
        aria-label={action.ariaLabel}
        className={`${base} bg-hover text-secondary`}
      >
        <OpenArrowIcon className={iconClassName} />
        {label}
      </button>
    )
  }
  return (
    <a
      href={action.href}
      target="_blank"
      rel="noopener"
      aria-label={action.ariaLabel}
      onClick={card.handleOpen}
      // 입력 중 접힌 카드에서 눌러도 입력창 포커스를 빼앗지 않는다 — 빠지면 카드가 펼쳐지며 자리가 밀린다.
      onMouseDown={(event) => event.preventDefault()}
      className={`${base} bg-accent-bg text-on-accent`}
    >
      <OpenArrowIcon className={iconClassName} />
      {label}
    </a>
  )
}

export function PlaybackCard({
  variant,
}: {
  variant: 'full' | 'compact' | 'large'
}) {
  const { t } = useTranslation()
  const ref = useRef<HTMLElement>(null)
  const card = usePlaybackCard(ref)
  const { line } = card
  const border = card.highlighted
    ? 'border-brand-coral'
    : variant === 'large'
      ? 'border-border'
      : 'border-border-elevated'

  if (variant === 'compact') {
    const text =
      line.row === 2 || line.row === 3
        ? card.status
        : [card.status, card.episode].filter(Boolean).join(' · ')
    return (
      <section
        ref={ref}
        aria-label={t('cowatch.chat.card.label')}
        className={`bg-elevated mx-3 mt-1 flex h-[52px] shrink-0 items-center gap-2 rounded-[14px] border pr-1 pl-3.5 whitespace-nowrap shadow-[0_6px_20px_var(--color-shadow)] ${border}`}
      >
        <Dot tone={line.tone} />
        {card.time !== null && (
          <b
            className={`text-[17px] font-bold tabular-nums ${card.isTimeDim ? 'text-secondary' : 'text-primary'}`}
          >
            {card.time}
          </b>
        )}
        <span className="text-secondary min-w-0 truncate text-[12.5px]">
          {text}
        </span>
        <span className="ml-auto" />
        <CardButton
          card={card}
          label={card.openShortLabel}
          className="h-11 min-w-11 gap-1 rounded-[11px] px-3 text-[13.5px]"
          iconClassName="size-4"
        />
      </section>
    )
  }

  const size = SIZE[variant]
  return (
    <section
      ref={ref}
      aria-label={t('cowatch.chat.card.label')}
      aria-busy={line.row === 0}
      className={`flex shrink-0 flex-col border ${border} ${size.section}`}
    >
      <p
        className={`text-secondary flex items-center gap-1.5 overflow-hidden whitespace-nowrap ${size.status}`}
      >
        <Dot tone={line.tone} />
        {card.status === null ? (
          <span aria-hidden className="bg-hover h-3 w-24 rounded-full" />
        ) : (
          <b className={`font-bold ${statusColor(card)}`}>{card.status}</b>
        )}
        {card.meta.map((part) => (
          <span key={part} className="min-w-0 truncate">
            <span aria-hidden>· </span>
            {part}
          </span>
        ))}
      </p>
      {line.row === 1 ? (
        <p className="text-primary pt-1 pb-0.5 text-[17px] font-bold">
          {card.endedTitle}
        </p>
      ) : (
        <div className="flex flex-wrap items-center gap-x-5 gap-y-3">
          <p
            role="timer"
            aria-label={t('cowatch.chat.card.timeLabel')}
            className={`min-w-0 flex-1 font-bold tracking-[-0.02em] tabular-nums ${size.time} ${card.isTimeDim ? 'text-secondary' : 'text-primary'}`}
          >
            {card.time ?? (
              <span
                aria-hidden
                className="bg-hover inline-block h-[0.8em] w-32 rounded-md align-middle"
              />
            )}
          </p>
          <CardButton
            card={card}
            label={card.openLabel}
            className={size.button}
            iconClassName={size.icon}
          />
        </div>
      )}
      {card.note !== null && (
        <p className={`text-secondary ${size.status}`}>{card.note}</p>
      )}
      {card.noLinkNote !== null && (
        <p className={`text-secondary ${size.status}`}>{card.noLinkNote}</p>
      )}
    </section>
  )
}
