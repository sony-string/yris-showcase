import { beforeAll, describe, expect, it } from 'vitest'
import { screen, within } from '@testing-library/react'
import { setMockSignedIn } from '@/mocks/handlers'
import { MOCK_ROOM_R1_ID, MOCK_ROOM_R2_ID } from '@/mocks/cowatch-rooms'
import { preloadCowatchRoutes, renderApp } from '@/test/test-utils'
import {
  givenReadyExtension,
  installTestExtension,
  setUserAgentData,
} from '@/test/fake-extension'
import { useAuthStore } from '@/stores/auth-store'
import ko from '@/locales/ko.json'

/**
 * 같이보기 화면의 한국어 줄바꿈 — 낱말 가운데서 끊지 않고(keep-all), 한 줄에 들어가지 않는 긴
 * 낱말(방 제목·주소 같은 붙여 쓴 문자열)만 아무 데서나 끊는다(overflow-wrap:anywhere).
 *
 * jsdom은 Tailwind를 적용하지 않아 계산된 줄바꿈을 볼 수 없다. 그래서 글씨가 두 규칙을 함께 거는
 * 같이보기 범위 안에 있는지와, 그 안에서 규칙을 되돌리는 `break-all`이 없는지를 본다. 실제 390 폭의
 * 줄바꿈과 가로 넘침은 브라우저 E2E가 본다.
 */

beforeAll(async () => {
  await preloadCowatchRoutes()
})

function expectKoreanLineBreaking(element: HTMLElement) {
  const scope = element.closest('.break-keep')
  expect(scope).not.toBeNull()
  expect(scope).toHaveClass('wrap-anywhere')
  expect(element.closest('.break-all')).toBeNull()
}

describe('같이보기 한국어 줄바꿈', () => {
  it('로비의 제목·카드 글씨는 낱말 단위로 줄을 바꾼다', async () => {
    await renderApp({ initialPath: '/cowatch' })

    expectKoreanLineBreaking(
      await screen.findByRole('heading', { name: ko['cowatch.lobby.title'] }),
    )
    const [card] = await screen.findAllByRole('article')
    expectKoreanLineBreaking(card as HTMLElement)
  })

  it('방 만들기 모달의 방 종류 설명·방장 종료 안내는 낱말 단위로 줄을 바꾼다', async () => {
    givenReadyExtension()
    setMockSignedIn(true)
    await renderApp({ initialPath: '/cowatch?create=1' })
    const dialog = await screen.findByRole('dialog')

    expectKoreanLineBreaking(
      within(dialog).getByRole('heading', { name: ko['cowatch.create.title'] }),
    )
    expectKoreanLineBreaking(
      within(dialog).getByText(ko['cowatch.create.visibility.publicHint']),
    )
    expectKoreanLineBreaking(
      within(dialog).getByText(ko['cowatch.create.hostEndNotice']),
    )
  })

  it('공개방 모달의 방 제목은 낱말 단위로 줄을 바꾸고 긴 낱말만 끊는다', async () => {
    setMockSignedIn(true)
    await renderApp({ initialPath: `/cowatch/rooms/${MOCK_ROOM_R1_ID}` })
    expectKoreanLineBreaking(
      within(await screen.findByRole('dialog')).getByRole('heading', {
        name: '진격의 거인 2기 같이 봐요',
      }),
    )
  })

  it('비번방 모달의 요약 상자 방 제목도 낱말 단위로 줄을 바꾼다', async () => {
    setMockSignedIn(true)
    await renderApp({ initialPath: `/cowatch/rooms/${MOCK_ROOM_R2_ID}` })
    const dialog = await screen.findByRole('dialog')
    expectKoreanLineBreaking(
      within(dialog).getByText(ko['cowatch.join.privateHint']),
    )
    for (const paragraph of within(dialog).getAllByText(/./, {
      selector: 'p',
    })) {
      expect(paragraph.closest('.break-all')).toBeNull()
    }
  })

  it('없는 방 화면의 안내는 낱말 단위로 줄을 바꾼다', async () => {
    setMockSignedIn(true)
    await renderApp({ initialPath: '/cowatch/rooms/not-a-room' })
    expectKoreanLineBreaking(
      within(await screen.findByRole('dialog')).getByRole('heading', {
        name: ko['cowatch.roomModal.notFound'],
      }),
    )
  })

  it('메인 배너 방 장의 글씨는 낱말 단위로 줄을 바꾼다', async () => {
    useAuthStore.getState().clear()
    await renderApp({ initialPath: '/' })

    const banner = await screen.findByRole('region', {
      name: ko['mainBanner.label'],
    })
    const [liveBadge] = await within(banner).findAllByText(
      ko['cowatch.room.live'],
    )
    expectKoreanLineBreaking(liveBadge as HTMLElement)
  })

  it('확장 설치 안내 화면은 낱말 단위로 줄을 바꾼다', async () => {
    setUserAgentData()
    installTestExtension({ kind: 'lastError' })
    await renderApp({ initialPath: '/cowatch/install?create=1&reason=missing' })

    expectKoreanLineBreaking(
      await screen.findByRole('heading', {
        name: ko['cowatch.install.missing.title'],
      }),
    )
  })
})
