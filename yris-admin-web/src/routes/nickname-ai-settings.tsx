import { useState } from 'react'
import type { ReactNode } from 'react'
import { createFileRoute } from '@tanstack/react-router'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Banner } from '@astryxdesign/core'
import {
  nicknameAiAttemptLimitQueryOptions,
  saveNicknameAiAttemptLimit,
} from '@/api/nickname-ai-attempt-limit'
import {
  nicknameAiThresholdsQueryOptions,
  saveNicknameAiThresholds,
} from '@/api/nickname-ai-thresholds'
import { AreaError } from '@/components/AreaError'
import type {
  NicknameAiAttemptLimitField,
  NicknameAiAttemptLimitUpdate,
} from '@/schemas/nickname-ai-attempt-limit'
import type {
  NicknameAiQuestion,
  NicknameAiThresholdsUpdate,
} from '@/schemas/nickname-ai-thresholds'
import { CARD } from './-members/ui'
import { AttemptLimitForm } from './-nickname-ai-settings/AttemptLimitForm'
import { SaveConfirmDialog } from './-nickname-ai-settings/SaveConfirmDialog'
import { ThresholdForm } from './-nickname-ai-settings/ThresholdForm'
import {
  attemptLimitDraftsFrom,
  evaluateAttemptLimitForm,
} from './-nickname-ai-settings/attempt-limit-form'
import type {
  AttemptLimitChange,
  AttemptLimitDrafts,
} from './-nickname-ai-settings/attempt-limit-form'
import { draftsFrom, evaluateThresholdForm } from './-nickname-ai-settings/form'
import type {
  ThresholdChange,
  ThresholdDrafts,
} from './-nickname-ai-settings/form'
import {
  ATTEMPT_LIMIT_MESSAGES,
  NICKNAME_AI_SETTINGS_MESSAGES,
  THRESHOLD_MESSAGES,
  attemptLimitChangeText,
  changeText,
  classifySaveError,
} from './-nickname-ai-settings/messages'
import type { SettingsCard } from './-nickname-ai-settings/messages'

/**
 * 닉네임 판정 설정 — 위 카드는 AI 판정의 질문별 기준값 셋, 아래 카드는 거절 시도 한도(횟수·시간 창).
 *
 * 두 카드는 따로 받고 따로 저장한다(키·입력값·저장 요청이 갈린다) — 한 카드의 조회 실패나 저장이 다른
 * 카드를 건드리지 않는다. 화면이 하나씩만 드는 것은 머리 안내 배너와 열린 확인 창이다.
 *
 * 로더를 두지 않는다 — 조회 실패도 카드 안에서 다시 시도한다(`AreaError`).
 */
export const Route = createFileRoute('/nickname-ai-settings')({
  component: NicknameAiSettingsPage,
})

/** 머리 안내 한 줄 — 저장 성공이거나 저장 실패. */
type NoticeBody = {
  status: 'success' | 'error'
  title: string
  description: string | null
}

/** `id`가 바뀌면 같은 문면도 새로 그려 다시 읽어 준다(배너 `key`). */
type Notice = NoticeBody & { id: number }

/** 카드가 화면에서 받는 것 — 배너와 확인 창은 화면 하나에 하나다. */
interface CardShellProps {
  /** 이 카드 확인 창이 열려 있는지. */
  isConfirming: boolean
  onConfirmingChange: (isOpen: boolean) => void
  /** 저장을 시작하면 지난 안내를 걷는다. */
  onClearNotice: () => void
  onNotice: (notice: NoticeBody) => void
}

function NicknameAiSettingsPage() {
  const [notice, setNotice] = useState<Notice | null>(null)
  /** 열린 확인 창 — 한 번에 하나만. */
  const [openDialog, setOpenDialog] = useState<SettingsCard | null>(null)

  /**
   * 안내를 바꿔 단다. 떠 있는 안내가 있으면 번호를 하나 올려, 같은 문면이어도 배너를 새로 그린다 — 화면
   * 읽기 프로그램이 다시 읽어 준다. 걷힌 뒤 새로 달 때는 어차피 새로 그려진다.
   */
  function showNotice(next: NoticeBody) {
    setNotice((current) => ({ ...next, id: (current?.id ?? 0) + 1 }))
  }

  function shellFor(card: SettingsCard): CardShellProps {
    return {
      isConfirming: openDialog === card,
      onConfirmingChange: (isOpen) => {
        if (isOpen) setOpenDialog(card)
        else setOpenDialog((current) => (current === card ? null : current))
      },
      onClearNotice: () => setNotice(null),
      onNotice: showNotice,
    }
  }

  return (
    <section className="flex flex-col gap-5">
      <header className="flex flex-col gap-[7px]">
        {/* 제목은 사이드바 메뉴 라벨과 같은 문면을 유지한다 — 셸이 그 대응으로 서 있다(FDH-131). */}
        <h1 className="text-primary text-[26px] leading-[34px] font-bold">
          {NICKNAME_AI_SETTINGS_MESSAGES.title}
        </h1>
        <p className="text-secondary text-[13px]">
          {NICKNAME_AI_SETTINGS_MESSAGES.intro}
        </p>
      </header>

      {notice !== null && (
        <Banner
          key={notice.id}
          status={notice.status}
          title={notice.title}
          description={notice.description ?? undefined}
        />
      )}

      <ThresholdsCard {...shellFor('thresholds')} />
      <AttemptLimitCard {...shellFor('attempt-limit')} />
    </section>
  )
}

/** 카드 자리 — 조회 실패면 영역 오류, 받기 전이면 「불러오는 중」. */
function CardFrame({
  area,
  loadFailed,
  isError,
  isLoading,
  onRetry,
  children,
}: {
  area: string
  loadFailed: string
  isError: boolean
  isLoading: boolean
  onRetry: () => void
  children: ReactNode
}) {
  return (
    <div className={`${CARD} overflow-hidden`}>
      {isError ? (
        <AreaError area={area} message={loadFailed} onRetry={onRetry} />
      ) : isLoading ? (
        <p className="text-secondary py-16 text-center text-[13px]">
          {NICKNAME_AI_SETTINGS_MESSAGES.loading}
        </p>
      ) : (
        children
      )}
    </div>
  )
}

/** 보내는 본문과, 성공 안내가 적을 「전 → 후」. */
interface ThresholdSaveRequest {
  body: NicknameAiThresholdsUpdate
  changes: ThresholdChange[]
}

function ThresholdsCard({
  isConfirming,
  onConfirmingChange,
  onClearNotice,
  onNotice,
}: CardShellProps) {
  const queryClient = useQueryClient()
  const options = nicknameAiThresholdsQueryOptions()
  const settings = useQuery(options)

  /**
   * 고친 칸. `null`이면 아직 손대지 않아 서버 값을 그대로 따른다 — 다시 받아 값이 바뀌면 칸도 따라간다.
   * 한 번 고치면 저장에 성공할 때까지 든다: 저장이 실패해도 고친 값을 잃지 않는다.
   */
  const [edited, setEdited] = useState<ThresholdDrafts | null>(null)

  const save = useMutation({
    mutationFn: (request: ThresholdSaveRequest) =>
      saveNicknameAiThresholds(request.body),
    onMutate: onClearNotice,
    onSuccess: (saved, request) => {
      // 변경 응답이 곧 조회 모양이다 — 다시 받지 않고 이 카드 캐시에만 앉힌다.
      queryClient.setQueryData(options.queryKey, saved)
      setEdited(null)
      onConfirmingChange(false)
      onNotice({
        status: 'success',
        title: THRESHOLD_MESSAGES.savedTitle,
        description: request.changes.map(changeText).join(' · '),
      })
    },
    onError: async (error) => {
      onConfirmingChange(false)
      const failure = classifySaveError(error, 'thresholds')
      if (failure.reload) {
        await queryClient.invalidateQueries({ queryKey: options.queryKey })
      }
      onNotice({ status: 'error', title: failure.message, description: null })
    },
  })

  const data = settings.data
  const drafts = edited ?? (data === undefined ? null : draftsFrom(data))
  const state =
    data === undefined || drafts === null
      ? null
      : evaluateThresholdForm(data, drafts)

  function handleDraftChange(question: NicknameAiQuestion, value: string) {
    if (drafts === null) return
    setEdited({ ...drafts, [question]: value })
    // 칸이 바뀌면 확인 창의 「전 → 후」가 낡는다 — 이 카드 창을 닫는다.
    onConfirmingChange(false)
  }

  function handleConfirm() {
    if (state === null || state.body === null) return
    save.mutate({ body: state.body, changes: state.changes })
  }

  return (
    <>
      <CardFrame
        area={THRESHOLD_MESSAGES.area}
        loadFailed={THRESHOLD_MESSAGES.loadFailed}
        isError={settings.isError}
        isLoading={data === undefined || drafts === null || state === null}
        onRetry={() => void settings.refetch()}
      >
        {data !== undefined && drafts !== null && state !== null && (
          <ThresholdForm
            settings={data}
            drafts={drafts}
            state={state}
            isSaving={save.isPending}
            onDraftChange={handleDraftChange}
            onSave={() => onConfirmingChange(true)}
          />
        )}
      </CardFrame>

      {isConfirming && state !== null && state.body !== null && (
        <SaveConfirmDialog
          title={THRESHOLD_MESSAGES.confirmTitle}
          description={THRESHOLD_MESSAGES.confirmDescription}
          listLabel={THRESHOLD_MESSAGES.confirmListLabel}
          lines={state.changes.map(changeText)}
          isSubmitting={save.isPending}
          onConfirm={handleConfirm}
          onClose={() => onConfirmingChange(false)}
        />
      )}
    </>
  )
}

/** 보내는 본문과, 성공 안내가 적을 「전 → 후」. */
interface AttemptLimitSaveRequest {
  body: NicknameAiAttemptLimitUpdate
  change: AttemptLimitChange
}

function AttemptLimitCard({
  isConfirming,
  onConfirmingChange,
  onClearNotice,
  onNotice,
}: CardShellProps) {
  const queryClient = useQueryClient()
  const options = nicknameAiAttemptLimitQueryOptions()
  const limitQuery = useQuery(options)

  /** 고친 칸 — 기준값 카드와 같은 규칙이다(저장 성공 때만 비운다). */
  const [edited, setEdited] = useState<AttemptLimitDrafts | null>(null)

  const save = useMutation({
    mutationFn: (request: AttemptLimitSaveRequest) =>
      saveNicknameAiAttemptLimit(request.body),
    onMutate: onClearNotice,
    onSuccess: (saved, request) => {
      // 변경 응답이 곧 조회 모양이다 — 다시 받지 않고 이 카드 캐시에만 앉힌다.
      queryClient.setQueryData(options.queryKey, saved)
      setEdited(null)
      onConfirmingChange(false)
      onNotice({
        status: 'success',
        title: ATTEMPT_LIMIT_MESSAGES.savedTitle,
        description: attemptLimitChangeText(request.change),
      })
    },
    onError: async (error) => {
      onConfirmingChange(false)
      const failure = classifySaveError(error, 'attempt-limit')
      if (failure.reload) {
        await queryClient.invalidateQueries({ queryKey: options.queryKey })
      }
      onNotice({ status: 'error', title: failure.message, description: null })
    },
  })

  const data = limitQuery.data
  const drafts =
    edited ?? (data === undefined ? null : attemptLimitDraftsFrom(data))
  const state =
    data === undefined || drafts === null
      ? null
      : evaluateAttemptLimitForm(data, drafts)

  function handleDraftChange(
    field: NicknameAiAttemptLimitField,
    value: string,
  ) {
    if (drafts === null) return
    setEdited({ ...drafts, [field]: value })
    // 칸이 바뀌면 확인 창의 「전 → 후」가 낡는다 — 이 카드 창을 닫는다.
    onConfirmingChange(false)
  }

  function handleConfirm() {
    if (state === null || state.body === null || state.change === null) return
    save.mutate({ body: state.body, change: state.change })
  }

  return (
    <>
      <CardFrame
        area={ATTEMPT_LIMIT_MESSAGES.area}
        loadFailed={ATTEMPT_LIMIT_MESSAGES.loadFailed}
        isError={limitQuery.isError}
        isLoading={data === undefined || drafts === null || state === null}
        onRetry={() => void limitQuery.refetch()}
      >
        {data !== undefined && drafts !== null && state !== null && (
          <AttemptLimitForm
            limit={data}
            drafts={drafts}
            state={state}
            isSaving={save.isPending}
            onDraftChange={handleDraftChange}
            onSave={() => onConfirmingChange(true)}
          />
        )}
      </CardFrame>

      {isConfirming && state !== null && state.change !== null && (
        <SaveConfirmDialog
          title={ATTEMPT_LIMIT_MESSAGES.confirmTitle}
          description={ATTEMPT_LIMIT_MESSAGES.confirmDescription}
          listLabel={ATTEMPT_LIMIT_MESSAGES.confirmListLabel}
          lines={[attemptLimitChangeText(state.change)]}
          isSubmitting={save.isPending}
          onConfirm={handleConfirm}
          onClose={() => onConfirmingChange(false)}
        />
      )}
    </>
  )
}
