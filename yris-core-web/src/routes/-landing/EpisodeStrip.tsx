import { useRef, useState, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { useLanguage } from '@/hooks/use-language'
import {
  clampEpisode,
  EPISODE_STRIP_GEOMETRY,
  handleLeft,
  trackWidth,
} from './episode-strip-geometry'
import type { RollDirection } from './EpisodeStripCount'
import { EpisodeStripFrame } from './EpisodeStripFrame'
import { EpisodeStripHandle } from './EpisodeStripHandle'
import { EpisodeStripHint } from './EpisodeStripHint'
import { LANDING_ACCENT } from './landing-accent'
import { demoStillUrl, useLandingDemo } from './landing-demo'
import { useEpisodeStripControl } from './use-episode-strip-control'
import { useEpisodeStripFollow } from './use-episode-strip-follow'

export interface EpisodeStripProps {
  /** 손잡이가 선 회차 — 1화부터 이 회차까지가 「본 구간」이다(1~max). */
  episode: number
  /** 띠에 놓을 마지막 회차(프리렌 시즌 1이면 28). */
  max: number
  /**
   * 스틸을 불러도 되는 마지막 회차 — 경계 데모는 경계가 닿은 가장 먼 회차. 띠는 이 회차와 사용자가 띠를
   * 직접 옮겨 닿은 가장 먼 회차 중 큰 쪽까지만 `<img>`를 그리고, 그 뒤 프레임은 이미지 요청 자체를 하지
   * 않는다. 띠 밖(「N화도 봤어요」 단추 등)에서 회차를 옮기면 쓰는 쪽이 이 값을 함께 올린다.
   */
  revealUpTo: number
  /** 있으면 조작 가능(← → · 끌기 · 프레임 누르기). 없으면 정적 표시. */
  onEpisodeChange?: (episode: number) => void
  /** 띠 아래 줄 오른쪽 끝에 놓는 조작(데모 멈춤 단추). 왼쪽에는 키 힌트가 선다. */
  controls?: ReactNode
  /** 슬라이더 이름. 기본 「여기까지 봤어요」. */
  label?: string
  /** 있으면 조작형 띠의 첫 잠긴 칸 단추 위에 띄우는 말풍선 글자(처음 한 번 안내용 — 끄는 건 쓰는 쪽 몫). */
  nextHint?: string
  className?: string
}

/** 여러 칸을 한 번에 넘을 때 칸마다 늦추는 시간(ms)과 그 상한(칸 수). */
const WIPE_STAGGER_MS = 40
const WIPE_STAGGER_MAX = 6

/**
 * 회차 띠 — 데모 작품(기본 장송의 프리렌) 1~max화 프레임이 가로로 이어지고, 손잡이 앞은 스틸, 뒤는 서리 낀 면에 번호·제목만.
 *
 * 띠는 뷰포트 안에서 가로로 스크롤하고(페이지 밖으로 새지 않는다), 손잡이가 가장자리로 가면 따라 민다.
 * 손잡이가 프레임을 넘으면 서리가 왼→오 240ms에 걷히고 「N화까지」 숫자가 한 칸 굴러 올라간다.
 * 사용법과 규칙은 `temp/landing/STYLE.md` §EpisodeStrip.
 */
export function EpisodeStrip({
  episode,
  max,
  revealUpTo,
  onEpisodeChange,
  controls,
  label,
  nextHint,
  className = '',
}: EpisodeStripProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const demo = useLandingDemo()
  const viewportRef = useRef<HTMLDivElement>(null)
  const trackRef = useRef<HTMLDivElement>(null)
  const geometry = EPISODE_STRIP_GEOMETRY
  const current = clampEpisode(episode, max)
  const { userReach, isDragging, select, control } = useEpisodeStripControl({
    current,
    max,
    geometry,
    trackRef,
    onEpisodeChange,
  })
  // 직전 회차 — 서리 물결의 순서와 숫자가 구르는 방향을 정한다(렌더 중 갱신: 이전 값에서 파생한 상태).
  const [move, setMove] = useState({ from: episode, to: episode })
  if (move.to !== episode) setMove({ from: move.to, to: episode })

  const revealed = Math.max(revealUpTo, userReach)
  const isInteractive = onEpisodeChange !== undefined
  const width = trackWidth(geometry, max)
  const x = handleLeft(geometry, current)
  const fill = Math.min(x - geometry.pad, width - geometry.pad * 2)
  const direction: RollDirection =
    move.to > move.from ? 'up' : move.to < move.from ? 'down' : 'none'
  const frames = demo.episodes.filter((item) => item.episode <= max)
  useEpisodeStripFollow({
    viewportRef,
    x,
    isImmediate: isDragging,
    ahead: geometry.frame + geometry.pad,
  })

  function wipeDelay(frame: number): number {
    const steps =
      move.to > move.from ? frame - move.from - 1 : move.from - frame
    return Math.min(Math.max(steps, 0), WIPE_STAGGER_MAX) * WIPE_STAGGER_MS
  }

  return (
    <div className={`flex min-w-0 flex-col gap-2 ${className}`}>
      <div
        ref={viewportRef}
        className="min-w-0 [scrollbar-width:thin] overflow-x-auto overscroll-x-contain pt-2 select-none"
      >
        <div
          ref={trackRef}
          className="relative pb-2"
          style={{ width, paddingInline: geometry.pad }}
        >
          <div aria-hidden style={{ height: geometry.lane }} />
          <ol
            aria-label={t('landing.strip.listLabel')}
            className="flex"
            style={{ gap: geometry.gap }}
          >
            {frames.map((item) => (
              <EpisodeStripFrame
                key={item.episode}
                episode={item.episode}
                title={item.title[language]}
                geometry={geometry}
                isWatched={item.episode <= current}
                isFirstLocked={item.episode === current + 1}
                canLoadStill={item.episode <= revealed}
                stillUrl={demoStillUrl(demo, item.episode)}
                wipeDelayMs={wipeDelay(item.episode)}
                onSelect={isInteractive ? select : undefined}
                hint={nextHint}
                newCharacterCount={
                  demo.characters.filter(
                    (character) => character.firstEpisode === item.episode,
                  ).length
                }
              />
            ))}
          </ol>
          <div aria-hidden className="bg-border relative mt-3 h-1 rounded-full">
            <span
              className={`absolute inset-y-0 left-0 rounded-full transition-[width] duration-240 ease-out motion-reduce:transition-none ${LANDING_ACCENT.watched.solid}`}
              style={{ width: fill }}
            />
          </div>
          <EpisodeStripHandle
            left={x}
            episode={current}
            max={max}
            label={label ?? t('landing.strip.label')}
            direction={direction}
            control={isInteractive ? control : undefined}
          />
        </div>
      </div>
      {(isInteractive || controls !== undefined) && (
        <div
          className={`flex min-h-9 items-center justify-between gap-4 px-4 ${controls === undefined ? 'pointer-coarse:hidden' : ''}`}
        >
          {isInteractive && <EpisodeStripHint />}
          {controls !== undefined && <div className="ml-auto">{controls}</div>}
        </div>
      )}
    </div>
  )
}
