import { useTranslation } from 'react-i18next'
import {
  TRADE_CHARACTER_PROFILES,
  type TradeCharacter,
} from './trade-characters'
import type { Leverage, TradeMode } from './trade-engine'

/**
 * 인물 덮어쓰기 키 — 쿠루미는 기존 키 하나만 본다(문구가 예전과 같게). 다른 인물은 `<키>.<인물>`이 있으면 그것,
 * 없으면 기존 키다(i18next 배열 키 폴백 — `t(characterKeys(…), { name })`).
 */
export function characterKeys(
  key: string,
  character: TradeCharacter,
): string[] {
  return character === 'kurumi' ? [key] : [`${key}.${character}`, key]
}

/**
 * 게임 숫자 표기 — 금액은 언어 문구(`…trade.yen`: 「{{amount}}엔」·「¥{{amount}}」)에 세 자리 쉼표 숫자를 넣고,
 * 환율은 인물 표의 소수 자릿수(엔 크로스 셋째 자리, 유로/달러 다섯째 자리), 시간은 「분:초」다. 무한 모드에서
 * 숫자가 아무리 커져도 줄여 적지 않는다 — 칸을 넘으면 넘는 대로 둔다.
 */
export function useTradeFormat() {
  const { t, i18n } = useTranslation()
  const numbers = new Intl.NumberFormat(i18n.language, {
    maximumFractionDigits: 0,
  })

  return {
    yen: (amount: number) =>
      t('event.kurumi.trade.yen', {
        amount: numbers.format(Math.max(0, Math.round(amount))),
      }),
    price: (price: number, digits = 3) => price.toFixed(digits),
    percent: (ratio: number) =>
      `${ratio >= 0 ? '+' : '−'}${Math.abs(ratio * 100).toFixed(1)}%`,
    leverage: (leverage: Leverage, mode: TradeMode) =>
      t(
        mode === 'endless'
          ? 'event.kurumi.trade.board.endlessTag'
          : 'event.kurumi.trade.board.leverageTag',
        { leverage },
      ),
    /** 통화쌍 이름 — 쿠루미는 예전 키(`board.pair`), 다른 인물은 인물 표의 통화쌍(`pair.<id>`). */
    pair: (character: TradeCharacter) =>
      character === 'kurumi'
        ? t('event.kurumi.trade.board.pair')
        : t(
            `event.kurumi.trade.pair.${TRADE_CHARACTER_PROFILES[character].pair}`,
          ),
    clock: (seconds: number) => {
      const whole = Math.max(0, Math.floor(seconds))
      return `${Math.floor(whole / 60)}:${String(whole % 60).padStart(2, '0')}`
    },
  }
}
