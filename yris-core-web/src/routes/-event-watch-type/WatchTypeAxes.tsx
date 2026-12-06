import { useTranslation } from 'react-i18next'
import { AXIS_TAG, axisReadingsOf, type AxisLetter } from './watch-type-data'
import { EV_SECTION_TITLE } from './watch-type-layout'

interface WatchTypeAxesProps {
  /** 축마다 앞 글자 쪽 비율(0~100). */
  percents: readonly number[]
}

/** 막대 양끝 이름. */
const AXIS_SHORT: Record<AxisLetter, string> = {
  B: '정주행',
  S: '음미',
  A: '전개',
  E: '감정',
  T: '떡밥',
  P: '무결',
  O: '혼자',
  C: '같이',
}

/**
 * 「# 성향 자세히」 — 축마다 가로 막대 하나. 기운 쪽 이름과 비율, 양끝 이름, 그 정도에 맞는 한 줄.
 *
 * 막대는 기운 쪽 끝에서부터 채운다. 답을 아는 내 결과는 실제 비율이고, 공유로 들어온 결과는 유형 쪽으로 기운
 * 기본값이다(`axisPercents`).
 */
export function WatchTypeAxes({ percents }: WatchTypeAxesProps) {
  const { t } = useTranslation()

  return (
    <section aria-labelledby="watch-type-axes" className="flex flex-col gap-4">
      <h2 id="watch-type-axes" className={EV_SECTION_TITLE}>
        {t('event.watchType.axes.title')}
      </h2>
      <ul className="flex flex-col gap-5">
        {axisReadingsOf(percents).map(
          ({ front, back, lean, percent, line }) => (
            <li key={front} className="flex flex-col gap-1.5">
              <p className="text-[15px] font-black">
                {t('event.watchType.axes.lean', {
                  tag: AXIS_TAG[lean],
                  percent,
                })}
              </p>
              <div className="flex items-center gap-2 text-xs font-bold">
                <span
                  className={
                    lean === front ? 'text-ev-accent' : 'text-ev-ink-soft'
                  }
                >
                  {AXIS_SHORT[front]}
                </span>
                <div
                  aria-hidden="true"
                  className={`bg-ev-accent-soft flex h-2.5 flex-1 overflow-hidden rounded-full ${lean === front ? 'justify-start' : 'justify-end'}`}
                >
                  <div
                    className="bg-ev-accent h-full rounded-full"
                    style={{ width: `${percent}%` }}
                  />
                </div>
                <span
                  className={
                    lean === back ? 'text-ev-accent' : 'text-ev-ink-soft'
                  }
                >
                  {AXIS_SHORT[back]}
                </span>
              </div>
              <p className="text-ev-ink-soft text-sm leading-snug font-bold">
                {line}
              </p>
            </li>
          ),
        )}
      </ul>
    </section>
  )
}
