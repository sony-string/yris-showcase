import { useEffect, useRef, useState } from 'react'
import {
  Link,
  createFileRoute,
  useBlocker,
  useNavigate,
} from '@tanstack/react-router'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import {
  COWATCH_BOT_ACCOUNT_LIST_KEY,
  cowatchBotAccountListQueryOptions,
} from '@/api/cowatch-bot-accounts'
import { COWATCH_BOT_LIST_KEY, createCowatchBot } from '@/api/cowatch-bots'
import { cowatchTitleQueryOptions } from '@/api/cowatch-titles'
import { useConfirm } from '@/components/confirm/use-confirm'
import type {
  CowatchBotAccountItem,
  CowatchBotAccountList,
} from '@/schemas/cowatch-bot-accounts'
import { accountLabel, isPickable } from './-cowatch-bot-accounts/display'
import { AccountPicker } from './-cowatch-bots/AccountPicker'
import { AdvancedCard, BotSettingsForm } from './-cowatch-bots/BotSettingsForm'
import { BotStepper } from './-cowatch-bots/BotStepper'
import { RoundSummaryCard } from './-cowatch-bots/RoundSummaryCard'
import { BOT_MESSAGES } from './-cowatch-bots/messages'
import type { BotNotice } from './-cowatch-bots/messages'
import { classifyAddRunFailure } from './-cowatch-bots/run-errors'
import {
  EMPTY_DRAFT,
  parseEndTrim,
  parseWaitLead,
  settingsFromDraft,
  validateDraft,
} from './-cowatch-bots/settings-draft'
import type { DraftErrors, SettingsDraft } from './-cowatch-bots/settings-draft'
import {
  BUTTON,
  Banner,
  PageHeading,
  Pill,
  StepCard,
} from './-cowatch-titles/ui'

/**
 * 봇 추가(SPEC-FDH-307-admin-fe §2 봇 추가 ②, SPEC-FDH-336-admin-fe §2 봇 추가 ①·②, 시안 307.2A~3A).
 *
 * ① 「봇 계정」에서 만든 시스템 계정을 고른다 — 「다음」은 요청을 보내지 않는다. ② 「실행」이 고른 계정
 * `uid`와 방 설정을 한 번에 보내 봇을 만들고 바로 실행한다(「저장만」 없음, LD-27). 토큰은 어드민 서버가
 * core에서 받아 봇 서버에 넘긴다 — 화면은 토큰을 다루지 않는다.
 *
 * 계정 목록 조회는 ①·② 내내 이 화면이 들고 있다 — 봇 추가가 끝나면 결과와 관계없이 그 조회를 무효로 해
 * 다시 받는다(§2 계정 목록 받기).
 */
export const Route = createFileRoute('/cowatch/bots/new')({
  component: BotAddPage,
})

/** 고른 계정이 지금 목록에서도 고를 수 있는지 — 없어졌거나 다른 봇이 쓰게 됐으면 false. */
function stillPickable(
  data: CowatchBotAccountList,
  account: CowatchBotAccountItem,
): boolean {
  const current = data.items.find((item) => item.uid === account.uid)
  return current !== undefined && isPickable(current, data.botServer.reachable)
}

function BotAddPage() {
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  const confirm = useConfirm()

  const [step, setStep] = useState<1 | 2>(1)
  const [hasReachedSettings, setHasReachedSettings] = useState(false)

  // ① 계정 고르기 — 고른 계정은 고를 때 받은 값으로 둔다(②의 봇 계정 줄이 이 이름을 그린다).
  const accounts = useQuery(cowatchBotAccountListQueryOptions())
  const [selected, setSelected] = useState<CowatchBotAccountItem | null>(null)
  const [showReturnBanner, setShowReturnBanner] = useState(false)
  /** 422·404 계정 거절을 받은 계정 — ② 알약을 「지워진 계정」으로. 고른 계정이 바뀌면 되돌아간다. */
  const [deletedUid, setDeletedUid] = useState<string | null>(null)

  // ①을 보고 있을 때 다시 받은 목록에서 고른 계정이 없거나 고를 수 없게 됐으면 고른 값을 비운다.
  // ②에서 받은 목록은 ①로 돌아올 때 본다 — ②의 봇 계정 줄은 고를 때의 이름을 그대로 그린다.
  const [checkedAccounts, setCheckedAccounts] = useState(accounts.data)
  if (step === 1 && accounts.data !== checkedAccounts) {
    setCheckedAccounts(accounts.data)
    if (
      selected !== null &&
      accounts.data !== undefined &&
      !stillPickable(accounts.data, selected)
    ) {
      setSelected(null)
    }
  }

  // ② 방 설정
  const [draft, setDraft] = useState<SettingsDraft>(EMPTY_DRAFT)
  const [isDraftTouched, setIsDraftTouched] = useState(false)
  const [serverErrors, setServerErrors] = useState<DraftErrors>({})
  const [formBanner, setFormBanner] = useState<string | null>(null)
  const [bottom, setBottom] = useState<BotNotice | null>(null)
  const [isRunning, setIsRunning] = useState(false)

  // 성공 뒤 상세로 가는 이동은 나가기 확인을 건너뛴다.
  const leavingRef = useRef(false)
  const touchedRef = useRef(false)
  useEffect(() => {
    touchedRef.current = isDraftTouched
  }, [isDraftTouched])

  useBlocker({
    shouldBlockFn: async () => {
      if (!touchedRef.current || leavingRef.current) return false
      const leave = await confirm({
        title: BOT_MESSAGES.leaveAddTitle,
        description: BOT_MESSAGES.leaveAddBody,
        cancelLabel: BOT_MESSAGES.cancel,
        confirmLabel: BOT_MESSAGES.leaveAddLabel,
      })
      return !leave
    },
    enableBeforeUnload: isDraftTouched,
  })

  const title = useQuery({
    ...cowatchTitleQueryOptions(draft.cowatchTitleId ?? 0),
    enabled: draft.cowatchTitleId !== null,
  })
  const titleData =
    draft.cowatchTitleId !== null &&
    title.data?.cowatchTitleId === draft.cowatchTitleId
      ? title.data
      : undefined

  const selectedLabel = selected === null ? null : accountLabel(selected)

  /* ─────────────── ① ─────────────── */

  function invalidateAccounts() {
    void queryClient.invalidateQueries({
      queryKey: COWATCH_BOT_ACCOUNT_LIST_KEY,
    })
  }

  function handleNext() {
    if (selected === null) return
    setShowReturnBanner(false)
    setHasReachedSettings(true)
    setStep(2)
  }

  async function handleCancel() {
    await navigate({ to: '/cowatch/bots' })
  }

  /* ─────────────── ② ─────────────── */

  const localErrors = validateDraft(draft, titleData)
  const settings = settingsFromDraft(draft)
  const canRun =
    selected !== null &&
    titleData !== undefined &&
    settings !== null &&
    Object.keys(localErrors).length === 0 &&
    !isRunning

  async function handleRun() {
    if (!canRun || selected === null || settings === null) return
    setIsRunning(true)
    setBottom(null)
    setFormBanner(null)
    try {
      const detail = await createCowatchBot(selected.uid, settings)
      void queryClient.invalidateQueries({ queryKey: COWATCH_BOT_LIST_KEY })
      leavingRef.current = true
      await navigate({
        to: '/cowatch/bots/$botId',
        params: { botId: detail.botId },
        replace: true,
      })
    } catch (error) {
      const failure = classifyAddRunFailure(error, draft.provider)
      switch (failure.kind) {
        case 'field':
          setServerErrors({ [failure.field]: failure.text })
          break
        case 'form-banner':
          setFormBanner(failure.text)
          break
        case 'account-step':
          // 고르는 사이 다른 어드민이 같은 계정으로 봇을 만들었다 — ①로 돌아가 다시 고른다. 방 설정은 둔다.
          setSelected(null)
          setShowReturnBanner(true)
          setStep(1)
          break
        case 'bottom':
          if (failure.accountDeleted) setDeletedUid(selected.uid)
          if (failure.refetchBots) {
            void queryClient.invalidateQueries({
              queryKey: COWATCH_BOT_LIST_KEY,
            })
          }
          setBottom(failure.notice)
          break
      }
    } finally {
      setIsRunning(false)
      invalidateAccounts()
    }
  }

  function handleBack() {
    setBottom(null)
    setFormBanner(null)
    setStep(1)
  }

  const isDeletedAccount = selected !== null && selected.uid === deletedUid

  return (
    <section className="flex flex-col gap-5">
      <nav aria-label="경로" className="text-secondary text-[11px]">
        <Link to="/cowatch/bots" className="hover:underline">
          {BOT_MESSAGES.listTitle}
        </Link>
        <span aria-hidden> › </span>
        <span className="text-primary font-bold">{BOT_MESSAGES.addTitle}</span>
      </nav>
      <PageHeading
        title={BOT_MESSAGES.addTitle}
        description={BOT_MESSAGES.addDescription}
      />
      <BotStepper current={step} accountDoneLabel={selectedLabel} />

      {step === 1 && (
        <AccountPicker
          list={accounts}
          selectedUid={selected?.uid ?? null}
          onSelect={(account) => setSelected(account)}
          onNext={handleNext}
          onCancel={() => void handleCancel()}
          showReturnBanner={showReturnBanner}
        />
      )}

      {hasReachedSettings && (
        // ①로 돌아가도 방 설정 폼은 그대로 둔다(입력·손댐 표시 유지).
        <div hidden={step !== 2} className="flex flex-col gap-5">
          {formBanner !== null && (
            <Banner tone="error" title={formBanner} role="alert" />
          )}
          <fieldset
            disabled={isRunning}
            className="grid grid-cols-[minmax(0,1fr)_340px] items-start gap-5"
          >
            <StepCard title={BOT_MESSAGES.settingsCardTitle}>
              <BotSettingsForm
                mode="add"
                draft={draft}
                onChange={(next) => {
                  setDraft(next)
                  setIsDraftTouched(true)
                  setServerErrors({})
                  setFormBanner(null)
                }}
                title={titleData}
                titleError={title.isError}
                onRetryTitle={() => void title.refetch()}
                serverErrors={serverErrors}
                fillRangeOnTitle
                accountRow={
                  <div className="flex flex-col gap-1">
                    <p className="text-primary text-[11px] font-bold">
                      {BOT_MESSAGES.accountLabel}
                    </p>
                    <div className="flex items-center gap-2">
                      <span className="text-primary text-[12px] font-bold">
                        {selectedLabel}
                      </span>
                      {isDeletedAccount ? (
                        <Pill tone="red">
                          {BOT_MESSAGES.deletedAccountPill}
                        </Pill>
                      ) : (
                        <Pill tone="green">
                          {BOT_MESSAGES.systemAccountPill}
                        </Pill>
                      )}
                      <span className="text-secondary/70 text-[10px]">
                        {BOT_MESSAGES.accountFixed}
                      </span>
                    </div>
                  </div>
                }
              />
            </StepCard>
            <div className="flex flex-col gap-4">
              <RoundSummaryCard
                title={titleData}
                provider={draft.provider}
                startId={draft.startId}
                endId={draft.endId}
                endTrimSec={parseEndTrim(draft.endTrimSec) ?? 0}
                waitNotice={{
                  leadSec: parseWaitLead(draft.waitLeadSec),
                  nextEpisodeText: draft.nextNoticeText,
                  finalEpisodeText: draft.finalNoticeText,
                }}
              />
              <AdvancedCard
                draft={draft}
                onChange={(next) => {
                  setDraft(next)
                  setIsDraftTouched(true)
                  setServerErrors({})
                  setFormBanner(null)
                }}
                serverError={serverErrors.endTrimSec}
              />
            </div>
          </fieldset>

          {bottom !== null && (
            <Banner tone="error" title={bottom.title} role="alert">
              {bottom.body}
            </Banner>
          )}

          <div className="flex items-center justify-between gap-2">
            <button
              type="button"
              className={BUTTON.outline}
              disabled={isRunning}
              onClick={handleBack}
            >
              {BOT_MESSAGES.back}
            </button>
            <button
              type="button"
              className={BUTTON.dark}
              disabled={!canRun}
              onClick={() => void handleRun()}
            >
              {BOT_MESSAGES.run}
            </button>
          </div>
        </div>
      )}
    </section>
  )
}
