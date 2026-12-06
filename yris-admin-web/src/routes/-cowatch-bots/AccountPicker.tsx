import { RadioList, RadioListItem } from '@astryxdesign/core'
import { Link } from '@tanstack/react-router'
import type { UseQueryResult } from '@tanstack/react-query'
import { AreaError } from '@/components/AreaError'
import { RADIO_HIT_AREA_CLASS } from '@/components/radio-hit-area'
import type {
  CowatchBotAccountItem,
  CowatchBotAccountList,
} from '@/schemas/cowatch-bot-accounts'
import {
  accountLabel,
  isPickable,
  usingBotText,
} from '../-cowatch-bot-accounts/display'
import { BUTTON, Banner, StepCard } from '../-cowatch-titles/ui'
import { monthDay } from './display'
import { BOT_MESSAGES, pickerCountText, pickerRowDescription } from './messages'

interface AccountPickerProps {
  /** 계정 목록 조회 — 화면(봇 추가)이 ①·② 내내 들고 있어 명령 뒤 무효화가 곧 다시 받기가 된다. */
  list: UseQueryResult<CowatchBotAccountList>
  /** 고른 계정 uid — 없으면 null. 고를 수 없게 된 값은 화면이 비운다. */
  selectedUid: string | null
  onSelect: (account: CowatchBotAccountItem) => void
  onNext: () => void
  onCancel: () => void
  /** 봇 추가 409 `cowatch-bot-account-in-use`로 돌아왔을 때의 복귀 배너. */
  showReturnBanner: boolean
}

/**
 * 봇 추가 ① 계정 고르기(SPEC-FDH-336-admin-fe §2 봇 추가 ①, 시안 307.2A).
 *
 * - 계정마다 라디오 행 하나를 받은 순서로 그린다(SD-4). 봇이 쓰는 계정은 `status`와 관계없이 고를 수
 *   없다(ARCH-FDH-307 LD-13). 봇 서버 연결 실패면 모든 행을 막는다.
 * - 행 상자 어디를 눌러도 고른다(`RADIO_HIT_AREA_CLASS`) — 네이티브 라디오라 막힌 행은 클릭·화살표 키 모두
 *   지나친다.
 * - 「다음」은 요청을 보내지 않는다. 고른 행이 없으면 꺼진다.
 */
export function AccountPicker({
  list,
  selectedUid,
  onSelect,
  onNext,
  onCancel,
  showReturnBanner,
}: AccountPickerProps) {
  const data = list.data
  const reachable = data?.botServer.reachable ?? true
  const items = data?.items ?? []
  const pickable = items.filter((item) => isPickable(item, reachable))

  return (
    <div className="flex flex-col gap-4">
      {showReturnBanner && (
        <Banner
          tone="error"
          title={BOT_MESSAGES.accountReturnTitle}
          role="alert"
        >
          {BOT_MESSAGES.accountReturnBody}
        </Banner>
      )}
      {data !== undefined && (
        <PickerNotice
          reachable={reachable}
          total={items.length}
          pickable={pickable.length}
          onRefresh={() => void list.refetch()}
        />
      )}
      <div className="grid grid-cols-[minmax(0,1fr)_340px] items-start gap-5">
        <StepCard
          title={BOT_MESSAGES.pickerTitle}
          description={BOT_MESSAGES.pickerBody}
        >
          <div className="flex flex-col gap-2">
            <div className="flex items-center justify-between gap-2">
              <p className="text-primary text-[12px] font-bold">
                {BOT_MESSAGES.pickerListLabel}
              </p>
              {data !== undefined && (
                <p className="text-secondary text-[11px]">
                  {pickerCountText(items.length, pickable.length)}
                </p>
              )}
            </div>
            {data === undefined ? (
              list.isError ? (
                <AreaError
                  area="봇 계정"
                  message={BOT_MESSAGES.accountsLoadFailed}
                  onRetry={() => void list.refetch()}
                />
              ) : (
                <p className="text-secondary py-8 text-center text-[12px]">
                  {BOT_MESSAGES.loading}
                </p>
              )
            ) : (
              items.length > 0 && (
                <RadioList
                  label={BOT_MESSAGES.pickerListLabel}
                  isLabelHidden
                  value={selectedUid ?? ''}
                  onChange={(uid) => {
                    const picked = items.find((item) => item.uid === uid)
                    if (picked && isPickable(picked, reachable))
                      onSelect(picked)
                  }}
                >
                  {items.map((account) => {
                    const canPick = isPickable(account, reachable)
                    const isSelected = account.uid === selectedUid
                    return (
                      <RadioListItem
                        key={account.uid}
                        value={account.uid}
                        label={accountLabel(account)}
                        description={pickerRowDescription(
                          usingBotText(account.bot, reachable),
                          monthDay(account.createdAt),
                        )}
                        isDisabled={!canPick}
                        endContent={
                          <RowTag
                            isSelected={isSelected}
                            isUsed={account.bot !== null}
                          />
                        }
                        className={`${RADIO_HIT_AREA_CLASS} border-border has-[input:checked]:border-green-vivid has-[input:checked]:bg-green-subtle rounded-[10px] border px-3 py-2.5`}
                      />
                    )
                  })}
                </RadioList>
              )
            )}
          </div>
          <div className="flex flex-wrap items-center justify-end gap-2 pt-1">
            <p className="text-secondary/70 mr-auto text-[10px]">
              {BOT_MESSAGES.pickerFoot}
            </p>
            <button type="button" className={BUTTON.outline} onClick={onCancel}>
              {BOT_MESSAGES.cancel}
            </button>
            <button
              type="button"
              className={BUTTON.dark}
              disabled={selectedUid === null}
              onClick={onNext}
            >
              {BOT_MESSAGES.next}
            </button>
          </div>
        </StepCard>
        <div className="flex flex-col gap-4">
          <Banner tone="info" title={BOT_MESSAGES.pickerAsideTitle}>
            {BOT_MESSAGES.pickerAsideBody}
          </Banner>
          <section
            aria-label={BOT_MESSAGES.systemAccountTitle}
            className="bg-surface flex flex-col gap-2 rounded-[14px] px-6 py-5"
          >
            <h2 className="text-primary text-[13px] font-bold">
              {BOT_MESSAGES.systemAccountTitle}
            </h2>
            <ul className="flex flex-col gap-1.5">
              {BOT_MESSAGES.systemAccountLines.map((line) => (
                <li key={line} className="text-primary flex gap-2 text-[11px]">
                  <span aria-hidden className="text-green-vivid">
                    ✓
                  </span>
                  <span>{line}</span>
                </li>
              ))}
            </ul>
          </section>
        </div>
      </div>
    </div>
  )
}

/**
 * 행 오른쪽 꼬리표(SPEC-FDH-336-admin-fe §3.6 ① 행) — 고른 행은 「이 계정으로 방을 열어요」, 봇이 쓰는 행
 * (`bot` 있음)은 「다른 봇이 쓰는 중」. 봇 서버 연결 실패로만 막힌 행은 꼬리표 없이 막기만 한다 — 이유는 카드 위
 * 연결 실패 안내가 말한다.
 */
function RowTag({
  isSelected,
  isUsed,
}: {
  isSelected: boolean
  isUsed: boolean
}) {
  if (isSelected) {
    return (
      <span className="text-green-vivid text-[10px] font-bold whitespace-nowrap">
        {BOT_MESSAGES.pickedTag}
      </span>
    )
  }
  if (isUsed) {
    return (
      <span className="text-secondary/70 text-[10px] whitespace-nowrap">
        {BOT_MESSAGES.blockedTag}
      </span>
    )
  }
  return null
}

/**
 * 카드 위 안내 하나 — 연결 실패가 먼저, 그다음 계정 없음, 그다음 고를 계정 없음(연결 실패면 모든 행이 막혀
 * 고를 계정이 없지만 연결 실패 안내만 보인다).
 */
function PickerNotice({
  reachable,
  total,
  pickable,
  onRefresh,
}: {
  reachable: boolean
  total: number
  pickable: number
  onRefresh: () => void
}) {
  if (!reachable) {
    return (
      <Banner tone="warn" title={BOT_MESSAGES.pickerUnreachable} role="status">
        <button
          type="button"
          className={`${BUTTON.small} mt-1`}
          onClick={onRefresh}
        >
          {BOT_MESSAGES.refresh}
        </button>
      </Banner>
    )
  }
  if (total === 0) {
    return (
      <Banner tone="info" title={BOT_MESSAGES.noAccountsTitle} role="status">
        <div className="flex flex-col items-start gap-2">
          <p>{BOT_MESSAGES.noAccountsBody}</p>
          <Link to="/cowatch/bot-accounts" className={BUTTON.small}>
            {BOT_MESSAGES.toBotAccounts}
          </Link>
        </div>
      </Banner>
    )
  }
  if (pickable === 0) {
    return <Banner tone="warn" title={BOT_MESSAGES.noPickable} role="status" />
  }
  return null
}
