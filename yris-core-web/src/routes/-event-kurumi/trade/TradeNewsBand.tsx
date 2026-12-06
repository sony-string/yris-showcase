import { useEffect, useRef } from 'react'
import { useTranslation } from 'react-i18next'
import { useKurumiName } from '../kurumi-name'
import { BODY_FONT, HEAVY_FONT } from '../kurumi-theme'
import type { TradeCharacter } from './trade-characters'
import type { Headline } from './trade-engine'
import { characterKeys } from './trade-format'
import { play } from './trade-fx'

/** 새 속보 — 빨강 섬광이 번진다. */
const NEWS_FLASH: Keyframe[] = [{ opacity: 1 }, { opacity: 0 }]
const NEWS_FLASH_TIMING: KeyframeAnimationOptions = {
  duration: 600,
  easing: 'ease-out',
}
/** 값이 튀는 순간 — 하얀 섬광이 두 번 터지고 띠가 톡 커졌다 돌아온다. */
const SHOCK_FLASH: Keyframe[] = [
  { opacity: 1 },
  { opacity: 0.1, offset: 0.3 },
  { opacity: 0.9, offset: 0.45 },
  { opacity: 0 },
]
const SHOCK_FLASH_TIMING: KeyframeAnimationOptions = {
  duration: 520,
  easing: 'ease-out',
}
const SHOCK_POP: Keyframe[] = [
  { transform: 'scale(1)' },
  { transform: 'scale(1.06)', offset: 0.25 },
  { transform: 'scale(1)' },
]
const SHOCK_POP_TIMING: KeyframeAnimationOptions = {
  duration: 360,
  easing: 'ease-out',
}

interface TradeNewsBandProps {
  character: TradeCharacter
  headline: Headline | null
  /** 값이 크게 튄 틱 — 띠가 하얗게 번쩍인다. */
  shockTick: number | null
  isReducedMotion: boolean
}

/**
 * 속보 띠 — 먹 바탕에 노랑 「속보」 딱지와 한 줄(넘치면 두 줄) 기사. 새 속보가 뜨면 빨강으로 번쩍이고, 값이 튀는
 * 순간엔 하얗게 두 번 번쩍이며 톡 커진다(움직임 줄이기면 안 번쩍인다). 화면 읽기는 `TradeAnnouncer`가 따로
 * 읽어 준다.
 *
 * 기사는 인물 덮어쓰기가 있으면 그것이다(`news.<id>.<인물>` — 그 인물 통화쌍 소재). 메부키 판에서 메부키가 방향을
 * 외친 속보(`headline.call`)는 오른쪽 끝에 「메부키: 오른다」·「메부키: 내린다」 딱지가 붙는다(열에 여덟은 반대로 간다).
 */
export function TradeNewsBand({
  character,
  headline,
  shockTick,
  isReducedMotion,
}: TradeNewsBandProps) {
  const { t } = useTranslation()
  const name = useKurumiName()
  const bandRef = useRef<HTMLDivElement>(null)
  const redRef = useRef<HTMLSpanElement>(null)
  const whiteRef = useRef<HTMLSpanElement>(null)
  const headlineTick = headline?.tick ?? null
  const isRocket = headline?.id === 'rocket'
  const call = headline?.call

  useEffect(() => {
    if (headlineTick === null || isReducedMotion) return
    const animation = play(redRef.current, NEWS_FLASH, NEWS_FLASH_TIMING)
    return () => animation?.cancel()
  }, [headlineTick, isReducedMotion])

  useEffect(() => {
    if (shockTick === null || isReducedMotion) return
    play(whiteRef.current, SHOCK_FLASH, SHOCK_FLASH_TIMING)
    play(bandRef.current, SHOCK_POP, SHOCK_POP_TIMING)
  }, [shockTick, isReducedMotion])

  return (
    <div
      ref={bandRef}
      className={`relative flex min-h-12 items-center gap-2.5 overflow-hidden rounded-[14px] border-2 border-(--ku-ink) bg-(--ku-ink) px-3 py-1.5 text-(--ku-surface) ${BODY_FONT}`}
    >
      <span
        ref={redRef}
        aria-hidden="true"
        className="pointer-events-none absolute inset-0 bg-(--ku-danger) opacity-0"
      />
      <span
        className={`relative shrink-0 rounded-md px-1.5 py-1 text-xs leading-none text-(--ku-ink) ${isRocket ? 'bg-(--ku-primary)' : 'bg-(--ku-highlight)'} ${HEAVY_FONT}`}
      >
        {isRocket
          ? t('event.kurumi.trade.board.rocketTag')
          : t('event.kurumi.trade.board.newsTag')}
      </span>
      <p className="relative m-0 line-clamp-2 text-[13px] leading-snug font-bold break-keep md:text-sm">
        {headline === null
          ? t('event.kurumi.trade.board.waiting')
          : t(
              characterKeys(
                `event.kurumi.trade.news.${headline.id}`,
                character,
              ),
              {
                name,
              },
            )}
      </p>
      {call !== undefined && (
        <span
          data-call={call === 1 ? 'up' : 'down'}
          className={`relative ml-auto shrink-0 rounded-full border-2 border-(--ku-surface) px-2 py-1 text-xs leading-none whitespace-nowrap text-(--ku-ink) ${call === 1 ? 'bg-(--ku-primary)' : 'bg-(--ku-secondary)'} ${HEAVY_FONT}`}
        >
          {t(`event.kurumi.trade.board.prophecy.${call === 1 ? 'up' : 'down'}`)}
          <span aria-hidden="true"> {call === 1 ? '↑' : '↓'}</span>
        </span>
      )}
      <span
        ref={whiteRef}
        aria-hidden="true"
        className="pointer-events-none absolute inset-0 bg-(--ku-surface) opacity-0"
      />
    </div>
  )
}
