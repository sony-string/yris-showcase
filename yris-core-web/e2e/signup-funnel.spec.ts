import { expect, test } from '@playwright/test'
// Playwright는 스펙을 Node ESM으로 바로 실행한다 — 번들러를 안 거치므로 JSON import에
// import attribute가 필요하다(Vitest 쪽은 Vite가 처리해서 없어도 된다).
import ko from '../src/locales/ko.json' with { type: 'json' }

/**
 * 가입 퍼널 완주 여정 — SPEC-FDH-128-fe §4 케이스 49 (`[E2E]` 계층).
 *
 * 시나리오는 **한 건뿐**이다(§3.9 · `testing.md` §5 비용 통제). 분기·엣지는 전부 통합·컴포넌트
 * 계층이 지고, 여기서 지는 것은 "동의 → 인트로 → 1/2 → 2/2 → 완료 → 헤더"가 **실제 브라우저에서
 * 한 번에 이어지는가"다 — 모달이 세 화면을 갈아 끼우는 흐름이라 jsdom 스텁 위의 `<dialog>`로는
 * 포커스 트랩·백드롭까지 확인되지 않는다.
 *
 * OAuth 왕복은 목으로 모사하지 않으므로(§3.8) **콜백 착지 상태**에서 시작한다.
 */

// 브라우저 기본 언어가 en-US라 한국어 문구 단언이 흔들린다 — 표시 언어를 먼저 못박는다.
test.beforeEach(async ({ page }) => {
  await page.addInitScript(() => {
    window.localStorage.setItem('yris.language', 'ko')
  })
})

test('로그인 착지에서 동의·성별·닉네임을 마치면 헤더에 새 닉네임이 선다', async ({
  page,
}) => {
  await page.goto('/?auth=consent_required')

  // ① 동의 — 가입이 받는 프로필 항목은 생년월일 하나다(ARCH-FDH-128 §6 D-11).
  const dialog = page.getByRole('dialog')
  await expect(dialog).toBeVisible()
  await page.getByLabel(/^생년월일/).fill('2001-04-16')
  // 체크박스의 접근 가능 이름에는 Astryx가 붙이는 필수 표시가 따라붙는다 — 문자열은
  // 기본이 부분 일치라 그대로 쓴다(정규식으로 바꾸면 `[필수]`가 문자 클래스가 된다).
  await page
    .getByRole('checkbox', { name: ko['auth.consent.item.privacy'] })
    .check()
  await page
    .getByRole('checkbox', { name: ko['auth.consent.item.terms'] })
    .check()
  await page.getByRole('button', { name: ko['auth.consent.submit'] }).click()

  // ② 인트로 — 모달은 닫히지 않고 그 자리에서 퍼널로 이어진다(SD-8).
  await expect(
    page.getByRole('heading', { name: ko['funnel.intro.title'] }),
  ).toBeVisible()
  await page.getByRole('button', { name: ko['funnel.intro.start'] }).click()

  // ③ 성별 1/2
  await expect(
    page.getByRole('heading', { name: ko['funnel.gender.title'] }),
  ).toBeVisible()
  await page.getByRole('radio', { name: ko['profile.gender.female'] }).check()
  // 「다음」은 뒤에 깔린 메인 배너의 「다음 배너」와 이름이 겹친다 — 정확히 같은 이름만 찾는다.
  await page
    .getByRole('button', { name: ko['funnel.gender.next'], exact: true })
    .click()

  // ④ 국가·닉네임 2/2 — 현재 이름이 도착해야 완료가 열린다(ARCH §6 D-12).
  await expect(
    page.getByRole('heading', { name: ko['funnel.nickname.title'] }),
  ).toBeVisible()
  await page.getByLabel(/^닉네임/).fill('아리스')
  const done = page.getByRole('button', { name: ko['funnel.nickname.submit'] })
  await expect(done).toBeEnabled()
  await done.click()

  // ⑤ 완료 — 204 뒤에만 도달한다(낙관적 업데이트 없음).
  await expect(
    page.getByRole('heading', { name: ko['funnel.complete.title'] }),
  ).toBeVisible()
  await expect(dialog).toContainText('아리스#')
  await page.getByRole('button', { name: ko['funnel.complete.submit'] }).click()

  // ⑥ 헤더 — 같은 쿼리를 공유하므로 저장 무효화 하나로 갱신된다(ARCH §3).
  await expect(dialog).toBeHidden()
  await expect(
    page.getByRole('banner').getByRole('button', { name: '아리스' }),
  ).toBeVisible()
})
