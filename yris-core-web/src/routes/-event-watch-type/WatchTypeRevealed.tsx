import { useTranslation } from 'react-i18next'
import type { RevealedAnswer } from './watch-type-data'
import { EV_SECTION_TITLE } from './watch-type-layout'

interface WatchTypeRevealedProps {
  items: readonly RevealedAnswer[]
}

/**
 * 「# 내 답에서 보였어요」 — 방금 고른 답 가운데 이 유형을 가장 잘 드러낸 답 몇 개를 문항과 함께 되짚고, 답마다
 * 해석 한 줄을 붙인다. 같은 유형이어도 사람마다 다르게 나와 「어떻게 알았지」가 생기는 자리다.
 *
 * 답은 테스트를 막 마친 사람의 결과 주소에만 실린다 — 공유 주소에는 없어서 친구가 보는 결과에는 이 절이 없다.
 */
export function WatchTypeRevealed({ items }: WatchTypeRevealedProps) {
  const { t } = useTranslation()

  return (
    <section
      aria-labelledby="watch-type-revealed"
      className="flex flex-col gap-3"
    >
      <h2 id="watch-type-revealed" className={EV_SECTION_TITLE}>
        {t('event.watchType.revealed.title')}
      </h2>
      <ol className="flex flex-col gap-2">
        {items.map(({ questionIndex, question, option }) => (
          <li
            key={questionIndex}
            className="bg-ev-surface flex flex-col gap-1 rounded-2xl px-4 py-3"
          >
            <p className="text-ev-ink-soft text-xs font-bold">
              {t('event.watchType.revealed.question', {
                number: questionIndex + 1,
                // 문항의 줄 나눔(\n)은 큰 제목용이다 — 여기서는 한 줄로 잇는다.
                text: question.text.replaceAll('\n', ' '),
              })}
            </p>
            <p className="text-[15px] leading-snug font-black">
              <span aria-hidden="true" className="text-ev-accent">
                ✓{' '}
              </span>
              {option.text}
            </p>
            <p className="text-sm leading-snug font-bold">{option.reading}</p>
          </li>
        ))}
      </ol>
    </section>
  )
}
