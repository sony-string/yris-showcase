import type { ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import {
  frameBoxHeight,
  type EpisodeStripGeometry,
} from './episode-strip-geometry'
import { LANDING_ACCENT } from './landing-accent'
import { LandingLockIcon } from './LandingIcon'
import { LANDING_FROST } from './landing-layout'

interface EpisodeStripFrameProps {
  episode: number
  title: string
  geometry: EpisodeStripGeometry
  /** 손잡이 앞(본 회차)인가. 아니면 서리 낀 면으로 덮는다. */
  isWatched: boolean
  /**
   * 손잡이 바로 뒤 첫 잠긴 칸인가 — 「아직 안 본 회차」 글자는 이 칸에만 보이고, 나머지 잠긴 칸은 자물쇠만
   * 보인다(글자는 보조 기술에만 남는다).
   */
  isFirstLocked: boolean
  /**
   * 스틸을 그려도 되는 회차인가(공개 범위 안). 거짓이면 `<img>` 요소를 아예 만들지 않는다 — 브라우저가
   * 그 회차 스틸을 요청하지 않는다.
   */
  canLoadStill: boolean
  /** 스틸 주소. 아직 없으면 `null` — 회차 번호 자리표시만 보인다. */
  stillUrl: string | null
  /** 서리가 걷히거나 덮이는 전환의 지연(ms) — 여러 칸을 한 번에 넘으면 물결처럼 차례로 걷힌다. */
  wipeDelayMs: number
  /**
   * 있으면 프레임을 눌러 그 회차까지 본 것으로 옮긴다(키보드는 손잡이 슬라이더 하나로 충분해 탭 순서에서 뺀다).
   * 첫 잠긴 칸은 「N화도 봤어요?」 단추가 된다 — 보라로 칠하고 주기적으로 통통 튀며, 탭 순서에도 든다.
   */
  onSelect?: (episode: number) => void
  /** 첫 잠긴 칸 단추에 붙이는 「새 인물 N명」의 N — 0이면 붙이지 않는다. */
  newCharacterCount?: number
  /**
   * 첫 잠긴 칸 단추 위 말풍선 글자 — 있으면 단추 바로 위에 띄운다. 단추 안에 두어 단추와 같은 박자로 함께
   * 튄다(애니메이션을 따로 맞추지 않는다). 장식이라 보조 기술에서는 숨긴다(단추 이름이 같은 일을 말한다).
   */
  hint?: string
}

const WATCHED = LANDING_ACCENT.watched

/**
 * 회차 띠의 한 칸 — 16:9 그림 상자와 그 아래 「N화 제목」.
 *
 * 그림 상자는 세 겹이다: 맨 아래 회차 번호 자리표시, 그 위 스틸(공개 범위 안이고 경로가 있을 때만),
 * 맨 위 서리(잠긴 칸이면 자물쇠, 첫 잠긴 칸만 「아직 안 본 회차」 글자). 서리는 늘 붙어 있고 `clip-path`만 바뀐다 — 본 회차가 되면 왼쪽부터 오른쪽으로 240ms에
 * 걷히고, 다시 안 본 회차가 되면 오른쪽에서 덮어 온다. 움직임 줄이기면 즉시 바뀐다.
 */
export function EpisodeStripFrame({
  episode,
  title,
  geometry,
  isWatched,
  isFirstLocked,
  canLoadStill,
  stillUrl,
  wipeDelayMs,
  onSelect,
  newCharacterCount = 0,
  hint,
}: EpisodeStripFrameProps) {
  const { t } = useTranslation()

  const isNextButton = onSelect !== undefined && isFirstLocked

  const content: ReactNode = (
    <>
      <span
        className={`bg-surface group-hover:outline-border-strong relative block w-full overflow-hidden rounded-sm outline-offset-2 group-hover:outline-1 ${isNextButton ? 'border-brand-violet-ink border-2' : 'border-border border'}`}
        style={{ height: frameBoxHeight(geometry) }}
      >
        <span
          aria-hidden
          className="font-heading text-secondary absolute inset-0 grid place-items-center text-3xl font-bold tabular-nums opacity-60"
        >
          {episode}
        </span>
        {canLoadStill && stillUrl !== null && (
          <img
            src={stillUrl}
            alt=""
            loading="lazy"
            decoding="async"
            draggable={false}
            className="absolute inset-0 size-full object-cover"
          />
        )}
        {isNextButton ? (
          <span
            aria-hidden
            className={`bg-surface absolute inset-0 flex flex-col items-center justify-center gap-0.5 px-2 text-center ${WATCHED.text}`}
          >
            <span className={`absolute inset-0 ${WATCHED.soft}`} aria-hidden />
            <LandingLockIcon className="relative size-5" />
            <span className="relative text-lg leading-tight font-black">
              {t('landing.strip.nextAsk', { n: episode })}
            </span>
            <span className="text-landing-ui relative font-bold">
              {newCharacterCount > 0
                ? t('landing.strip.nextOpenWithNew', {
                    count: newCharacterCount,
                  })
                : t('landing.strip.nextOpen')}
            </span>
          </span>
        ) : (
          <span
            aria-hidden={isWatched}
            className={`text-secondary text-landing-ui absolute inset-0 flex flex-col items-center justify-center gap-1 px-2 text-center font-bold transition-[clip-path] duration-240 ease-out motion-reduce:transition-none ${LANDING_FROST} ${
              isWatched
                ? '[clip-path:inset(0_0_0_100%)]'
                : '[clip-path:inset(0)]'
            }`}
            style={{ transitionDelay: `${wipeDelayMs}ms` }}
          >
            {!isWatched && (
              <>
                <LandingLockIcon className="size-4" />
                <span className={isFirstLocked ? undefined : 'sr-only'}>
                  {t('landing.strip.unwatched')}
                </span>
              </>
            )}
          </span>
        )}
      </span>
      <span className="flex w-full min-w-0 items-baseline gap-1.5 px-0.5">
        <span
          className={`shrink-0 text-base font-bold tabular-nums ${isWatched ? 'text-primary' : 'text-secondary'}`}
        >
          {t('landing.strip.episode', { n: episode })}
        </span>
        <span
          className={`truncate text-base ${isWatched ? 'text-primary' : 'text-secondary'}`}
        >
          {title}
        </span>
      </span>
    </>
  )

  return (
    <li className="flex shrink-0" style={{ width: geometry.frame }}>
      {onSelect === undefined ? (
        <div className="flex w-full flex-col gap-2">{content}</div>
      ) : (
        <button
          type="button"
          tabIndex={isNextButton ? 0 : -1}
          aria-label={t('landing.strip.valueText', { n: episode })}
          onClick={() => onSelect(episode)}
          className={`group relative flex w-full cursor-pointer flex-col gap-2 text-left ${isNextButton ? `motion-safe:animate-landing-hop rounded-sm focus-visible:outline-2 focus-visible:outline-offset-2 ${WATCHED.ring}` : ''}`}
        >
          {isNextButton && hint !== undefined && (
            <span
              aria-hidden
              className="bg-accent text-on-accent text-landing-ui pointer-events-none absolute bottom-full left-1/2 mb-2 -translate-x-1/2 rounded-sm px-2.5 py-1 font-bold whitespace-nowrap shadow-md"
            >
              {hint}
              <span className="bg-accent absolute -bottom-1 left-1/2 size-2 -translate-x-1/2 rotate-45" />
            </span>
          )}
          {content}
        </button>
      )}
    </li>
  )
}
