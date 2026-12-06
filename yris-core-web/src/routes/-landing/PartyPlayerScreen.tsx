import {
  FRIEREN_SCENE_WIDTH,
  FRIEREN_SCENES,
  tmdbImageUrl,
  tmdbSceneSrcSet,
} from './frieren-episodes'
import { PARTY_CLOCK, formatClock } from './party-demo-data'
import { LandingPauseIcon } from './LandingIcon'
import { FullscreenIcon, NextEpisodeIcon, VolumeIcon } from './PartyIcons'
import { PartyPoster } from './PartyParts'

interface PartyPlayerScreenProps {
  /** 왼쪽 위 작품·회차 글씨. */
  caption: string
  /** 지금 재생 위치(초). */
  seconds: number
}

const STILL = FRIEREN_SCENES.playerStill
const STILL_SRCSET = tmdbSceneSrcSet(STILL, FRIEREN_SCENE_WIDTH.playerStill)
const ICON = 'size-4 lg:size-5'

/**
 * 중립 플레이어 — 장송의 프리렌 2화 장면(TMDB 스틸, 벽난로 앞 하이터와 프리렌) 위에 재생 막대와
 * 조작부를 얹는다. 글씨·조작부 뒤는 반투명한 평평한 면이다(그라데이션을 쓰지 않는다).
 *
 * 넷플릭스 로고·빨강·UI를 흉내 내지 않는다(constraints C-3) — 막대와 아이콘은 흰 단색이다.
 * 보조 기술에는 감춘다(장식). 무엇을 보여 주는지는 바깥의 제목·설명이 말한다.
 */
export function PartyPlayerScreen({
  caption,
  seconds,
}: PartyPlayerScreenProps) {
  const ratio = Math.min(seconds / PARTY_CLOCK.totalSec, 1)
  const position = `${(ratio * 100).toFixed(2)}%`

  return (
    <div
      aria-hidden
      className="bg-landing-screen text-on-landing-screen relative size-full overflow-hidden"
    >
      <PartyPoster
        url={tmdbImageUrl(STILL, 'w1280')}
        srcSet={STILL_SRCSET}
        sizes="(min-width: 1024px) 70vw, 100vw"
        className="absolute inset-0 size-full"
      />
      <p className="bg-landing-screen/70 absolute top-4 left-4 rounded-sm px-2.5 py-1 text-base font-bold lg:top-5 lg:left-5">
        {caption}
      </p>
      <div className="bg-landing-screen/70 absolute inset-x-0 bottom-0 flex flex-col gap-3 px-5 pt-4 pb-4 lg:px-6 lg:pb-5">
        <span className="bg-on-landing-screen/25 relative block h-1 rounded-full">
          <span
            className="bg-on-landing-screen block h-full rounded-full transition-[width] duration-1000 ease-linear motion-reduce:transition-none"
            style={{ width: position }}
          />
          <span
            className="bg-on-landing-screen absolute top-1/2 size-3 -translate-1/2 rounded-full transition-[left] duration-1000 ease-linear motion-reduce:transition-none"
            style={{ left: position }}
          />
        </span>
        <span className="flex items-center gap-3 lg:gap-4">
          <LandingPauseIcon className={ICON} />
          <NextEpisodeIcon className={ICON} />
          <VolumeIcon className={ICON} />
          <span className="text-base font-bold whitespace-nowrap tabular-nums">
            {formatClock(seconds)} / {formatClock(PARTY_CLOCK.totalSec)}
          </span>
          <FullscreenIcon className={`ml-auto ${ICON}`} />
        </span>
      </div>
    </div>
  )
}
