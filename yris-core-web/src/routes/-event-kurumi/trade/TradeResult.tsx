import { useTranslation } from 'react-i18next'
import { KurumiButton } from '../KurumiButton'
import { KurumiComments } from '../KurumiComments'
import { KurumiDisclaimer, KurumiGuideCta } from '../KurumiGuideCta'
import { KurumiSourceNote } from '../KurumiFrame'
import { ResultShare } from '../share/ResultShare'
import { useKurumiNotify } from '../use-kurumi-snackbar'
import { useTradeFormat } from './trade-format'
import { encodeRecord, type TradeRecordDetail } from './trade-result'
import { TradeResultCard } from './TradeResultCard'
import { useTradeRecordText } from './use-trade-record-text'
import { useTradeShareCard } from './use-trade-share-card'

interface TradeResultProps {
  record: TradeRecordDetail
  onRetry: () => void
}

/**
 * 내 결과 화면 — 결과 카드(기록 넷: 최고 잔고·버틴 시간·거래 수·물타기 수)와 한 줄 두 버튼 「다시 도전」·「결과
 * 공유」, Yris 1화 가이드 안내, 작은 고지, 훈수 댓글, 그림 출처 줄. 공유 주소는 `/event/kurumi/trade?r=<기록>`,
 * 공유 이미지는 `kurumi-trade-result.png`(인물이 달라도 같은 이름). 이 화면만 아래로 길어진다(댓글).
 */
export function TradeResult({ record, onRetry }: TradeResultProps) {
  const { t } = useTranslation()
  const notify = useKurumiNotify()
  const format = useTradeFormat()
  const text = useTradeRecordText()
  const shareCard = useTradeShareCard(record)
  const titleName = text.titleName(record)

  return (
    <>
      <section className="flex-1 px-4 pt-4 pb-3 md:pt-8">
        <div className="mx-auto flex w-full max-w-190 flex-col gap-3">
          <TradeResultCard
            record={record}
            caption={t('event.kurumi.trade.result.mine')}
            shouldFocus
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
              {
                label: t('event.kurumi.trade.result.stat.trades'),
                value: t('event.kurumi.trade.result.countValue', {
                  count: record.trades,
                }),
              },
              {
                label: t('event.kurumi.trade.result.stat.averages'),
                value: t('event.kurumi.trade.result.countValue', {
                  count: record.averages,
                }),
              },
            ]}
            note={text.call(record)}
          >
            <div className="grid grid-cols-2 items-start gap-2.5">
              <KurumiButton
                label={t('event.kurumi.trade.result.retry')}
                className="w-full"
                onClick={onRetry}
              />
              <ResultShare
                path={`/event/kurumi/trade?r=${encodeRecord(record)}`}
                gamePath="/event/kurumi/trade"
                title={t('event.kurumi.trade.result.shareTitle', {
                  title: titleName,
                })}
                kakaoDescription={t(
                  'event.kurumi.trade.result.kakaoDescription',
                  { peak: format.yen(record.peak), seconds: record.seconds },
                )}
                fileName="kurumi-trade-result.png"
                analytics={{
                  eventId: 'kurumi_trade',
                  resultType: record.outcome,
                }}
                card={shareCard}
                onNotify={notify}
              />
            </div>
          </TradeResultCard>
          <KurumiGuideCta />
          <KurumiDisclaimer />
          <KurumiComments
            result={{ game: 'TRADE', code: encodeRecord(record) }}
          />
        </div>
      </section>
      <KurumiSourceNote />
    </>
  )
}
