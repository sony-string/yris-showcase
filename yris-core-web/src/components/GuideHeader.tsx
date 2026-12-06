import { useSyncExternalStore } from 'react'
import { useNavigate } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { AnimeCover } from '@/components/AnimeCover'
import { FlagIcon } from '@/components/FlagIcon'
import { GuideLikeButton } from '@/components/GuideLikeButton'
import { GuideShareButton } from '@/components/GuideShareButton'
import { useDisplayEpisode } from '@/hooks/use-display-episode'
import { getEpisodePicker, subscribeEpisodePicker } from '@/lib/episode-picker'
import { pickerEntry } from '@/lib/guide-entry'
import { i18n } from '@/lib/i18n'
import type { GuideAnime, GuideEpisode } from '@/schemas/guide'

/**
 * 작품 Hero (FR-3 — Figma `💻 FDH-7 Guide` 609:54 정합, 2026-07-30) — 다크 그라데이션 배너 ·
 * 커버 180×254 · 브레드크럼 · 제목 42 · 회차 기준 서브 · 칩 · "지금 보는 회차" 기준 박스 +
 * '회차 변경'.
 *
 * **여기 없는 것이 계약이다**: 현재 진행도 표시(D-31 · LD-8)와 완결 여부(PRD R-7)는 어떤
 * 형태로도 두지 않는다 — 케이스 2·3이 DOM 부재를 단언한다. 시안의 '완결' 칩은 그래서
 * 옮기지 않는다(기능 계약이 시각 정본에 앞선다 — R-7 명시 금지).
 */

/** 시안 Hero 장식 그라데이션(스크림 + 보라→골드) — 커버 키 컬러 추출 연출은 후속 여지. */
const HERO_BACKGROUND =
  'linear-gradient(180deg, rgba(15,10,20,0.15) 0%, rgba(15,10,20,0.55) 45%, rgba(15,10,20,0.92) 100%), linear-gradient(159deg, rgb(43,36,56) 14%, rgb(92,74,122) 54%, rgb(201,160,106) 86%)'

/** 오른쪽 위 알약 버튼(「공유하기」·「오류 신고」) — 둘이 같은 모양이다. */
const HERO_ACTION =
  'bg-surface text-primary flex h-9 shrink-0 items-center gap-1.5 rounded-full px-4 text-sm font-medium'

export function GuideHeader({
  animeId,
  anime,
  episode,
  shareTitle,
  onReport,
}: {
  animeId: number
  anime: GuideAnime
  episode: GuideEpisode
  /** 공유 시트 제목 — 문서 제목과 같은 문구다(회차 제목 없음). */
  shareTitle: string
  /** 「오류 신고」를 누른 순간 — 로그인 여부 판정과 모달은 라우트가 진다. */
  onReport: () => void
}) {
  const { t } = useTranslation()
  const navigate = useNavigate()
  // 구독으로 읽는다 — 호스트 등록이 렌더 뒤(effect)라 직독은 첫 화면에서 스테일이다.
  const picker = useSyncExternalStore(subscribeEpisodePicker, getEpisodePicker)
  const toDisplay = useDisplayEpisode(animeId)

  // 장르는 코드만 온다(SD-12) — 번들에 표시명이 없는 미지 코드는 chip을 내지 않는다(깨진 키 비노출).
  const genreKey = anime.genreCode ? `genre.${anime.genreCode}` : null
  const genreLabel = genreKey && i18n.exists(genreKey) ? t(genreKey) : null

  const episodeBasis = t(
    'guide.header.episodeBasis',
    toDisplay({ season: episode.seasonNumber, episode: episode.episodeNumber }),
  )

  function handleChangeEpisode() {
    if (!picker) return
    // 결합면은 정규형 URL로의 navigate 하나다(LD-3) — 선택이 진행도를 건드리지 않는다(SD-6).
    void picker
      .open({
        animeId,
        title: anime.title,
        coverAssetUrl: anime.coverAssetUrl,
        current: {
          season: episode.seasonNumber,
          episode: episode.episodeNumber,
        },
        openFrom: 'guide_header',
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
    <header
      className="text-on-dark @container relative flex flex-col justify-end overflow-hidden rounded-2xl p-6 sm:p-10"
      style={{ backgroundImage: HERO_BACKGROUND }}
    >
      {/* 오른쪽 위 — 좋아요(SPEC-FDH-401 §9)·공유·신고가 한 묶음으로 선다. 히어로 폭이 넉넉할 때만 겹쳐
          띄우고, 좁으면 묶음이 제 줄을 차지한다 — 겹쳐 띄우면 버튼 폭이 브레드크럼을 덮는다. 화면 폭이 아니라
          히어로 폭으로 가르는 것은 챗봇 패널이 열리면 같은 화면에서도 히어로가 좁아져서다.

          신고는 정본 진입이다 — 본문 선택 칩은 보조라, 키보드·스크린리더 사용자도 여기로 같은 모달에 닿는다.

          z 를 올리는 것은 겹침 때문이다. 아래 숨결 문구가 opacity 를 쓰는데, 반투명 요소는
          위치를 잡지 않아도 위치 잡은 요소와 같은 층에 그려진다 — 그래서 뒤에 오는 그 문단이
          이 묶음의 아랫부분을 덮고, 덮인 만큼 클릭이 문단에게 간다. */}
      <div className="z-10 mb-4 flex items-center justify-end gap-2 @4xl:absolute @4xl:top-10 @4xl:right-10 @4xl:mb-0">
        <GuideLikeButton animeId={animeId} />
        <GuideShareButton
          path={`/anime/${animeId}/guide/${episode.seasonNumber}/${episode.episodeNumber}`}
          title={shareTitle}
          className={HERO_ACTION}
        />
        <button type="button" onClick={onReport} className={HERO_ACTION}>
          <FlagIcon aria-hidden className="size-4" />
          {t('guide.report.open')}
        </button>
      </div>

      <div className="flex items-end gap-6">
        <AnimeCover
          url={anime.coverAssetUrl}
          animeTitle={anime.title}
          className="hidden h-[254px] w-[180px] shrink-0 rounded-xl border border-white/20 shadow-[0_12px_40px_0_rgba(0,0,0,0.5)] sm:block"
          isDecorative
          isOnDark
        />
        <div className="flex min-w-0 flex-1 flex-col gap-3">
          <p className="text-[15px] font-medium opacity-90">
            {t('guide.hero.breadcrumb', { title: anime.title })}
          </p>
          <h1 className="font-heading text-3xl leading-tight sm:text-[42px]">
            {anime.title}
          </h1>
          <p className="text-[17px]">
            {episodeBasis}
            {episode.title ? ` — ${episode.title}` : null}
          </p>
          <ul className="flex flex-wrap gap-2">
            {anime.totalEpisodes !== null ? (
              <li className="rounded-full bg-white/10 px-3 py-1 text-[13px] font-medium">
                {t('guide.header.totalEpisodes', {
                  episodes: anime.totalEpisodes,
                })}
              </li>
            ) : null}
            {genreLabel ? (
              <li className="rounded-full bg-white/10 px-3 py-1 text-[13px] font-medium">
                {genreLabel}
              </li>
            ) : null}
          </ul>
          <div className="flex flex-wrap items-center gap-4">
            <div className="flex items-center gap-3 rounded-lg border border-white/20 bg-white/10 py-3 pr-3 pl-4">
              <div className="flex flex-col gap-0.5">
                <p className="text-[13px] font-medium">
                  {t('guide.hero.currentEpisode')}
                </p>
                <p className="text-[17px] font-bold">{episodeBasis}</p>
              </div>
              {picker ? (
                <button
                  type="button"
                  onClick={handleChangeEpisode}
                  className="bg-surface border-border text-primary flex h-11 shrink-0 items-center rounded-xl border px-4 text-[15px] font-medium"
                >
                  {t('guide.header.changeEpisode')}
                </button>
              ) : null}
            </div>
            <p className="text-[15px] opacity-90">
              {t('guide.hero.changeNotice')}
            </p>
          </div>
        </div>
      </div>
    </header>
  )
}
