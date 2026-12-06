import { hasPlayableLink } from '@/lib/cowatch-links'
import type { Provider } from '@/lib/cowatch-links'
import type { CowatchEpisode } from '@/schemas/cowatch-titles'
import { episodeCode } from '../-cowatch-bots/display'
import { SCHEDULE_MESSAGES } from './messages'

interface EpisodeSelectProps {
  id: string
  label: string
  episodes: readonly CowatchEpisode[]
  value: number | null
  /** 링크를 판정할 OTT — 창의 OTT 칸 값. */
  provider: Provider
  invalid: boolean
  onChange: (cowatchEpisodeId: number) => void
}

/**
 * 회차 고르기 — 작품 회차 순서 그대로 늘어놓는다. 고른 OTT 링크가 없는 회차도 보이되 「(링크 없음)」을 붙이고
 * 꺼 둔다(SPEC-FDH-409-admin §3.11). 범위 가운데 링크 없는 회차는 칸 아래 사유가 뜨고 넣기가 막힌다(서버도
 * 거절한다).
 */
export function EpisodeSelect({
  id,
  label,
  episodes,
  value,
  provider,
  invalid,
  onChange,
}: EpisodeSelectProps) {
  return (
    <div className="flex flex-col gap-1">
      <label htmlFor={id} className="text-secondary text-[10px]">
        {label}
      </label>
      <select
        id={id}
        value={value ?? ''}
        aria-invalid={invalid}
        onChange={(event) => onChange(Number(event.target.value))}
        className={selectClass(invalid)}
      >
        {value === null && <option value="">—</option>}
        {episodes.map((episode) => {
          const unlinked = !hasPlayableLink(episode, provider)
          return (
            <option
              key={episode.cowatchEpisodeId}
              value={episode.cowatchEpisodeId}
              disabled={unlinked}
            >
              {`${episodeCode(episode)}${episode.titleKo ? ` · ${episode.titleKo}` : ''}${
                unlinked ? SCHEDULE_MESSAGES.unlinkedSuffix : ''
              }`}
            </option>
          )
        })}
      </select>
    </div>
  )
}

/** 선택 칸 모양 — 봇 방 설정 폼의 입력칸과 같은 토큰 묶음이다. */
export function selectClass(invalid: boolean): string {
  return `border-border bg-surface text-primary w-full rounded-[10px] border px-3 py-2 text-[12px] ${
    invalid ? 'border-red-vivid' : ''
  }`
}
