import { useState } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { TIER_LIST_KEY } from '@/api/tier-list'
import { TIER_MESSAGES } from './messages'

/**
 * 행·카드 하나에 거는 명령(보관·삭제·신고 처리·제목 간편 변경) — 도는 동안 그 행 단추만 끄고, 끝나면 결과와
 * 관계없이 티어리스트 조회를 모두 무효로 한 뒤 다시 받을 때까지 기다려 단추를 켠다. 실패는 화면 배너 한 줄이다.
 * 행 이름은 작품·댓글이 숫자 `id`, 티어표가 공개 식별자, 채팅 메시지가 UUID 문자열이다.
 */
export function useRowCommands<Id extends number | string = number>() {
  const queryClient = useQueryClient()
  const [busyIds, setBusyIds] = useState<ReadonlySet<Id>>(new Set())
  const [notice, setNotice] = useState<string | null>(null)

  async function run(id: Id, command: () => Promise<void>) {
    setNotice(null)
    setBusyIds((current) => new Set(current).add(id))
    try {
      await command()
    } catch {
      setNotice(TIER_MESSAGES.commandFailed)
    } finally {
      await queryClient.invalidateQueries({ queryKey: TIER_LIST_KEY })
      setBusyIds((current) => {
        const next = new Set(current)
        next.delete(id)
        return next
      })
    }
  }

  return { busyIds, notice, setNotice, run }
}
