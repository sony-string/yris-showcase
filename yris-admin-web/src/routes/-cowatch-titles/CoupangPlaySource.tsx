import { useState } from 'react'
import type { FormEvent } from 'react'
import { parseCoupangPlayTitleInput } from '@/lib/coupang-play-input'
import type { CowatchTitle } from '@/schemas/cowatch-titles'
import {
  attachedCoupangPlayTitles,
  episodeCode,
  episodeTitle,
  firstEmptyCoupangPlayEpisode,
} from './display'
import {
  COUPANG_PLAY_INPUT_FORMAT_MESSAGES,
  COUPANG_PLAY_MESSAGES,
} from './messages'
import { BUTTON } from './ui'
import type { CoupangPlayPreviewState } from './use-coupang-play-preview'
import type { NetflixExtension } from './use-netflix-extension'
import type { TitleWrites } from './use-title-writes'

/** 시작 회차 칸의 「앞 작품 다음」 값(빈 값 = null). */
const AFTER_PREVIOUS = ''

const INPUT =
  'border-border bg-surface text-primary placeholder:text-secondary/70 min-w-0 rounded-[10px] border px-[14px] py-[11px] text-[12px] disabled:bg-muted/50 disabled:cursor-not-allowed'

interface CoupangPlaySourceProps {
  title: CowatchTitle
  preview: CoupangPlayPreviewState
  writes: TitleWrites
  extension: NetflixExtension
}

/**
 * ② 쿠팡플레이 탭의 찾기(cowatch-extension#66 계약서 §5.4) — 작품 주소(`…/titles?titleId=…`)나 작품
 * ID 한 줄 · 시작 회차 → 「미리보기」. 검색·묶음·판은 없다. 못 읽는 입력과 이미 붙은 작품은 확장을
 * 부르지 않고 그 자리에서 알린다. 확장이 준비되지 않으면 입력·미리보기를 끈다.
 */
export function CoupangPlaySource({
  title,
  preview,
  writes,
  extension,
}: CoupangPlaySourceProps) {
  const [raw, setRaw] = useState('')
  const [start, setStart] = useState<number | null | undefined>(undefined)
  const [inputError, setInputError] = useState<string | null>(null)
  const isReady = extension.isReady
  const attachedIds = new Set(
    attachedCoupangPlayTitles(title).map((row) => row.titleId),
  )
  const isBusy = preview.preview.isPending || writes.isWriting
  // 어드민이 고르지 않았으면 쿠팡플레이 링크가 빈 맨 앞 회차다.
  const startValue =
    start === undefined ? firstEmptyCoupangPlayEpisode(title.episodes) : start

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!isReady || isBusy) return
    const coupangPlayTitleId = parseCoupangPlayTitleInput(raw)
    if (coupangPlayTitleId === null) {
      setInputError(COUPANG_PLAY_INPUT_FORMAT_MESSAGES.title)
      return
    }
    if (attachedIds.has(coupangPlayTitleId)) {
      setInputError(COUPANG_PLAY_MESSAGES.alreadyAttached)
      return
    }
    setInputError(null)
    preview.preview.mutate({
      coupangPlayTitleId,
      startCowatchEpisodeId: startValue,
    })
  }

  return (
    <form onSubmit={handleSubmit} className="flex flex-col gap-2">
      <div className="flex flex-wrap items-center gap-2">
        <input
          type="text"
          aria-label={COUPANG_PLAY_MESSAGES.sourceLabel}
          placeholder={COUPANG_PLAY_MESSAGES.sourcePlaceholder}
          value={raw}
          disabled={!isReady || isBusy}
          onChange={(event) => {
            setRaw(event.target.value)
            setInputError(null)
            preview.reset()
          }}
          className={`${INPUT} min-w-[280px] flex-1`}
        />
        <select
          aria-label={COUPANG_PLAY_MESSAGES.startLabel}
          disabled={!isReady || isBusy}
          value={startValue === null ? AFTER_PREVIOUS : String(startValue)}
          onChange={(event) => {
            preview.reset()
            setStart(
              event.target.value === AFTER_PREVIOUS
                ? null
                : Number(event.target.value),
            )
          }}
          className="border-border bg-surface text-primary w-full max-w-[250px] rounded-[8px] border px-2 py-[10px] text-[11px] disabled:opacity-50"
        >
          <option value={AFTER_PREVIOUS}>
            {COUPANG_PLAY_MESSAGES.afterPrevious}
          </option>
          {title.episodes.map((episode) => (
            <option
              key={episode.cowatchEpisodeId}
              value={episode.cowatchEpisodeId}
            >
              {`${episodeCode(episode, false)} · ${episodeTitle(episode)}`}
            </option>
          ))}
        </select>
        <button
          type="submit"
          className={BUTTON.dark}
          disabled={!isReady || isBusy || raw.trim() === ''}
        >
          {COUPANG_PLAY_MESSAGES.preview}
        </button>
      </div>
      <p className="text-secondary/70 text-[10px]">
        {COUPANG_PLAY_MESSAGES.sourceHint}
      </p>
      {inputError !== null && (
        <p role="alert" className="text-red-vivid text-[11px]">
          {inputError}
        </p>
      )}
      {preview.preview.isPending && (
        <p className="flex items-center gap-2 text-[11px]">
          <span role="status" className="text-secondary/70">
            {preview.isCollecting ? '작품 모으는 중' : '미리보기 받는 중'}
          </span>
          <button
            type="button"
            className={BUTTON.small}
            onClick={preview.reset}
          >
            {COUPANG_PLAY_MESSAGES.stop}
          </button>
        </p>
      )}
    </form>
  )
}
