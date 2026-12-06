import { useTranslation } from 'react-i18next'
import { useLanguage } from '@/hooks/use-language'
import {
  DEMO_LAST_EPISODE,
  demoStillUrl,
  findDemoEpisode,
  useLandingDemo,
} from './landing-demo'
import { LandingLockIcon } from './LandingIcon'

interface GuideEpisodeTrailProps {
  /** 회차 띠로 고른 회차. */
  episode: number
}

/**
 * 한 번에 보여 주는 최근 회차 줄 수 — 높이가 회차마다 출렁이지 않게 고정한다. 좁은 화면은 마지막 한 줄만
 * 보인다(경계 데모 패널이 화면에 고정된 채 한 화면에 들어야 한다).
 */
const VISIBLE_ROWS = 3

/**
 * 회차별 요약 줄 — 고른 회차까지는 스틸·제목·요약 한 줄, 그 뒤 회차는 「N화 · 스포 방지」 줄과 빈 막대.
 *
 * 잠긴 줄에는 실제 요약을 흐려 두지 않는다 — 흐림은 화면 장식일 뿐이라 DOM에 글자가 있으면 찾기·복사로
 * 스포일러가 샌다. 막대는 글자 없는 회색 띠이고, 뒤 회차 내용·스틸은 아예 그리지 않는다.
 */
export function GuideEpisodeTrail({ episode }: GuideEpisodeTrailProps) {
  const { t } = useTranslation()
  const language = useLanguage()
  const demo = useLandingDemo()

  const watched = demo.summaries
    .slice(0, Math.min(episode, DEMO_LAST_EPISODE))
    .map((summary, index) => ({ episode: index + 1, summary }))
  const rows = watched.slice(-VISIBLE_ROWS)
  const hiddenEarlier = watched.length - rows.length
  const lastIndex = rows.length - 1
  const locked = Array.from(
    { length: Math.max(DEMO_LAST_EPISODE - episode, 0) },
    (_, index) => episode + 1 + index,
  )

  return (
    <div className="flex flex-col gap-3">
      <p className="text-primary lg:text-landing-label text-base font-bold">
        {t('guide.block.episode-summary')}
      </p>
      {hiddenEarlier > 0 && (
        <p className="text-secondary hidden text-base lg:block">
          {t('landing.guide.gate.earlierRows', { count: hiddenEarlier })}
        </p>
      )}
      <ol className="border-border flex flex-col border-t">
        {rows.map((row, index) => {
          const stillUrl = demoStillUrl(demo, row.episode, 'w300')
          return (
            <li
              key={row.episode}
              className={`motion-safe:animate-landing-rise border-border items-center gap-3 border-b py-3 ${index === lastIndex ? 'flex' : 'hidden lg:flex'}`}
            >
              <span className="bg-muted relative aspect-video w-24 shrink-0 overflow-hidden rounded-sm">
                {stillUrl !== null && (
                  <img
                    src={stillUrl}
                    alt=""
                    loading="lazy"
                    decoding="async"
                    className="absolute inset-0 size-full object-cover"
                  />
                )}
              </span>
              <span className="flex min-w-0 flex-col gap-0.5">
                <span className="text-secondary truncate text-base">
                  {t('landing.strip.episode', { n: row.episode })}
                  {' · '}
                  {findDemoEpisode(demo, row.episode)?.title[language]}
                </span>
                <span className="text-primary lg:text-landing-body text-base font-bold break-keep">
                  {row.summary[language]}
                </span>
              </span>
            </li>
          )
        })}
      </ol>
      {locked.length > 0 && (
        <ol className="flex flex-col">
          {locked.map((lockedEpisode) => (
            <li
              key={lockedEpisode}
              className="border-border text-secondary flex min-h-10 items-center gap-3 border-b border-dashed text-base"
            >
              <span className="w-10 shrink-0 font-bold tabular-nums">
                {t('landing.strip.episode', { n: lockedEpisode })}
              </span>
              <span
                aria-hidden
                className="bg-muted h-2 min-w-0 flex-1 rounded-full"
              />
              <LandingLockIcon className="size-4 shrink-0" />
              <span className="shrink-0">
                {t('landing.guide.gate.spoilerGuard')}
              </span>
            </li>
          ))}
        </ol>
      )}
    </div>
  )
}
