import { useTranslation } from 'react-i18next'
import { useKurumiName } from '../kurumi-name'
import { SHARE_CARD_HOST, type ShareCard } from '../share/share-card'
import { resultArtOf } from './trade-art'
import { useTradeFormat } from './trade-format'
import { resultKeyOf, type TradeRecord } from './trade-result'
import { isFadedResult, useTradeRecordText } from './use-trade-record-text'

/**
 * 게임 1 결과의 공유 이미지 내용 — 결과 제목·멘붕/활짝 그림·레버리지, 칭호, 최고 잔고·버틴 시간. 쿠루미 판은
 * 인물 고르기 전과 같다. 다른 인물은 그림이 그 인물 얼굴(청산이면 흑백)이고 알약에 인물 이름이 붙는다.
 */
export function useTradeShareCard(record: TradeRecord): ShareCard {
  const { t } = useTranslation()
  const name = useKurumiName()
  const format = useTradeFormat()
  const text = useTradeRecordText()
  const isKurumi = record.character === 'kurumi'

  return {
    brand: t('event.kurumi.meta.title', { name }),
    eyebrow: `${t('event.kurumi.cover.gameTag', { number: 1 })} · ${t('event.kurumi.trade.title')}`,
    caption: t('event.kurumi.trade.result.mine'),
    image: resultArtOf(record.character, record.outcome),
    ...(isFadedResult(record) && { grayscale: true }),
    headline: t(`event.kurumi.trade.result.headline.${resultKeyOf(record)}`),
    headlineColor: record.outcome === 'rich' ? 'highlight' : 'secondary',
    tag: isKurumi
      ? text.pairTag(record)
      : `${text.character(record.character)} · ${text.pairTag(record)}`,
    box: {
      label: t('event.kurumi.trade.result.titleLabel'),
      text: text.titleName(record),
      detail: text.titleDesc(record),
    },
    stats: [
      {
        label: t('event.kurumi.trade.result.stat.peak'),
        value: format.yen(record.peak),
      },
      {
        label: t('event.kurumi.trade.result.stat.seconds'),
        value: t('event.kurumi.trade.result.secondsValue', {
          seconds: record.seconds,
        }),
      },
    ],
    cta: t('event.kurumi.shareCard.cta'),
    url: `${SHARE_CARD_HOST}/event/kurumi/trade`,
    credit: t('event.kurumi.shareCard.credit'),
  }
}
