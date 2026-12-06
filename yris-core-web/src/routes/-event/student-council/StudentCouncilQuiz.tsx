import type { Dispatch, ReactNode, RefObject } from 'react'
import { QuestionCard } from './QuestionCard'
import { QuizResultScreen } from './QuizResultScreen'
import { QuizStart } from './QuizStart'
import { ScreenHeader } from './ScreenHeader'
import { QUESTIONS } from './quiz-data'
import type { Heroine } from './quiz-data'
import type { QuizAction, QuizState } from './quiz-state'

interface StudentCouncilQuizProps {
  state: QuizState
  /** 결과 — 1위·2위 히로인. 공유 주소·문구도 이 값을 쓰므로 페이지가 한 번 정해 내려 준다. */
  result: { winner: Heroine; runnerUp: Heroine } | null
  /** 공유 주소로 들어왔을 때 친구가 받은 히로인 — 시작 화면에만 보인다. */
  friend?: Heroine
  animeId?: number
  /** 시작 화면의 「시작하기」 — 설문 공지가 이 버튼을 덮지 않게 페이지가 자리를 잰다. */
  startButtonRef?: RefObject<HTMLButtonElement | null>
  /** 공유 카드 — 화면마다 놓이는 자리만 다르다. */
  shareCard: ReactNode
  dispatch: Dispatch<QuizAction>
}

/**
 * 「내 취향 히로인은?」 퀴즈 본문 — 시작·문항·결과 화면 중 하나를 그린다. 화면마다 머리(작품 이름·제목)와
 * 공유 카드를 함께 그리는데, PC 두 칸 배치에서 그 자리가 화면마다 달라서다.
 */
export function StudentCouncilQuiz({
  state,
  result,
  friend,
  animeId,
  startButtonRef,
  shareCard,
  dispatch,
}: StudentCouncilQuizProps) {
  if (state.screen === 'start') {
    return (
      <QuizStart
        shareCard={shareCard}
        friend={friend}
        startButtonRef={startButtonRef}
        onStart={() => dispatch({ type: 'start' })}
      />
    )
  }
  if (state.screen === 'question') {
    return (
      // PC는 왼쪽에 머리·공유 카드, 오른쪽에 문항 카드. 마지막 줄(공유 카드)이 남는 높이를 받는다.
      <div className="flex flex-col gap-5 lg:grid lg:grid-cols-[minmax(0,360fr)_minmax(0,664fr)] lg:grid-rows-[auto_1fr] lg:items-start lg:gap-x-16 lg:gap-y-6 lg:pt-16">
        <ScreenHeader size="question" className="lg:gap-6" />
        <QuestionCard
          question={QUESTIONS[state.index]}
          total={QUESTIONS.length}
          selectedId={state.answers[state.index]}
          onAnswer={(heroineId) => dispatch({ type: 'answer', heroineId })}
          onBack={
            state.index > 0 ? () => dispatch({ type: 'back' }) : undefined
          }
          className="lg:col-start-2 lg:row-span-2 lg:row-start-1"
        />
        {shareCard}
      </div>
    )
  }
  if (result === null) return null
  return (
    <QuizResultScreen
      result={result.winner}
      runnerUp={result.runnerUp}
      animeId={animeId}
      shareCard={shareCard}
      onRetry={() => dispatch({ type: 'retry' })}
    />
  )
}
