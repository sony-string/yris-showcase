import { useTranslation } from 'react-i18next'
import { useKurumiName } from '../kurumi-name'
import {
  BODY_FONT,
  CARD,
  DISPLAY_FONT,
  FOCUS_RING,
  HEAVY_FONT,
  PRESS,
  STRONG_FONT,
} from '../kurumi-theme'
import { CHARACTER_FACE_ART, MODE_ART } from './trade-art'
import {
  TRADE_CHARACTER_PROFILES,
  type TradeCharacter,
} from './trade-characters'
import type { Leverage, TradeMode } from './trade-engine'
import { characterKeys } from './trade-format'
import { TradeModePick } from './TradeModePick'
import { useScreenFocus } from './use-screen-focus'

/** 보기마다 딱지 색 — 25배 청록 · 100배 노랑 · 500배 연분홍 · 1000배 핑크. */
const TAG_TONE: Record<Leverage, string> = {
  25: 'bg-(--ku-secondary)',
  100: 'bg-(--ku-highlight)',
  500: 'bg-(--ku-stripe)',
  1000: 'bg-(--ku-primary)',
}

interface TradeLeveragePickProps {
  character: TradeCharacter
  mode: TradeMode
  shouldFocus: boolean
  onModeChange: (mode: TradeMode) => void
  onPick: (leverage: Leverage) => void
  onCharacterChange: () => void
}

/**
 * 레버리지 고르기 — 위에서 모드(3분 승부·무한 모드)를 고르고 아래 보기 중 하나를 누르면 바로 거래가 시작된다.
 * 보기는 고른 인물의 레버리지뿐이다 — 쿠루미·모치코는 셋, 원작대로 고정인 인물(메부키·야스코)은 한 장이고 제목·
 * 설명도 「이미 정해져 있어요」 쪽이다. 1000배는 「쿠루미 모드」라 얼굴이 붙는다(다른 인물은 그 인물 얼굴, 고정
 * 인물의 한 장에도 얼굴). 보기 설명은 모드마다 다르다(무한 모드에는 판 길이가 없다). 맨 위 「인물 바꾸기」는 인물
 * 고르기로 돌아간다(누르는 칸 높이 44px).
 */
export function TradeLeveragePick({
  character,
  mode,
  shouldFocus,
  onModeChange,
  onPick,
  onCharacterChange,
}: TradeLeveragePickProps) {
  const { t } = useTranslation()
  const headingRef = useScreenFocus<HTMLHeadingElement>(shouldFocus)
  const leverages = TRADE_CHARACTER_PROFILES[character].leverages
  const isFixed = leverages.length === 1

  return (
    <section
      aria-labelledby="kurumi-trade-leverage-title"
      className={`flex-1 px-4 pt-5 pb-8 md:pt-10 ${BODY_FONT}`}
    >
      <div className="mx-auto flex w-full max-w-190 flex-col gap-4 md:gap-5">
        <button
          type="button"
          onClick={onCharacterChange}
          className={`inline-flex min-h-11 items-center gap-1 self-start rounded-full border-2 border-(--ku-ink) bg-(--ku-surface) px-4 text-sm leading-none text-(--ku-ink) shadow-(--ku-shadow-3) ${STRONG_FONT} ${FOCUS_RING} ${PRESS}`}
        >
          <span aria-hidden="true">←</span>
          {t('event.kurumi.trade.character.change')}
        </button>
        <div className="flex flex-col gap-1.5">
          <h1
            id="kurumi-trade-leverage-title"
            ref={headingRef}
            tabIndex={-1}
            className={`m-0 text-[28px] leading-[1.25] text-(--ku-ink) outline-none md:text-[32px] ${DISPLAY_FONT}`}
          >
            {t(
              isFixed
                ? 'event.kurumi.trade.leverage.titleFixed'
                : 'event.kurumi.trade.leverage.title',
            )}
          </h1>
          <p className="m-0 text-sm leading-normal font-medium break-keep text-(--ku-ink)">
            {t(
              isFixed
                ? 'event.kurumi.trade.leverage.leadFixed'
                : 'event.kurumi.trade.leverage.lead',
            )}
          </p>
        </div>
        <TradeModePick
          character={character}
          mode={mode}
          onChange={onModeChange}
        />
        <ul
          className={`m-0 grid list-none grid-cols-1 gap-3 p-0 md:gap-4 ${isFixed ? '' : 'md:grid-cols-3'}`}
        >
          {leverages.map((leverage) => (
            <li key={leverage} className="flex">
              <LeverageOption
                character={character}
                leverage={leverage}
                mode={mode}
                hasArt={leverage === 1000 || isFixed}
                isFixed={isFixed}
                onPick={onPick}
              />
            </li>
          ))}
        </ul>
      </div>
    </section>
  )
}

interface LeverageOptionProps {
  character: TradeCharacter
  leverage: Leverage
  mode: TradeMode
  /** 오른쪽에 얼굴을 붙이나 — 아니면 화살표 동그라미. */
  hasArt: boolean
  /** 원작대로 고정인 인물의 한 장 — 설명이 인물 문구다. */
  isFixed: boolean
  onPick: (leverage: Leverage) => void
}

function LeverageOption({
  character,
  leverage,
  mode,
  hasArt,
  isFixed,
  onPick,
}: LeverageOptionProps) {
  const { t } = useTranslation()
  const name = useKurumiName()
  const isEndless = mode === 'endless'
  const label = t(`event.kurumi.trade.leverage.${leverage}.name`)
  const tag = t(
    characterKeys(`event.kurumi.trade.leverage.${leverage}.tag`, character),
    { name },
  )
  const desc = isFixed
    ? t(
        `event.kurumi.trade.character.${character}.${isEndless ? 'leverageEndlessDesc' : 'leverageDesc'}`,
      )
    : t(
        `event.kurumi.trade.leverage.${leverage}.${isEndless ? 'endlessDesc' : 'desc'}`,
      )

  return (
    <button
      type="button"
      aria-label={`${label} · ${tag} · ${desc}`}
      onClick={() => onPick(leverage)}
      className={`flex min-h-24 flex-1 items-center justify-between gap-3 px-4 py-3 text-left ${CARD} ${FOCUS_RING} ${PRESS}`}
    >
      <span className="flex min-w-0 flex-col items-start gap-1.5">
        <span className="flex flex-wrap items-center gap-2">
          <span
            className={`text-[30px] leading-none tabular-nums ${HEAVY_FONT}`}
          >
            {label}
          </span>
          <span
            className={`rounded-md border-2 border-(--ku-ink) px-1.5 py-0.5 text-xs leading-none font-extrabold ${TAG_TONE[leverage]}`}
          >
            {tag}
          </span>
        </span>
        <span className="text-sm leading-snug font-bold text-(--ku-ink-soft)">
          {desc}
        </span>
      </span>
      {hasArt ? (
        <img
          src={
            character === 'kurumi' ? MODE_ART : CHARACTER_FACE_ART[character]
          }
          alt=""
          width={360}
          height={360}
          className="size-16 shrink-0 rounded-xl border-2 border-(--ku-ink) object-cover"
        />
      ) : (
        <span
          aria-hidden="true"
          className={`flex size-8 shrink-0 items-center justify-center rounded-full border-2 border-(--ku-ink) text-sm ${TAG_TONE[leverage]}`}
        >
          →
        </span>
      )}
    </button>
  )
}
