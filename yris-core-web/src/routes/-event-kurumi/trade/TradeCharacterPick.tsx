import { useTranslation } from 'react-i18next'
import { useKurumiName } from '../kurumi-name'
import {
  BODY_FONT,
  CAPTION,
  CARD,
  DISPLAY_FONT,
  FOCUS_RING,
  HEAVY_FONT,
  PRESS,
} from '../kurumi-theme'
import { CHARACTER_FACE_ART } from './trade-art'
import {
  TRADE_CHARACTER_PROFILES,
  TRADE_CHARACTERS,
  type TradeCharacter,
} from './trade-characters'
import { useTradeFormat } from './trade-format'
import { useScreenFocus } from './use-screen-focus'

interface TradeCharacterPickProps {
  shouldFocus: boolean
  onPick: (character: TradeCharacter) => void
}

/**
 * 인물 고르기 — 「누구 돈으로 굴려 볼래?」 아래 카드 넷(휴대폰 1열·데스크톱 2열). 카드 전체가 버튼 하나이고,
 * 누르면 그 인물의 레버리지 화면으로 간다. 이름표는 이름·시드·통화쌍·레버리지·목표·특수 능력을 한 줄로 읽는다
 * (카드 속 그림은 장식).
 */
export function TradeCharacterPick({
  shouldFocus,
  onPick,
}: TradeCharacterPickProps) {
  const { t } = useTranslation()
  const headingRef = useScreenFocus<HTMLHeadingElement>(shouldFocus)

  return (
    <section
      aria-labelledby="kurumi-trade-character-title"
      className={`flex-1 px-4 pt-5 pb-8 md:pt-10 ${BODY_FONT}`}
    >
      <div className="mx-auto flex w-full max-w-190 flex-col gap-4 md:gap-5">
        <div className="flex flex-col gap-1.5">
          <h1
            id="kurumi-trade-character-title"
            ref={headingRef}
            tabIndex={-1}
            className={`m-0 text-[28px] leading-[1.25] text-(--ku-ink) outline-none md:text-[32px] ${DISPLAY_FONT}`}
          >
            {t('event.kurumi.trade.character.title')}
          </h1>
          <p className="m-0 text-sm leading-normal font-medium break-keep text-(--ku-ink)">
            {t('event.kurumi.trade.character.lead')}
          </p>
        </div>
        <ul className="m-0 grid list-none grid-cols-1 gap-3 p-0 md:grid-cols-2 md:gap-4">
          {TRADE_CHARACTERS.map((character) => (
            <li key={character} className="flex">
              <CharacterCard character={character} onPick={onPick} />
            </li>
          ))}
        </ul>
      </div>
    </section>
  )
}

/** 카드 글 — 이름·시드·통화쌍(레버리지 포함)·목표·특수 능력과 그 설명. 이름표도 이 순서로 읽는다. */
function useCharacterCopy(character: TradeCharacter) {
  const { t } = useTranslation()
  const name = useKurumiName()
  const format = useTradeFormat()
  const key = `event.kurumi.trade.character.${character}`
  const copy = {
    name: t(`${key}.name`, { name }),
    seed: t(`${key}.seed`),
    target: t('event.kurumi.trade.character.target', {
      amount: format.yen(TRADE_CHARACTER_PROFILES[character].target),
    }),
    pair: t(`${key}.pair`),
    ability: t(`${key}.ability`, { name }),
    abilityDesc: t(`${key}.abilityDesc`),
  }
  return {
    ...copy,
    label: `${copy.name} · ${copy.seed} · ${copy.pair} · ${copy.target} · ${copy.ability}: ${copy.abilityDesc}`,
  }
}

interface CardProps {
  character: TradeCharacter
  onPick: (character: TradeCharacter) => void
}

function CharacterCard({ character, onPick }: CardProps) {
  const copy = useCharacterCopy(character)

  return (
    <button
      type="button"
      aria-label={copy.label}
      onClick={() => onPick(character)}
      className={`flex flex-1 items-start gap-3 p-3.5 text-left ${CARD} ${FOCUS_RING} ${PRESS}`}
    >
      <img
        src={CHARACTER_FACE_ART[character]}
        alt=""
        width={320}
        height={320}
        className="size-20 shrink-0 rounded-2xl border-2 border-(--ku-ink) bg-(--ku-bg) object-cover md:size-22"
      />
      <CardBody copy={copy} />
    </button>
  )
}

interface CardBodyProps {
  copy: ReturnType<typeof useCharacterCopy>
}

function CardBody({ copy }: CardBodyProps) {
  return (
    <span className="relative flex min-w-0 flex-1 flex-col items-start gap-1.5">
      <span className="flex flex-wrap items-baseline gap-x-2 gap-y-0.5">
        <span className={`text-xl leading-tight ${HEAVY_FONT}`}>
          {copy.name}
        </span>
        <span className="text-sm leading-tight font-extrabold tabular-nums">
          {copy.seed}
        </span>
      </span>
      {/* 통화쌍·레버리지와 목표는 줄을 나눈다 — 한 줄에 이으면 좁은 화면에서 「·」가 줄 끝에 남는다. */}
      <span className={`flex flex-col break-keep ${CAPTION}`}>
        <span>{copy.pair}</span>
        <span className="whitespace-nowrap">{copy.target}</span>
      </span>
      <span className="flex flex-wrap items-baseline gap-x-1.5 gap-y-1 text-[13px] leading-snug font-bold break-keep text-(--ku-ink-soft)">
        <span className="rounded-md border-2 border-(--ku-ink) bg-(--ku-secondary) px-1.5 py-0.5 text-xs leading-none font-extrabold text-(--ku-ink)">
          {copy.ability}
        </span>
        {copy.abilityDesc}
      </span>
    </span>
  )
}
