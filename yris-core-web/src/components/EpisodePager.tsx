import { useSyncExternalStore } from 'react'
import { Link, useNavigate } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { useDisplayEpisode } from '@/hooks/use-display-episode'
import { getEpisodePicker, subscribeEpisodePicker } from '@/lib/episode-picker'
import { pickerEntry } from '@/lib/guide-entry'
import type { GuideAnime, GuideEpisode } from '@/schemas/guide'

/**
 * 회차 페이저 (FR-6 — Figma `회차 페이저` 619:189 정합) — 흰 카드 안에 이전/다음 + 중앙
 * '회차 목록'(회차 선택 모달). 응답의 `prev`/`next`로만 만든다. null이면 그 방향은 비활성이다.
 *
 * **이동 상한은 진행도가 아니다** — 미게시 회차로도 이동되며 도착지가 "준비 중"을 낸다
 * (D-40 · SD-4). 제목이 null이면 번호만 표시한다(2026-07-30 계약 확장). 글의 회차 번호는 표시 번호이고
 * 링크는 시즌 안 번호다(SPEC-FDH-371-core-web).
 */
export function EpisodePager({
  animeId,
  anime,
  episode,
}: {
  animeId: number
  /** 중앙 '회차 목록'(모달)의 작품 컨텍스트(ED-h). */
  anime: GuideAnime
  episode: GuideEpisode
}) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  const picker = useSyncExternalStore(subscribeEpisodePicker, getEpisodePicker)

  function handleOpenList() {
    if (!picker) return
    void picker
      .open({
        animeId,
        title: anime.title,
        coverAssetUrl: anime.coverAssetUrl,
        current: {
          season: episode.seasonNumber,
          episode: episode.episodeNumber,
        },
        openFrom: 'guide_pager',
      })
      .then((next) => {
        if (!next) return
        void navigate({
          to: '/anime/$animeId/guide/$season/$episode',
          params: { animeId, season: next.season, episode: next.episode },
          state: { guideEntry: pickerEntry(next.method) },
        })
      })
  }

  return (
    <nav
      aria-label={t('guide.pager.regionLabel')}
      className="bg-surface flex items-center gap-4 rounded-2xl px-5 py-4 shadow-[0_2px_8px_0_var(--color-shadow)]"
    >
      <PagerSide
        animeId={animeId}
        label={t('guide.pager.prev')}
        link={episode.prev}
        align="start"
      />
      {picker ? (
        <button
          type="button"
          onClick={handleOpenList}
          className="border-border bg-surface text-primary hover:bg-overlay-hover flex h-11 shrink-0 items-center rounded-xl border px-4 text-[15px] font-medium"
        >
          {t('guide.pager.episodeList')}
        </button>
      ) : null}
      <PagerSide
        animeId={animeId}
        label={t('guide.pager.next')}
        link={episode.next}
        align="end"
      />
    </nav>
  )
}

function PagerSide({
  animeId,
  label,
  link,
  align,
}: {
  animeId: number
  label: string
  link: GuideEpisode['prev']
  align: 'start' | 'end'
}) {
  const { t } = useTranslation()
  const toDisplay = useDisplayEpisode(animeId)
  const alignment =
    align === 'start' ? 'items-start text-left' : 'items-end text-right'

  if (!link) {
    return (
      <span
        aria-disabled="true"
        className={`text-secondary flex flex-1 flex-col gap-0.5 opacity-50 ${alignment}`}
      >
        <span className="text-[13px] font-medium tracking-[0.18px]">
          {label}
        </span>
      </span>
    )
  }

  const episodeLabel = t(
    'guide.pager.episode',
    toDisplay({ season: link.seasonNumber, episode: link.episodeNumber }),
  )
  const arrowed =
    align === 'start'
      ? `← ${link.title ? `${episodeLabel} · ${link.title}` : episodeLabel}`
      : `${link.title ? `${episodeLabel} · ${link.title}` : episodeLabel} →`
  return (
    <Link
      to="/anime/$animeId/guide/$season/$episode"
      params={{
        animeId,
        season: link.seasonNumber,
        episode: link.episodeNumber,
      }}
      state={{ guideEntry: align === 'start' ? 'pager_prev' : 'pager_next' }}
      className={`hover:bg-overlay-hover flex flex-1 flex-col gap-0.5 rounded-md p-2 ${alignment}`}
    >
      <span className="text-secondary text-[13px] font-medium tracking-[0.18px]">
        {label}
      </span>
      <span className="text-primary text-base font-bold">{arrowed}</span>
    </Link>
  )
}
