import { useSyncExternalStore } from 'react'
import { currentTheme, setTheme, subscribeTheme, type Theme } from '@/lib/theme'

/** 패널 테마를 구독하면서 읽는다. */
export function useTheme(): {
  theme: Theme
  setTheme(theme: Theme): Promise<void>
} {
  return { theme: useSyncExternalStore(subscribeTheme, currentTheme), setTheme }
}
