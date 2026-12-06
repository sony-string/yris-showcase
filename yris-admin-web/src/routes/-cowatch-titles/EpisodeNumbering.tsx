import { useId, useState } from 'react'
import type { FormEvent, ReactNode } from 'react'
import type { CowatchEpisode, CowatchTitle } from '@/schemas/cowatch-titles'
import {
  canRevertNumber,
  canSaveNumber,
  conflictLines,
  nextEpisodeSlot,
  pageOfEpisode,
  parseEpisodeAddDraft,
  parseNumberInput,
  seasonEpisodeCode,
} from './display'
import type { EpisodeAddDraft } from './display'
import { COWATCH_MESSAGES } from './messages'
import { BUTTON, Banner } from './ui'
import type { TitleWrites, WriteFeedback } from './use-title-writes'

/**
 * ① 시즌·화 번호 조각(SPEC-FDH-230-web §3.5 ①, SD-35~SD-38) — 쓰기 결과 배너(겹침 목록 포함)·회차
 * 직접 추가 폼·행 번호 고치기 줄. 셋 다 창(Dialog)이 아니라 ① 패널 안에 펼친다 — 지우기 확인창과
 * 시즌 나누기 창 말고는 창을 열지 않아 창이 겹치지 않는다.
 */

/** 회차 제목 한·영 상한 — 서버 본문 검사와 같다(SPEC-FDH-230-api §3.5). */
const TITLE_MAX_LENGTH = 500

const INPUT =
  'border-border bg-surface text-primary rounded-[8px] border px-[10px] py-[6px] text-[11px] font-bold'

/**
 * 쓰기 결과 한 건 — 문구 위, 409 `cowatch-episode-number-conflict`면 겹친 번호마다 한 줄과 정리 안내를
 * 아래에 둔다(SD-38). 회차 이름은 지금 작품 조회에서 찾는다.
 */
export function WriteFeedbackBanner({
  feedback,
  episodes,
}: {
  feedback: WriteFeedback
  episodes: CowatchEpisode[]
}) {
  const isError = feedback.tone === 'error'
  const conflicts = feedback.conflicts ?? []
  return (
    <Banner
      tone={isError ? 'error' : 'ok'}
      role={isError ? 'alert' : 'status'}
      title={feedback.text}
    >
      {conflicts.length > 0 ? (
        <div className="flex flex-col gap-1">
          <ul aria-label="겹친 회차" className="list-disc pl-4">
            {conflictLines(conflicts, episodes).map((line) => (
              <li key={line}>{line}</li>
            ))}
          </ul>
          <p>{COWATCH_MESSAGES.conflictGuide}</p>
        </div>
      ) : undefined}
    </Banner>
  )
}

function Field({ label, children }: { label: string; children: ReactNode }) {
  return (
    <label className="text-secondary flex flex-col gap-1 text-[10px] font-bold">
      {label}
      {children}
    </label>
  )
}

/**
 * 회차 직접 추가(#31) — 시즌·화·러닝타임(초)은 꼭, 한·영 제목과 방영일은 비워도 된다(SD-37). 처음
 * 번호는 가장 큰 시즌의 다음 화다. 형식이 틀리면 요청하지 않고 문구를 보인다. 성공하면 폼을 닫고 새
 * 회차가 든 쪽으로 표를 옮긴다.
 */
export function EpisodeAddForm({
  title,
  writes,
  onAdded,
  onClose,
}: {
  title: CowatchTitle
  writes: TitleWrites
  /** 새 회차가 든 쪽 — 표가 그 쪽으로 옮긴다. */
  onAdded: (page: number) => void
  onClose: () => void
}) {
  const headingId = useId()
  const [draft, setDraft] = useState<EpisodeAddDraft>(() => {
    const slot = nextEpisodeSlot(title.episodes)
    return {
      seasonNumber: String(slot.seasonNumber),
      episodeNumber: String(slot.episodeNumber),
      runtimeSec: '',
      titleKo: '',
      titleEn: '',
      airDate: '',
    }
  })
  const [formatError, setFormatError] = useState<string | null>(null)
  const feedback =
    writes.feedback?.kind === 'episode-add' && writes.feedback.tone === 'error'
      ? writes.feedback
      : null

  function update(key: keyof EpisodeAddDraft, value: string) {
    setDraft((previous) => ({ ...previous, [key]: value }))
  }

  function handleSubmit(event: FormEvent) {
    event.preventDefault()
    const parsed = parseEpisodeAddDraft(draft)
    if ('error' in parsed) {
      setFormatError(parsed.error)
      return
    }
    setFormatError(null)
    writes.addEpisode.mutate(parsed.input, {
      onSuccess: ({ result, cowatchEpisodeId }) => {
        onAdded(pageOfEpisode(result.episodes, cowatchEpisodeId))
        onClose()
      },
    })
  }

  return (
    <form
      aria-labelledby={headingId}
      onSubmit={handleSubmit}
      className="border-border bg-muted/30 flex flex-col gap-3 rounded-[10px] border px-4 py-3"
    >
      <div className="flex flex-col gap-1">
        <h3 id={headingId} className="text-primary text-[12px] font-bold">
          회차 직접 추가
        </h3>
        <p className="text-secondary text-[11px]">
          TMDB에 없는 회차를 아무 회차도 쓰지 않는 시즌·화에 더한다. 기존 회차
          번호는 밀지 않는다. 러닝타임은 넣은 값 그대로 「수동」이다
        </p>
      </div>
      <div className="flex flex-wrap items-end gap-3">
        <Field label="시즌">
          <input
            type="text"
            inputMode="numeric"
            value={draft.seasonNumber}
            onChange={(event) => update('seasonNumber', event.target.value)}
            className={`${INPUT} w-[64px]`}
          />
        </Field>
        <Field label="화">
          <input
            type="text"
            inputMode="numeric"
            value={draft.episodeNumber}
            onChange={(event) => update('episodeNumber', event.target.value)}
            className={`${INPUT} w-[64px]`}
          />
        </Field>
        <Field label="러닝타임(초)">
          <input
            type="text"
            inputMode="numeric"
            value={draft.runtimeSec}
            onChange={(event) => update('runtimeSec', event.target.value)}
            className={`${INPUT} w-[92px]`}
          />
        </Field>
        <Field label="한국어 제목(선택)">
          <input
            type="text"
            maxLength={TITLE_MAX_LENGTH}
            value={draft.titleKo}
            onChange={(event) => update('titleKo', event.target.value)}
            className={`${INPUT} w-[180px]`}
          />
        </Field>
        <Field label="영어 제목(선택)">
          <input
            type="text"
            maxLength={TITLE_MAX_LENGTH}
            value={draft.titleEn}
            onChange={(event) => update('titleEn', event.target.value)}
            className={`${INPUT} w-[180px]`}
          />
        </Field>
        <Field label="방영일(선택)">
          <input
            type="text"
            placeholder="YYYY-MM-DD"
            value={draft.airDate}
            onChange={(event) => update('airDate', event.target.value)}
            className={`${INPUT} w-[110px]`}
          />
        </Field>
        <div className="ml-auto flex gap-2">
          <button type="button" className={BUTTON.small} onClick={onClose}>
            취소
          </button>
          <button
            type="submit"
            className={BUTTON.smallDark}
            aria-busy={writes.addEpisode.isPending}
            disabled={writes.isWriting}
          >
            {writes.addEpisode.isPending ? '추가하는 중' : '추가'}
          </button>
        </div>
      </div>
      {formatError !== null && (
        <p role="alert" className="text-red-vivid text-[11px]">
          {formatError}
        </p>
      )}
      {feedback !== null && (
        <WriteFeedbackBanner feedback={feedback} episodes={title.episodes} />
      )}
    </form>
  )
}

/**
 * 행 번호 고치기 줄(#30) — 시즌·화 두 칸과 「저장」·「취소」, 직접 고친 TMDB 회차면 「자동 번호로
 * 되돌리기」(둘 다 null). 직접 추가한 회차는 되돌릴 자동 번호가 없다(SD-36·SD-37). 형식이 틀리면
 * 요청하지 않는다. 서버 거부(겹침 목록 포함)는 이 줄 아래에 붙인다.
 */
export function NumberEditor({
  episode,
  writes,
  episodes,
  onClose,
}: {
  episode: CowatchEpisode
  writes: TitleWrites
  episodes: CowatchEpisode[]
  onClose: () => void
}) {
  const number = episode.cumulativeNumber
  const [season, setSeason] = useState(String(episode.seasonNumber))
  const [episodeInput, setEpisodeInput] = useState(
    String(episode.episodeNumber),
  )
  const [formatError, setFormatError] = useState(false)
  const write = writes.saveEpisodeNumber
  const feedback =
    writes.feedback?.kind === 'episode-number' &&
    writes.feedback.cowatchEpisodeId === episode.cowatchEpisodeId
      ? writes.feedback
      : null
  const isSaving =
    write.isPending &&
    write.variables?.cowatchEpisodeId === episode.cowatchEpisodeId

  function send(input: {
    seasonNumber: number | null
    episodeNumber: number | null
  }) {
    write.mutate(
      { cowatchEpisodeId: episode.cowatchEpisodeId, input },
      { onSuccess: onClose },
    )
  }

  function handleSubmit(event: FormEvent) {
    event.preventDefault()
    const seasonNumber = parseNumberInput(season)
    const episodeNumber = parseNumberInput(episodeInput)
    if (seasonNumber === 'invalid' || episodeNumber === 'invalid') {
      setFormatError(true)
      return
    }
    setFormatError(false)
    send({ seasonNumber, episodeNumber })
  }

  return (
    <form
      aria-label={`${number}화 번호 고치기`}
      onSubmit={handleSubmit}
      className="flex flex-col gap-2"
    >
      <div className="flex flex-wrap items-center gap-2 text-[11px]">
        <span className="text-secondary font-bold">같이보기 번호</span>
        <span className="text-secondary">시즌</span>
        <input
          type="text"
          inputMode="numeric"
          aria-label={`${number}화 시즌`}
          value={season}
          onChange={(event) => setSeason(event.target.value)}
          className={`${INPUT} w-[56px]`}
        />
        <span className="text-secondary">화</span>
        <input
          type="text"
          inputMode="numeric"
          aria-label={`${number}화 화`}
          value={episodeInput}
          onChange={(event) => setEpisodeInput(event.target.value)}
          className={`${INPUT} w-[56px]`}
        />
        <button
          type="submit"
          aria-label={`${number}화 번호 저장`}
          className={BUTTON.small}
          disabled={
            writes.isWriting || !canSaveNumber(season, episodeInput, episode)
          }
        >
          {isSaving ? '저장 중' : '저장'}
        </button>
        <button type="button" className={BUTTON.small} onClick={onClose}>
          취소
        </button>
        {canRevertNumber(episode) && (
          <button
            type="button"
            className={BUTTON.small}
            disabled={writes.isWriting}
            onClick={() => send({ seasonNumber: null, episodeNumber: null })}
          >
            {`자동 번호로 되돌리기 · ${seasonEpisodeCode(episode.autoSeasonNumber, episode.autoEpisodeNumber)}`}
          </button>
        )}
        <span className="text-secondary/70 text-[10px]">
          고친 번호는 「TMDB 다시 받기」·「시즌 나누기」 뒤에도 남는다
        </span>
      </div>
      {formatError && (
        <p role="alert" className="text-red-vivid text-[11px]">
          {COWATCH_MESSAGES.numberFormat}
        </p>
      )}
      {feedback !== null && (
        <WriteFeedbackBanner feedback={feedback} episodes={episodes} />
      )}
    </form>
  )
}
