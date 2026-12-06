import { useReducer, useRef } from 'react'
import { createFileRoute, useNavigate } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { z } from 'zod'
import { useDocumentHead } from '@/hooks/use-document-head'
import { shareUrl } from '@/lib/share-link'
import { EventNoticeRoom } from './-event/EventNoticeRoom'
import { eventPath, getEvent } from './-event/events'
import { useEventNoticeSnackbar } from './-event/use-event-notice-snackbar'
import { useEventShare } from './-event/use-event-share'
import { Corner, Strip } from './-event/student-council/Corner'
import { Credit } from './-event/student-council/Credit'
import { DecoCircles } from './-event/student-council/DecoCircles'
import { ShareCard } from './-event/student-council/ShareCard'
import { StudentCouncilQuiz } from './-event/student-council/StudentCouncilQuiz'
import { studentCouncilKakaoFeed } from './-event/student-council/share/kakao-feed'
import { HEROINE_IDS, heroineById } from './-event/student-council/quiz-data'
import { pickResult } from './-event/student-council/quiz-score'
import {
  INITIAL_QUIZ_STATE,
  quizReducer,
} from './-event/student-council/quiz-state'
import type { QuizAction } from './-event/student-council/quiz-state'
import {
  BODY_FONT,
  STUDENT_COUNCIL_THEME,
} from './-event/student-council/sc-theme'
import { useStudentCouncilFonts } from './-event/student-council/use-student-council-fonts'

/**
 * 공유 주소의 결과 — `?t=<히로인>`. 받은 사람의 시작 화면에 「친구의 결과」로 보인다. 등록하지 않은 값은 없는
 * 것으로 떨어진다(주소창에서 사람이 고칠 수 있는 값이다).
 */
const studentCouncilSearchSchema = z.object({
  t: z.enum(HEROINE_IDS).optional().catch(undefined),
})

/**
 * 「학생회에도 구멍은 있다!」 내 취향 히로인 찾기 — 7문항에 답하면 후보 5명 중 취향 1·2위를 알려 준다.
 *
 * 작품 분위기의 별개 화면이다(시안 A 「학생회실 만화 팝」) — 사이트 머리줄·바닥줄은 셸이 `/event/` 아래에서
 * 그리지 않고, 이 페이지가 구석 로고·5색 띠·출처 줄을 직접 그린다. 색·글꼴도 이 페이지 안에서만 단다.
 *
 * 진행은 이 화면 안에서만 산다(저장·서버 없음). 결과가 나오면 공유 주소에 결과 쿼리(`?t=`)를 붙이고 공유 문구·
 * 카카오톡 메시지에 그 히로인 이름을 싣는다. 결과 화면의 공유 카드는 결과 카드 이미지 저장도 둔다. 「나도 해 보기」를
 * 누르면 받은 쿼리를 주소에서 걷는다.
 */
export const Route = createFileRoute('/event/student-council')({
  validateSearch: studentCouncilSearchSchema,
  component: StudentCouncilEventPage,
})

const EVENT = getEvent('student-council')

function StudentCouncilEventPage() {
  const { t } = useTranslation()
  const { t: friendId } = Route.useSearch()
  const navigate = useNavigate({ from: Route.fullPath })
  const [state, dispatch] = useReducer(quizReducer, INITIAL_QUIZ_STATE)
  const startButtonRef = useRef<HTMLButtonElement>(null)
  const picked = state.screen === 'result' ? pickResult(state.answers) : null
  const result =
    picked === null
      ? null
      : {
          winner: heroineById(picked.winner),
          runnerUp: heroineById(picked.runnerUp),
        }
  const friend = friendId === undefined ? undefined : heroineById(friendId)
  const title = t(EVENT.titleKey)
  const description = t(EVENT.descriptionKey)
  useStudentCouncilFonts()
  // 설문 공지(#237) — 시작 화면·결과는 바로 띄우고, 문항 중엔 숨김.
  useEventNoticeSnackbar(
    state.screen === 'start'
      ? 'cover'
      : state.screen === 'question'
        ? 'playing'
        : 'result',
    startButtonRef,
  )
  useDocumentHead({
    title,
    description,
    isIndexable: true,
    canonicalPath: eventPath(EVENT.slug),
  })
  const path = eventPath(EVENT.slug)
  const eventUrl =
    result === null ? shareUrl(path) : shareUrl(`${path}?t=${result.winner.id}`)
  const resultText =
    result === null
      ? null
      : t('event.studentCouncil.shareText', { name: t(result.winner.nameKey) })
  const share = useEventShare({
    url: eventUrl,
    title,
    text: resultText ?? description,
    xText: resultText ?? title,
    kakaoFeed: studentCouncilKakaoFeed(t, {
      path,
      title,
      description,
      heroine: result?.winner,
    }),
    analytics: { eventId: 'student_council', resultType: result?.winner.id },
  })

  function handleQuizAction(action: QuizAction) {
    dispatch(action)
    if (action.type === 'start' && friendId !== undefined) {
      void navigate({ search: {}, replace: true, resetScroll: false })
    }
  }

  return (
    <div
      style={STUDENT_COUNCIL_THEME}
      className={`relative isolate flex flex-1 flex-col overflow-clip bg-(--sc-paper) text-(--sc-ink) ${BODY_FONT}`}
    >
      <DecoCircles screen={state.screen} />
      <Corner />
      <Strip />
      <div className="mx-auto flex w-full max-w-140 flex-1 flex-col gap-5 px-5 pt-7 pb-9 lg:max-w-320 lg:gap-14 lg:px-12 lg:pt-0 lg:pb-8 xl:px-24">
        <StudentCouncilQuiz
          state={state}
          result={result}
          friend={friend}
          animeId={EVENT.animeId}
          startButtonRef={startButtonRef}
          shareCard={
            <ShareCard url={eventUrl} share={share} heroine={result?.winner} />
          }
          dispatch={handleQuizAction}
        />
        <Credit />
      </div>
      <EventNoticeRoom />
    </div>
  )
}
