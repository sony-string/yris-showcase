import { screen, within } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import type { Language } from '@/lib/i18n'
import { setMatchingMediaQueries } from '@/test/match-media'
import { renderApp } from '@/test/test-utils'
import { LANDING_NARROW_QUERY } from '@/lib/landing-layout'

/**
 * 랜딩(/landing) 고지 모음 — 실제 작품 이미지·예시 수치·확장 프로그램이 하는 일을 섹션마다 붙이지 않고 페이지
 * 맨 끝(푸터 바로 위) 「참고」 목록 하나에 모은다. 문장 근거는 `temp/landing/R7-notes.md`(약관 제13·14·21·22조,
 * 처리방침 제9항, 확장 코드). Netflix·TVING·쿠팡플레이와 제휴 관계가 없다는 고지는 푸터가 맡는다.
 */

const NOTE = {
  scenes:
    '장면 이미지(출처 TMDB)는 이해를 돕기 위한 예시이고, 모든 권리는 각 작품의 권리자에게 있어요.',
  works:
    '화면의 작품명과 이미지는 실제 작품의 것이고, Yris는 해당 작품·제작사와 무관해요.',
  activity: '채팅·시청 인원 등 활동 수치는 모두 예시예요.',
  extension:
    '확장 프로그램은 Netflix·TVING·쿠팡플레이 재생 화면에서 재생 위치와 상태를 읽고, 방장에 맞춰 재생하거나 멈추고 위치를 옮겨요.',
  noStore:
    '화면의 글자(자막 포함)는 읽지 않고, 영상과 자막은 저장하거나 제공하지 않아요.',
} as const

const CONTACT_EMAIL = 'yris.anime@gmail.com'
const CONTACT = `권리자 요청은 ${CONTACT_EMAIL}으로 받아요.`

async function renderLanding(language: Language = 'ko') {
  await renderApp({ initialPath: '/landing', language })
  const regions = within(screen.getByRole('main')).getAllByRole('region')
  return function region(id: string): HTMLElement {
    const found = regions.find((item) => item.id === id)
    if (found === undefined) throw new Error(`#${id} 영역이 없다`)
    return found
  }
}

/** 「참고」 목록 — 제목 바로 뒤의 `<ul>`. */
function notesIn(scope: HTMLElement, title = '참고'): HTMLElement {
  const list = within(scope).getByText(title).nextElementSibling
  if (!(list instanceof HTMLUListElement)) throw new Error('참고 목록이 없다')
  return list
}

function itemTexts(list: HTMLElement): string[] {
  return within(list)
    .getAllByRole('listitem')
    .map((item) => item.textContent ?? '')
}

describe('랜딩 고지 모음', () => {
  it('PC 구성은 마무리 끝에 「참고」 목록 하나만 둔다 — 장면 이미지·작품·활동 수치·확장 프로그램·저장 안 함·권리자 요청 순서이고, 다른 섹션에는 고지가 없다', async () => {
    const region = await renderLanding()
    const closing = region('closing')

    const list = notesIn(closing)

    expect(itemTexts(list)).toEqual([
      NOTE.scenes,
      NOTE.works,
      NOTE.activity,
      NOTE.extension,
      NOTE.noStore,
      CONTACT,
    ])
    expect(
      within(list).getByRole('link', { name: CONTACT_EMAIL }),
    ).toHaveAttribute('href', `mailto:${CONTACT_EMAIL}`)
    // 같은 문장은 페이지 본문에 한 번만 나온다.
    const main = screen.getByRole('main')
    for (const sentence of Object.values(NOTE)) {
      expect(main.textContent?.split(sentence)).toHaveLength(2)
    }
    for (const id of ['hero', 'guide', 'cowatch']) {
      expect(within(region(id)).queryByText('참고')).not.toBeInTheDocument()
    }
    // 마무리 갈래 상자 밖, 맨 뒤다.
    for (const choice of within(closing).getAllByRole('article')) {
      expect(choice).not.toContainElement(list)
    }
  })

  it('Netflix·TVING·쿠팡플레이와 제휴 관계가 없다는 고지는 본문에 두지 않고 푸터가 맡는다', async () => {
    await renderLanding()

    expect(screen.getByRole('main')).not.toHaveTextContent(
      /Netflix·TVING·쿠팡플레이와 제휴·후원·승인/,
    )
    expect(screen.getByRole('contentinfo')).toHaveTextContent(
      /Netflix·TVING·쿠팡플레이와 제휴·후원·승인 관계가 없습니다/,
    )
  })

  it('모바일 구성은 맨 끝 같이보기 카드 아래에 장면 이미지·작품·권리자 요청 세 줄을 둔다', async () => {
    setMatchingMediaQueries([LANDING_NARROW_QUERY])
    const region = await renderLanding()

    expect(itemTexts(notesIn(region('cowatch')))).toEqual([
      NOTE.scenes,
      NOTE.works,
      CONTACT,
    ])
    for (const id of ['hero', 'guide', 'closing']) {
      expect(within(region(id)).queryByText('참고')).not.toBeInTheDocument()
    }
  })

  it('영어 화면에는 같은 자리에 「Notes」 목록이 영어로 나온다', async () => {
    const region = await renderLanding('en')

    const list = notesIn(region('closing'), 'Notes')

    expect(list).toHaveTextContent(/Scene images \(source: TMDB\)/)
    expect(list).toHaveTextContent(/plays, pauses, or seeks to match the host/)
    expect(
      within(list).getByRole('link', { name: CONTACT_EMAIL }),
    ).toHaveAttribute('href', `mailto:${CONTACT_EMAIL}`)
  })
})
