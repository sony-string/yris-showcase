import { defineBackground } from 'wxt/utils/define-background'
import { registerHandoff } from '@/lib/handoff/register-handoff'
import { startBackground } from '@/lib/start-background'

/**
 * 서비스 워커 입구(SPEC-FDH-234-ext-shell §3.1). 하는 일은 `startBackground()`에 있다.
 * ext-handoff(FDH-271)는 여기에 `registerHandoff()` 한 줄을 더한다.
 */
export default defineBackground(() => {
  startBackground()
  registerHandoff()
})
