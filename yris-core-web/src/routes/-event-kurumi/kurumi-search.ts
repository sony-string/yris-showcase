import { z } from 'zod'
import { QUIZ_CHARACTERS } from './quiz'

/**
 * 성향 테스트 화면(`/event/kurumi/quiz`) 주소 쿼리 — `t`는 친구가 공유한 결과(닮은 인물 키)다. 주소창에서 사람이
 * 고칠 수 있는 값이라 허용값이 아니면 조용히 없는 것으로 떨어진다(오류 화면이 될 이유가 없다).
 */
export const quizSearchSchema = z.object({
  t: z.enum(QUIZ_CHARACTERS).optional().catch(undefined),
})
