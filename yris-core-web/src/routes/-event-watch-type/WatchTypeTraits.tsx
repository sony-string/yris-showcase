import { useTranslation } from 'react-i18next'
import type { WatchType } from './watch-type-data'
import { EV_SECTION_TITLE } from './watch-type-layout'

interface WatchTypeTraitsProps {
  type: WatchType
}

/**
 * 「# 이런 사람이에요」 — 그 유형이 보는 모습을 구체적인 장면으로 늘어놓고, 「이럴 때 제일 행복해요/괴로워요」
 * 두 줄과 「주변에서 자주 듣는 말」로 맺는다.
 *
 * 성향(몰아보기·스포일러…)을 단정하는 말은 아래 성향 막대가 정도에 맞춰 따로 한다. 여기서는 「아 맞아, 나 이래」
 * 하게 만드는 장면이 몫이다.
 */
export function WatchTypeTraits({ type }: WatchTypeTraitsProps) {
  const { t } = useTranslation()

  return (
    <section
      aria-labelledby="watch-type-traits"
      className="flex flex-col gap-4"
    >
      <h2 id="watch-type-traits" className={EV_SECTION_TITLE}>
        {t('event.watchType.result.traits')}
      </h2>
      <ul className="flex flex-col gap-2 text-[15px] leading-relaxed font-bold">
        {type.traits.map((trait) => (
          <li key={trait} className="flex gap-2">
            <span aria-hidden="true" className="text-ev-accent">
              •
            </span>
            <span>{trait}</span>
          </li>
        ))}
      </ul>
      <dl className="flex flex-col gap-2">
        <div className="bg-ev-good-soft flex flex-col gap-0.5 rounded-2xl px-4 py-3">
          <dt className="text-ev-good text-xs font-black">
            {t('event.watchType.result.happy')}
          </dt>
          <dd className="text-sm leading-snug font-bold">{type.happy}</dd>
        </div>
        <div className="bg-ev-bad-soft flex flex-col gap-0.5 rounded-2xl px-4 py-3">
          <dt className="text-ev-bad text-xs font-black">
            {t('event.watchType.result.sad')}
          </dt>
          <dd className="text-sm leading-snug font-bold">{type.sad}</dd>
        </div>
      </dl>
      <figure className="flex flex-col items-center gap-2 pt-2 text-center">
        <figcaption className="text-ev-ink-soft text-xs font-black">
          {t('event.watchType.result.quoteLabel')}
        </figcaption>
        <blockquote className="bg-ev-highlight rounded-lg px-3 py-1 text-base font-black">
          “{type.quote}”
        </blockquote>
      </figure>
    </section>
  )
}
