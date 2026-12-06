import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'
// Playwright는 스펙을 Node ESM으로 바로 실행한다 — 번들러를 안 거치므로 JSON import에
// import attribute가 필요하다(Vitest 쪽은 Vite가 처리해서 없어도 된다).
import ko from '../src/locales/ko.json' with { type: 'json' }

/**
 * 프로필 조회/수정 여정 — SPEC-FDH-209-web §4 케이스 36 (`[E2E]` 계층). `/profile`의 첫 E2E다.
 *
 * 프로필 수정 시나리오는 **한 건뿐**이다(`testing.md` §5 비용 통제). 구역 배치·저장 응답 반영·이탈
 * 확인 같은 분기는 전부 통합 계층이 지고, 여기서 지는 것은 "로그인 → 계정 메뉴 → `/profile` → 고쳐
 * 저장"이 **실제 브라우저에서 한 번에 이어지는가**다 — 선택란 팝오버·보호 라우트의 부팅 세션 대기는
 * jsdom 스텁 위에서 끝까지 확인되지 않는다.
 *
 * 차단 목록 구역의 새로고침(SPEC-FDH-243-block-list §4 케이스 24)도 여기 둔다 — 「해제됨」 행이
 * 화면 메모리에만 있다는 것은 문서를 통째로 다시 받아야 드러난다.
 */

// 브라우저 기본 언어가 en-US라 한국어 문구 단언이 흔들린다 — 표시 언어를 먼저 못박는다.
test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    window.localStorage.setItem('yris.language', 'ko')
  })
})

test('로그인해 프로필을 열고 성별을 바꿔 저장하면 저장 안내가 뜬다', async ({
  page,
}) => {
  await signUp(page)

  // 목 세션은 새로고침에 사라진다 — 주소창 이동이 아니라 계정 메뉴로 들어간다(실제 진입점).
  await page
    .getByRole('banner')
    .getByRole('button', { name: 'meowing' })
    .click()
  await page.getByRole('menuitem', { name: ko['profile.title'] }).click()

  await expect(
    page.getByRole('heading', { level: 1, name: ko['profile.title'] }),
  ).toBeVisible()
  await expect(
    page.getByRole('heading', { name: ko['profile.section.account'] }),
  ).toBeVisible()

  await page.getByRole('radio', { name: ko['profile.gender.female'] }).click()
  await page.getByRole('button', { name: ko['profile.save'] }).click()

  await expect(page.getByText(ko['profile.saved'])).toBeVisible()
})

test('차단을 해제한 뒤 새로고침하면 그 사람의 행이 없다', async ({ page }) => {
  await signUp(page)
  await openProfile(page)
  const blocked = page.getByRole('region', {
    name: ko['profile.section.blocked'],
  })
  await expect(blocked.getByRole('listitem')).toHaveCount(3)

  await blocked.getByRole('button', { name: 'MidnightOtaku 차단 해제' }).click()

  // 해제한 행은 지워지지 않고 그 자리에 남는다.
  await expect(blocked.getByText(ko['profile.blocked.released'])).toBeVisible()
  await expect(blocked.getByRole('listitem')).toHaveCount(3)

  // 목 세션은 새로고침에 사라진다(차단 목록 목은 같은 탭 저장소에 남는다) — 다시 로그인해 들어간다.
  await page.reload()
  await signUp(page)
  await openProfile(page)

  await expect(blocked.getByRole('listitem')).toHaveCount(2)
  await expect(blocked.getByText('MidnightOtaku')).toHaveCount(0)
  await expect(blocked.getByText(ko['profile.blocked.released'])).toHaveCount(0)
})

/** 계정 메뉴로 프로필 화면에 들어간다 — 목 세션이 새로고침에 사라져 주소창 이동을 쓰지 못한다. */
async function openProfile(page: Page) {
  await page
    .getByRole('banner')
    .getByRole('button', { name: 'meowing' })
    .click()
  await page.getByRole('menuitem', { name: ko['profile.title'] }).click()
  await expect(
    page.getByRole('heading', { level: 1, name: ko['profile.title'] }),
  ).toBeVisible()
}

/**
 * 목 서버에서 로그인 상태를 만드는 유일한 경로 — 실제 가입 여정이다(`support.spec.ts`와 같은 이유).
 * 목에 로그인 상태를 심는 뒷문을 두면 그것이 곧 "E2E에서만 도는 경로"가 된다.
 */
async function signUp(page: Page) {
  await page.goto('/?auth=consent_required')
  await page.getByLabel(/^생년월일/).fill('2001-04-16')
  // 이름에 대괄호가 들어 있어 정규식으로 쓰면 문자 클래스가 된다 — 문자열 부분 일치로 찾는다.
  await page
    .getByRole('checkbox', { name: ko['auth.consent.item.privacy'] })
    .check()
  await page
    .getByRole('checkbox', { name: ko['auth.consent.item.terms'] })
    .check()
  await page.getByRole('button', { name: ko['auth.consent.submit'] }).click()

  // 가입 뒤 모달은 그 자리에서 가입 퍼널 인트로로 이어진다(FDH-128 SD-8). 이 여정이 보려는 것은
  // 프로필이라 「나중에 할게요」로 요청 없이 닫는다.
  await page.getByRole('button', { name: ko['funnel.intro.later'] }).click()
  await expect(page.getByRole('dialog')).toBeHidden()
}
