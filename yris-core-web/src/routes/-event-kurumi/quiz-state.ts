import { QUIZ_QUESTIONS, scoreQuiz, type QuizCharacter } from './quiz'

/**
 * 성향 테스트 진행 상태 — 화면 안에서만 산다(저장·서버·주소 없음, 결과만 공유 주소 `?t=`에 싣는다). 학생회
 * 이벤트의 `quiz-state`와 같은 규칙이다 — 첫 화면(「오늘의 시장」)에서 「시작하기」를 누르면 1번 문항.
 *
 * `answers[i]`는 i+1번 문항에서 고른 인물이다. 보기를 고르면 그 자리를 덮어쓰고 바로 다음 문항으로, 마지막
 * 문항이면 곧바로 결과로 간다. 이전 문항으로 돌아가도 뒤 문항의 답은 남겨 두어, 다시 앞으로 오면 고른 보기가
 * 보인다. 「다시 하기」는 첫 화면이 아니라 1번 문항으로 간다(시장은 방금 봤다).
 */
export type QuizState =
  | { screen: 'intro' }
  | { screen: 'question'; index: number; answers: readonly QuizCharacter[] }
  | { screen: 'result'; answers: readonly QuizCharacter[] }

export type QuizAction =
  | { type: 'start' }
  | { type: 'answer'; answer: QuizCharacter }
  | { type: 'back' }
  | { type: 'retry' }

export const INITIAL_QUIZ_STATE: QuizState = { screen: 'intro' }

const FIRST_QUESTION: QuizState = { screen: 'question', index: 0, answers: [] }

export function quizResult(state: QuizState): QuizCharacter | null {
  return state.screen === 'result' ? scoreQuiz(state.answers) : null
}

export function quizReducer(state: QuizState, action: QuizAction): QuizState {
  switch (action.type) {
    case 'start':
    case 'retry':
      return FIRST_QUESTION
    case 'answer': {
      if (state.screen !== 'question') return state
      const answers = [
        ...state.answers.slice(0, state.index),
        action.answer,
        ...state.answers.slice(state.index + 1),
      ]
      const nextIndex = state.index + 1
      return nextIndex < QUIZ_QUESTIONS.length
        ? { screen: 'question', index: nextIndex, answers }
        : { screen: 'result', answers }
    }
    case 'back':
      if (state.screen !== 'question' || state.index === 0) return state
      return { ...state, index: state.index - 1 }
  }
}
