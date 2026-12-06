import { hasPlayableLink } from '@/lib/cowatch-links'
import type { Provider } from '@/lib/cowatch-links'
import type { CowatchTitle } from '@/schemas/cowatch-titles'
import { episodeCode } from './display'
import { BOT_MESSAGES } from './messages'

/** 폼 입력칸 꼴 — 시계 봇 설정 폼이 쓴다. */
export function inputClass(invalid: boolean) {
  return `border-border bg-surface text-primary w-full rounded-[10px] border px-3 py-2 text-[12px] ${
    invalid ? 'border-red-vivid' : ''
  }`
}

/**
 * 회차 고르기 — 고른 작품의 회차를 작품 순서 그대로 옵션으로 둔다. 옵션 글은 `S1E3 · 제목`이고 고른 OTT
 * (`provider`) 링크가 없는 회차는 꼬리 「 (링크 없음)」이 붙는다(SPEC-FDH-409-admin §3.11).
 *
 * - 시계 봇 설정 폼(봇 추가·설정 바꾸기)이 쓴다.
 * - 링크 없는 회차도 고를 수 있고 `validateDraft`가 칸 오류로 막는다.
 * - 작품 조회를 받기 전(`title` undefined)에는 칸을 끈다.
 */
export function EpisodeSelect({
  id,
  label,
  title,
  value,
  provider,
  error,
  onChange,
}: {
  id: string
  label: string
  title: CowatchTitle | undefined
  value: number | null
  /** 링크를 판정할 OTT — 창의 OTT 칸 값. */
  provider: Provider
  error?: string
  onChange: (cowatchEpisodeId: number) => void
}) {
  return (
    <div className="flex flex-col gap-1">
      <label htmlFor={id} className="text-secondary text-[10px]">
        {label}
      </label>
      <select
        id={id}
        value={value ?? ''}
        disabled={title === undefined}
        aria-invalid={error !== undefined}
        onChange={(event) => onChange(Number(event.target.value))}
        className={inputClass(error !== undefined)}
      >
        {value === null && <option value="">—</option>}
        {title?.episodes.map((episode) => {
          const unlinked = !hasPlayableLink(episode, provider)
          return (
            <option
              key={episode.cowatchEpisodeId}
              value={episode.cowatchEpisodeId}
            >
              {`${episodeCode(episode)}${episode.titleKo ? ` · ${episode.titleKo}` : ''}${
                unlinked ? BOT_MESSAGES.unlinkedSuffix : ''
              }`}
            </option>
          )
        })}
      </select>
      {error !== undefined && (
        <p className="text-red-vivid text-[10px]" role="alert">
          {error}
        </p>
      )}
    </div>
  )
}
