import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { CAPTION, HEAVY_FONT } from '../kurumi-theme'
import type { TradeCharacter } from './trade-characters'
import { TRADE_MODES, type TradeMode } from './trade-engine'
import { characterKeys } from './trade-format'

interface TradeModePickProps {
  character: TradeCharacter
  mode: TradeMode
  onChange: (mode: TradeMode) => void
}

/** 고른 칸 노랑 + 카드 그림자, 안 고른 칸 흰 바탕 — 칸 전체가 라디오의 이름표다. */
const OPTION = `flex h-full cursor-pointer flex-col gap-1 rounded-2xl border-2 border-(--ku-ink) bg-(--ku-surface) px-3 py-2.5 peer-checked:bg-(--ku-highlight) peer-checked:shadow-(--ku-shadow-3) peer-focus-visible:outline-3 peer-focus-visible:outline-offset-2 peer-focus-visible:outline-(--ku-secondary)`

/**
 * 모드 고르기 — 「3분 승부」·「무한 모드」 둘 중 하나(기본은 3분 승부). 고르기만 하고 시작은 아래 레버리지 보기가
 * 한다. 방향키·화면 읽기가 그대로 되도록 기본 라디오를 쓴다. 설명의 목표 금액은 인물 덮어쓰기 문구다(모치코
 * 「1억 엔」) — 목표가 2,000만 엔인 인물은 쿠루미 문구 그대로다.
 */
export function TradeModePick({
  character,
  mode,
  onChange,
}: TradeModePickProps) {
  const { t } = useTranslation()
  const name = useId()

  return (
    <fieldset className="m-0 grid min-w-0 grid-cols-2 gap-2.5 border-0 p-0 md:gap-3">
      <legend className="sr-only">{t('event.kurumi.trade.mode.label')}</legend>
      {TRADE_MODES.map((option) => (
        <label key={option} className="relative block min-w-0">
          <input
            type="radio"
            name={name}
            aria-labelledby={`${name}-${option}`}
            aria-describedby={`${name}-${option}-desc`}
            value={option}
            checked={option === mode}
            onChange={() => onChange(option)}
            className="peer sr-only"
          />
          <span className={OPTION}>
            <span
              id={`${name}-${option}`}
              className={`text-base leading-tight ${HEAVY_FONT}`}
            >
              {t(`event.kurumi.trade.mode.${option}.name`)}
            </span>
            <span
              id={`${name}-${option}-desc`}
              className={`break-keep ${CAPTION}`}
            >
              {t(
                characterKeys(
                  `event.kurumi.trade.mode.${option}.desc`,
                  character,
                ),
              )}
            </span>
          </span>
        </label>
      ))}
    </fieldset>
  )
}
