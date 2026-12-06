import { useReducer, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useEventNoticeSnackbar } from '../-event/use-event-notice-snackbar'
import { KurumiButton } from './KurumiButton'
import { KurumiComments } from './KurumiComments'
import { KurumiDisclaimer, KurumiGuideCta } from './KurumiGuideCta'
import { KurumiSection } from './KurumiSection'
import { useKurumiName } from './kurumi-name'
import { QUIZ_QUESTIONS, type QuizCharacter } from './quiz'
import {
  INITIAL_QUIZ_STATE,
  quizReducer,
  quizResult,
  type QuizAction,
} from './quiz-state'
import { QuizMarketIntro } from './QuizMarketIntro'
import { QuizQuestionCard } from './QuizQuestionCard'
import { QuizResultCard } from './QuizResultCard'
import { ResultShare } from './share/ResultShare'
import { useQuizShareCard } from './use-quiz-share-card'
import type { NotifyKurumi } from './use-kurumi-snackbar'

interface KurumiQuizProps {
  /** 친구가 공유한 결과(`/event/kurumi/quiz?t=`) — 있으면 테스트 대신 친구 결과를 먼저 보인다. */
  friendCharacter: QuizCharacter | undefined
  onTryMine: () => void
  onNotify: NotifyKurumi
}

/**
 * 「내 투자 성향, 누구랑 닮았을까?」 화면 — 첫 화면 「오늘의 시장」 → 한 화면에 한 문항(`quiz-state`) → 결과.
 * 보기를 누르면 바로 다음 문항, 5번째에서 고르면 곧바로 결과다. 진행은 저장하지 않고 주소에도 싣지 않는다
 * (새로 고치면 첫 화면부터). 결과는 공유 주소(`?t=<인물>`)로만 남는다.
 *
 * 결과(내 결과·친구 결과) 뒤는 결과 카드(버튼 줄) → Yris 1화 가이드 안내 → 고지 → 훈수 댓글 순이고, 이 화면만
 * 아래로 길어진다.
 */
export function KurumiQuiz({
  friendCharacter,
  onTryMine,
  onNotify,
}: KurumiQuizProps) {
  const { t } = useTranslation()
  const [state, dispatch] = useReducer(quizReducer, INITIAL_QUIZ_STATE)
  // 처음 그릴 때는 초점을 옮기지 않는다 — 화면에 들어온 링크·주소에서 초점이 갑자기 문항으로 튀지 않게.
  const [hasInteracted, setHasInteracted] = useState(false)
  const startButtonRef = useRef<HTMLButtonElement>(null)
  const result = quizResult(state)
  // 설문 공지(#237) — 친구 결과·내 결과·「오늘의 시장」은 바로 띄우고, 문항 중엔 숨김.
  useEventNoticeSnackbar(
    friendCharacter !== undefined || state.screen === 'result'
      ? 'result'
      : state.screen === 'intro'
        ? 'cover'
        : 'playing',
    startButtonRef,
  )

  function handleQuizAction(action: QuizAction) {
    setHasInteracted(true)
    dispatch(action)
  }

  return (
    <KurumiSection
      title={t('event.kurumi.quiz.title')}
      lead={
        friendCharacter === undefined && result === null
          ? t('event.kurumi.quiz.lead')
          : undefined
      }
      tone="bg"
    >
      {friendCharacter !== undefined && (
        <>
          <QuizResultCard
            character={friendCharacter}
            owner="friend"
            actions={
              <KurumiButton
                label={t('event.kurumi.quiz.tryMine')}
                variant="primary"
                onClick={onTryMine}
              />
            }
          />
          <ResultFooter result={null} />
        </>
      )}
      {friendCharacter === undefined && state.screen === 'intro' && (
        <QuizMarketIntro
          startButtonRef={startButtonRef}
          onStart={() => handleQuizAction({ type: 'start' })}
        />
      )}
      {friendCharacter === undefined && state.screen === 'question' && (
        <QuizQuestionCard
          question={QUIZ_QUESTIONS[state.index]}
          number={state.index + 1}
          total={QUIZ_QUESTIONS.length}
          selected={state.answers[state.index]}
          shouldFocus={hasInteracted}
          onAnswer={(answer) => handleQuizAction({ type: 'answer', answer })}
          onBack={
            state.index > 0
              ? () => handleQuizAction({ type: 'back' })
              : undefined
          }
        />
      )}
      {friendCharacter === undefined && result !== null && (
        <>
          <QuizResultCard
            character={result}
            owner="mine"
            shouldFocus={hasInteracted}
            actions={
              <>
                <KurumiButton
                  label={t('event.kurumi.quiz.retry')}
                  className="w-full"
                  onClick={() => handleQuizAction({ type: 'retry' })}
                />
                <QuizResultShare character={result} onNotify={onNotify} />
              </>
            }
          />
          <ResultFooter result={result} />
        </>
      )}
    </KurumiSection>
  )
}

/** 내 결과의 「결과 공유」 — 주소 `?t=<인물>`, 이미지는 `kurumi-quiz-result.png`. */
function QuizResultShare({
  character,
  onNotify,
}: {
  character: QuizCharacter
  onNotify: NotifyKurumi
}) {
  const { t } = useTranslation()
  const name = useKurumiName()
  const card = useQuizShareCard(character)

  return (
    <ResultShare
      path={`/event/kurumi/quiz?t=${character}`}
      gamePath="/event/kurumi/quiz"
      title={t('event.kurumi.quiz.shareTitle', {
        name,
        character: t(`event.kurumi.quiz.character.${character}.name`),
      })}
      kakaoDescription={t(`event.kurumi.quiz.character.${character}.nickname`)}
      fileName="kurumi-quiz-result.png"
      analytics={{ eventId: 'kurumi_quiz', resultType: character }}
      card={card}
      onNotify={onNotify}
    />
  )
}

/**
 * 결과 아래 — Yris 1화 가이드 안내, 작은 고지, 훈수 댓글. `result`는 내 결과(훈수에 함께 남는다)이고 친구 결과
 * 화면이면 null이다.
 */
function ResultFooter({ result }: { result: QuizCharacter | null }) {
  return (
    <div className="flex flex-col gap-2">
      <KurumiGuideCta />
      <KurumiDisclaimer />
      <KurumiComments
        result={result === null ? null : { game: 'QUIZ', code: result }}
      />
    </div>
  )
}
