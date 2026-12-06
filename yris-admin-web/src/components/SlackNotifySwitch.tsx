import { Switch } from '@astryxdesign/core'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  saveSlackNotify,
  slackNotifyQueryOptions,
} from '@/api/slack-notify-settings'
import type { SlackNotifyPath } from '@/api/slack-notify-settings'
import { AreaError } from '@/components/AreaError'

const SAVE_FAILURE_MESSAGE = '설정을 바꾸지 못했습니다. 다시 시도해 주세요.'

/**
 * `{enabled}` 설정 스위치 하나 — 「Slack 알림」(FDH-300)과 「디스코드」(FDH-404) 화면이 같이 쓴다.
 *
 * 보내는 동안은 보낸 값을 보이고 스위치를 잠근다. 성공하면 응답 값을 조회 캐시에 앉혀 그 값으로
 * 맞추고, 실패하면 캐시가 그대로라 스위치가 이전 값으로 돌아온다(§4). 실패 뒤에는 다시 조회한다 —
 * 서버는 바꿨는데 응답만 끊긴 경우에도 화면이 서버 값을 따라가게.
 */
export function SlackNotifySwitch({
  path,
  label,
  description,
}: {
  path: SlackNotifyPath
  label: string
  description: string
}) {
  const queryClient = useQueryClient()
  const options = slackNotifyQueryOptions(path)
  const setting = useQuery(options)
  const save = useMutation({
    mutationFn: (next: boolean) => saveSlackNotify(path, next),
    onSuccess: (saved) => queryClient.setQueryData(options.queryKey, saved),
    onError: () =>
      void queryClient.invalidateQueries({ queryKey: options.queryKey }),
  })
  const enabled = save.isPending
    ? save.variables
    : (setting.data?.enabled ?? false)

  return (
    <section
      aria-label={label}
      className="border-border bg-surface flex flex-col gap-3 rounded-lg border px-6 py-6"
    >
      {setting.isError ? (
        <AreaError area={label} onRetry={() => void setting.refetch()} />
      ) : (
        <Switch
          label={label}
          description={description}
          value={enabled}
          // 불러오는 동안과 보내는 동안은 누를 수 없다(§3).
          isDisabled={setting.data === undefined || save.isPending}
          onChange={(next) => save.mutate(next)}
        />
      )}
      {save.isError && (
        <p role="alert" className="text-error text-[12px]">
          {SAVE_FAILURE_MESSAGE}
        </p>
      )}
    </section>
  )
}
