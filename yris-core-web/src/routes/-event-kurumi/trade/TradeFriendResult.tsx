import { useTranslation } from 'react-i18next'
import { KurumiButton } from '../KurumiButton'
import { KurumiComments } from '../KurumiComments'
import { KurumiDisclaimer, KurumiGuideCta } from '../KurumiGuideCta'
import { KurumiSourceNote } from '../KurumiFrame'
import { useTradeFormat } from './trade-format'
import type { TradeRecord } from './trade-result'
import { TradeResultCard } from './TradeResultCard'

interface TradeFriendResultProps {
  record: TradeRecord
  onTryMine: () => void
}

/**
 * 친구가 공유한 결과(`?r=`) — 「친구의 결과」 카드(공유에 실린 기록 셋: 최고 잔고·버틴 시간·레버리지)와 「나도
 * 도전」, 그 아래 Yris 1화 가이드 안내·고지·훈수 댓글. 「나도 도전」은 쿼리를 걷고 인트로로 간다.
 */
export function TradeFriendResult({
  record,
  onTryMine,
}: TradeFriendResultProps) {
  const { t } = useTranslation()
  const format = useTradeFormat()

  return (
    <>
      <section className="flex-1 px-4 pt-4 pb-3 md:pt-8">
        <div className="mx-auto flex w-full max-w-190 flex-col gap-3">
          <TradeResultCard
            record={record}
            caption={t('event.kurumi.trade.result.friend')}
            shouldFocus={false}
            stats={[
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
            ]}
          >
            <KurumiButton
              label={t('event.kurumi.trade.result.tryMine')}
              variant="primary"
              className="w-full md:w-auto md:self-start md:px-12"
              onClick={onTryMine}
            />
          </TradeResultCard>
          <KurumiGuideCta />
          <KurumiDisclaimer />
          <KurumiComments result={null} />
        </div>
      </section>
      <KurumiSourceNote />
    </>
  )
}
