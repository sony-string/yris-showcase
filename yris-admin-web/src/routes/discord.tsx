import { useId, useState } from 'react'
import type { FormEvent } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { createFileRoute } from '@tanstack/react-router'
import {
  discordInviteQueryOptions,
  saveDiscordInvite,
} from '@/api/discord-settings'
import { DISCORD_EVENTS_PATH } from '@/api/slack-notify-settings'
import { AreaError } from '@/components/AreaError'
import { SlackNotifySwitch } from '@/components/SlackNotifySwitch'
import { isDiscordInviteUrl } from '@/schemas/discord-settings'
import { BUTTON, fieldClass } from './-members/ui'

export const Route = createFileRoute('/discord')({
  component: DiscordPage,
})

/** 사이드바 메뉴 라벨과 h1이 이 문면이다. */
const TITLE = '디스코드'

const INVITE = {
  area: '초대 링크',
  description:
    '사이트 헤더의 디스코드 아이콘이 이 링크로 갑니다. 비우고 저장하면 아이콘이 사라집니다.',
  placeholder: 'https://discord.gg/...',
  save: '저장',
  saved: '저장했습니다.',
  saveFailed: '저장하지 못했습니다. 다시 시도해 주세요.',
  invalid:
    '디스코드 초대 링크(https://discord.gg/… 또는 https://discord.com/invite/…)를 넣어 주세요.',
} as const

/** 디스코드 화면 (SPEC-FDH-404 §2 디스코드 메뉴 화면) — 초대 링크와 이벤트 스위치를 따로 불러오고 따로 바꾼다. */
function DiscordPage() {
  return (
    <>
      {/* 제목은 사이드바 메뉴 라벨과 같은 문면을 유지한다 — 셸이 그 대응으로 서 있다(FDH-131). */}
      <h1 className="text-primary text-[26px] font-bold">{TITLE}</h1>
      <InviteLinkCard />
      <SlackNotifySwitch
        path={DISCORD_EVENTS_PATH}
        label="편성을 디스코드 이벤트로 올리기"
        description="켜면 1분 안에 앞으로 열릴 편성이 디스코드 서버 이벤트로 올라갑니다. 끄면 새로 올리지 않고, 취소된 편성의 이벤트는 계속 지웁니다."
      />
    </>
  )
}

/** 입력 아래 한 줄 — 저장 성공·저장 실패·형식 안내. */
type Status = 'saved' | 'failed' | 'invalid'

/**
 * 초대 링크 카드.
 *
 * 입력은 손대기 전까지 서버 값을 따른다(`draft === null`). 저장에 성공하면 응답을 조회 캐시에 앉히고 입력을
 * 놓아 응답 값으로 맞춘다. 실패하면 고친 입력을 그대로 둔다. 다시 고치기 시작하면 아래 한 줄을 걷는다.
 */
function InviteLinkCard() {
  const ids = useId()
  const queryClient = useQueryClient()
  const options = discordInviteQueryOptions()
  const invite = useQuery(options)
  const [draft, setDraft] = useState<string | null>(null)
  const [status, setStatus] = useState<Status | null>(null)

  const save = useMutation({
    mutationFn: saveDiscordInvite,
    onMutate: () => setStatus(null),
    onSuccess: (saved) => {
      queryClient.setQueryData(options.queryKey, saved)
      setDraft(null)
      setStatus('saved')
    },
    onError: () => setStatus('failed'),
  })

  const value = draft ?? invite.data?.inviteUrl ?? ''
  const isLoaded = invite.data !== undefined

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const trimmed = value.trim()
    if (trimmed !== '' && !isDiscordInviteUrl(trimmed)) {
      setStatus('invalid')
      return
    }
    save.mutate(trimmed === '' ? null : trimmed)
  }

  return (
    <section
      aria-label={INVITE.area}
      className="border-border bg-surface flex flex-col gap-3 rounded-lg border px-6 py-6"
    >
      {invite.isError ? (
        <AreaError area={INVITE.area} onRetry={() => void invite.refetch()} />
      ) : (
        <form onSubmit={handleSubmit} className="flex flex-col gap-3">
          <div className="flex flex-col gap-1">
            <label
              htmlFor={`${ids}-input`}
              className="text-primary text-[14px] font-bold"
            >
              {INVITE.area}
            </label>
            <p id={`${ids}-description`} className="text-secondary text-[12px]">
              {INVITE.description}
            </p>
          </div>
          <div className="flex gap-2">
            <input
              id={`${ids}-input`}
              type="text"
              autoComplete="off"
              placeholder={INVITE.placeholder}
              value={value}
              disabled={!isLoaded || save.isPending}
              aria-invalid={status === 'invalid'}
              aria-describedby={`${ids}-description${status === null ? '' : ` ${ids}-status`}`}
              onChange={(event) => {
                setDraft(event.target.value)
                setStatus(null)
              }}
              className={`${fieldClass(status === 'invalid')} w-full max-w-[520px]`}
            />
            <button
              type="submit"
              disabled={!isLoaded || save.isPending}
              className={BUTTON.dark}
            >
              {INVITE.save}
            </button>
          </div>
          {status === 'saved' && (
            <p
              id={`${ids}-status`}
              role="status"
              className="text-state-done-text text-[12px]"
            >
              {INVITE.saved}
            </p>
          )}
          {status === 'failed' && (
            <p
              id={`${ids}-status`}
              role="alert"
              className="text-error text-[12px]"
            >
              {INVITE.saveFailed}
            </p>
          )}
          {status === 'invalid' && (
            <p
              id={`${ids}-status`}
              role="alert"
              className="text-error text-[12px]"
            >
              {INVITE.invalid}
            </p>
          )}
        </form>
      )}
    </section>
  )
}
