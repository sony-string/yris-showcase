import { useSyncExternalStore } from 'react'
import {
  getAccountView,
  subscribeAccountView,
  type AccountView,
} from '@/lib/account'

/** 패널 계정 상태(SPEC-FDH-234-ext-shell §3.3). 첫 값을 읽기 전은 `checking`. */
export function useAccount(): AccountView {
  return useSyncExternalStore(subscribeAccountView, getAccountView)
}
