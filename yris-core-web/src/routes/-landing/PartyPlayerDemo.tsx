import { useMemo, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { LandingDemoToggle } from './LandingDemoToggle'
import type { PartyFrame } from './party-demo-data'
import { PARTY_CLOCK, buildPartyFrames } from './party-demo-data'
import { PartyPanel } from './PartyPanel'
import { PartyPlayerScreen } from './PartyPlayerScreen'
import { Reveal } from './Reveal'
import { useInView } from '@/hooks/use-in-view'
import { useLoopStep } from './use-loop-step'
import { usePartyPanelOpen } from './use-party-panel-open'

// 열림·닫힘 배치 — Tailwind가 찾을 수 있게 통째로 적는다. 넓은 화면은 오른쪽 열 0 → 20rem,
// 좁은 화면은 플레이어 아래 줄 0fr → 1fr(높이 auto 전환).
const FRAME_OPEN = 'grid-rows-[auto_1fr] lg:grid-cols-[minmax(0,1fr)_20rem]'
const FRAME_CLOSED = 'grid-rows-[auto_0fr] lg:grid-cols-[minmax(0,1fr)_0rem]'

/**
 * 「플레이어 → 같이보기 켜짐」 데모 — 처음엔 프리렌 2화 장면만 꽉 차 있다가, 플레이어가 화면에 거의
 * 다 들어오면 오른쪽에서 YRIS 같이보기 패널이 밀고 들어오고 채팅이 흐르기 시작한다.
 *
 * 운영 같이보기 목록에는 아직 프리렌이 없어 플레이어 구석에 「예시 화면」 표식을 둔다. 채팅 루프는
 * 패널이 열려 있고 화면 안일 때만 돈다. 움직임 줄이기면 패널이 열린 완성 상태로 멈춰 있다.
 * 채팅·시청 인원이 예시이고 장면 이미지가 TMDB 것이라는 작은 고지는 바로 아래 챕터 CTA 줄 밑 고지 문단이 함께 밝힌다.
 */
export function PartyPlayerDemo() {
  const { t } = useTranslation()
  const { openMarkRef, closeMarkRef, isOpen } = usePartyPanelOpen()
  const { ref, isInView } = useInView<HTMLDivElement>()
  const draft = t('landing.cowatch.chat.draft')
  const frames = useMemo(
    () => buildPartyFrames(Array.from(draft).length),
    [draft],
  )
  // 패널이 열릴 때마다 「최근 대화」 장면부터 다시 보인다 — 열린 순간의 단계를 0번 장면으로 삼는다.
  const [session, setSession] = useState({ isOpen, base: 0 })
  const loop = useLoopStep({
    steps: frames.length,
    intervalMs: frames.map(
      (_, step) => frameAt(frames, step - session.base)?.ms ?? 0,
    ),
    isActive: isOpen && isInView,
  })
  if (session.isOpen !== isOpen) {
    setSession({ isOpen, base: isOpen ? loop.step : session.base })
  }

  const frame = frameAt(frames, loop.step - session.base)
  const seconds =
    PARTY_CLOCK.startSec + Math.floor((frame?.elapsedMs ?? 0) / 1000)
  const typed = Array.from(draft)
    .slice(0, frame?.typed ?? 0)
    .join('')

  return (
    <Reveal delay={100}>
      <figure
        aria-label={t('landing.cowatch.player.label')}
        className="flex flex-col gap-4"
      >
        <div
          ref={ref}
          className={`bg-landing-screen ring-landing-screen-line grid overflow-hidden rounded-lg ring-1 transition-[grid-template-columns,grid-template-rows] duration-(--duration-slow) ease-(--ease-standard) motion-reduce:transition-none lg:aspect-[16/7] lg:grid-rows-1 ${isOpen ? FRAME_OPEN : FRAME_CLOSED}`}
        >
          <div className="relative aspect-video min-w-0 lg:aspect-auto">
            <PartyPlayerScreen
              caption={t('landing.cowatch.player.caption')}
              seconds={seconds}
            />
            <span className="border-landing-screen-line bg-landing-screen/70 text-on-landing-screen-muted absolute top-4 right-4 rounded-sm border px-2 py-0.5 text-sm font-bold lg:top-5 lg:right-5">
              {t('landing.cowatch.player.example')}
            </span>
            <span
              ref={openMarkRef}
              aria-hidden
              className="pointer-events-none absolute inset-x-0 top-[85%] h-px"
            />
            <span
              ref={closeMarkRef}
              aria-hidden
              className="pointer-events-none absolute inset-x-0 top-[40%] h-px"
            />
          </div>
          <div className="min-h-0 min-w-0 overflow-hidden">
            <div
              inert={!isOpen}
              aria-hidden={!isOpen || undefined}
              className={`h-84 transition-[translate,opacity] duration-(--duration-slow) ease-(--ease-standard) motion-reduce:transition-none lg:h-full lg:w-80 ${isOpen ? 'translate-x-0 opacity-100' : 'opacity-0 lg:translate-x-full'}`}
            >
              {/* 목업 속 패널이라 보조 기술의 영역(랜드마크) 목록에 올리지 않고 이름 붙은 묶음으로 둔다. */}
              <div
                role="group"
                aria-label={t('landing.cowatch.player.panelLabel')}
                className="size-full"
              >
                <PartyPanel count={frame?.count ?? 0} typed={typed} />
              </div>
            </div>
          </div>
        </div>
        <figcaption className="flex items-start justify-between gap-4">
          <p className="text-on-landing-screen-muted lg:text-landing-label min-w-0 text-base leading-relaxed break-keep">
            {t('landing.cowatch.player.footnote')}
          </p>
          <LandingDemoToggle
            surface="screen"
            isPaused={loop.isPaused}
            onPause={loop.pause}
            onResume={loop.resume}
          />
        </figcaption>
      </figure>
    </Reveal>
  )
}

/** 0번 장면에서 `offset`만큼 간 장면 — 음수·넘침은 한 바퀴로 감는다. */
function frameAt(
  frames: readonly PartyFrame[],
  offset: number,
): PartyFrame | undefined {
  const count = frames.length
  return frames[((offset % count) + count) % count]
}
