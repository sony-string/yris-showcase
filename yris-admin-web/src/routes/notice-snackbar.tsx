import { useId, useState } from 'react'
import type { FormEvent, ReactNode } from 'react'
import { createFileRoute } from '@tanstack/react-router'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Switch } from '@astryxdesign/core'
import {
  isNoticeSnackbarEmptyError,
  isNoticeSnackbarInvalidError,
  noticeSnackbarQueryOptions,
  saveNoticeSnackbarContent,
  saveNoticeSnackbarEnabled,
} from '@/api/notice-snackbar'
import { AreaError } from '@/components/AreaError'
import { formatTimestamp } from '@/lib/format-timestamp'
import {
  NOTICE_MESSAGE_MAX,
  noticeMessageLength,
  validateNoticeContent,
} from '@/schemas/notice-snackbar'
import type {
  NoticeSnackbarContent,
  NoticeSnackbarSettings,
} from '@/schemas/notice-snackbar'
import { BUTTON, CARD, fieldClass } from './-members/ui'
import {
  NoticeBandPreview,
  NoticeCardPreview,
  PreviewSlot,
} from './-notice-snackbar/NoticePreview'
import {
  MESSAGE_ERRORS,
  NOTICE_SNACKBAR_MESSAGES as M,
  URL_ERRORS,
} from './-notice-snackbar/messages'

/**
 * 편성 › 공지 스낵바 (#237 · 시안 5848:29 S4 — 기본 5862:3592 · 꺼짐 5863:4848 · 입력 오류 5863:4970).
 *
 * 사용자 화면 전체(비회원 포함)에 뜨는 설문 공지 하나를 고친다. 왼쪽은 입력, 오른쪽은 미리보기다.
 *
 * - 노출 스위치는 따로 곧바로 저장한다(`PUT /v1/notice-snackbar/enabled`). 저장된 문구나 URL이 비어 있으면 서버가
 *   409로 막고, 스위치 아래 한 줄로 알린다.
 * - 문구·URL은 「저장」에서 한 번에 바꾼다(`PUT /v1/notice-snackbar`). 서버 400 규칙을 화면에서 먼저 밟고, 저장을
 *   눌렀을 때 처음 보인다 — 그 뒤로는 고치는 대로 다시 잰다.
 * - 미리보기는 사용자 웹의 확정 디자인(PC 카드·폰 카드·띠)에 입력 중인 문구를 곧바로 얹는다. 꺼짐과 입력 오류는 흐리게
 *   그린다 — 입력 오류일 때는 마지막으로 저장된 문구를 보인다.
 *
 * 로더를 두지 않는다 — 조회 실패도 화면 안에서 다시 시도한다(`AreaError`).
 */
export const Route = createFileRoute('/notice-snackbar')({
  component: NoticeSnackbarPage,
})

function NoticeSnackbarPage() {
  const settings = useQuery(noticeSnackbarQueryOptions())

  return (
    <div className="flex flex-col gap-5">
      <div className="flex flex-col gap-1">
        <span className="text-secondary text-[13px]">{M.breadcrumb}</span>
        {/* 제목은 사이드바 메뉴 라벨과 같은 문면을 유지한다 — 셸이 그 대응으로 서 있다(FDH-131). */}
        <h1 className="text-primary text-[26px] font-bold">{M.title}</h1>
        <p className="text-secondary text-[13px]">{M.lead}</p>
      </div>

      {settings.isError ? (
        <section aria-label={M.area} className={`${CARD} px-6`}>
          <AreaError area={M.area} onRetry={() => void settings.refetch()} />
        </section>
      ) : settings.data === undefined ? (
        <section aria-label={M.area} className={`${CARD} px-6 py-16`}>
          <p role="status" className="text-secondary text-center text-[13px]">
            {M.loading}
          </p>
        </section>
      ) : (
        <NoticeSnackbarWorkspace settings={settings.data} />
      )}
    </div>
  )
}

/** 저장 아래 한 줄 — 저장 성공·실패·서버 거절(400). */
type SaveStatus = 'saved' | 'failed' | 'rejected'

type PreviewState = 'on' | 'on-dirty' | 'off' | 'invalid'

const PREVIEW_STATUS: Record<PreviewState, string> = {
  on: M.previewOn,
  'on-dirty': M.previewOnDirty,
  off: M.previewOff,
  invalid: M.previewInvalid,
}

function NoticeSnackbarWorkspace({
  settings,
}: {
  settings: NoticeSnackbarSettings
}) {
  const ids = useId()
  const queryClient = useQueryClient()
  const queryKey = noticeSnackbarQueryOptions().queryKey

  /** 손대기 전까지는 서버 값을 따른다(`null`). 저장에 성공하면 놓아 응답 값으로 맞춘다. */
  const [draft, setDraft] = useState<NoticeSnackbarContent | null>(null)
  const [submitted, setSubmitted] = useState(false)
  const [saveStatus, setSaveStatus] = useState<SaveStatus | null>(null)

  const toggle = useMutation({
    mutationFn: saveNoticeSnackbarEnabled,
    onSuccess: (saved) => queryClient.setQueryData(queryKey, saved),
    // 실패하면 캐시가 그대로라 스위치가 이전 값으로 돌아온다. 응답만 끊긴 경우를 위해 다시 읽는다.
    onError: () => void queryClient.invalidateQueries({ queryKey }),
  })

  const save = useMutation({
    mutationFn: saveNoticeSnackbarContent,
    onMutate: () => setSaveStatus(null),
    onSuccess: (saved) => {
      queryClient.setQueryData(queryKey, saved)
      setDraft(null)
      setSubmitted(false)
      setSaveStatus('saved')
      // 저장한 뒤에는 「비어 있어 켤 수 없음」 안내가 더는 맞지 않는다.
      toggle.reset()
    },
    onError: (error) =>
      setSaveStatus(
        isNoticeSnackbarInvalidError(error) ? 'rejected' : 'failed',
      ),
  })

  const content = draft ?? { message: settings.message, url: settings.url }
  const errors = submitted ? validateNoticeContent(content) : {}
  const messageLength = noticeMessageLength(content.message)
  const isTooLong = messageLength > NOTICE_MESSAGE_MAX
  const messageError =
    errors.message ?? (isTooLong ? ('too-long' as const) : undefined)
  const urlError = errors.url
  const hasErrors = errors.message !== undefined || errors.url !== undefined

  const isDirty =
    draft !== null &&
    (draft.message !== settings.message || draft.url !== settings.url)
  const enabled = toggle.isPending ? toggle.variables : settings.enabled
  const hasSavedContent = settings.message !== '' && settings.url !== ''

  const previewState: PreviewState = hasErrors
    ? 'invalid'
    : !enabled
      ? 'off'
      : isDirty
        ? 'on-dirty'
        : 'on'
  const isDimmed = previewState === 'invalid' || previewState === 'off'
  // 입력 오류일 때는 마지막으로 저장된 문구를 흐리게 보인다(시안 입력 오류) — 빈 칸을 그릴 수는 없다.
  const previewMessage =
    previewState === 'invalid' ? settings.message : content.message

  function update(patch: Partial<NoticeSnackbarContent>) {
    setDraft({ ...content, ...patch })
    setSaveStatus(null)
  }

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    setSubmitted(true)
    const found = validateNoticeContent(content)
    if (found.message !== undefined || found.url !== undefined) {
      setSaveStatus(null)
      return
    }
    save.mutate({ message: content.message.trim(), url: content.url.trim() })
  }

  const switchDescription = !hasSavedContent
    ? M.switchNeedsContent
    : enabled
      ? M.switchOn
      : M.switchOff

  const messageDescribedBy = [
    messageError ? `${ids}-message-error` : `${ids}-message-hint`,
    `${ids}-message-count`,
  ].join(' ')
  const urlDescribedBy = urlError ? `${ids}-url-error` : `${ids}-url-hint`

  return (
    <div className="flex items-start gap-6">
      <div className="flex w-[500px] shrink-0 flex-col gap-4">
        <section
          aria-label={M.switchLabel}
          className={`${CARD} gap-3 px-6 py-6`}
        >
          <Switch
            label={M.switchLabel}
            description={switchDescription}
            labelPosition="start"
            labelSpacing="spread"
            value={enabled}
            isDisabled={toggle.isPending}
            onChange={(next) => toggle.mutate(next)}
          />
          {toggle.isError && (
            <p role="alert" className="text-error text-[12px]">
              {isNoticeSnackbarEmptyError(toggle.error)
                ? M.switchEmpty
                : M.switchFailed}
            </p>
          )}
        </section>

        <form
          aria-label="공지 문구 입력"
          noValidate
          onSubmit={handleSubmit}
          className={`${CARD} gap-[18px] px-6 py-6`}
        >
          <div className="flex flex-col gap-1.5">
            <FieldLabel htmlFor={`${ids}-message`}>{M.messageLabel}</FieldLabel>
            <textarea
              id={`${ids}-message`}
              rows={3}
              value={content.message}
              placeholder={M.messagePlaceholder}
              aria-required
              aria-invalid={messageError !== undefined}
              aria-describedby={messageDescribedBy}
              onChange={(event) => update({ message: event.target.value })}
              className={`${fieldClass(messageError !== undefined)} min-h-[84px] w-full resize-y leading-5`}
            />
            <div className="flex items-start justify-between gap-3 text-[12px]">
              {messageError ? (
                <span
                  id={`${ids}-message-error`}
                  role="alert"
                  className="text-error"
                >
                  {MESSAGE_ERRORS[messageError]}
                </span>
              ) : (
                <span id={`${ids}-message-hint`} className="text-secondary">
                  {M.messageHint}
                </span>
              )}
              <span
                id={`${ids}-message-count`}
                className={`shrink-0 tabular-nums ${isTooLong ? 'text-error' : 'text-secondary'}`}
              >
                {messageLength} / {NOTICE_MESSAGE_MAX}자
              </span>
            </div>
          </div>

          <div className="flex flex-col gap-1.5">
            <FieldLabel htmlFor={`${ids}-url`}>{M.urlLabel}</FieldLabel>
            <input
              id={`${ids}-url`}
              type="url"
              autoComplete="off"
              value={content.url}
              placeholder={M.urlPlaceholder}
              aria-required
              aria-invalid={urlError !== undefined}
              aria-describedby={urlDescribedBy}
              onChange={(event) => update({ url: event.target.value })}
              className={`${fieldClass(urlError !== undefined)} w-full`}
            />
            {urlError ? (
              <span
                id={`${ids}-url-error`}
                role="alert"
                className="text-error text-[12px]"
              >
                {URL_ERRORS[urlError]}
              </span>
            ) : (
              <span
                id={`${ids}-url-hint`}
                className="text-secondary text-[12px]"
              >
                {M.urlHint}
              </span>
            )}
          </div>

          <div className="text-secondary flex flex-col gap-1 text-[12px]">
            <p>{M.ctaNote}</p>
            <p>{M.reshowNote}</p>
          </div>

          <div className="border-border flex flex-col gap-2 border-t pt-4">
            <div className="flex items-center justify-between gap-3">
              <span className="text-secondary text-[12px]">
                {hasSavedContent
                  ? M.lastSaved(formatTimestamp(settings.updatedAt))
                  : M.neverSaved}
              </span>
              <button
                type="submit"
                disabled={save.isPending}
                className={BUTTON.dark}
              >
                {save.isPending ? M.saving : M.save}
              </button>
            </div>
            {saveStatus === 'saved' && (
              <p role="status" className="text-state-done-text text-[12px]">
                {M.saved}
              </p>
            )}
            {saveStatus === 'failed' && (
              <p role="alert" className="text-error text-[12px]">
                {M.saveFailed}
              </p>
            )}
            {saveStatus === 'rejected' && (
              <p role="alert" className="text-error text-[12px]">
                {M.saveRejected}
              </p>
            )}
          </div>
        </form>
      </div>

      <section
        aria-label={M.previewTitle}
        className={`${CARD} min-w-0 flex-1 gap-3.5 px-5 py-5`}
      >
        <div className="flex items-center justify-between gap-3">
          <span className="text-primary text-[15px] font-bold">
            {M.previewTitle}
          </span>
          <span
            data-testid="notice-preview-status"
            className={`text-right text-[12px] ${
              previewState === 'off'
                ? 'text-primary font-bold'
                : 'text-secondary'
            }`}
          >
            {PREVIEW_STATUS[previewState]}
          </span>
        </div>
        <div
          data-dimmed={isDimmed || undefined}
          className={`flex flex-col gap-3 ${isDimmed ? 'opacity-40' : ''}`}
        >
          <PreviewSlot caption={M.previewPc}>
            <NoticeCardPreview device="pc" message={previewMessage} />
          </PreviewSlot>
          <PreviewSlot caption={M.previewPhone}>
            <NoticeCardPreview device="phone" message={previewMessage} />
          </PreviewSlot>
          <PreviewSlot caption={M.previewBand}>
            <NoticeBandPreview message={previewMessage} />
          </PreviewSlot>
        </div>
        <p className="text-secondary text-[12px]">{M.previewFoot}</p>
      </section>
    </div>
  )
}

/** 필수 칸 이름 — 별표는 장식이라 읽지 않는다(칸은 `aria-required`로 필수를 알린다). */
function FieldLabel({
  htmlFor,
  children,
}: {
  htmlFor: string
  children: ReactNode
}) {
  return (
    <label htmlFor={htmlFor} className="text-primary text-[13px] font-bold">
      {children}
      <span aria-hidden className="text-brand-coral">
        {' '}
        *
      </span>
    </label>
  )
}
