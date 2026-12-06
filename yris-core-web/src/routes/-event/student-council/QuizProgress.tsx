import { useId } from 'react'
import { useTranslation } from 'react-i18next'
import { BODY_FONT, DISPLAY_FONT } from './sc-theme'

interface QuizProgressProps {
  current: number
  total: number
}

/**
 * 진행 막대 — 윗줄 왼쪽 「문항」, 오른쪽 「n / 전체」, 그 아래 분홍으로 차는 막대.
 *
 * 막대가 진행 막대 역할(`progressbar`)을 지고 이름은 「문항」, 값 글자는 「n / 전체」다. 보이는 숫자는
 * 막대가 이미 읽어 주므로 화면 낭독기에서 감춘다.
 */
export function QuizProgress({ current, total }: QuizProgressProps) {
  const { t } = useTranslation()
  const labelId = useId()
  const valueText = t('event.studentCouncil.progress', { current, total })

  return (
    <div className="flex flex-col gap-2">
      <div className="flex items-end justify-between gap-3">
        <span
          id={labelId}
          className={`text-[14px] leading-[1.4] font-black ${BODY_FONT}`}
        >
          {t('event.studentCouncil.progressLabel')}
        </span>
        <span
          aria-hidden="true"
          className={`text-[20px] leading-[1.1] text-(--sc-pink) [-webkit-text-stroke:3px_var(--sc-ink)] [paint-order:stroke_fill] ${DISPLAY_FONT}`}
        >
          {valueText}
        </span>
      </div>
      <div
        role="progressbar"
        aria-labelledby={labelId}
        aria-valuemin={0}
        aria-valuemax={total}
        aria-valuenow={current}
        aria-valuetext={valueText}
        className="relative h-4.5 rounded-full border-[2.5px] border-(--sc-ink) bg-(--sc-paper)"
      >
        {/* 채움은 막대 테두리 위에 겹쳐 그린다 — 채움에도 먹 테두리가 있어 끝이 둥근 알약 모양이 된다. */}
        <div
          className="absolute -inset-y-[2.5px] -left-[2.5px] rounded-full border-[2.5px] border-(--sc-ink) bg-(--sc-pink) transition-[width] duration-300 motion-reduce:transition-none"
          // 폭은 진행에 따라 이어지는 값이라 클래스가 아니라 스타일로 준다(막대 바깥 폭 × 진행).
          style={{ width: `calc((100% + 5px) * ${current / total})` }}
        />
      </div>
    </div>
  )
}
