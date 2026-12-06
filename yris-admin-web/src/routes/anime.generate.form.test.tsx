import { describe, expect, it } from 'vitest'
import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import { server } from '@/mocks/server'
import { renderAppWithSession } from '@/test/test-utils'
import type { RegisteredAnime } from '@/schemas/registered-anime'

/**
 * 발주 폼 — 유형 파생·회차 프리필·입력 검증·겹침 안내 (SPEC 케이스 11~22).
 *
 * 프리필·상한·겹침이 모두 진행 회차 하나에서 나오므로, 케이스마다 그 값만 바꿔 목을 세운다.
 */

function registeredAnime(
  overrides: Partial<RegisteredAnime> & Pick<RegisteredAnime, 'animeId'>,
): RegisteredAnime {
  return {
    displayTitle: `작품 ${overrides.animeId}`,
    isWithdrawn: false,
    incompleteReasons: [],
    hasActiveJob: false,
    progressedThrough: 7,
    requestedRange: { start: 1, end: 12 },
    ...overrides,
  }
}

function serveRegistered(items: RegisteredAnime[]) {
  server.use(
    http.get('*/v1/anime/registered', () => HttpResponse.json({ items })),
  )
}

/** 진행 회차만 다른 작품 하나를 띄운다 — 폼 규칙은 전부 이 값에서 나온다. */
async function renderFormFor(progressedThrough: number | null) {
  serveRegistered([registeredAnime({ animeId: 23, progressedThrough })])
  const app = await renderAppWithSession({
    initialPath: '/anime/generate?animeId=23',
  })
  await screen.findByRole('region', { name: '실행 작품 카드' })
  return app
}

/** 회차 범위 구획. Astryx의 문서 단위 안내 영역이 같은 문구를 한 벌 더 들고 있어 여기로 좁힌다. */
const rangeSection = () => screen.getByRole('region', { name: '회차 범위' })
const startInput = () => screen.getByRole('textbox', { name: '시작 회차' })
const endInput = () => screen.getByRole('textbox', { name: '끝 회차' })
const launchButton = () => screen.getByRole('button', { name: '발주 실행' })

async function chooseManualRange() {
  await userEvent.click(screen.getByRole('radio', { name: '직접 지정' }))
}

async function retype(input: HTMLElement, value: string) {
  await userEvent.clear(input)
  await userEvent.type(input, value)
}

describe('<JobLaunchForm />', () => {
  it('성공한 실행이 없는 작품은 온보딩이 선택된 채로 열린다', async () => {
    await renderFormFor(null)

    expect(screen.getByRole('radio', { name: /Onboarding/ })).toBeChecked()
  })

  it('진행 회차가 있는 작품은 증분이 선택된 채로 열린다', async () => {
    await renderFormFor(7)

    expect(screen.getByRole('radio', { name: /Incremental/ })).toBeChecked()
  })

  it('증분 직접 지정은 진행 회차 다음부터 열 편을 프리필한다', async () => {
    await renderFormFor(7)
    await chooseManualRange()

    expect(startInput()).toHaveValue('8')
    expect(endInput()).toHaveValue('17')
  })

  it('온보딩 직접 지정은 시작을 1로 고정하고 끝만 입력받는다', async () => {
    await renderFormFor(null)
    await chooseManualRange()

    expect(startInput()).toHaveValue('1')
    expect(startInput()).toBeDisabled()
    expect(endInput()).toHaveValue('10')
    expect(endInput()).toBeEnabled()
  })

  it('증분 자동 결정에는 자동 산출·명령 소화 안내가 붙는다', async () => {
    await renderFormFor(7)

    expect(
      within(rangeSection()).getByText(
        '시작점은 파이프라인이 자동 산출합니다 — 신규 회차가 없어도 명령 소화는 가능합니다',
      ),
    ).toBeInTheDocument()
  })

  it('온보딩 자동 결정에는 1화부터 전체를 실행한다는 안내가 붙는다', async () => {
    await renderFormFor(null)

    expect(
      within(rangeSection()).getByText('1화부터 전체 회차를 실행합니다'),
    ).toBeInTheDocument()
  })

  it('성공한 잡이 없는 작품에서 증분을 고르면 온보딩 선행 안내로 바뀐다', async () => {
    await renderFormFor(null)

    await userEvent.click(screen.getByRole('radio', { name: /Incremental/ }))

    expect(
      within(rangeSection()).getByText('온보딩을 먼저 실행하세요.'),
    ).toBeInTheDocument()
    expect(
      within(rangeSection()).getByText(
        '이 작품에는 성공한 잡이 없어 이어붙일 시작 회차를 알 수 없습니다. 직접 지정 값도 비워 둡니다.',
      ),
    ).toBeInTheDocument()
    expect(
      within(rangeSection()).queryByText(
        '시작점은 파이프라인이 자동 산출합니다 — 신규 회차가 없어도 명령 소화는 가능합니다',
      ),
    ).not.toBeInTheDocument()
  })

  it('온보딩 선행 상태에서 직접 지정으로 바꾸면 구간이 비어 있다', async () => {
    await renderFormFor(null)
    await userEvent.click(screen.getByRole('radio', { name: /Incremental/ }))

    await chooseManualRange()

    expect(startInput()).toHaveValue('')
    expect(endInput()).toHaveValue('')
  })

  it('온보딩 선행 상태는 실행을 잠그고 미리보기도 잠금 안내로 바꾼다', async () => {
    await renderFormFor(null)

    await userEvent.click(screen.getByRole('radio', { name: /Incremental/ }))

    const preview = screen.getByRole('group', {
      name: '발주 파라미터 미리보기',
    })
    expect(preview).toHaveTextContent(
      '발주 잠김 — 온보딩을 먼저 실행하면 파라미터가 조립됩니다',
    )
    // 캡션 문구에도 --job-type이 들어 있어, 조립 산출물이 없다는 단언은 유형 값까지 묶어서 본다.
    expect(preview).not.toHaveTextContent('--job-type onboarding')
    expect(launchButton()).toBeDisabled()
    expect(screen.getByText('온보딩을 먼저 실행하세요')).toBeInTheDocument()
  })

  it('온보딩으로 되돌리면 곧바로 발주할 수 있다', async () => {
    await renderFormFor(null)
    await userEvent.click(screen.getByRole('radio', { name: /Incremental/ }))

    await userEvent.click(screen.getByRole('radio', { name: /Onboarding/ }))

    expect(launchButton()).toBeEnabled()
    expect(
      screen.queryByText('온보딩을 먼저 실행하세요'),
    ).not.toBeInTheDocument()
  })

  it('유형을 바꾸면 손댄 구간이 새 프리필로 되돌아간다', async () => {
    await renderFormFor(7)
    await chooseManualRange()
    await retype(endInput(), '30')

    await userEvent.click(screen.getByRole('radio', { name: /Onboarding/ }))

    expect(startInput()).toHaveValue('1')
    expect(endInput()).toHaveValue('10')
  })

  it('다른 작품을 고르면 손댄 구간이 그 작품의 프리필로 되돌아간다', async () => {
    serveRegistered([
      registeredAnime({ animeId: 23, displayTitle: '스파이 패밀리' }),
      registeredAnime({
        animeId: 41,
        displayTitle: '체인소 맨',
        progressedThrough: 20,
      }),
    ])
    await renderAppWithSession({ initialPath: '/anime/generate?animeId=23' })
    await screen.findByRole('region', { name: '실행 작품 카드' })
    await chooseManualRange()
    await retype(endInput(), '30')

    await userEvent.click(screen.getByRole('button', { name: /체인소 맨/ }))
    await chooseManualRange()

    expect(startInput()).toHaveValue('21')
    expect(endInput()).toHaveValue('30')
  })

  it('끝이 시작보다 앞서면 인라인 오류를 보이고 실행을 잠근다', async () => {
    await renderFormFor(12)
    await chooseManualRange()
    await retype(startInput(), '9')
    await retype(endInput(), '3')

    expect(
      within(rangeSection()).getByText(
        '끝 회차는 시작 회차보다 앞설 수 없습니다',
      ),
    ).toBeInTheDocument()
    expect(launchButton()).toBeDisabled()
  })

  it('정수가 아닌 회차는 인라인 오류를 보이고 실행을 잠근다', async () => {
    await renderFormFor(12)
    await chooseManualRange()
    await retype(endInput(), '3.5')

    expect(
      within(rangeSection()).getByText('회차는 1 이상의 정수로 입력하세요'),
    ).toBeInTheDocument()
    expect(launchButton()).toBeDisabled()
  })

  it('시작이 상한을 넘으면 상한 값과 이유를 알리고 실행을 잠근다', async () => {
    await renderFormFor(7)
    await chooseManualRange()
    await retype(startInput(), '9')

    expect(
      within(rangeSection()).getByText(
        '시작 회차는 8화까지입니다 — 회차를 건너뛰면 나중에 빈 회차를 메우며 이후 회차를 다시 만들어야 합니다',
      ),
    ).toBeInTheDocument()
    expect(launchButton()).toBeDisabled()
  })

  it('시작이 상한과 같으면 오류 없이 실행할 수 있다', async () => {
    await renderFormFor(7)
    await chooseManualRange()

    expect(startInput()).toHaveValue('8')
    expect(
      within(rangeSection()).queryByText(/시작 회차는/),
    ).not.toBeInTheDocument()
    expect(launchButton()).toBeEnabled()
  })

  it('이미 회차를 만들어둔 작품에서도 온보딩을 고를 수 있다', async () => {
    await renderFormFor(7)

    await userEvent.click(screen.getByRole('radio', { name: /Onboarding/ }))

    expect(screen.getByRole('radio', { name: /Onboarding/ })).toBeChecked()
    expect(screen.getByRole('radio', { name: /Onboarding/ })).toBeEnabled()
  })

  it('지정 범위가 만들어둔 회차와 겹치면 건너뛰기 안내를 보인다', async () => {
    await renderFormFor(12)
    await chooseManualRange()
    await retype(startInput(), '1')
    await retype(endInput(), '10')

    expect(
      within(rangeSection()).getByText(
        '이미 만들어둔 회차는 건너뛰고, 아직 만들지 못했거나 입력이 바뀐 부분만 다시 만듭니다',
      ),
    ).toBeInTheDocument()
  })

  it('만들어둔 회차 뒤에서 시작하는 범위에는 건너뛰기 안내가 없다', async () => {
    await renderFormFor(12)
    await chooseManualRange()
    await retype(startInput(), '13')
    await retype(endInput(), '20')

    expect(
      within(rangeSection()).queryByText(
        '이미 만들어둔 회차는 건너뛰고, 아직 만들지 못했거나 입력이 바뀐 부분만 다시 만듭니다',
      ),
    ).not.toBeInTheDocument()
  })

  it('증분 자동 결정에는 건너뛰기 안내가 없다', async () => {
    await renderFormFor(12)

    expect(
      within(rangeSection()).queryByText(
        '이미 만들어둔 회차는 건너뛰고, 아직 만들지 못했거나 입력이 바뀐 부분만 다시 만듭니다',
      ),
    ).not.toBeInTheDocument()
  })

  it('작품 선택 목록은 폼과 무관하게 그대로 서 있다', async () => {
    await renderFormFor(7)

    expect(
      within(screen.getByRole('region', { name: '작품 선택 목록' })).getByRole(
        'textbox',
        { name: '작품 검색' },
      ),
    ).toBeEnabled()
  })
})
