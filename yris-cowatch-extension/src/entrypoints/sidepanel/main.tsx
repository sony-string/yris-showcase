import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { App } from './App'
import { applyLanguage, readInitialLanguage } from '@/lib/i18n'
import { applyTheme, readInitialTheme } from '@/lib/theme'
import '@/styles.css'

/**
 * 패널 언어를 읽은 뒤 렌더한다 — 첫 화면이 다른 언어로 그려졌다 바뀌지 않게(SPEC §2 「패널 언어」).
 * 테마도 같은 이유로 먼저 읽는다.
 */
async function main(): Promise<void> {
  applyTheme(await readInitialTheme())
  await applyLanguage(await readInitialLanguage())
  const rootElement = document.getElementById('root')
  if (!rootElement) throw new Error('#root 엘리먼트를 찾을 수 없습니다.')
  createRoot(rootElement).render(
    <StrictMode>
      <App />
    </StrictMode>,
  )
}

void main()
