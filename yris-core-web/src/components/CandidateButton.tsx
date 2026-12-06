import { useTranslation } from 'react-i18next'
import { useDisplayEpisode } from '@/hooks/use-display-episode'
import type { RecallPoint } from '@/schemas/episode-recall'

interface CandidateButtonProps {
  /** 표시 회차 번호를 읽을 작품(SPEC-FDH-371-core-web). */
  animeId: number
  episode: RecallPoint
  state: 'default' | 'stale' | 'notReady'
  onClick: () => void
}

/**
 * 후보 회차 버튼 (Figma `FDH112/CandidateButton` · SPEC-FDH-112-web §2.8).
 *
 * 글은 「시즌 {s} · {e}화」 번호뿐이다 — 회차 제목을 쓰지 않는다(SD-9). 누를 수 있는 것은
 * Default뿐이고, 잠금은 Stale 모양이다. NotReady는 「가이드 준비 중」을 함께 보인다(SD-6).
 */
export function CandidateButton({
  animeId,
  episode,
  state,
  onClick,
}: CandidateButtonProps) {
  const { t } = useTranslation()
  const toDisplay = useDisplayEpisode(animeId)
  const shown = toDisplay({
    season: episode.seasonNumber,
    episode: episode.episodeNumber,
  })
  const label = t('recall.candidate', { s: shown.season, e: shown.episode })

  return (
    <button
      type="button"
      disabled={state !== 'default'}
      onClick={onClick}
      data-state={state}
      className={
        state === 'default'
          ? 'border-border bg-surface text-primary hover:bg-overlay-hover flex w-full items-center justify-between gap-2 rounded-xl border px-4 py-3 text-left text-base font-medium'
          : 'border-border bg-muted text-secondary flex w-full cursor-not-allowed items-center justify-between gap-2 rounded-xl border px-4 py-3 text-left text-base'
      }
    >
      <span>{label}</span>
      {state === 'notReady' && (
        <span className="text-secondary shrink-0 text-sm">
          {t('recall.notReady')}
        </span>
      )}
    </button>
  )
}
