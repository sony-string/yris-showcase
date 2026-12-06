import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

/**
 * 세션 가드를 지나는 로그인 선행 — 전 라우트가 인증 뒤에 있어 여정이 여기서 시작한다.
 * 계정은 목 인증 대역(handlers.ts)의 것과 같아야 한다.
 */
async function login(page: Page) {
  await page.goto('/login')
  await page.getByLabel('아이디').fill('admin-example')
  await page.getByLabel('비밀번호').fill('yris-admin')
  await page.getByRole('button', { name: '로그인' }).click()
  // 목 세션은 MSW 워커 메모리에 있어 전체 리로드(goto)가 세션을 지운다 —
  // 로그인 뒤에는 클라이언트 라우팅으로만 이동한다.
  await page.waitForURL((url) => !url.pathname.startsWith('/login'))
}

/**
 * 작품 개요 탭 핵심 여정 스모크 (SPEC 케이스 24).
 *
 * dev 서버 + MSW 목을 대상으로 돈다 — 진입해서 다섯 영역을 읽고, 잡 행을 펼쳐 9단계를 본 뒤
 * 취소 모달까지 여는 한 줄기만 본다. 분기·엣지는 통합 테스트 몫이다.
 */
test('개요 탭에 들어가 다섯 영역을 읽고 잡 행을 펼쳐 취소 모달까지 연다', async ({
  page,
}) => {
  await login(page)
  // 로그인 착지(대시보드)에서 작품 행 링크로 들어간다 — 직접 goto는 리로드라 목 세션이 지워진다.
  await page.waitForURL(/\/anime$/)
  await page.getByRole('link', { name: '스파이 패밀리' }).click()
  await page.waitForURL(/\/anime\/23\/overviews$/)

  // ① 차단 배너 ② 히어로
  await expect(page.getByRole('region', { name: '차단 신호' })).toContainText(
    '자막 매핑 미해소 21건 · 자막 부재 미확정 3건',
  )
  await expect(
    page.getByRole('heading', { level: 1, name: '스파이 패밀리' }),
  ).toBeVisible()
  await expect(page.getByRole('region', { name: '작품 요약' })).toContainText(
    '진행 회차 총합 · 1–7화',
  )

  // ③ 등록 설정 — AniList는 시즌별 다건
  const registration = page.getByRole('region', { name: '등록 설정' })
  await expect(registration).toContainText('시즌 1 — 153800')
  await expect(registration).toContainText('시즌 2 — 167223')

  // ④ 미소화 검수 명령 — 실행 중인 잡이 있어 반영 실행은 잠겨 있다
  const commands = page.getByRole('region', { name: '미소화 검수 명령' })
  await expect(commands).toContainText('블록 재생성 · 12화 · KO · 인물 관계도')
  await expect(
    commands.getByRole('button', { name: '반영 실행 (3건)' }),
  ).toBeDisabled()

  // ⑤ 실행 이력 — 행을 펼치면 9단계가 열린다
  const history = page.getByRole('region', { name: '실행 이력' })
  const firstRow = history.getByRole('button', { expanded: false }).first()
  await expect(firstRow).toContainText('요청 8–17화 · 실효 아직 말할 수 없음')
  await firstRow.click()
  await expect(
    history.getByText('수집 · 완료 · 유닛 10 · 성공 10 · 격리 0'),
  ).toBeVisible()
  // 접힌 행의 단계는 그대로 감춰져 있다 — 펼친 행 하나만 열린다.
  await expect(
    history.getByText('수집 · 완료 · 유닛 5 · 성공 5 · 격리 0'),
  ).toBeHidden()

  // 잡 취소 모달
  await history
    .getByRole('button', { name: /잡 취소/ })
    .first()
    .click()
  await expect(page.getByRole('heading', { name: '잡 취소' })).toBeVisible()
  await expect(page.getByPlaceholder('취소 사유 (선택)')).toBeVisible()
  await page.getByRole('button', { name: '닫기' }).click()
  await expect(page.getByRole('heading', { name: '잡 취소' })).toBeHidden()
})
