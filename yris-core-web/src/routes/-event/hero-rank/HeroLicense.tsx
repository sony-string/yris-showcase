import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import type { ExamScores, Grade, Strengths } from './hero-rank-data'
import { BUTTON_SECONDARY } from './hr-theme'
import { LicenseBack } from './LicenseBack'
import { LicenseFront } from './LicenseFront'

interface HeroLicenseProps {
  grade: Grade
  total: number
  scores: ExamScores
  strengths: Strengths | null
  name: string
  onNameChange: (name: string) => void
  onNameCommit: () => void
}

/**
 * 히어로 협회 회원증 — 결과 화면의 첫 카드. 앞면은 회원증(`LicenseFront`), 아래 버튼을 누르면 카드가 뒤집혀 뒷면
 * (`LicenseBack`, 능력치·재해 레벨)이 나온다. 두 면은 같은 자리에 겹쳐 두고 안 보이는 면은 `inert`로 막아, 키보드·
 * 화면 읽기 프로그램이 보이는 면만 만나게 한다.
 */
export function HeroLicense({
  grade,
  total,
  scores,
  strengths,
  name,
  onNameChange,
  onNameCommit,
}: HeroLicenseProps) {
  const { t } = useTranslation()
  const [isBack, setIsBack] = useState(false)

  return (
    <section
      aria-labelledby="hero-rank-result-title"
      className="flex flex-col gap-3"
    >
      <div className="[perspective:1400px]">
        <div
          className={`grid transition-transform duration-700 [transform-style:preserve-3d] motion-reduce:transition-none ${
            isBack ? '[transform:rotateY(180deg)]' : ''
          }`}
        >
          <div
            inert={isBack}
            className="[backface-visibility:hidden] [grid-area:1/1]"
          >
            <LicenseFront
              grade={grade}
              total={total}
              strengths={strengths}
              name={name}
              onNameChange={onNameChange}
              onNameCommit={onNameCommit}
            />
          </div>
          <div
            inert={!isBack}
            className="[transform:rotateY(180deg)] [backface-visibility:hidden] [grid-area:1/1]"
          >
            {isBack && <LicenseBack grade={grade} scores={scores} />}
          </div>
        </div>
      </div>
      <button
        type="button"
        onClick={() => setIsBack((value) => !value)}
        className={`${BUTTON_SECONDARY} h-11 text-base`}
      >
        <span aria-hidden="true">↻</span>
        {isBack
          ? t('event.heroRank.license.toFront')
          : t('event.heroRank.license.toBack')}
      </button>
    </section>
  )
}
