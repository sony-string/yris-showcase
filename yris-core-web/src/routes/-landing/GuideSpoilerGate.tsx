import { useEffect, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { AnimeCover } from '@/components/AnimeCover'
import { EpisodeStrip } from './EpisodeStrip'
import { useLanguage } from '@/hooks/use-language'
import {
  AUTO_REVEAL_EPISODE,
  DEMO_LAST_EPISODE,
  useLandingDemo,
} from './landing-demo'
import { GuideEpisodeTrail } from './GuideEpisodeTrail'
import { GuideMiniGraph } from './GuideMiniGraph'
import { GuideUnlockBar } from './GuideUnlockBar'
import { useGuideJumpListener } from './guide-jump'
import { useDemoStepTracking } from './use-demo-step-tracking'
import { useInView } from '@/hooks/use-in-view'
import { useLandingPosters } from './use-landing-posters'
import { useReducedMotion } from './use-reduced-motion'
import { useScrollLock } from './use-scroll-lock'

/**
 * 자동 공개 박자(ms) — 시작 뒤 2화까지 · 그 뒤 한 화마다 · 마지막 화를 연 뒤 스크롤을 풀기까지. 처음 닿을 때
 * (`arrive` — 2화 0.5초 · 3화 1.3초 · 풀기 1.8초)보다 표지 그림 칸으로 내려왔을 때(`jump`)가 빠르다 — 이미
 * 보려고 온 방문자다. 새 인물이 떠오르는 동작(410ms)이 끝날 만큼은 화마다 둔다.
 */
const AUTO_PLAY_PACE = {
  arrive: { first: 500, gap: 800, hold: 500 },
  jump: { first: 300, gap: 700, hold: 500 },
} as const

type AutoPlayPace = keyof typeof AUTO_PLAY_PACE

/** 직접 연 회차의 순서(ms) — 띠가 먼저 열리고, 이만큼 뒤에 안내 줄·관계도·요약이 바뀌고, 다시 이만큼 뒤에 잠금을 푼다. */
const REVEAL_RESULT_DELAY = 380
const REVEAL_SETTLE = 700
/** 스크롤이 멈췄다고 보는 연속 프레임 수와, 그래도 안 멈출 때 기다리는 상한(ms). */
const SCROLL_STILL_FRAMES = 5
const SCROLL_WAIT_MAX = 1200
/** 데모를 화면에 맞출 때 위아래로 남기는 틈(px). */
const FRAME_MARGIN = 12

/** 자동 공개 — 아직 안 돎 · 표지 그림 칸을 눌러 데모로 내려가는 중 · 여는 중(스크롤 잠금) · 끝. */
type AutoPlay = 'idle' | 'travel' | 'playing' | 'done'

interface View {
  episode: number
  from: number
}

/**
 * 스포일러 경계 데모 — 방문자가 본 회차를 하나씩 열면 그 회차까지의 인물 관계도·회차 요약만 보이고, 뒤는
 * 잠긴 자리(관계도의 자물쇠 실루엣 · 요약의 「스포 방지」 줄)로 남는다.
 *
 * 1화에서 시작한다. 띠부터 인물 관계도까지 화면에 다 들어오면 스크롤을 잠깐 무시하고 2화·3화를 차례로 저절로
 * 연 뒤 푼다(`AUTO_PLAY_PACE` — 한 번 열람에 한 번). 관계도가 화면보다 커서 다 못 들어오는 작은 화면은
 * 데모 윗변이 화면 위 5%에 닿을 때 시작한다. 잠긴 동안 랜딩 스크롤 힌트는 숨는다(`LandingScrollHint`). 도는 동안 띠 칸·「이전 화」는 반응하지 않는다. 그다음은 띠의
 * 칸·손잡이·키보드로 연다 — 첫 잠긴 칸이 통통 튀는 「N화도 봤어요?」 단추이고, 처음 한 번 옮기기 전까지는
 * 그 위에 「N화부터는 직접 눌러 보세요」 말풍선이 같이 튄다. 띠 아래 「이전 화」로 되돌리면 다시 가린다.
 * 움직임 줄이기면 멈추지도 돌지도 않고 처음부터 3화에 선다(FDH-357).
 *
 * 표지 가이드 그림의 회차 칸을 누르면(`guide-jump.ts`) 1화로 되돌려 놓고 데모로 내려온 뒤, 2화부터 누른 회차까지
 * 처음 닿을 때보다 빠른 박자로 연다. 저절로 보여 줘도 되는 3화를 넘지 않는다 — 잠긴 4화를 누르면 3화까지 열고
 * 「4화도 봤어요?」 말풍선을 다시 띄운다. 처음 닿을 때의 자동 공개는 이것으로 갈음한다.
 *
 * 어느 길로 옮기든 그 회차에 닿기 전에는 뒤 회차 인물 이름·얼굴·요약·스틸을 DOM에 넣지 않는다 — 띠의 스틸은
 * 경계가 닿은 가장 먼 회차까지만 그린다. 작품 이름표는 섹션 머리에 붙는다(`GuideGateAnime`).
 *
 * 처음 연 회차마다 `landing_demo_step`을 한 번 보낸다(`use-demo-step-tracking.ts` — 저절로 연 2·3화는 `auto`).
 */
export function GuideSpoilerGate() {
  const { t } = useTranslation()
  const isReducedMotion = useReducedMotion()
  // 관계도가 다 보이면 — 바뀌는 띠·안내 줄·관계도가 한 화면에 다 든 첫 순간.
  const { ref: graphRef, isInView: isGraphInView } = useInView<HTMLDivElement>({
    once: true,
    threshold: 1,
  })
  // 관계도가 화면보다 커서 위 조건이 오지 않는 화면 — 데모 윗변이 위 5%에 닿으면.
  const { ref: topRef, isInView: isTopInView } = useInView<HTMLDivElement>({
    once: true,
    rootMargin: '0px 0px -95% 0px',
  })
  const isInView = isGraphInView || isTopInView
  // 처음 서는 회차 — 움직임 줄이기면 저절로 열 3화까지 연 채로 선다.
  const [initialEpisode] = useState(isReducedMotion ? AUTO_REVEAL_EPISODE : 1)
  // 지금 회차와 바로 전 회차 — 안내 한 줄이 무엇이 바뀌었는지 말한다. 안내 줄·관계도·요약이 이 회차를 따른다.
  const [view, setView] = useState<View>({
    episode: initialEpisode,
    from: initialEpisode,
  })
  // 띠가 선 회차 — 직접 열 때는 띠가 결과(`view`)보다 한 박자 먼저 옮긴다.
  const [stripEpisode, setStripEpisode] = useState(initialEpisode)
  // 직접 연 회차의 순서가 도는 중 — 그동안 스크롤을 잠근다(자동 재생과 같은 잠금).
  const [isRevealing, setIsRevealing] = useState(false)
  // 도는 순서의 목표 · 차례 번호 — 도중에 다음 칸을 누르면 지금 순서를 끝 상태로 맞추고 새 순서를 튼다.
  const pending = useRef<View | null>(null)
  const order = useRef(0)
  const gateEl = useRef<HTMLDivElement | null>(null)
  const graphEl = useRef<HTMLDivElement | null>(null)
  // 경계가 닿은 가장 먼 회차 — 띠가 여기까지 스틸을 그린다(되돌려도 이미 연 칸은 다시 비우지 않는다).
  const [reach, setReach] = useState(initialEpisode)
  const [autoPlay, setAutoPlay] = useState<AutoPlay>(
    isReducedMotion ? 'done' : 'idle',
  )
  // 저절로 열 마지막 회차와 박자 — 표지 그림 칸을 누를 때마다 바뀐다(같은 회차를 다시 눌러도 `run`이 새로 돌린다).
  const [autoTarget, setAutoTarget] = useState({
    episode: AUTO_REVEAL_EPISODE,
    pace: 'arrive' as AutoPlayPace,
    run: 0,
  })
  // 다음 칸 단추 위 말풍선 — 처음 한 번 직접 옮기면 걷는다(다시 들어오면 또 보인다).
  const [isHintShown, setIsHintShown] = useState(true)

  const { episode } = view
  const isPlaying = autoPlay === 'playing'
  // 저절로 여는 중(내려가는 중 포함) — 띠 칸·「이전 화」가 반응하지 않는다.
  const isAutoBusy = isPlaying || autoPlay === 'travel'
  // 렌더 중 갱신: 이전 값에서 파생한 상태.
  if (stripEpisode > reach) setReach(stripEpisode)
  if (autoPlay === 'idle' && isInView) setAutoPlay('playing')
  // 고른 회차를 센다 — 직접 열 때 결과보다 먼저 옮기는 띠 회차다.
  useDemoStepTracking(
    stripEpisode,
    isPlaying ? 'auto' : 'manual',
    initialEpisode,
  )
  useScrollLock(isPlaying || isRevealing)
  useGuideJumpListener(handleJump)

  // 랜딩을 떠나면 도는 순서를 끊는다.
  useEffect(
    () => () => {
      order.current += 1
    },
    [],
  )

  useEffect(() => {
    if (!isPlaying) return
    const pace = AUTO_PLAY_PACE[autoTarget.pace]
    // 1화에서 시작해 2화부터 목표 회차까지 한 화씩.
    const steps = Array.from(
      { length: Math.max(0, autoTarget.episode - 1) },
      (_, index) => ({ at: pace.first + index * pace.gap, episode: index + 2 }),
    )
    const timers = steps.map((step) =>
      window.setTimeout(
        () => show({ episode: step.episode, from: step.episode - 1 }),
        step.at,
      ),
    )
    const end = (steps.at(-1)?.at ?? 0) + pace.hold
    timers.push(window.setTimeout(() => setAutoPlay('done'), end))
    return () => timers.forEach((timer) => window.clearTimeout(timer))
  }, [isPlaying, autoTarget])

  function show(next: View) {
    setStripEpisode(next.episode)
    setView(next)
  }

  /**
   * 회차 옮기기 — 앞으로 열 때는 ① 띠부터 관계도까지가 화면에 다 들도록 먼저 스크롤하고 ② 띠를 옮긴 뒤
   * ③ 안내 줄·관계도·요약을 바꾼다. 되돌리기와 움직임 줄이기는 한 번에 바꾼다. 순서 도중에 또 옮기면 지금
   * 순서를 끝 상태로 바로 맞추고 새 순서를 튼다(잠금은 이어진다).
   */
  async function handleEpisodeChange(next: number) {
    if (isAutoBusy) return
    setIsHintShown(false)
    // 직접 옮겼으면 2·3화 자동 재생은 건너뛴다 — 스크롤 뒤 관계도가 다 보여도 저절로 돌지 않는다.
    if (autoPlay === 'idle') setAutoPlay('done')
    const settled = pending.current
    if (settled !== null) show(settled)
    pending.current = null
    const base = settled?.episode ?? episode
    const token = ++order.current
    if (next <= base || isReducedMotion) {
      setIsRevealing(false)
      show({ episode: next, from: base })
      return
    }
    const target: View = { episode: next, from: base }
    pending.current = target
    await scrollGateIntoView(gateEl.current, graphEl.current)
    if (token !== order.current) return
    setIsRevealing(true)
    setStripEpisode(next)
    await wait(REVEAL_RESULT_DELAY)
    if (token !== order.current) return
    setView(target)
    await wait(REVEAL_SETTLE)
    if (token !== order.current) return
    pending.current = null
    setIsRevealing(false)
  }

  /**
   * 표지 그림 칸에서 부름 — 도는 순서를 끊고 1화로 되돌려 놓은 뒤 데모가 화면에 들도록 내려가고, 2화부터 고른
   * 회차까지 연다. 움직임 줄이기면 그 회차로 바로 세운 채 내려간다.
   */
  async function handleJump(clicked: number) {
    const target = Math.min(clicked, AUTO_REVEAL_EPISODE)
    const start = isReducedMotion ? target : 1
    const token = ++order.current
    pending.current = null
    setIsRevealing(false)
    setIsHintShown(true)
    show({ episode: start, from: start })
    setAutoPlay('travel')
    await scrollGateIntoView(
      gateEl.current,
      graphEl.current,
      isReducedMotion ? 'instant' : 'smooth',
    )
    if (token !== order.current) return
    if (target === start) {
      setAutoPlay('done')
      return
    }
    setAutoTarget((previous) => ({
      episode: target,
      pace: 'jump',
      run: previous.run + 1,
    }))
    setAutoPlay('playing')
  }

  return (
    <div
      ref={(element) => {
        topRef(element)
        gateEl.current = element
      }}
      role="group"
      aria-label={t('landing.guide.gate.label')}
      className="flex min-w-0 flex-col gap-1.5 lg:gap-4"
    >
      <p className="text-primary lg:text-landing-label text-base font-bold">
        {t('landing.guide.gate.ask')}
      </p>
      <EpisodeStrip
        episode={stripEpisode}
        max={DEMO_LAST_EPISODE}
        revealUpTo={reach}
        onEpisodeChange={handleEpisodeChange}
        nextHint={
          isHintShown && autoPlay === 'done'
            ? t('landing.strip.nextHint', { n: stripEpisode + 1 })
            : undefined
        }
        className="-mx-4"
      />
      <GuideUnlockBar
        episode={episode}
        from={view.from}
        onEpisodeChange={handleEpisodeChange}
      />

      <div className="border-border grid gap-4 lg:grid-cols-[minmax(0,7fr)_minmax(0,5fr)] lg:gap-12 lg:border-t lg:pt-8">
        <div
          ref={(element) => {
            graphRef(element)
            graphEl.current = element
          }}
          className="min-w-0"
        >
          <GuideMiniGraph
            episode={episode}
            caption={t('guide.block.character-graph')}
            className="min-w-0"
          />
        </div>
        <GuideEpisodeTrail episode={episode} />
      </div>
    </div>
  )
}

/**
 * 경계 데모의 작품 이름표 — 표지 + 「장송의 프리렌 / 시즌 1 · 전 28화」(데모 작품). 섹션 머리의 제목 줄 오른쪽에 붙어,
 * 머리가 글자만으로 넓은 띠를 차지하지 않게 한다. 포스터를 못 받으면 표지 자리표시와 번역 이름으로 선다.
 */
export function GuideGateAnime() {
  const { t } = useTranslation()
  const language = useLanguage()
  const posters = useLandingPosters()
  const demo = useLandingDemo()

  const anime = posters.byId(demo.animeId)
  const animeTitle = anime?.title ?? demo.title[language]

  return (
    <div className="flex min-w-0 shrink-0 items-center gap-3">
      <AnimeCover
        url={anime?.coverAssetUrl ?? null}
        animeTitle={animeTitle}
        isDecorative
        className="h-16 w-12 shrink-0 rounded-sm"
      />
      <p className="flex min-w-0 flex-col gap-0.5">
        <span className="text-primary truncate text-lg font-bold">
          {animeTitle}
        </span>
        <span className="text-secondary lg:text-landing-label text-base">
          {t('landing.guide.gate.season', {
            count: demo.seasonEpisodeCount,
          })}
        </span>
      </p>
    </div>
  )
}

function wait(ms: number): Promise<void> {
  return new Promise((resolve) => window.setTimeout(resolve, ms))
}

/**
 * 데모 윗변부터 관계도 아래까지가 화면에 다 들지 않았으면 데모 윗변이 화면 위에 오도록 스크롤하고(기본은
 * 부드럽게, 움직임 줄이기면 바로), 멈출 때까지 기다린다. 이미 다 보이면 바로 끝난다.
 */
async function scrollGateIntoView(
  gate: HTMLElement | null,
  graph: HTMLElement | null,
  behavior: 'smooth' | 'instant' = 'smooth',
): Promise<void> {
  if (gate === null || graph === null) return
  // 아직 떠오르지 않은 진입 연출(`Reveal`) 안이면 아래로 밀린 채라, 다 떠오른 자리로 잰다 — 표지에서 내려올 때.
  const shift = pendingRevealShift(gate)
  const top = gate.getBoundingClientRect().top - shift
  const bottom = graph.getBoundingClientRect().bottom - shift
  if (top >= 0 && bottom <= window.innerHeight) return
  window.scrollBy({ top: top - FRAME_MARGIN, behavior })
  await new Promise<void>((resolve) => {
    const started = performance.now()
    let last = window.scrollY
    let still = 0
    function tick() {
      const now = window.scrollY
      still = Math.abs(now - last) < 0.5 ? still + 1 : 0
      last = now
      if (
        still >= SCROLL_STILL_FRAMES ||
        performance.now() - started > SCROLL_WAIT_MAX
      ) {
        resolve()
        return
      }
      requestAnimationFrame(tick)
    }
    requestAnimationFrame(tick)
  })
}

/** 감싼 진입 연출(`Reveal`)이 아직 안 떠올라 아래로 밀어 둔 거리(px). 떠올랐거나 없으면 0. */
function pendingRevealShift(element: HTMLElement): number {
  const reveal = element.closest<HTMLElement>('[data-revealed="false"]')
  if (reveal === null) return 0
  const y = getComputedStyle(reveal).translate.split(' ')[1]
  return y === undefined ? 0 : Number.parseFloat(y) || 0
}
