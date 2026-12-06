import { useTranslation } from 'react-i18next'
import { useKurumiName } from '../kurumi-name'
import { profileOfCharacter, type TradeCharacter } from './trade-characters'
import { useTradeFormat } from './trade-format'
import { resultKeyOf, type TradeRecord, type TradeTitle } from './trade-result'

const KEY = 'event.kurumi.trade'

/**
 * 결과 그림을 흑백으로 그리는 판 — 모치코·메부키·야스코의 청산. 쿠루미는 멘붕 그림이 따로 있어 그대로 둔다.
 */
export function isFadedResult(record: TradeRecord): boolean {
  return record.outcome === 'liquidated' && record.character !== 'kurumi'
}

/**
 * 칭호 문구 키 — 인물 덮어쓰기(`title.<칭호>.<인물>.name|desc`)가 먼저, 없으면 공용 `title.<칭호>.name|desc`.
 * 결과 카드·공유 카드·훈수 꼬리표와 무한 모드 차트의 등급 띠가 같이 쓴다. 쿠루미 덮어쓰기 키는 없어 쿠루미는 늘 공용이다.
 */
export function titleKeys(
  title: TradeTitle,
  character: TradeCharacter,
  part: 'name' | 'desc',
): string[] {
  return [
    `${KEY}.title.${title}.${character}.${part}`,
    `${KEY}.title.${title}.${part}`,
  ]
}

/**
 * 한 판 기록의 인물별 문구 — 결과 카드·공유 카드·훈수 꼬리표가 같이 쓴다. 칭호·결과 그림 대체 글·결과 통화
 * 한 줄은 인물 덮어쓰기 키(`….<인물>`)가 있으면 그것, 없으면 공용 키다(i18next 배열 키 폴백). 쿠루미 덮어쓰기
 * 키는 두지 않아 쿠루미 판은 예전 문구 그대로다.
 */
export function useTradeRecordText() {
  const { t } = useTranslation()
  const name = useKurumiName()
  const format = useTradeFormat()

  /** 인물 덮어쓰기 키 먼저, 없으면 공용 키. */
  const byCharacter = (record: TradeRecord, key: string) => [
    `${key}.${record.character}`,
    key,
  ]

  return {
    /** 인물 이름 — 쿠루미는 고른 이름(`useKurumiName`). */
    character: (character: TradeCharacter) =>
      t(`${KEY}.character.${character}.name`, { name }),
    titleName: (record: TradeRecord) =>
      t(titleKeys(record.title, record.character, 'name'), { name }),
    titleDesc: (record: TradeRecord) =>
      t(titleKeys(record.title, record.character, 'desc'), { name }),
    /** 통화쌍 · 레버리지 — 「파운드/엔 · 500배」. 쿠루미는 예전 「호주달러/엔 · 1000배」 그대로다. */
    pairTag: (record: TradeRecord) =>
      `${t(`${KEY}.pair.${profileOfCharacter(record.character).pair}`)} · ${format.leverage(record.leverage, record.mode)}`,
    imageAlt: (record: TradeRecord) =>
      t(byCharacter(record, `${KEY}.result.imageAlt.${record.outcome}`), {
        name,
      }),
    /** 결과 통화 한 줄 — 쿠루미 판은 모치코가, 모치코 판은 쿠루미가 건다. */
    call: (record: TradeRecord) =>
      t(byCharacter(record, `${KEY}.result.call.${resultKeyOf(record)}`), {
        name,
        peak: format.yen(record.peak),
      }),
  }
}
