import { useId, useState } from 'react'
import {
  Link,
  createFileRoute,
  notFound,
  useNavigate,
} from '@tanstack/react-router'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import {
  COWATCH_BOT_LIST_KEY,
  cowatchBotKey,
  cowatchBotQueryOptions,
  saveCowatchBotSettings,
} from '@/api/cowatch-bots'
import { cowatchTitleQueryOptions } from '@/api/cowatch-titles'
import { AreaError } from '@/components/AreaError'
import { isBotServerUnreachable } from '@/schemas/cowatch-bots'
import type {
  CowatchBotApplyMode,
  CowatchBotDetail,
} from '@/schemas/cowatch-bots'
import { AdvancedCard, BotSettingsForm } from './-cowatch-bots/BotSettingsForm'
import {
  BotNotFound,
  BotServerUnreachable,
} from './-cowatch-bots/BotPageStates'
import { ChangesCard, listChanges } from './-cowatch-bots/RoundSummaryCard'
import { BOT_ID_PATTERN, isBotNotFound } from './-cowatch-bots/bot-id'
import {
  accountName,
  accountWithCode,
  episodeCode,
  statusPill,
} from './-cowatch-bots/display'
import {
  BOT_MESSAGES,
  applyNextRoundHelp,
  applyRestartNowHelp,
  classifyCommandFailure,
  roomTitleChangeText,
  settingsDescriptionText,
} from './-cowatch-bots/messages'
import {
  draftFromSettings,
  sameSettings,
  settingsFromDraft,
  validateDraft,
} from './-cowatch-bots/settings-draft'
import type { DraftErrors, SettingsDraft } from './-cowatch-bots/settings-draft'
import {
  BUTTON,
  Banner,
  Pill,
  StepActions,
  StepCard,
} from './-cowatch-titles/ui'

/**
 * 설정 바꾸기(SPEC-FDH-307-admin-fe §2 설정 바꾸기, 시안 307.5B, SD-5·LD-8·LD-15).
 *
 * 폼은 들어올 때 받은 `settings`로 한 번 채우고, 다시 받은 응답으로 덮지 않는다. 적용 시점 라디오는
 * 마지막으로 받은 `run.status`가 운영 중·여는 중일 때만 보이고(기본 「지금 방이 끝난 뒤」), 꺼진 봇은
 * `applyMode: null`로 보낸다. 봇 계정은 바꿀 수 없다.
 */
export const Route = createFileRoute('/cowatch/bots/$botId_/settings')({
  beforeLoad: ({ params }) => {
    if (!BOT_ID_PATTERN.test(params.botId)) throw notFound()
  },
  component: BotSettingsRoute,
})

function BotSettingsRoute() {
  const { botId } = Route.useParams()
  const detail = useQuery(cowatchBotQueryOptions(botId))
  const [saveNotFound, setSaveNotFound] = useState(false)

  if (saveNotFound || isBotNotFound(detail.error)) return <BotNotFound />
  const data = detail.data
  if (data === undefined) {
    return detail.isError ? (
      <AreaError
        area="봇 정보"
        message={BOT_MESSAGES.detailLoadFailed}
        onRetry={() => void detail.refetch()}
      />
    ) : (
      <p className="text-secondary py-16 text-center text-[13px]">
        {BOT_MESSAGES.loading}
      </p>
    )
  }
  if (isBotServerUnreachable(data)) {
    return <BotServerUnreachable onRefresh={() => void detail.refetch()} />
  }
  // 처음 값은 들어올 때 한 번만 — 다시 받기가 입력 중인 폼을 덮지 않게 봇마다 새로 세운다.
  return (
    <BotSettingsPage
      key={botId}
      bot={data}
      refetchFailed={detail.isError}
      onNotFound={() => setSaveNotFound(true)}
    />
  )
}

function isRunningStatus(status: string) {
  return status === 'RUNNING' || status === 'OPENING'
}

function BotSettingsPage({
  bot,
  refetchFailed,
  onNotFound,
}: {
  /** 마지막으로 받은 상세 — 적용 시점 라디오·설명 줄은 이 값을 따른다. */
  bot: CowatchBotDetail
  refetchFailed: boolean
  onNotFound: () => void
}) {
  const queryClient = useQueryClient()
  const navigate = useNavigate()
  const radioName = useId()
  // 바뀌기 전 설정 — 다시 받기로 상세가 바뀌어도 이 화면의 「이전」은 들어올 때 값이다.
  const [original] = useState(bot.settings)
  const [draft, setDraft] = useState<SettingsDraft>(() =>
    draftFromSettings(original),
  )
  const [applyMode, setApplyMode] = useState<CowatchBotApplyMode>('NEXT_ROUND')
  const [serverErrors, setServerErrors] = useState<DraftErrors>({})
  const [notice, setNotice] = useState<string | null>(null)
  const [isSaving, setIsSaving] = useState(false)

  const isRunning = isRunningStatus(bot.run.status)
  const title = useQuery({
    ...cowatchTitleQueryOptions(draft.cowatchTitleId ?? 0),
    enabled: draft.cowatchTitleId !== null,
  })
  const originalTitle = useQuery(
    cowatchTitleQueryOptions(original.cowatchTitleId),
  )
  const titleData =
    draft.cowatchTitleId !== null &&
    title.data?.cowatchTitleId === draft.cowatchTitleId
      ? title.data
      : undefined

  const localErrors = validateDraft(draft, titleData)
  const settings = settingsFromDraft(draft)
  const changed = settings !== null && !sameSettings(original, settings)
  const canSave =
    changed &&
    titleData !== undefined &&
    Object.keys(localErrors).length === 0 &&
    !isSaving

  const changes =
    settings === null || !changed
      ? []
      : listChanges(original, originalTitle.data, settings, titleData)

  const name = accountWithCode(bot.account)
  const progress = bot.run.status === 'RUNNING' ? bot.run.progress : null
  const pill = statusPill(bot.run.status)

  async function handleSave() {
    if (!canSave || settings === null) return
    setIsSaving(true)
    setNotice(null)
    try {
      await saveCowatchBotSettings(bot.botId, {
        settings,
        applyMode: isRunning ? applyMode : null,
      })
      void queryClient.invalidateQueries({ queryKey: COWATCH_BOT_LIST_KEY })
      void queryClient.invalidateQueries({ queryKey: cowatchBotKey(bot.botId) })
      await navigate({
        to: '/cowatch/bots/$botId',
        params: { botId: bot.botId },
      })
    } catch (error) {
      const failure = classifyCommandFailure(error, 'settings', draft.provider)
      if (failure.place === 'not-found') {
        onNotFound()
      } else if (failure.place === 'field') {
        setServerErrors({ [failure.field]: failure.text })
      } else {
        setNotice(failure.text)
        if (failure.refetch) {
          void queryClient.invalidateQueries({
            queryKey: cowatchBotKey(bot.botId),
          })
        }
      }
    } finally {
      setIsSaving(false)
    }
  }

  return (
    <section className="flex flex-col gap-5">
      <nav aria-label="경로" className="text-secondary text-[11px]">
        <Link to="/cowatch/bots" className="hover:underline">
          {BOT_MESSAGES.listTitle}
        </Link>
        <span aria-hidden> › </span>
        <Link
          to="/cowatch/bots/$botId"
          params={{ botId: bot.botId }}
          className="hover:underline"
        >
          {accountName(bot.account)}
        </Link>
        <span aria-hidden> › </span>
        <span className="text-primary font-bold">
          {BOT_MESSAGES.changeSettings}
        </span>
      </nav>

      <div className="flex min-w-0 flex-col gap-[7px]">
        <div className="flex flex-wrap items-center gap-2.5">
          <h1 className="text-primary text-[26px] leading-[34px] font-bold">
            {BOT_MESSAGES.changeSettings}
          </h1>
          <Pill tone={pill.tone}>{pill.label}</Pill>
        </div>
        <p className="text-secondary text-[13px]">
          {settingsDescriptionText(
            name,
            progress === null
              ? null
              : {
                  roomTitle: progress.roomTitle,
                  episode: episodeCode(progress.episode),
                },
          )}
        </p>
      </div>

      {refetchFailed && (
        <Banner tone="warn" title={BOT_MESSAGES.refetchFailed} role="status" />
      )}
      {notice !== null && <Banner tone="error" title={notice} role="alert" />}

      <fieldset
        disabled={isSaving}
        className="grid grid-cols-[minmax(0,1fr)_340px] items-start gap-5"
      >
        <StepCard title={BOT_MESSAGES.settingsCardTitle}>
          <BotSettingsForm
            mode="edit"
            draft={draft}
            onChange={(next) => {
              setDraft(next)
              setServerErrors({})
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
                <p className="text-primary text-[12px]">
                  <span className="font-bold">{name}</span>
                  <span className="text-secondary/70 ml-2 text-[10px]">
                    {BOT_MESSAGES.accountFixed}
                  </span>
                </p>
              </div>
            }
          />
          {isRunning && (
            <fieldset className="mt-2 flex flex-col gap-2">
              <legend className="text-primary mb-1.5 text-[11px] font-bold">
                {BOT_MESSAGES.applyTitle}
              </legend>
              <ApplyOption
                name={radioName}
                checked={applyMode === 'NEXT_ROUND'}
                label={BOT_MESSAGES.applyNextRound}
                help={applyNextRoundHelp(episodeCode(bot.range.end))}
                onSelect={() => setApplyMode('NEXT_ROUND')}
              />
              <ApplyOption
                name={radioName}
                checked={applyMode === 'RESTART_NOW'}
                label={BOT_MESSAGES.applyRestartNow}
                help={applyRestartNowHelp(progress?.viewerCount ?? null)}
                onSelect={() => setApplyMode('RESTART_NOW')}
              />
            </fieldset>
          )}
        </StepCard>
        <div className="flex flex-col gap-4">
          <ChangesCard
            changes={changes}
            footer={
              <>
                {settings !== null &&
                  original.roomTitle !== settings.roomTitle && (
                    <p className="text-secondary text-[10px]">
                      {roomTitleChangeText(
                        original.roomTitle,
                        settings.roomTitle,
                      )}
                    </p>
                  )}
                {draft.cowatchTitleId !== original.cowatchTitleId && (
                  <p className="text-secondary/70 text-[10px]">
                    {BOT_MESSAGES.titleChangeNote}
                  </p>
                )}
              </>
            }
          />
          <AdvancedCard
            draft={draft}
            onChange={(next) => {
              setDraft(next)
              setServerErrors({})
            }}
            serverError={serverErrors.endTrimSec}
          />
        </div>
      </fieldset>

      <StepActions>
        <Link
          to="/cowatch/bots/$botId"
          params={{ botId: bot.botId }}
          className={BUTTON.outline}
        >
          {BOT_MESSAGES.cancel}
        </Link>
        <button
          type="button"
          className={BUTTON.dark}
          disabled={!canSave}
          onClick={() => void handleSave()}
        >
          {BOT_MESSAGES.save}
        </button>
      </StepActions>
    </section>
  )
}

function ApplyOption({
  name,
  checked,
  label,
  help,
  onSelect,
}: {
  name: string
  checked: boolean
  label: string
  help: string
  onSelect: () => void
}) {
  return (
    <label
      className={`grid cursor-pointer grid-cols-[auto_minmax(0,1fr)] items-start gap-x-3 gap-y-0.5 rounded-[10px] border px-4 py-3 ${
        checked ? 'border-accent' : 'border-border'
      }`}
    >
      <input
        type="radio"
        name={name}
        checked={checked}
        onChange={onSelect}
        className="mt-0.5"
      />
      <span className="text-primary text-[12px] font-bold">{label}</span>
      <span className="text-secondary col-start-2 text-[10px]">{help}</span>
    </label>
  )
}
