import { Fragment, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import {
  BODY_FONT,
  CAPTION,
  CARD,
  CREAM_BOX,
  DISPLAY_FONT,
  HEAVY_FONT,
} from '../kurumi-theme'
import { resultArtOf } from './trade-art'
import { resultKeyOf, type TradeRecord } from './trade-result'
import { useScreenFocus } from './use-screen-focus'
import { isFadedResult, useTradeRecordText } from './use-trade-record-text'

/** 제목 아래 작은 알약 — 통화쌍·레버리지, 쿠루미 아닌 인물이면 그 앞에 인물 이름. */
const TAG =
  'm-0 rounded-md border-2 border-(--ku-ink) px-1.5 py-0.5 text-xs leading-none font-extrabold text-(--ku-ink)'

/**
 * 기록 값이 이 글자 수를 넘으면(1조 엔 넘는 최고 잔고 등) 한 단계 작게 쓰고 쉼표 뒤에서 줄을 넘긴다 — 휴대폰
 * 2열 칸을 넘치지 않게. 보통 길이 값은 예전처럼 한 줄 그대로다.
 */
const LONG_STAT_CHARS = 15

interface TradeResultCardProps {
  record: TradeRecord
  /** 카드 머리 — 「내 결과」 또는 「친구의 결과」. */
  caption: string
  /** 기록 칸(2열) — 이름과 값. */
  stats: readonly { label: string; value: string }[]
  /** 기록 아래 한 줄(모치코 전화) — 없으면 안 그린다. */
  note?: string
  shouldFocus: boolean
  children: ReactNode
}

/**
 * 결과 카드 — 왼쪽에 멘붕(청산)·활짝(개부자) 그림, 오른쪽에 「강제 청산 당했습니다」·「개부자 등극」, 아래 칭호
 * 상자와 기록 칸, 버튼 줄. 내 결과·친구의 결과가 같이 쓴다. 제목(h1)이 화면 제목이다.
 *
 * 쿠루미 판은 인물 고르기 전과 똑같다. 다른 인물은 그림이 그 인물 얼굴이고 청산이면 흑백이며, 제목 아래 알약 줄에
 * 인물 이름이 붙고, 칭호는 인물 덮어쓰기 문구다.
 */
export function TradeResultCard({
  record,
  caption,
  stats,
  note,
  shouldFocus,
  children,
}: TradeResultCardProps) {
  const { t } = useTranslation()
  const text = useTradeRecordText()
  const headingRef = useScreenFocus<HTMLHeadingElement>(shouldFocus)
  const isRich = record.outcome === 'rich'
  const isKurumi = record.character === 'kurumi'
  const pairTag = (
    <p className={`${TAG} bg-(--ku-bg)`}>{text.pairTag(record)}</p>
  )

  return (
    <article
      aria-labelledby="kurumi-trade-result-title"
      className={`flex flex-col gap-3 p-4 md:gap-4 md:p-6 ${CARD} ${BODY_FONT}`}
    >
      <div className="flex items-center gap-3.5 md:gap-5">
        <img
          src={resultArtOf(record.character, record.outcome)}
          alt={text.imageAlt(record)}
          width={600}
          height={600}
          className={`size-28 shrink-0 rounded-2xl border-[2.5px] border-(--ku-ink) object-cover md:size-40 ${isFadedResult(record) ? 'grayscale' : ''}`}
        />
        <div className="flex min-w-0 flex-col items-start gap-1.5">
          <p className={`m-0 ${CAPTION}`}>{caption}</p>
          <h1
            id="kurumi-trade-result-title"
            ref={headingRef}
            tabIndex={-1}
            className={`m-0 text-[28px] leading-[1.2] break-keep outline-none [-webkit-text-stroke:2.5px_var(--ku-ink)] [paint-order:stroke_fill] md:text-[36px] ${isRich ? 'text-(--ku-highlight)' : 'text-(--ku-secondary)'} ${DISPLAY_FONT}`}
          >
            {t(`event.kurumi.trade.result.headline.${resultKeyOf(record)}`)}
          </h1>
          {isKurumi ? (
            pairTag
          ) : (
            <div className="flex flex-wrap items-center gap-1.5">
              <p className={`${TAG} bg-(--ku-stripe)`}>
                {text.character(record.character)}
              </p>
              {pairTag}
            </div>
          )}
        </div>
      </div>
      <div className={`flex flex-col gap-0.5 p-3 ${CREAM_BOX}`}>
        <p className={`m-0 ${CAPTION}`}>
          {t('event.kurumi.trade.result.titleLabel')}
        </p>
        <p
          className={`m-0 text-xl leading-tight text-(--ku-ink) md:text-2xl ${HEAVY_FONT}`}
        >
          {text.titleName(record)}
        </p>
        <p className="m-0 text-[13px] leading-snug font-bold break-keep text-(--ku-ink)">
          {text.titleDesc(record)}
        </p>
      </div>
      <dl className="m-0 grid grid-cols-2 gap-2 md:grid-cols-4">
        {stats.map((stat) => (
          <div
            key={stat.label}
            className="flex flex-col gap-1 rounded-xl border-2 border-(--ku-ink) bg-(--ku-surface) px-3 py-2"
          >
            <dt className={CAPTION}>{stat.label}</dt>
            <StatValue value={stat.value} />
          </div>
        ))}
      </dl>
      {note !== undefined && (
        <p className="m-0 text-[13px] leading-snug font-bold break-keep text-(--ku-ink-soft)">
          {note}
        </p>
      )}
      {children}
    </article>
  )
}

/** 기록 값 — 긴 값은 작게, 쉼표마다 줄 넘김 자리(`<wbr>`)를 두고 그래도 넘치면 아무 데서나 넘긴다. */
function StatValue({ value }: { value: string }) {
  const isLong = value.length > LONG_STAT_CHARS
  const parts = value.split(',')

  return (
    <dd
      className={`m-0 leading-tight text-(--ku-ink) tabular-nums ${HEAVY_FONT} ${isLong ? 'text-sm [overflow-wrap:anywhere]' : 'text-base whitespace-nowrap'}`}
    >
      {isLong
        ? parts.map((part, index) => (
            <Fragment key={`${index}-${part}`}>
              {part}
              {index < parts.length - 1 && (
                <>
                  ,<wbr />
                </>
              )}
            </Fragment>
          ))
        : value}
    </dd>
  )
}
