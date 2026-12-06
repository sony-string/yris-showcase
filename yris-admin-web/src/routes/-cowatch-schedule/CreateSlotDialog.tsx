import { useId, useState } from 'react'
import { Dialog } from '@astryxdesign/core'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import {
  COWATCH_SCHEDULE_KEY,
  createOperatorSlot,
} from '@/api/cowatch-schedule'
import { cowatchTitleQueryOptions } from '@/api/cowatch-titles'
import { hasPlayableLink } from '@/lib/cowatch-links'
import type { Provider } from '@/lib/cowatch-links'
import type { CowatchScheduleWeek } from '@/schemas/cowatch-schedule'
import type { CowatchTitle } from '@/schemas/cowatch-titles'
import { OttToggle } from '../-cowatch-bots/OttToggle'
import { TitlePicker } from '../-cowatch-bots/TitlePicker'
import { titleHelpText } from '../-cowatch-bots/messages'
import {
  DEFAULT_PROVIDER,
  keepIfLinked,
  linkCountOf,
} from '../-cowatch-bots/ott'
import { BUTTON, Banner } from '../-cowatch-titles/ui'
import { slotTitle } from './display'
import { EpisodeSelect, selectClass } from './EpisodeSelect'
import { weekDayStarts } from './grid'
import {
  SCHEDULE_MESSAGES,
  createFailureText,
  endPreviewText,
  overlapText,
  rangeProblemText,
} from './messages'
import {
  SCHEDULE_CELL_MS,
  checkEpisodeRange,
  isStartAllowed,
  overlappingSlot,
} from './rules'
import { DAY_MS, clockOfMinute, kstDay, kstMinuteOfDay } from './time'

interface CreateSlotDialogProps {
  week: CowatchScheduleWeek
  now: number
  /** 누른 빈 칸의 시작 — 요일·시각을 이 값으로 채운다. */
  initialStart: number
  onClose: () => void
  onCreated: () => void
}

const MINUTE_MS = 60_000
const DAY_MINUTES = DAY_MS / MINUTE_MS
const CELL_MINUTES = SCHEDULE_CELL_MS / MINUTE_MS
const TIME_OPTIONS = Array.from(
  { length: DAY_MINUTES / CELL_MINUTES },
  (_, index) => index * CELL_MINUTES,
)

/** 시작 회차 기본값 — 고른 OTT 링크가 있는 첫 회차, 없으면 첫 회차. */
function defaultStartOf(
  title: CowatchTitle | undefined,
  provider: Provider,
): number | null {
  if (title === undefined) return null
  const firstLinked = title.episodes.find((episode) =>
    hasPlayableLink(episode, provider),
  )
  return (
    firstLinked?.cowatchEpisodeId ?? title.episodes[0]?.cowatchEpisodeId ?? null
  )
}

/**
 * 운영 편성 넣기 창 — OTT · 작품 · 회차 범위 · 시작 시각(요일 + 30분 시각)을 고르면 끝 예상 시각을 보인다.
 *
 * - OTT 칸 [넷플릭스 | TVING]은 맨 위, 기본 넷플릭스(SPEC-FDH-409-admin §3.11, 시안 A5a). 링크 검사·「(링크
 *   없음)」·끝 시각 길이는 고른 OTT 기준이다(TVING이면 TVING 링크 초 → 회차 러닝타임 → TMDB 분). OTT를 바꾸면
 *   새 OTT 링크가 없는 고른 회차를 비운다(기본값으로 돌아간다).
 * - 화면 검사(범위·링크·러닝타임·3시간·시작 시각·겹침)는 `rules.ts`가 정본이고 사유는 칸 아래 줄이다. 하나라도
 *   걸리면 「넣기」를 끈다. 최종 판정은 서버이고, 서버 거절은 슬러그별 문구로 창 안 배너에 보인다.
 * - 회차는 고르기 전까지 기본값을 따른다(시작 = 링크 있는 첫 회차, 끝 = 시작). 작품을 바꾸면 다시 기본값이다.
 * - 겹침은 받은 편성표로 본다 — 주기 다시 받기로 편성표가 바뀌면 사유도 따라 바뀐다.
 * - 끝나면 결과와 관계없이 편성표를 무효로 한다. 성공이면 창을 닫고, 실패면 입력을 둔다.
 */
export function CreateSlotDialog({
  week,
  now,
  initialStart,
  onClose,
  onCreated,
}: CreateSlotDialogProps) {
  const queryClient = useQueryClient()
  const ids = {
    heading: useId(),
    title: useId(),
    startEpisode: useId(),
    endEpisode: useId(),
    day: useId(),
    time: useId(),
  }
  const weekStart = Date.parse(week.weekStart)
  const span = { weekStart, weekEnd: Date.parse(week.weekEnd) }

  const [provider, setProvider] = useState<Provider>(DEFAULT_PROVIDER)
  const [titleId, setTitleId] = useState<number | null>(null)
  const [pickedStartId, setPickedStartId] = useState<number | null>(null)
  const [pickedEndId, setPickedEndId] = useState<number | null>(null)
  const [dayIndex, setDayIndex] = useState(() =>
    Math.floor((initialStart - weekStart) / DAY_MS),
  )
  const [minuteOfDay, setMinuteOfDay] = useState(() =>
    kstMinuteOfDay(initialStart),
  )
  const [serverError, setServerError] = useState<string | null>(null)
  const [isSubmitting, setIsSubmitting] = useState(false)

  const titleQuery = useQuery({
    ...cowatchTitleQueryOptions(titleId ?? 0),
    enabled: titleId !== null,
  })
  const title = titleId === null ? undefined : titleQuery.data
  const startId = pickedStartId ?? defaultStartOf(title, provider)
  const endId = pickedEndId ?? startId

  const startMs = weekStart + dayIndex * DAY_MS + minuteOfDay * MINUTE_MS
  const range =
    title === undefined || startId === null || endId === null
      ? null
      : checkEpisodeRange(title.episodes, startId, endId, provider)
  const endMs = range?.ok ? startMs + range.runtimeSec * 1000 : null
  const startAllowed = isStartAllowed(startMs, now, span)
  const overlap = overlappingSlot(startMs, endMs, week.slots)

  const rangeError =
    range !== null && !range.ok
      ? rangeProblemText(range.problem, provider)
      : null
  const startError = !startAllowed
    ? SCHEDULE_MESSAGES.startNotAllowed
    : overlap !== undefined
      ? overlapText(
          Date.parse(overlap.startsAt) > startMs,
          Date.parse(overlap.startsAt),
          slotTitle(overlap),
        )
      : null
  const canSubmit = range?.ok === true && startError === null && !isSubmitting

  const titleName =
    titleId === null
      ? null
      : (title?.titleKo ?? title?.titleEn ?? `작품 ${titleId}`)

  async function handleSubmit() {
    if (!canSubmit || titleId === null || startId === null || endId === null) {
      return
    }
    setIsSubmitting(true)
    setServerError(null)
    try {
      await createOperatorSlot({
        provider,
        cowatchTitleId: titleId,
        startCowatchEpisodeId: startId,
        endCowatchEpisodeId: endId,
        startsAtMs: startMs,
      })
      onCreated()
    } catch (error) {
      setServerError(createFailureText(error, provider))
    } finally {
      setIsSubmitting(false)
      void queryClient.invalidateQueries({ queryKey: COWATCH_SCHEDULE_KEY })
    }
  }

  function close() {
    if (isSubmitting) return
    onClose()
  }

  /** 입력을 바꾸면 지난 서버 거절은 지운다 — 고친 값에 대한 말이 아니다. */
  function edit(apply: () => void) {
    apply()
    setServerError(null)
  }

  return (
    <Dialog
      isOpen
      width={560}
      padding={6}
      purpose="form"
      aria-labelledby={ids.heading}
      onOpenChange={(isOpen) => {
        if (!isOpen) close()
      }}
    >
      <div className="flex flex-col gap-4">
        <h2 id={ids.heading} className="text-primary text-[16px] font-bold">
          {SCHEDULE_MESSAGES.createTitle}
        </h2>

        <OttToggle
          value={provider}
          onChange={(next) =>
            edit(() => {
              setProvider(next)
              setPickedStartId(
                keepIfLinked(title?.episodes, pickedStartId, next),
              )
              setPickedEndId(keepIfLinked(title?.episodes, pickedEndId, next))
            })
          }
        />

        <div className="flex flex-col gap-1.5">
          <p id={ids.title} className="text-primary text-[11px] font-bold">
            {SCHEDULE_MESSAGES.titleLabel}
          </p>
          <TitlePicker
            selectedName={titleName}
            invalid={false}
            describedBy={ids.title}
            onSelect={(cowatchTitleId) =>
              edit(() => {
                setTitleId(cowatchTitleId)
                setPickedStartId(null)
                setPickedEndId(null)
              })
            }
          />
          {title !== undefined && (
            <p className="text-secondary/70 text-[10px]">
              {titleHelpText(
                new Set(title.episodes.map((episode) => episode.seasonNumber))
                  .size,
                title.episodes.length,
                linkCountOf(title.episodes, provider),
                provider,
              )}
            </p>
          )}
        </div>

        {titleId !== null && (
          <fieldset className="flex flex-col gap-1.5">
            <legend className="text-primary mb-1.5 text-[11px] font-bold">
              {SCHEDULE_MESSAGES.rangeLabel}
            </legend>
            {titleQuery.isError ? (
              <div className="flex items-center gap-3">
                <p className="text-red-vivid text-[11px]">
                  {SCHEDULE_MESSAGES.episodesFailed}
                </p>
                <button
                  type="button"
                  className={BUTTON.small}
                  onClick={() => void titleQuery.refetch()}
                >
                  {SCHEDULE_MESSAGES.retry}
                </button>
              </div>
            ) : title === undefined ? (
              <p className="text-secondary text-[11px]">
                {SCHEDULE_MESSAGES.episodesLoading}
              </p>
            ) : (
              <div className="grid grid-cols-2 gap-3">
                <EpisodeSelect
                  id={ids.startEpisode}
                  label={SCHEDULE_MESSAGES.startEpisodeLabel}
                  episodes={title.episodes}
                  value={startId}
                  provider={provider}
                  invalid={rangeError !== null}
                  onChange={(id) => edit(() => setPickedStartId(id))}
                />
                <EpisodeSelect
                  id={ids.endEpisode}
                  label={SCHEDULE_MESSAGES.endEpisodeLabel}
                  episodes={title.episodes}
                  value={endId}
                  provider={provider}
                  invalid={rangeError !== null}
                  onChange={(id) => edit(() => setPickedEndId(id))}
                />
              </div>
            )}
            {rangeError !== null && (
              <p className="text-red-vivid text-[10px]" role="alert">
                {rangeError}
              </p>
            )}
          </fieldset>
        )}

        <fieldset className="flex flex-col gap-1.5">
          <legend className="text-primary mb-1.5 text-[11px] font-bold">
            {SCHEDULE_MESSAGES.startLabel}
          </legend>
          <div className="grid grid-cols-2 gap-3">
            <div className="flex flex-col gap-1">
              <label htmlFor={ids.day} className="text-secondary text-[10px]">
                {SCHEDULE_MESSAGES.dayLabel}
              </label>
              <select
                id={ids.day}
                value={dayIndex}
                aria-invalid={startError !== null}
                onChange={(event) =>
                  edit(() => setDayIndex(Number(event.target.value)))
                }
                className={selectClass(startError !== null)}
              >
                {weekDayStarts(weekStart).map((dayStart, index) => (
                  <option key={dayStart} value={index}>
                    {kstDay(dayStart)}
                  </option>
                ))}
              </select>
            </div>
            <div className="flex flex-col gap-1">
              <label htmlFor={ids.time} className="text-secondary text-[10px]">
                {SCHEDULE_MESSAGES.timeLabel}
              </label>
              <select
                id={ids.time}
                value={minuteOfDay}
                aria-invalid={startError !== null}
                onChange={(event) =>
                  edit(() => setMinuteOfDay(Number(event.target.value)))
                }
                className={selectClass(startError !== null)}
              >
                {TIME_OPTIONS.map((minute) => (
                  <option key={minute} value={minute}>
                    {clockOfMinute(minute)}
                  </option>
                ))}
              </select>
            </div>
          </div>
          {endMs !== null && range?.ok === true && (
            <p className="text-primary text-[11px] font-bold">
              {endPreviewText(startMs, endMs, range.runtimeSec)}
            </p>
          )}
          {startError !== null && (
            <p className="text-red-vivid text-[10px]" role="alert">
              {startError}
            </p>
          )}
          <p className="text-secondary/70 text-[10px]">
            {SCHEDULE_MESSAGES.createHelp}
          </p>
        </fieldset>

        {serverError !== null && (
          <Banner tone="error" title={serverError} role="alert" />
        )}

        <div className="flex flex-wrap items-center justify-end gap-2">
          <button
            type="button"
            className={BUTTON.outline}
            disabled={isSubmitting}
            onClick={close}
          >
            {SCHEDULE_MESSAGES.cancel}
          </button>
          <button
            type="button"
            className={BUTTON.dark}
            disabled={!canSubmit}
            onClick={() => void handleSubmit()}
          >
            {SCHEDULE_MESSAGES.submit}
          </button>
        </div>
      </div>
    </Dialog>
  )
}
