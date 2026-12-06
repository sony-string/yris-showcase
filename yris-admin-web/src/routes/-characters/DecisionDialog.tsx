import { useCallback, useState } from 'react'
import type { ReactNode } from 'react'
import { Button, Dialog, DialogHeader, TextArea } from '@astryxdesign/core'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { charactersQueryKey } from '@/api/characters'
import { pendingCommandsQueryOptions } from '@/api/pending-commands'
import {
  DIALOG_SCROLL_BODY_CLASS,
  DIALOG_SCROLL_FRAME_CLASS,
} from '@/components/dialog-scroll-body'
import { OUTLINE_BUTTON } from '../-glossary/controls'
import { CHARACTER_MESSAGES, describeWriteFailure } from './messages'
import type { WriteFailure } from './messages'

/**
 * 쓰기 뒤 다시 읽을 자리 — 이 탭, 개요 카드와 함께 쓰는 대기 명령, 활동 기록 명령 목록. 작품 번호의 타입은
 * 각 선례 키를 그대로 따른다(활동 기록만 문자열 — 섞으면 앞자리 무효화가 빗나간다).
 *
 * 낙관적 갱신은 두지 않는다 — 결정은 다음 반영 실행에 들어가므로, 앞질러 그리면 어드민이 「반영됐다」로 읽는다.
 */
export function useCharacterRefresh(animeId: number) {
  const queryClient = useQueryClient()
  return useCallback(() => {
    for (const queryKey of [
      charactersQueryKey(animeId),
      pendingCommandsQueryOptions(animeId).queryKey,
      ['anime', String(animeId), 'activities', 'commands'],
    ]) {
      void queryClient.invalidateQueries({ queryKey })
    }
  }, [animeId, queryClient])
}

interface DecisionDialogProps {
  animeId: number
  title: string
  confirmLabel: string
  closeLabel?: string
  width?: number
  /** 확정 — 공백을 뺀 사유를 받아 보낸다. 고를 것이 덜 골라졌으면 null이고 확정이 꺼진다. */
  send: ((reason: string) => Promise<unknown>) | null
  /** 거둘 결정의 유형 — 늦은 취소 문구가 그 반대 결정을 가리킨다. 취소 확인만 준다. */
  canceledType?: string
  onClose: () => void
  children: ReactNode
}

/**
 * 결정 · 반대 결정 · 취소 대화 상자의 틀 — 사유 칸, 확정, 실패 문구를 한 벌로 둔다(SPEC §2 확정 · 오류).
 *
 * 앞뒤 공백을 뺀 사유가 비면 확정을 끄고, 보낼 때도 공백을 뺀 값을 싣는다. 성공하면 닫고 목록을 다시 읽는다.
 * 실패하면 연 채로 슬러그별 문구를 보인다 — 대기 중 · 없는 결정은 목록도 다시 읽어 그 줄을 보이게 한다.
 */
export function DecisionDialog({
  animeId,
  title,
  confirmLabel,
  closeLabel = CHARACTER_MESSAGES.close,
  width = 560,
  send,
  canceledType,
  onClose,
  children,
}: DecisionDialogProps) {
  const refresh = useCharacterRefresh(animeId)
  const [reason, setReason] = useState('')
  const mutation = useMutation({
    mutationFn: ({
      run,
      trimmed,
    }: {
      run: (reason: string) => Promise<unknown>
      trimmed: string
    }) => run(trimmed),
  })
  const trimmed = reason.trim()
  const failure = mutation.isError
    ? describeWriteFailure(mutation.error, canceledType)
    : null

  function handleConfirm() {
    if (send === null || trimmed === '') return
    mutation.mutate(
      { run: send, trimmed },
      {
        onSuccess: () => {
          refresh()
          onClose()
        },
        onError: (error) => {
          if (describeWriteFailure(error).reload) refresh()
        },
      },
    )
  }

  return (
    <Dialog
      isOpen
      width={width}
      // 백드롭 클릭으로 닫히지 않게 form을 쓴다 — ESC는 살려 둔다. 보내는 동안은 닫지 않는다.
      purpose="form"
      onOpenChange={(isOpen) => {
        if (!isOpen && !mutation.isPending) onClose()
      }}
    >
      <DialogHeader title={title} />
      <div className={DIALOG_SCROLL_FRAME_CLASS}>
        <div className={DIALOG_SCROLL_BODY_CLASS}>
          {children}
          <TextArea
            label={CHARACTER_MESSAGES.reasonLabel}
            value={reason}
            rows={3}
            isDisabled={mutation.isPending}
            onChange={setReason}
          />
          {trimmed === '' && (
            <p className="text-secondary -mt-2 text-[12px]">
              {CHARACTER_MESSAGES.reasonHint}
            </p>
          )}
          {failure && (
            <FailureNotice
              failure={failure}
              isBusy={mutation.isPending}
              onRetry={handleConfirm}
            />
          )}
        </div>
        <div className="flex justify-end gap-2">
          <Button
            variant="secondary"
            label={closeLabel}
            isDisabled={mutation.isPending}
            onClick={onClose}
          />
          <Button
            variant="primary"
            label={confirmLabel}
            isDisabled={send === null || trimmed === ''}
            isLoading={mutation.isPending}
            onClick={handleConfirm}
          />
        </div>
      </div>
    </Dialog>
  )
}

/** 실패 문구 — 다시 보내는 것이 곧 복구인 갈래에서만 「다시 시도」를 낸다. */
function FailureNotice({
  failure,
  isBusy,
  onRetry,
}: {
  failure: WriteFailure
  isBusy: boolean
  onRetry: () => void
}) {
  return (
    <div
      role="alert"
      className="bg-error-muted flex flex-wrap items-center justify-between gap-3 rounded-[8px] px-3 py-2.5"
    >
      <p className="text-error text-[13px] font-bold">{failure.message}</p>
      {failure.retryable && (
        <button
          type="button"
          className={OUTLINE_BUTTON}
          disabled={isBusy}
          onClick={onRetry}
        >
          {CHARACTER_MESSAGES.retry}
        </button>
      )}
    </div>
  )
}

interface ChoiceOptionProps {
  name: string
  label: string
  description?: string | null
  isChecked: boolean
  /** 고를 수 없는 선택지 — 이유는 `description`에 적는다(이미 나뉜 구성원 등). */
  isDisabled?: boolean
  onSelect: () => void
  /** 이 선택지에 딸린 입력(「N화부터」의 회차 칸) — 라벨 밖에 두어 라디오 이름에 섞이지 않게 한다. */
  children?: ReactNode
}

/**
 * 고르기 한 줄 — 네이티브 라디오다. Astryx `RadioList`는 항목만 담는 묶음이라, 선택지 사이에 검색 칸
 * (출연 목록 전체 찾기)이나 선택지에 딸린 회차 칸을 둘 수 없다.
 */
export function ChoiceOption({
  name,
  label,
  description = null,
  isChecked,
  isDisabled = false,
  onSelect,
  children,
}: ChoiceOptionProps) {
  return (
    <div
      className={`flex flex-col gap-2 rounded-[10px] border px-3 py-2.5 ${isChecked ? 'border-accent-bg bg-muted' : 'border-border'} ${isDisabled ? 'opacity-60' : ''}`}
    >
      <label
        className={`flex items-start gap-2.5 ${isDisabled ? 'cursor-not-allowed' : 'cursor-pointer'}`}
      >
        <input
          type="radio"
          name={name}
          checked={isChecked}
          disabled={isDisabled}
          className="accent-accent-bg mt-[3px] shrink-0"
          onChange={onSelect}
        />
        <span className="flex min-w-0 flex-col gap-0.5">
          <span className="text-primary text-[13px] font-bold">{label}</span>
          {description !== null && (
            <span className="text-secondary text-[12px]">{description}</span>
          )}
        </span>
      </label>
      {children}
    </div>
  )
}

/** 결정 뒤 설명 상자 — 「묶은 뒤(다음 반영 실행)」처럼 반영 실행 뒤에 바뀌는 것을 적는다. */
export function AfterNote({
  title,
  lines,
}: {
  title?: string
  lines: string[]
}) {
  return (
    <div className="bg-muted flex flex-col gap-1 rounded-[10px] px-3.5 py-3 text-[12.5px]">
      {title && <p className="text-primary text-[13px] font-bold">{title}</p>}
      {lines.map((line) => (
        <p key={line} className="text-primary">
          {line}
        </p>
      ))}
    </div>
  )
}
