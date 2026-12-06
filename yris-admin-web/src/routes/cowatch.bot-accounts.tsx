import { useState } from 'react'
import { createFileRoute } from '@tanstack/react-router'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import {
  COWATCH_BOT_ACCOUNT_LIST_KEY,
  cowatchBotAccountListQueryOptions,
  deleteCowatchBotAccount,
} from '@/api/cowatch-bot-accounts'
import { AreaError } from '@/components/AreaError'
import { useConfirm } from '@/components/confirm/use-confirm'
import type { CowatchBotAccountItem } from '@/schemas/cowatch-bot-accounts'
import { AccountTable } from './-cowatch-bot-accounts/AccountTable'
import { CreateAccountDialog } from './-cowatch-bot-accounts/CreateAccountDialog'
import { DeleteBlockedDialog } from './-cowatch-bot-accounts/DeleteBlockedDialog'
import { accountLabel, usingBotCount } from './-cowatch-bot-accounts/display'
import {
  ACCOUNT_MESSAGES,
  countChipText,
  deleteConfirmBody,
  deleteConfirmTitle,
  deleteFailureText,
  isAccountRunning,
  toolbarText,
} from './-cowatch-bot-accounts/messages'
import { withObjectParticle } from './-cowatch-bots/display'
import { BUTTON, Banner, CountChip, PageHeading } from './-cowatch-titles/ui'

/**
 * 봇 계정(SPEC-FDH-336-admin-fe §2 계정 목록·만들기·지우기, 시안 307.6A~6C).
 *
 * - 들어올 때·「새로고침」·명령 뒤에만 받는다(주기 다시 받기 없음, `staleTime: 0`). 받은 순서 그대로 그린다.
 * - 봇 서버 연결 실패여도 행은 그대로 그리고 쓰는 봇 칸만 「알 수 없음」이다(LD-5).
 * - 지우기는 늘 위험 확인 창 → DELETE → 409면 6C. 요청 중에는 그 행 「지우기」만 잠근다.
 * - 명령이 끝나면 결과와 관계없이 계정 목록을 무효로 한다. 낙관적 갱신은 없다.
 */
export const Route = createFileRoute('/cowatch/bot-accounts')({
  component: BotAccountsPage,
})

function BotAccountsPage() {
  const list = useQuery(cowatchBotAccountListQueryOptions())
  const queryClient = useQueryClient()
  const confirm = useConfirm()
  const [isCreateOpen, setIsCreateOpen] = useState(false)
  const [deleting, setDeleting] = useState<ReadonlySet<string>>(new Set())
  const [blocked, setBlocked] = useState<CowatchBotAccountItem | null>(null)
  const [failure, setFailure] = useState<string | null>(null)

  const data = list.data
  const reachable = data?.botServer.reachable ?? true
  const items = data?.items ?? []

  function invalidate() {
    void queryClient.invalidateQueries({
      queryKey: COWATCH_BOT_ACCOUNT_LIST_KEY,
    })
  }

  function refresh() {
    setFailure(null)
    void list.refetch()
  }

  async function remove(account: CowatchBotAccountItem) {
    setFailure(null)
    const confirmed = await confirm({
      title: deleteConfirmTitle(withObjectParticle(account.nickname)),
      description: deleteConfirmBody(accountLabel(account)),
      cancelLabel: ACCOUNT_MESSAGES.cancel,
      confirmLabel: ACCOUNT_MESSAGES.remove,
      destructive: true,
    })
    if (!confirmed) return
    setDeleting((current) => new Set(current).add(account.uid))
    try {
      await deleteCowatchBotAccount(account.uid)
    } catch (error) {
      if (isAccountRunning(error)) setBlocked(account)
      else setFailure(deleteFailureText(error))
    } finally {
      setDeleting((current) => {
        const next = new Set(current)
        next.delete(account.uid)
        return next
      })
      invalidate()
    }
  }

  return (
    <section className="flex flex-col gap-5">
      <PageHeading
        title={ACCOUNT_MESSAGES.title}
        description={ACCOUNT_MESSAGES.description}
        aside={
          data !== undefined && (
            <CountChip>{countChipText(items.length)}</CountChip>
          )
        }
      />

      {data === undefined ? (
        list.isError ? (
          <div className="bg-surface rounded-[12px] px-6 py-6">
            <AreaError
              area="봇 계정"
              message={ACCOUNT_MESSAGES.loadFailed}
              onRetry={() => void list.refetch()}
            />
          </div>
        ) : (
          <p className="text-secondary py-16 text-center text-[13px]">
            {ACCOUNT_MESSAGES.loading}
          </p>
        )
      ) : (
        <>
          {failure !== null && (
            <Banner tone="error" title={failure} role="alert" />
          )}
          {list.isError && (
            <Banner
              tone="warn"
              title={ACCOUNT_MESSAGES.refetchFailed}
              role="status"
            />
          )}
          <div className="bg-surface flex flex-wrap items-center justify-between gap-4 rounded-[14px] px-5 py-4">
            <p className="text-primary text-[12px] font-bold">
              {toolbarText(items.length, usingBotCount(items), reachable)}
            </p>
            <div className="flex flex-wrap items-center gap-3">
              <button
                type="button"
                className={BUTTON.outline}
                onClick={refresh}
              >
                {ACCOUNT_MESSAGES.refresh}
              </button>
              <button
                type="button"
                className={BUTTON.dark}
                onClick={() => {
                  setFailure(null)
                  setIsCreateOpen(true)
                }}
              >
                {ACCOUNT_MESSAGES.create}
              </button>
            </div>
          </div>
          {items.length === 0 ? (
            <div className="bg-surface flex flex-col items-center gap-3 rounded-[14px] px-8 py-16 text-center">
              <h2 className="text-primary text-[18px] font-bold">
                {ACCOUNT_MESSAGES.emptyTitle}
              </h2>
              <p className="text-secondary max-w-[560px] text-[12px]">
                {ACCOUNT_MESSAGES.emptyBody}
              </p>
            </div>
          ) : (
            <>
              {!reachable && (
                <p
                  role="status"
                  className="bg-orange-subtle text-orange-vivid rounded-[10px] px-4 py-[11px] text-[11px] font-bold"
                >
                  {ACCOUNT_MESSAGES.unreachableLine}
                </p>
              )}
              <Banner tone="info" title={ACCOUNT_MESSAGES.noticeTitle}>
                {ACCOUNT_MESSAGES.noticeBody}
              </Banner>
              <AccountTable
                accounts={items}
                reachable={reachable}
                isDeleting={(uid) => deleting.has(uid)}
                onDelete={(account) => void remove(account)}
              />
            </>
          )}
        </>
      )}

      {isCreateOpen && (
        <CreateAccountDialog onClose={() => setIsCreateOpen(false)} />
      )}
      {blocked !== null && (
        <DeleteBlockedDialog
          account={blocked}
          onClose={() => setBlocked(null)}
        />
      )}
    </section>
  )
}
