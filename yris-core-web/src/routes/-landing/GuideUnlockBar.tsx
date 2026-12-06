import { useTranslation } from 'react-i18next'
import { useLanguage } from '@/hooks/use-language'
import { useLandingDemo } from './landing-demo'

interface GuideUnlockBarProps {
  /** 지금 열린 마지막 회차. */
  episode: number
  /** 바로 전에 열려 있던 회차 — 안내 한 줄이 무엇이 바뀌었는지 말한다. 처음엔 `episode`와 같다. */
  from: number
  onEpisodeChange: (episode: number) => void
}

/**
 * 경계 데모 띠 아래 줄 — 왼쪽 안내 한 줄, 오른쪽 「이전 화」(다시 가리기). 다음 화를 여는 단추는 띠의 첫 잠긴
 * 칸이 맡는다(`EpisodeStripFrame` — 「N화도 봤어요?」).
 *
 * 안내는 처음엔 「N화까지만 보여요」, 앞으로 열면 「N화 열림: 새 인물 등장」, 되돌리면 「N화부터 숨김」이다.
 * 바뀔 때 보조 기술이 읽도록 `aria-live`를 단다.
 */
export function GuideUnlockBar({
  episode,
  from,
  onEpisodeChange,
}: GuideUnlockBarProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const demo = useLandingDemo()

  const arrivals = demo.characters
    .filter(
      (character) =>
        character.firstEpisode > from && character.firstEpisode <= episode,
    )
    .map((character) => character.name[language])
  const status =
    episode > from
      ? arrivals.length > 0
        ? t('landing.guide.gate.openedWith', {
            n: episode,
            names: arrivals.join(', '),
          })
        : t('landing.guide.gate.opened', { n: episode })
      : episode < from
        ? t('landing.guide.gate.hidden', { n: episode + 1 })
        : t('landing.guide.gate.status', { n: episode })

  return (
    <div className="flex min-h-11 items-center justify-between gap-4">
      <p
        aria-live="polite"
        className="text-primary lg:text-landing-label min-w-0 text-base font-bold break-keep"
      >
        {status}
      </p>
      {episode > 1 && (
        <button
          type="button"
          onClick={() => onEpisodeChange(episode - 1)}
          className="text-secondary hover:text-primary focus-visible:outline-accent lg:text-landing-label h-11 shrink-0 px-2 text-base underline underline-offset-4 focus-visible:outline-2 focus-visible:outline-offset-2"
        >
          {t('landing.guide.gate.prev')}
        </button>
      )}
    </div>
  )
}
