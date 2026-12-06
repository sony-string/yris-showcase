import { useState } from 'react'
import type { ReactNode } from 'react'
import { OUTLINE_BUTTON } from './controls'

interface CandidateDisclosureProps {
  /** 접혀 있을 때의 여닫이 이름 — **무엇이 접혀 있는지와 그 건수**가 여기 드러난다(SPEC §2). */
  openLabel: string
  /** 펼쳐져 있을 때의 여닫이 이름. */
  closeLabel: string
  children: ReactNode
}

/**
 * 카드 **안쪽**의 여닫이 — 구조 본문 전량과 하네스 지적 두 번째부터가 이걸 쓴다.
 *
 * 형제 탭의 `MetadataDisclosure`를 승격해 쓰지 않는다: 저쪽은 표 바닥을 가로지르는 띠
 * (`border-t`·전폭)라 카드 안에 들어가는 조형이 아니다 — 승격 규칙(`conventions.md` §2)이
 * 말하는 「두 번째 사용처」가 되려면 조형까지 같아야 한다(SPEC §3).
 */
export function CandidateDisclosure({
  openLabel,
  closeLabel,
  children,
}: CandidateDisclosureProps) {
  const [isOpen, setIsOpen] = useState(false)

  return (
    <div className="flex flex-col items-start gap-2">
      <button
        type="button"
        className={OUTLINE_BUTTON}
        aria-expanded={isOpen}
        onClick={() => setIsOpen((previous) => !previous)}
      >
        {isOpen ? closeLabel : openLabel}
      </button>
      {isOpen && children}
    </div>
  )
}
