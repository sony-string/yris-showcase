import type { Ref } from 'react'
import { useTranslation } from 'react-i18next'
import { CandleBullet } from '../KurumiDecor'
import { KurumiButton } from '../KurumiButton'
import { KurumiComments } from '../KurumiComments'
import { KurumiSourceNote } from '../KurumiFrame'
import { useKurumiName } from '../kurumi-name'
import { BODY_FONT, CAPTION, CREAM_BOX, DISPLAY_FONT } from '../kurumi-theme'
import { INTRO_ART } from './trade-art'
import { useScreenFocus } from './use-screen-focus'

interface TradeIntroProps {
  shouldFocus: boolean
  /** 「시작하기」 — 설문 공지가 이 버튼을 덮지 않게 화면이 자리를 잰다. */
  startButtonRef?: Ref<HTMLButtonElement>
  onStart: () => void
}

const RULES = ['rule1', 'rule2', 'rule3', 'rule4', 'rule5'] as const

/**
 * 인트로 — 쿠루미 그림 크게, 제목, 규칙(마지막 줄은 인물 고르기 안내), 「시작하기」, 훈수 댓글.
 * 아래에 그림 출처 줄. 「시작하기」는 인물 고르기로 간다.
 */
export function TradeIntro({
  shouldFocus,
  startButtonRef,
  onStart,
}: TradeIntroProps) {
  const { t } = useTranslation()
  const name = useKurumiName()
  const headingRef = useScreenFocus<HTMLHeadingElement>(shouldFocus)

  return (
    <>
      <section
        aria-labelledby="kurumi-trade-intro-title"
        className={`flex-1 px-4 pt-4 pb-3 md:pt-8 ${BODY_FONT}`}
      >
        <div className="mx-auto flex w-full max-w-190 flex-col gap-3.5 md:gap-5">
          <img
            src={INTRO_ART}
            alt={t('event.kurumi.trade.intro.imageAlt', { name })}
            width={820}
            height={500}
            className="aspect-820/500 w-full rounded-[20px] border-[2.5px] border-(--ku-ink) object-cover shadow-(--ku-shadow-5)"
          />
          <div className="flex flex-col gap-1.5">
            <p className={`m-0 ${CAPTION}`}>
              {t('event.kurumi.trade.intro.eyebrow', { name })}
            </p>
            <h1
              id="kurumi-trade-intro-title"
              ref={headingRef}
              tabIndex={-1}
              className={`m-0 text-[30px] leading-[1.25] text-(--ku-primary) outline-none [-webkit-text-stroke:3px_var(--ku-ink)] [paint-order:stroke_fill] md:text-[40px] ${DISPLAY_FONT}`}
            >
              {t('event.kurumi.trade.title')}
            </h1>
            <p className="m-0 text-sm leading-normal font-medium break-keep text-(--ku-ink)">
              {t('event.kurumi.trade.intro.lead')}
            </p>
          </div>
          <ol
            className={`m-0 flex list-none flex-col gap-2 p-3.5 ${CREAM_BOX}`}
          >
            {RULES.map((rule, index) => (
              <li
                key={rule}
                className="flex items-start gap-2 text-sm leading-[1.45] font-bold break-keep text-(--ku-ink)"
              >
                <CandleBullet direction={index === 1 ? 'down' : 'up'} />
                {t(`event.kurumi.trade.intro.${rule}`)}
              </li>
            ))}
          </ol>
          <KurumiButton
            ref={startButtonRef}
            label={t('event.kurumi.trade.intro.start')}
            variant="primary"
            className="w-full md:w-auto md:self-start md:px-12"
            onClick={onStart}
          />
          <KurumiComments result={null} />
        </div>
      </section>
      <KurumiSourceNote />
    </>
  )
}
