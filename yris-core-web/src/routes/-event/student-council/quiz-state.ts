import { QUESTIONS } from './quiz-data'
import type { HeroineId } from './quiz-data'

/**
 * 퀴즈 진행 상태 — 화면 안에서만 산다. 저장소·서버에 싣지 않는다. 결과만 공유 주소의 쿼리(`?t=`)로 나간다.
 *
 * `answers[i]`는 i+1번 문항에서 고른 히로인이다. 이전 문항으로 돌아가 다시 고르면 그 자리를 덮어쓴다 —
 * 점수가 쌓이지 않고 바뀐다. 돌아가도 뒤 문항의 답은 남겨 두어, 다시 앞으로 오면 고른 보기가 보인다.
 */
export type QuizState =
  | { screen: 'start' }
  | { screen: 'question'; index: number; answers: readonly HeroineId[] }
  | { screen: 'result'; answers: readonly HeroineId[] }

export type QuizAction =
  | { type: 'start' }
  | { type: 'answer'; heroineId: HeroineId }
  | { type: 'back' }
  | { type: 'retry' }

export const INITIAL_QUIZ_STATE: QuizState = { screen: 'start' }

const FIRST_QUESTION: QuizState = { screen: 'question', index: 0, answers: [] }

export function quizReducer(state: QuizState, action: QuizAction): QuizState {
  switch (action.type) {
    case 'start':
    case 'retry':
      return FIRST_QUESTION
    case 'answer': {
      if (state.screen !== 'question') return state
      const answers = [
        ...state.answers.slice(0, state.index),
        action.heroineId,
        ...state.answers.slice(state.index + 1),
      ]
      const nextIndex = state.index + 1
      return nextIndex < QUESTIONS.length
        ? { screen: 'question', index: nextIndex, answers }
        : { screen: 'result', answers }
    }
    case 'back':
      if (state.screen !== 'question' || state.index === 0) return state
      return { ...state, index: state.index - 1 }
  }
}
