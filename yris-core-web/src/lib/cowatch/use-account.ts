import { useSyncExternalStore } from 'react'
import {
  getAccountView,
  subscribeAccountView,
  type AccountView,
} from '@/lib/cowatch/account'

/** 채팅 화면 계정 상태(확장 `hooks/use-account.ts`와 같다). 세션 확정 전은 `checking`. */
export function useAccount(): AccountView {
  return useSyncExternalStore(subscribeAccountView, getAccountView)
}
