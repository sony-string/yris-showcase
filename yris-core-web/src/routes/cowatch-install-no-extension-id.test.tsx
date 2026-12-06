import { beforeAll, describe, expect, it, vi } from 'vitest'
import { screen } from '@testing-library/react'
import { setMockSignedIn } from '@/mocks/handlers'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import { givenReadyExtension } from '@/test/fake-extension'
import { storeUrl } from '@/lib/cowatch-extension-update'
import type * as CowatchLaunch from '@/lib/cowatch-launch'
import ko from '@/locales/ko.json'

/**
 * 확장 ID가 비어 있는 빌드의 설치 안내(SPEC-FDH-234-web-install §4 · LD-7).
 *
 * ID는 빌드 상수라 환경 변수 주입으로는 바꿀 수 없어 이 파일에서만 모듈을 덮는다(나머지 값은 원본).
 */

vi.mock('@/lib/cowatch-launch', async (importOriginal) => ({
  ...(await importOriginal<typeof CowatchLaunch>()),
  COWATCH_EXTENSION_ID: '',
}))

beforeAll(async () => {
  await preloadCowatchRoutes()
})

describe('확장 ID 비어 있음', () => {
  // #23
  it('확장 ID가 비면 스토어 주소가 없고 설치 필요 화면에 스토어 버튼을 그리지 않는다', async () => {
    givenReadyExtension()
    setMockSignedIn(true)
    await renderApp({ initialPath: '/cowatch/install?reason=missing' })

    expect(storeUrl()).toBeNull()
    expect(
      await screen.findByRole('heading', {
        level: 1,
        name: ko['cowatch.install.missing.title'],
      }),
    ).toBeVisible()
    expect(
      screen.getByRole('button', {
        name: ko['cowatch.install.missing.recheck'],
      }),
    ).toBeVisible()
    expect(
      screen.queryByRole('link', { name: ko['cowatch.install.store'] }),
    ).not.toBeInTheDocument()
  })
})
