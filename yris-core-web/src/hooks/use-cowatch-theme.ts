import { useSyncExternalStore } from 'react'
import {
  currentTheme,
  setTheme,
  subscribeTheme,
  type Theme,
} from '@/lib/cowatch/theme'

/**
 * 채팅 화면 테마를 구독하면서 읽는다 — 확장 `hooks/use-theme.ts`를 복사했다. 이름은 Astryx `useTheme`와
 * 겹치지 않게 `useCowatchTheme`다.
 */
export function useCowatchTheme(): {
  theme: Theme
  setTheme(theme: Theme): Promise<void>
} {
  return { theme: useSyncExternalStore(subscribeTheme, currentTheme), setTheme }
}
