import type { KeyboardEvent, PointerEvent } from 'react'
import { Trans, useTranslation } from 'react-i18next'
import { EpisodeStripCount, type RollDirection } from './EpisodeStripCount'
import { LANDING_ACCENT } from './landing-accent'

/** 손잡이를 움직이는 쪽이 주는 조작 — 없으면 손잡이는 정적 표시다. */
export interface EpisodeStripHandleControl {
  onKeyDown: (event: KeyboardEvent<HTMLDivElement>) => void
  onPointerDown: (event: PointerEvent<HTMLDivElement>) => void
  onPointerMove: (event: PointerEvent<HTMLDivElement>) => void
  onPointerUp: (event: PointerEvent<HTMLDivElement>) => void
  isDragging: boolean
}

interface EpisodeStripHandleProps {
  /** 손잡이 선의 x(띠 왼쪽 끝 기준 px). */
  left: number
  episode: number
  max: number
  /** 슬라이더 이름 — 「여기까지 봤어요」. */
  label: string
  direction: RollDirection
  control?: EpisodeStripHandleControl
}

const WATCHED = LANDING_ACCENT.watched

/**
 * 「여기까지 봤어요」 손잡이 — 본 회차 바로 뒤 틈에 선 세로 선, 그 위 「N화까지」 깃발, 아래 레일 위 손잡이 알.
 *
 * 조작 가능하면 깃발이 ARIA 슬라이더다(← → 한 화씩 · Home/End · PageUp/PageDown 다섯 화씩). 깃발이나
 * 알을 잡고 끌면 가장 가까운 회차 틈으로 붙는다. 정적이면 깃발은 그냥 글씨다.
 * 위치는 `left` 전환으로 미끄러진다(움직임 줄이기면 즉시).
 */
export function EpisodeStripHandle({
  left,
  episode,
  max,
  label,
  direction,
  control,
}: EpisodeStripHandleProps) {
  const { t } = useTranslation()

  const glide =
    control?.isDragging === true
      ? ''
      : 'transition-[left] duration-240 ease-out motion-reduce:transition-none'
  const grab =
    control === undefined
      ? ''
      : `touch-none ${control.isDragging ? 'cursor-grabbing' : 'cursor-grab'}`
  const count = (
    <Trans
      t={t}
      i18nKey="landing.strip.upTo"
      values={{ n: episode }}
      components={{
        num: <EpisodeStripCount value={episode} direction={direction} />,
      }}
    />
  )

  return (
    <div
      className={`absolute top-0 bottom-0 z-10 w-0 ${glide}`}
      style={{ left }}
      onPointerDown={control?.onPointerDown}
      onPointerMove={control?.onPointerMove}
      onPointerUp={control?.onPointerUp}
      onPointerCancel={control?.onPointerUp}
    >
      <span
        aria-hidden
        className={`absolute top-0 bottom-2.5 left-0 w-0.5 -translate-x-1/2 rounded-full ${WATCHED.solid}`}
      />
      {control === undefined ? (
        <div
          className={`text-on-accent absolute top-0 right-0 flex h-8 items-center rounded-sm rounded-tr-none px-3 text-base font-bold whitespace-nowrap ${WATCHED.solid}`}
        >
          {count}
        </div>
      ) : (
        <div
          role="slider"
          tabIndex={0}
          aria-label={label}
          aria-valuemin={1}
          aria-valuemax={max}
          aria-valuenow={episode}
          aria-valuetext={t('landing.strip.valueText', { n: episode })}
          onKeyDown={control.onKeyDown}
          className={`text-on-accent absolute top-0 right-0 flex h-8 items-center rounded-sm rounded-tr-none px-3 text-base font-bold whitespace-nowrap shadow-md focus-visible:outline-2 focus-visible:outline-offset-2 ${WATCHED.solid} ${WATCHED.ring} ${grab}`}
        >
          {count}
        </div>
      )}
      <span
        aria-hidden
        className={`ring-surface absolute bottom-0.75 left-0 size-3.5 -translate-x-1/2 rounded-full ring-2 ${WATCHED.solid} ${grab}`}
      />
    </div>
  )
}
