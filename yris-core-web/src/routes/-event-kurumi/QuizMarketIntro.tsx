import type { Ref } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { eventKurumiMarketQueryOptions } from '@/api/event-kurumi'
import { useLanguage } from '@/hooks/use-language'
import { KurumiButton } from './KurumiButton'
import { BODY_FONT, CAPTION, CARD, HEAVY_FONT } from './kurumi-theme'
import {
  formatMarketNumber,
  formatMarketTime,
  marketDirection,
  marketMood,
  pickMarketIndices,
  type KnownMarketIndex,
  type MarketDirection,
} from './market'

interface QuizMarketIntroProps {
  /** 「시작하기」 — 설문 공지가 이 버튼을 덮지 않게 화면이 자리를 잰다. */
  startButtonRef?: Ref<HTMLButtonElement>
  onStart: () => void
}

/** 등락 방향별 글자색·화살표 — 한국 관례대로 오르면 빨강 ▲, 내리면 파랑 ▼. */
const DIRECTION_STYLE: Record<
  MarketDirection,
  { tone: string; arrow: string; sign: string }
> = {
  up: { tone: 'text-(--ku-up)', arrow: '▲', sign: '+' },
  down: { tone: 'text-(--ku-down)', arrow: '▼', sign: '−' },
  flat: { tone: 'text-(--ku-ink-soft)', arrow: '–', sign: '' },
}

/** 헤드라인 옆 쿠루미 표정 — 오르면 반짝, 내리면 질겁, 보합·모름은 「어?」. 그림은 꾸밈이다(헤드라인이 읽힌다). */
const MOOD_FACE = {
  up: '/images/event/kurumi/quiz/market-up.webp',
  down: '/images/event/kurumi/quiz/market-down.webp',
  flat: '/images/event/kurumi/quiz/market-flat.webp',
} as const

/**
 * 성향 테스트 첫 화면 「오늘의 시장」 — 코스피·코스닥 값과 등락, 장중/마감·기준 시각(한국 시각), 등락 구간에 맞춘
 * 헤드라인과 「시작하기」. 숫자는 core-api가 외부 시세에서 읽어 주는 값이라 늦거나 실패할 수 있다 — 받는
 * 동안에도 「시작하기」는 누를 수 있고, 실패하면 숫자 없이 고정 헤드라인으로 그대로 진행한다.
 */
export function QuizMarketIntro({
  startButtonRef,
  onStart,
}: QuizMarketIntroProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const { data: market, isPending } = useQuery(eventKurumiMarketQueryOptions())
  const indices = market === undefined ? [] : pickMarketIndices(market)
  const lead = indices.at(0)
  const mood = lead === undefined ? null : marketMood(lead.changeRate)
  const faceMood =
    mood === 'up' || mood === 'bigUp'
      ? 'up'
      : mood === 'down' || mood === 'bigDown'
        ? 'down'
        : 'flat'
  const headline = isPending
    ? t('event.kurumi.quiz.market.loading')
    : lead === undefined || mood === null
      ? t('event.kurumi.quiz.market.headline.fallback')
      : t(`event.kurumi.quiz.market.headline.${mood}`, {
          index: t(`event.kurumi.quiz.market.index.${lead.code}`),
          rate: formatMarketNumber(lead.changeRate, language),
        })

  return (
    <div className={`flex flex-col gap-4 p-5 md:p-7 ${CARD}`}>
      <div className="flex flex-wrap items-center justify-between gap-x-3 gap-y-1">
        <h2 className={`m-0 ${CAPTION}`}>
          {t('event.kurumi.quiz.market.caption')}
        </h2>
        {market !== undefined && indices.length > 0 && (
          <p
            className={`m-0 flex items-center gap-1.5 text-[11px] leading-none font-bold text-(--ku-ink-soft) ${BODY_FONT}`}
          >
            <span className="rounded-full border-2 border-(--ku-ink) bg-(--ku-highlight) px-2 py-1 text-(--ku-ink)">
              {t(
                market.marketStatus === 'OPEN'
                  ? 'event.kurumi.quiz.market.open'
                  : 'event.kurumi.quiz.market.closed',
              )}
            </span>
            {t('event.kurumi.quiz.market.asOf', {
              time: formatMarketTime(market.asOf, language),
            })}
          </p>
        )}
      </div>
      {isPending && <IndexTilesPending />}
      {indices.length > 0 && (
        <ul className="m-0 grid list-none grid-cols-2 gap-2.5 p-0">
          {indices.map((index) => (
            <IndexTile key={index.code} index={index} />
          ))}
        </ul>
      )}
      <div className="flex items-center gap-3">
        <img
          src={MOOD_FACE[faceMood]}
          alt=""
          width={240}
          height={240}
          className="size-22 shrink-0 rounded-2xl border-[2.5px] border-(--ku-ink) bg-(--ku-stripe) object-cover shadow-(--ku-shadow-3) md:size-28"
        />
        <p
          aria-live="polite"
          className={`relative m-0 flex-1 rounded-2xl border-2 border-(--ku-ink) bg-(--ku-surface-tint) px-3.5 py-3 text-lg leading-[1.4] font-extrabold break-keep text-(--ku-ink) md:text-xl ${BODY_FONT}`}
        >
          {headline}
        </p>
      </div>
      <KurumiButton
        ref={startButtonRef}
        label={t('event.kurumi.quiz.start')}
        variant="primary"
        className="w-full"
        onClick={onStart}
      />
    </div>
  )
}

/** 지수 칸 하나 — 이름 · 값 · 등락(화살표·폭·등락률). 방향은 색·화살표 말고 글자로도 읽힌다. */
function IndexTile({ index }: { index: KnownMarketIndex }) {
  const { t } = useTranslation()
  const language = useLanguage()
  const direction = marketDirection(index.change)
  const { tone, arrow, sign } = DIRECTION_STYLE[direction]

  return (
    <li className="flex min-w-0 flex-col gap-1 rounded-[14px] border-2 border-(--ku-ink) bg-(--ku-surface) px-3 py-2.5">
      <span
        className={`text-xs leading-none font-extrabold text-(--ku-ink-soft) ${BODY_FONT}`}
      >
        {t(`event.kurumi.quiz.market.index.${index.code}`)}
      </span>
      <span
        className={`text-[26px] leading-[1.15] tabular-nums md:text-[30px] ${HEAVY_FONT}`}
      >
        {formatMarketNumber(index.value, language)}
      </span>
      <span
        className={`text-[13px] leading-none font-extrabold whitespace-nowrap tabular-nums ${tone} ${BODY_FONT}`}
      >
        <span className="sr-only">
          {t(`event.kurumi.quiz.market.direction.${direction}`)}
        </span>
        <span aria-hidden="true">{arrow} </span>
        {formatMarketNumber(index.change, language)} ({sign}
        {formatMarketNumber(index.changeRate, language)}%)
      </span>
    </li>
  )
}

/** 받는 동안 — 지수 칸 자리만 잡아 두어 숫자가 오면 화면이 덜 흔들리게 한다. */
function IndexTilesPending() {
  return (
    <div aria-hidden="true" className="grid grid-cols-2 gap-2.5">
      {[0, 1].map((key) => (
        <div
          key={key}
          className="h-[81px] rounded-[14px] border-2 border-dashed border-(--ku-ink-soft) bg-(--ku-stripe) md:h-[85px]"
        />
      ))}
    </div>
  )
}
