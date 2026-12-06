import { useTranslation } from 'react-i18next'
import { DISPLAY_FONT } from './sc-theme'
import { useImageFailure } from './use-image-failure'
import type { Heroine } from './quiz-data'

/**
 * 관계도 그림 상자 — 휴대폰 200 · PC 236 정사각형, 먹 테두리에 청록 그림자. 원본은 2:3 세로 그림이라 위쪽
 * (얼굴)을 남기고 자른다.
 */
const PORTRAIT =
  'size-50 shrink-0 rounded-[14px] border-3 border-(--sc-ink) shadow-[6px_6px_0_var(--sc-teal)] lg:size-59'

interface HeroinePortraitProps {
  heroine: Heroine
}

/**
 * 결과 히로인 그림 — 큰 관계도 그림 오른쪽 아래에 TMDB 장면 컷을 만화 칸처럼 살짝 기울여 겹친다.
 *
 * 관계도 그림의 대체 텍스트는 히로인 이름이다. 그림이 안 오면 흰 바탕 + 이름 첫 글자로 바꾸고 이름은 그대로
 * 읽히게 한다. 장면 컷은 덧붙인 그림이라 못 받으면 빼기만 한다.
 */
export function HeroinePortrait({ heroine }: HeroinePortraitProps) {
  const { t } = useTranslation()
  const portrait = useImageFailure(heroine.imageUrl)
  const still = useImageFailure(heroine.stillSrc)
  const name = t(heroine.nameKey)

  return (
    <div className="relative w-fit pr-15 pb-11 lg:pr-18 lg:pb-13">
      {portrait.isFailed ? (
        <span
          role="img"
          aria-label={name}
          className={`grid place-items-center bg-(--sc-paper) text-[64px] leading-none text-(--sc-ink) ${PORTRAIT} ${DISPLAY_FONT}`}
        >
          <span aria-hidden="true">{Array.from(name)[0]}</span>
        </span>
      ) : (
        <img
          src={heroine.imageUrl}
          alt={name}
          width={200}
          height={200}
          loading="eager"
          decoding="async"
          draggable={false}
          onError={portrait.handleImageError}
          className={`bg-(--sc-paper) object-cover object-[50%_15%] ${PORTRAIT}`}
        />
      )}
      {!still.isFailed && (
        <img
          src={heroine.stillSrc}
          alt={t('event.studentCouncil.result.stillAlt', { name })}
          width={120}
          height={120}
          loading="eager"
          decoding="async"
          draggable={false}
          onError={still.handleImageError}
          className="absolute right-0 bottom-0 size-30 rotate-4 rounded-[12px] border-3 border-(--sc-ink) bg-(--sc-paper) object-cover shadow-[4px_4px_0_var(--sc-yellow)] lg:size-36"
        />
      )}
    </div>
  )
}
