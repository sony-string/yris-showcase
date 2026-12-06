import { screen, within } from '@testing-library/react'
import type { UserEvent } from '@testing-library/user-event'
import { setMockSignedIn } from '@/mocks/handlers'
import { renderApp } from '@/test/test-utils'
import { useAuthStore } from '@/stores/auth-store'
import ko from '@/locales/ko.json'

/**
 * 가이드 챗봇 화면 테스트의 공용 동작 (SPEC-FDH-12-fe-panel §4) — 가이드 페이지를 실제 라우트로
 * 띄우고, 사용자가 하는 그대로 입력바로 패널을 연다.
 */

/** 지금 보는 회차 = 시즌 1 · 12화(가이드 목의 시즌 1 마지막 회차). */
export const GUIDE_PATH = '/anime/501/guide/1/12'

export function givenSignedIn(): void {
  // 부트 refresh가 목 세션을 갱신할 수 있어야 로그인 상태가 유지된다.
  setMockSignedIn(true)
  useAuthStore.getState().setAccessToken('test-access-token')
}

export function givenAnonymous(): void {
  useAuthStore.getState().clear()
}

export async function renderGuide(path = GUIDE_PATH) {
  const app = await renderApp({ initialPath: path })
  await screen.findByRole('heading', { level: 1 })
  return app
}

export function inputBar() {
  return screen.queryByRole('form', { name: ko['chat.inputBar.label'] })
}

export function queryPanel() {
  return screen.queryByRole('complementary', { name: ko['chat.title'] })
}

/** 입력바를 빈 채로 눌러 패널만 연다. */
export async function openPanel(user: UserEvent) {
  await user.click(screen.getByRole('button', { name: ko['chat.input.send'] }))
  return within(
    await screen.findByRole('complementary', { name: ko['chat.title'] }),
  )
}

/** 입력바에 질문을 쓰고 보낸다 — 패널이 열리고 그 질문이 첫 전송이 된다. */
export async function askFromBar(user: UserEvent, question: string) {
  const bar = within(
    screen.getByRole('form', { name: ko['chat.inputBar.label'] }),
  )
  await user.type(bar.getByRole('textbox'), question)
  await user.click(bar.getByRole('button', { name: ko['chat.input.send'] }))
  return within(
    await screen.findByRole('complementary', { name: ko['chat.title'] }),
  )
}

/** 패널 입력창에 질문을 쓰고 보낸다. */
export async function ask(user: UserEvent, question: string) {
  const field = composer()
  await user.type(field, question)
  await user.click(sendButton())
}

export function composer(): HTMLTextAreaElement {
  return screen.getByRole('textbox', { name: ko['chat.input.label'] })
}

export function sendButton() {
  return screen.getByRole('button', { name: ko['chat.input.send'] })
}

export function gauge() {
  return screen.getByRole('meter')
}
