import { useRef, useState } from 'react'
import type { ReactNode } from 'react'
import { useEventNoticeSnackbar } from '../use-event-notice-snackbar'
import { drawWritten } from './hero-rank-data'
import type { DrawnQuestion, SharedResult } from './hero-rank-data'
import type { CommentWriter } from './HeroRankComments'
import { HeroRankIntro } from './HeroRankIntro'
import { HeroRankResult } from './HeroRankResult'
import type { ExamRecords } from './HeroRankResult'
import { outcomeOf } from './hero-rank-records'
import type { ExamOutcome, HeroRankSaved } from './hero-rank-records'
import { JumpExam } from './JumpExam'
import { PunchExam } from './PunchExam'
import { ReactionExam } from './ReactionExam'
import { SideStepExam } from './SideStepExam'
import { WrittenExam } from './WrittenExam'

type Stage =
  'intro' | 'punch' | 'reaction' | 'jump' | 'side' | 'written' | 'result'

interface HeroRankGameProps {
  friend: SharedResult | null
  animeId: number
  /** 시험을 시작할 때 — 방문 분석·친구 결과 주소 걷기는 페이지가 한다. */
  onStart: () => void
  /** 결과가 나왔을 때 — 페이지가 공유 주소·분석을 맞춘다. */
  onResult: (outcome: ExamOutcome | null) => void
  /** 결과 화면의 공유 줄. */
  share: ReactNode
  /** 참여자 한마디 — 결과 화면이면 내 결과, 표지면 `null`(목록만 보인다). */
  comments: (writer: CommentWriter | null) => ReactNode
  /** 방문 기록에서 되살린 결과 — 있으면 결과 화면부터 그린다. */
  restored: HeroRankSaved | undefined
  /** 방문 기록에 내 결과를 담는다(시험을 새로 시작하면 걷는다). */
  onSave: (saved: HeroRankSaved | undefined) => void
}

/**
 * 시험 진행 — 표지 → 펀치 측정 → 반응 속도 → 멀리뛰기 → 반복옆뛰기 → 필기 → 결과. 결과가 나오면 기록을 방문
 * 기록에 담아 두고(`onSave`), 뒤로가기·새로고침으로 돌아오면 그 기록으로 결과 화면부터 그린다. 재시험은 표지를
 * 건너뛰고 펀치 측정부터 다시 시작하며 담아 둔 결과를 걷는다.
 */
export function HeroRankGame({
  friend,
  animeId,
  onStart,
  onResult,
  share,
  comments,
  restored,
  onSave,
}: HeroRankGameProps) {
  const [stage, setStage] = useState<Stage>(
    restored === undefined ? 'intro' : 'result',
  )
  const [records, setRecords] = useState<Partial<ExamRecords>>(
    restored?.records ?? {},
  )
  const [savedName, setSavedName] = useState(restored?.name ?? '')
  const [questions, setQuestions] = useState<DrawnQuestion[]>(() =>
    drawWritten(Math.random),
  )
  // 시험마다 새로 그리게 열쇠를 바꾼다 — 재시험이 앞 판의 상태를 물려받지 않게.
  const [round, setRound] = useState(0)
  const startButtonRef = useRef<HTMLButtonElement>(null)
  const isResult = stage === 'result' && records.written !== undefined
  // 설문 공지(#237) — 표지·결과는 바로 띄우고, 시험·필기 중에는 숨긴다.
  useEventNoticeSnackbar(
    stage === 'intro' ? 'cover' : isResult ? 'result' : 'playing',
    startButtonRef,
  )

  const startExam = () => {
    setRecords({})
    setQuestions(drawWritten(Math.random))
    setRound((value) => value + 1)
    setStage('punch')
    setSavedName('')
    onResult(null)
    onSave(undefined)
    onStart()
  }
  const finishExam = (written: ExamRecords['written']) => {
    const complete = { ...records, written } as ExamRecords
    setRecords(complete)
    setStage('result')
    onResult(outcomeOf(complete))
    onSave({ records: complete, name: '' })
    window.scrollTo({ top: 0 })
  }

  if (stage === 'intro') {
    return (
      <HeroRankIntro
        friend={friend}
        onStart={startExam}
        startButtonRef={startButtonRef}
        comments={comments(null)}
      />
    )
  }
  if (isResult) {
    const complete = records as ExamRecords
    return (
      <HeroRankResult
        records={complete}
        outcome={outcomeOf(complete)}
        friend={friend}
        share={share}
        comments={comments}
        initialName={savedName}
        onNameCommit={(name) => {
          setSavedName(name)
          onSave({ records: complete, name })
        }}
        animeId={animeId}
        onRetry={startExam}
      />
    )
  }
  return (
    <div key={`${round}-${stage}`}>
      {stage === 'punch' && (
        <PunchExam
          onDone={(punch) => {
            setRecords((value) => ({ ...value, punch }))
            setStage('reaction')
          }}
        />
      )}
      {stage === 'reaction' && (
        <ReactionExam
          onDone={(reaction) => {
            setRecords((value) => ({ ...value, reaction }))
            setStage('jump')
          }}
        />
      )}
      {stage === 'jump' && (
        <JumpExam
          onDone={(jump) => {
            setRecords((value) => ({ ...value, jump }))
            setStage('side')
          }}
        />
      )}
      {stage === 'side' && (
        <SideStepExam
          onDone={(side) => {
            setRecords((value) => ({ ...value, side }))
            setStage('written')
          }}
        />
      )}
      {stage === 'written' && (
        <WrittenExam questions={questions} onDone={finishExam} />
      )}
    </div>
  )
}
