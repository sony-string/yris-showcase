import { useEffect, useId, useState } from 'react'
import type { ReactNode } from 'react'
import { hasPlayableLink } from '@/lib/cowatch-links'
import type { CowatchTitle } from '@/schemas/cowatch-titles'
import { BUTTON } from '../-cowatch-titles/ui'
import { EpisodeSelect, inputClass } from './EpisodeSelect'
import { OttToggle } from './OttToggle'
import { TitlePicker } from './TitlePicker'
import {
  BOT_MESSAGES,
  advancedSummaryText,
  noticeCounterText,
  rangeHelpText,
  roomTitleCounterText,
  titleHelpText,
  waitNoticeHelpText,
} from './messages'
import type { SettingsField } from './messages'
import { linkCountOf } from './ott'
import {
  noticeTextLength,
  parseEndTrim,
  roomTitleLength,
  validateDraft,
  withProvider,
  withReopen,
} from './settings-draft'
import type { DraftErrors, SettingsDraft } from './settings-draft'

interface BotSettingsFormProps {
  draft: SettingsDraft
  onChange: (draft: SettingsDraft) => void
  /** 고른 작품의 조회 결과(회차·링크·러닝타임). 받는 중이면 undefined. */
  title: CowatchTitle | undefined
  titleError: boolean
  onRetryTitle: () => void
  /** 서버 422 칸 오류 — 그 칸을 고치면 호출부가 지운다. */
  serverErrors: DraftErrors
  /** 「봇 계정」 줄(설정 바꾸기에서만). */
  accountRow?: ReactNode
  /** 작품을 고르면 시작·끝을 기본값으로 채운다(봇 추가 ②). */
  fillRangeOnTitle: boolean
  /** 도움말의 「실행할 때」(봇 추가)·「저장할 때」(설정 바꾸기). */
  mode: 'add' | 'edit'
}

/**
 * 방 설정 폼(307.3A·5B 왼쪽) — OTT·작품·회차 범위·방 제목·다시 열기·대기 안내 채팅·고급(앞당김).
 *
 * OTT 칸은 봇 계정 줄 오른쪽이다(시안 A5c). OTT를 바꾸면 새 OTT 링크가 없는 시작·끝 회차를 비우고, 앞당김
 * 초·대기 안내 초는 그대로 둔다(SD-25). 회차 칸은 링크 없는 회차도 고를 수 있고 시작 회차는 칸 오류로 막는다
 * (꺼 두지 않는다 — 범위 안 빈 회차는 봇이 건너뛴다).
 *
 * 화면 검사는 `validateDraft`가 정본이다. 칸 아래 사유는 화면 검사 → 서버 422 순으로 하나만 보인다.
 * 방 제목의 「1~50자」는 처음 빈 칸에서는 보이지 않는다(만지기 전) — 저장은 그래도 막힌다.
 * 마지막 화 안내는 칸을 만지기 전까지 「다시 열기」를 따라 기본값이 바뀐다(`withReopen`).
 */
export function BotSettingsForm({
  draft,
  onChange,
  title,
  titleError,
  onRetryTitle,
  serverErrors,
  accountRow,
  fillRangeOnTitle,
  mode,
}: BotSettingsFormProps) {
  const ids = {
    title: useId(),
    start: useId(),
    end: useId(),
    room: useId(),
    reopen: useId(),
    lead: useId(),
    nextNotice: useId(),
    finalNotice: useId(),
  }
  const [roomTouched, setRoomTouched] = useState(draft.roomTitle !== '')
  const [finalNoticeTouched, setFinalNoticeTouched] = useState(false)
  const localErrors = validateDraft(draft, title)

  // 작품을 막 골랐으면 시작 = 고른 OTT의 첫 링크 회차, 끝 = 마지막 회차.
  const loadedTitleId = title?.cowatchTitleId
  useEffect(() => {
    if (!fillRangeOnTitle || title === undefined) return
    if (title.cowatchTitleId !== draft.cowatchTitleId) return
    if (draft.startId !== null && draft.endId !== null) return
    const firstLinked = title.episodes.find((episode) =>
      hasPlayableLink(episode, draft.provider),
    )
    const last = title.episodes.at(-1)
    onChange({
      ...draft,
      startId:
        firstLinked?.cowatchEpisodeId ??
        title.episodes[0]?.cowatchEpisodeId ??
        null,
      endId: last?.cowatchEpisodeId ?? null,
    })
    // 작품이 바뀐 때만 채운다 — 입력값마다 다시 채우지 않는다.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [loadedTitleId, draft.cowatchTitleId, fillRangeOnTitle])

  function errorOf(field: SettingsField): string | undefined {
    if (field === 'roomTitle' && !roomTouched) return serverErrors.roomTitle
    // 작품을 아직 안 골랐으면 칸 오류 대신 저장만 막는다.
    if (field === 'cowatchTitleId' && draft.cowatchTitleId === null) {
      return serverErrors.cowatchTitleId
    }
    return localErrors[field] ?? serverErrors[field]
  }

  const titleName =
    title?.titleKo ??
    title?.titleEn ??
    (draft.cowatchTitleId === null ? null : `작품 ${draft.cowatchTitleId}`)
  const links =
    title === undefined ? 0 : linkCountOf(title.episodes, draft.provider)
  const seasons = new Set(title?.episodes.map((e) => e.seasonNumber) ?? []).size
  const typedLead = /^\d+$/.test(draft.waitLeadSec.trim())
    ? Number(draft.waitLeadSec.trim())
    : null

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-start justify-between gap-4">
        {accountRow}
        <OttToggle
          value={draft.provider}
          onChange={(provider) =>
            onChange(withProvider(draft, provider, title))
          }
        />
      </div>

      <Field
        id={ids.title}
        plainLabel
        label={BOT_MESSAGES.titleLabel}
        error={errorOf('cowatchTitleId')}
        help={
          title === undefined
            ? undefined
            : titleHelpText(
                seasons,
                title.episodes.length,
                links,
                draft.provider,
              )
        }
      >
        <TitlePicker
          selectedName={titleName}
          invalid={errorOf('cowatchTitleId') !== undefined}
          describedBy={`${ids.title}-help`}
          onSelect={(cowatchTitleId) =>
            onChange({
              ...draft,
              cowatchTitleId,
              startId: null,
              endId: null,
            })
          }
        />
      </Field>

      <fieldset className="flex flex-col gap-1.5">
        <legend className="text-primary mb-1.5 text-[11px] font-bold">
          {BOT_MESSAGES.rangeLabel}
        </legend>
        {titleError ? (
          <div className="flex items-center gap-3">
            <p className="text-red-vivid text-[11px]">
              {BOT_MESSAGES.titleLoadFailed}
            </p>
            <button
              type="button"
              className={BUTTON.small}
              onClick={onRetryTitle}
            >
              {BOT_MESSAGES.retry}
            </button>
          </div>
        ) : (
          <div className="grid grid-cols-2 gap-3">
            <EpisodeSelect
              id={ids.start}
              label={BOT_MESSAGES.startLabel}
              title={title}
              value={draft.startId}
              provider={draft.provider}
              error={errorOf('startCowatchEpisodeId')}
              onChange={(startId) => onChange({ ...draft, startId })}
            />
            <EpisodeSelect
              id={ids.end}
              label={BOT_MESSAGES.endLabel}
              title={title}
              value={draft.endId}
              provider={draft.provider}
              error={errorOf('endCowatchEpisodeId')}
              onChange={(endId) => onChange({ ...draft, endId })}
            />
          </div>
        )}
        <p className="text-secondary/70 text-[10px]">
          {rangeHelpText(mode, draft.provider)}
        </p>
      </fieldset>

      <Field
        id={ids.room}
        label={BOT_MESSAGES.roomTitleLabel}
        error={errorOf('roomTitle')}
        help={
          mode === 'add'
            ? BOT_MESSAGES.roomTitleHelpAdd
            : BOT_MESSAGES.roomTitleHelpEdit
        }
        aside={roomTitleCounterText(roomTitleLength(draft.roomTitle))}
      >
        <input
          id={ids.room}
          type="text"
          value={draft.roomTitle}
          aria-invalid={errorOf('roomTitle') !== undefined}
          aria-describedby={`${ids.room}-help`}
          onChange={(event) => {
            setRoomTouched(true)
            onChange({ ...draft, roomTitle: event.target.value })
          }}
          className={inputClass(errorOf('roomTitle') !== undefined)}
        />
      </Field>

      <label
        htmlFor={ids.reopen}
        className="text-primary flex items-center gap-2 text-[12px]"
      >
        <input
          id={ids.reopen}
          type="checkbox"
          checked={draft.reopenAfterFinal}
          onChange={(event) =>
            onChange(
              withReopen(draft, event.target.checked, finalNoticeTouched),
            )
          }
        />
        <span className="font-bold">{BOT_MESSAGES.reopenLabel}</span>
        <span className="text-secondary/70 text-[10px]">
          {BOT_MESSAGES.reopenHelp}
        </span>
      </label>

      <fieldset className="flex flex-col gap-3">
        <legend className="text-primary mb-1.5 text-[11px] font-bold">
          {BOT_MESSAGES.waitNoticeTitle}
        </legend>
        <p className="text-secondary/70 -mt-1.5 text-[10px]">
          {waitNoticeHelpText(typedLead, draft.provider)}
        </p>
        <Field
          id={ids.lead}
          label={BOT_MESSAGES.waitLeadLabel}
          error={errorOf('waitNotice.leadSec')}
        >
          <div className="flex items-center gap-2">
            <input
              id={ids.lead}
              type="text"
              inputMode="numeric"
              value={draft.waitLeadSec}
              aria-invalid={errorOf('waitNotice.leadSec') !== undefined}
              onChange={(event) =>
                onChange({ ...draft, waitLeadSec: event.target.value })
              }
              className={`${inputClass(errorOf('waitNotice.leadSec') !== undefined)} max-w-[120px]`}
            />
            <span className="text-secondary text-[12px]">
              {BOT_MESSAGES.waitLeadUnit}
            </span>
            <span className="text-secondary/70 text-[10px]">
              {BOT_MESSAGES.waitLeadRange}
            </span>
          </div>
        </Field>
        <Field
          id={ids.nextNotice}
          label={BOT_MESSAGES.nextNoticeLabel}
          error={errorOf('waitNotice.nextEpisodeText')}
          help={BOT_MESSAGES.noticeEmptyHint}
          aside={noticeCounterText(noticeTextLength(draft.nextNoticeText))}
        >
          <input
            id={ids.nextNotice}
            type="text"
            value={draft.nextNoticeText}
            aria-invalid={errorOf('waitNotice.nextEpisodeText') !== undefined}
            aria-describedby={`${ids.nextNotice}-help`}
            onChange={(event) =>
              onChange({ ...draft, nextNoticeText: event.target.value })
            }
            className={inputClass(
              errorOf('waitNotice.nextEpisodeText') !== undefined,
            )}
          />
        </Field>
        <Field
          id={ids.finalNotice}
          label={BOT_MESSAGES.finalNoticeLabel}
          error={errorOf('waitNotice.finalEpisodeText')}
          help={BOT_MESSAGES.noticeEmptyHint}
          aside={noticeCounterText(noticeTextLength(draft.finalNoticeText))}
        >
          <input
            id={ids.finalNotice}
            type="text"
            value={draft.finalNoticeText}
            aria-invalid={errorOf('waitNotice.finalEpisodeText') !== undefined}
            aria-describedby={`${ids.finalNotice}-help`}
            onChange={(event) => {
              setFinalNoticeTouched(true)
              onChange({ ...draft, finalNoticeText: event.target.value })
            }}
            className={inputClass(
              errorOf('waitNotice.finalEpisodeText') !== undefined,
            )}
          />
        </Field>
      </fieldset>
    </div>
  )
}

/**
 * 고급 카드(307.3A·5B 오른쪽) — 접혀 있고, 펴면 회차 끝 앞당기기 칸. 칸 오류(화면 검사·서버 422
 * `endTrimSec`)가 있으면 펴진다.
 */
export function AdvancedCard({
  draft,
  onChange,
  serverError,
}: {
  draft: SettingsDraft
  onChange: (draft: SettingsDraft) => void
  serverError?: string
}) {
  const id = useId()
  const [isOpen, setIsOpen] = useState(false)
  const error = validateDraft(draft, undefined).endTrimSec ?? serverError
  const shown = isOpen || error !== undefined
  return (
    <section
      aria-label="고급"
      className="bg-surface flex flex-col gap-2 rounded-[14px] px-6 py-4"
    >
      <button
        type="button"
        aria-expanded={shown}
        className="text-secondary text-left text-[11px]"
        onClick={() => setIsOpen((open) => !open)}
      >
        {advancedSummaryText(
          parseEndTrim(draft.endTrimSec) ?? 0,
          draft.provider,
        )}
      </button>
      {shown && (
        <Field id={id} label={BOT_MESSAGES.endTrimLabel} error={error}>
          <input
            id={id}
            type="text"
            inputMode="numeric"
            value={draft.endTrimSec}
            aria-invalid={error !== undefined}
            onChange={(event) =>
              onChange({ ...draft, endTrimSec: event.target.value })
            }
            className={`${inputClass(error !== undefined)} max-w-[160px]`}
          />
        </Field>
      )}
    </section>
  )
}

function Field({
  id,
  plainLabel = false,
  label,
  error,
  help,
  aside,
  children,
}: {
  id: string
  /** 입력칸 하나에 묶이지 않는 칸(작품 고르기)은 라벨 대신 글로 둔다. */
  plainLabel?: boolean
  label: string
  error?: string
  help?: string
  aside?: string
  children: ReactNode
}) {
  return (
    <div className="flex flex-col gap-1.5">
      <div className="flex items-center justify-between">
        {plainLabel ? (
          <p id={id} className="text-primary text-[11px] font-bold">
            {label}
          </p>
        ) : (
          <label htmlFor={id} className="text-primary text-[11px] font-bold">
            {label}
          </label>
        )}
        {aside !== undefined && (
          <span className="text-secondary/70 text-[10px]">{aside}</span>
        )}
      </div>
      {children}
      {error !== undefined && (
        <p className="text-red-vivid text-[10px]" role="alert">
          {error}
        </p>
      )}
      {help !== undefined && (
        <p id={`${id}-help`} className="text-secondary/70 text-[10px]">
          {help}
        </p>
      )}
    </div>
  )
}
