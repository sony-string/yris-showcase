import { useTranslation } from 'react-i18next'
import { useKurumiName } from './kurumi-name'
import { QUIZ_PROFILES, type QuizCharacter } from './quiz'
import { SHARE_CARD_HOST, type ShareCard } from './share/share-card'

/** 게임 2 결과의 공유 이미지 내용 — 「나는 ○○형 투자자」·인물 표정·별명, 한 줄 독설. */
export function useQuizShareCard(character: QuizCharacter): ShareCard {
  const { t } = useTranslation()
  const name = useKurumiName()

  return {
    brand: t('event.kurumi.meta.title', { name }),
    eyebrow: `${t('event.kurumi.cover.gameTag', { number: 2 })} · ${t('event.kurumi.quiz.title')}`,
    caption: t('event.kurumi.quiz.mine'),
    image: QUIZ_PROFILES[character].image,
    headline: t('event.kurumi.shareCard.quizHeadline', {
      character: t(`event.kurumi.quiz.character.${character}.name`),
    }),
    headlineColor: 'primary',
    tag: t(`event.kurumi.quiz.character.${character}.nickname`),
    box: {
      label: t('event.kurumi.quiz.result.roastLabel'),
      text: t(`event.kurumi.quiz.character.${character}.roast`),
    },
    stats: [],
    cta: t('event.kurumi.shareCard.cta'),
    url: `${SHARE_CARD_HOST}/event/kurumi/quiz`,
    credit: t('event.kurumi.shareCard.credit'),
  }
}
