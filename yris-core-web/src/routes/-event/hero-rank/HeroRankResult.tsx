import { useState } from 'react'
import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { ExamBreakdown } from './ExamBreakdown'
import { FriendResultCard } from './FriendResultCard'
import { GradeHeroes } from './GradeHeroes'
import type { CommentWriter } from './HeroRankComments'
import { gradeOf } from './hero-rank-data'
import type { SharedResult } from './hero-rank-data'
import type { ExamOutcome } from './hero-rank-records'
import { HeroLicense } from './HeroLicense'
import { BUTTON_SECONDARY } from './hr-theme'
import type { JumpRecord } from './JumpExam'
import type { PunchRecord } from './PunchExam'
import type { ReactionRecord } from './ReactionExam'
import { SaitamaCompare } from './SaitamaCompare'
import { SaitamaNextLinks } from './SaitamaNextLinks'
import { LicenseImageButton } from './share/LicenseImageButton'
import type { SideRecord } from './SideStepExam'
import type { WrittenRecord } from './WrittenExam'

export interface ExamRecords {
  punch: PunchRecord
  reaction: ReactionRecord
  jump: JumpRecord
  side: SideRecord
  written: WrittenRecord
}

interface HeroRankResultProps {
  records: ExamRecords
  outcome: ExamOutcome
  friend: SharedResult | null
  /** 공유 줄 — 페이지가 공유 훅으로 그려 넘긴다. */
  share: ReactNode
  /** 참여자 한마디 — 페이지가 그려 넘긴다. 내 결과와 적은 이름(댓글 이름 칸에 미리 채운다)을 받는다. */
  comments: (writer: CommentWriter) => ReactNode
  animeId: number
  /** 되살린 결과면 그때 적어 둔 이름 — 아니면 빈칸. */
  initialName: string
  /** 회원증 이름 칸에서 손을 뗐을 때 — 방문 기록의 결과에 이름을 담는다. */
  onNameCommit: (name: string) => void
  onRetry: () => void
}

/**
 * 결과 — 히어로 협회 회원증(이름은 직접 적는다, 뒤집으면 능력치·재해 레벨), 회원증 이미지 저장과 공유 줄, 친구
 * 결과(공유 주소로 들어왔으면), 사이타마와 비교(끝에 『원펀맨』 1화 가이드·같이보기 방 만들기로 잇는 「다음 이야기」),
 * 등급 히어로(S·A·B급), 시험별 기록, 재시험, 참여자 한마디.
 */
export function HeroRankResult({
  records,
  outcome,
  friend,
  share,
  comments,
  animeId,
  initialName,
  onNameCommit,
  onRetry,
}: HeroRankResultProps) {
  const { t } = useTranslation()
  const [name, setName] = useState(initialName)
  const grade = gradeOf(outcome.total)

  return (
    <div className="flex flex-col gap-5">
      <HeroLicense
        grade={grade}
        total={outcome.total}
        scores={outcome.scores}
        strengths={outcome.strengths}
        name={name}
        onNameChange={setName}
        onNameCommit={() => onNameCommit(name)}
      />
      <LicenseImageButton
        input={{
          total: outcome.total,
          scores: outcome.scores,
          strengths: outcome.strengths,
          name,
        }}
      />
      {share}
      {friend !== null && <FriendResultCard friend={friend} />}
      <SaitamaCompare total={outcome.total}>
        <SaitamaNextLinks animeId={animeId} resultType={grade} />
      </SaitamaCompare>
      {grade !== 'C' && grade !== 'fail' && (
        <GradeHeroes grade={grade} total={outcome.total} />
      )}
      <ExamBreakdown records={records} />
      <button type="button" onClick={onRetry} className={BUTTON_SECONDARY}>
        {t('event.heroRank.result.retry')}
      </button>
      {comments({ total: outcome.total, licenseName: name })}
    </div>
  )
}
