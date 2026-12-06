import { useEffect, useRef, useState } from 'react'
import { Link, createFileRoute, useNavigate } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { z } from 'zod'
import { useDocumentHead } from '@/hooks/use-document-head'
import { track } from '@/lib/analytics'
import { STORAGE_KEYS, writeStored } from '@/lib/storage'
import { useEventNoticeSnackbar } from '../../-event/use-event-notice-snackbar'
import { EventFrame } from '../../-event-watch-type/EventFrame'
import { WatchTypeAnalyzing } from '../../-event-watch-type/WatchTypeAnalyzing'
import { WatchTypeIntro } from '../../-event-watch-type/WatchTypeIntro'
import { WatchTypeQuiz } from '../../-event-watch-type/WatchTypeQuiz'
import {
  QUESTIONS,
  encodeAnswers,
  scoreAnswers,
  typeByCode,
  typeBySlug,
} from '../../-event-watch-type/watch-type-data'
import {
  EV_HEADER_ACTION,
  WATCH_TYPE_EVENT_ID,
} from '../../-event-watch-type/watch-type-layout'

/** 마지막 답을 고른 뒤 결과 화면으로 넘기기까지 보여 주는 「유형을 찾는 중」 시간(ms). */
const ANALYZING_MS = 1400

const watchTypeSearchSchema = z.object({
  // 친구의 공유 링크에서 「나도 해 보기」로 들어온 경우 — 끝나면 궁합을 같이 연다. 모르는 값은 버린다.
  with: z
    .string()
    .max(20)
    .optional()
    .transform((slug) =>
      slug !== undefined && typeBySlug(slug) !== null ? slug : undefined,
    )
    .catch(undefined),
})

/**
 * 이벤트 「내 애니 시청 유형」 — 시작 화면과 12문항. 서버 없이 이 화면에서 채점해 결과 주소로 넘긴다.
 *
 * 답은 화면 상태에만 둔다(새로고침하면 처음부터). 결과는 주소가 정본이라 새로고침·공유에 상관없고, 마지막
 * 결과는 저장소에 남겨 친구의 공유 링크에서 궁합을 바로 볼 수 있게 한다.
 */
export const Route = createFileRoute('/event_/watch-type/')({
  validateSearch: watchTypeSearchSchema,
  preload: false,
  component: WatchTypePage,
})

type Stage = 'intro' | 'quiz' | 'analyzing'

function WatchTypePage() {
  const { t } = useTranslation()
  useDocumentHead({
    title: t('meta.eventWatchType.title'),
    description: t('meta.eventWatchType.description'),
    isIndexable: true,
  })
  const { with: friendSlug } = Route.useSearch()
  const navigate = useNavigate({ from: Route.fullPath })
  const [stage, setStage] = useState<Stage>('intro')
  const [answers, setAnswers] = useState<number[]>([])
  const isDone = answers.length === QUESTIONS.length
  const startButtonRef = useRef<HTMLButtonElement>(null)
  // 설문 공지(#237) — 표지는 들어오자마자 띄우고, 문항·분석 중에는 숨긴다. PC는 오른쪽 아래다 —
  // 이 이벤트는 상담 버튼이 없고, 결과 화면 왼쪽 단(머리·공유)을 가리지 않게 같은 쪽을 쓴다.
  useEventNoticeSnackbar(
    stage === 'intro' ? 'cover' : 'playing',
    startButtonRef,
    'right',
  )

  useEffect(() => {
    if (!isDone) return
    const type = typeByCode(scoreAnswers(answers))
    writeStored(STORAGE_KEYS.eventWatchType, type.slug)
    track('event_complete', {
      event_id: WATCH_TYPE_EVENT_ID,
      result_type: type.slug,
    })
    const timer = window.setTimeout(() => {
      void navigate({
        to: '/event/watch-type/$type',
        params: { type: type.slug },
        // 답(`a`)은 성향 막대와 「내 답에서 보였어요」용 — 공유 주소에는 싣지 않는다(결과 화면의 공유 주소가 따로 만든다).
        search:
          friendSlug === undefined
            ? { a: encodeAnswers(answers) }
            : { a: encodeAnswers(answers), with: friendSlug },
      })
    }, ANALYZING_MS)
    return () => window.clearTimeout(timer)
  }, [answers, friendSlug, isDone, navigate])

  const handleStart = () => {
    track('event_start', { event_id: WATCH_TYPE_EVENT_ID })
    setAnswers([])
    setStage('quiz')
  }
  const handleAnswer = (choice: number) => {
    const next = [...answers, choice]
    setAnswers(next)
    if (next.length === QUESTIONS.length) setStage('analyzing')
    window.scrollTo({ top: 0 })
  }
  const handleBack = () => setAnswers((current) => current.slice(0, -1))

  return (
    <EventFrame
      // 문항을 푸는 동안(문항·분석 중)은 바닥줄을 걷는다 — 테스트에만 눈이 가게.
      hasCredit={stage === 'intro'}
      // 문항을 푸는 중에는 띠 오른쪽을 비운다 — 잘못 눌러 답이 날아가지 않게.
      headerAction={
        stage === 'intro' ? (
          <Link to="/event/watch-type/all" className={EV_HEADER_ACTION}>
            {t('event.watchType.frame.gallery')}
          </Link>
        ) : undefined
      }
    >
      {stage === 'intro' && (
        <WatchTypeIntro onStart={handleStart} startButtonRef={startButtonRef} />
      )}
      {stage === 'quiz' && (
        <WatchTypeQuiz
          answers={answers}
          onAnswer={handleAnswer}
          onBack={handleBack}
        />
      )}
      {stage === 'analyzing' && <WatchTypeAnalyzing />}
    </EventFrame>
  )
}
