import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { http, HttpResponse } from 'msw'
import {
  countOpenSourceFactCommands,
  resetFactMocks,
} from '@/mocks/fact-handlers'
import { resetOverviewMocks } from '@/mocks/handlers'
import { server } from '@/mocks/server'
import { factPageSchema } from '@/schemas/fact-list'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 원천 사실 목록 — 고치기 폼·지우기·대신 안내·쓰기 오류(SPEC 케이스 17~33).
 */

const FACTS = '/anime/12/facts'
const EREN = 'character-graph-characters-1'
const EREN_7 = '7화 · 인물 관계도 · Eren Yeager 사실'
const MIKASA_RELATION = 'Mikasa Ackerman (미카사 아커만)'
const REINER_RELATION = 'Reiner Braun (라이너 브라운)'

async function digestsOf(subject: string, episode: number) {
  const response = await fetch(
    `http://localhost/v1/anime/12/facts?subject=${subject}`,
  )
  const page = factPageSchema.parse(await response.json())
  const fact = page.subjects[0].facts.find((item) => item.episode === episode)
  if (!fact) throw new Error('fact not found')
  return fact.itemDigests
}

/** 쓰기 요청 본문을 모으면서 목으로 흘려보낸다. */
function spyWrites() {
  const bodies: unknown[] = []
  server.events.on('request:start', async ({ request }) => {
    if (
      /\/facts\/(corrections|removals)$/.test(new URL(request.url).pathname)
    ) {
      bodies.push(await request.clone().json())
    }
  })
  return bodies
}

async function openEdit(
  subject = EREN,
  card = EREN_7,
  name = '7화 Eren Yeager',
) {
  await renderAppWithSession({ initialPath: `${FACTS}?subject=${subject}` })
  const article = await screen.findByRole('article', { name: card })
  await userEvent.click(
    within(article).getByRole('button', { name: `${name} 고치기` }),
  )
  return screen.findByRole('dialog')
}

const group = (dialog: HTMLElement, name: string) =>
  within(dialog).getByRole('group', { name })

beforeEach(() => {
  resetFactMocks()
  resetOverviewMocks()
  server.events.removeAllListeners()
})

describe('사실 고치기 폼', () => {
  it('다른 어드민의 대기 고치기가 걸린 관계는 대기 값에서 시작하고 그 행위자를 보인다', async () => {
    const dialog = await openEdit()

    const reiner = group(dialog, REINER_RELATION)
    expect(within(reiner).getByText('대기 중 · admin-example2')).toBeInTheDocument()
    expect(
      within(reiner).getByRole('combobox', { name: '감정' }),
    ).toHaveTextContent('적대')
    expect(
      within(group(dialog, MIKASA_RELATION)).getByRole('combobox', {
        name: '감정',
      }),
    ).toHaveTextContent('호감')
  })

  it('관계 종류 여럿·감정 하나를 한국어 이름표로 고르면 요청에 영어 코드가 실린다', async () => {
    const bodies = spyWrites()
    const digests = await digestsOf(EREN, 7)
    const dialog = await openEdit()
    const mikasa = group(dialog, MIKASA_RELATION)

    await userEvent.click(
      within(mikasa).getByRole('combobox', { name: /관계 종류/ }),
    )
    await userEvent.click(await screen.findByRole('option', { name: '동료' }))
    await userEvent.click(
      within(mikasa).getByRole('combobox', { name: '감정' }),
    )
    await userEvent.click(await screen.findByRole('option', { name: '적대' }))
    await userEvent.click(
      within(dialog).getByRole('button', { name: '저장 (항목 1개)' }),
    )

    await waitFor(() => {
      expect(bodies).toStrictEqual([
        {
          fact: {
            episode: 7,
            block: 'character-graph',
            foldKey: EREN,
            ordinal: 1,
          },
          items: [
            {
              path: 'characters.0.relations.0',
              digest: digests['characters.0.relations.0'],
              fields: {
                typeTag: ['family', 'guardian', 'colleague'],
                lineTag: 'Hostility',
              },
            },
          ],
        },
      ])
    })
  })

  it('참조 값은 등록 이름을 읽기 전용으로 보이고 입력 칸이 없다', async () => {
    const dialog = await openEdit()
    const reiner = group(dialog, REINER_RELATION)

    expect(
      within(reiner).getByText('라이너 브라운 (Reiner Braun)'),
    ).toBeInTheDocument()
    expect(
      within(reiner).getByText(
        '참조 값은 고칠 수 없습니다 — 틀리면 이 항목을 지우세요',
      ),
    ).toBeInTheDocument()
    expect(
      within(reiner).queryByRole('textbox', { name: /상대 인물/ }),
    ).not.toBeInTheDocument()
  })

  it('한글이 섞인 값은 그 칸에 사유를 보이고 요청을 보내지 않는다', async () => {
    const bodies = spyWrites()
    const dialog = await openEdit()
    const character = group(dialog, 'Eren Yeager (엘런 예거)')

    await userEvent.type(
      within(character).getByRole('textbox', { name: '설명 (필수)' }),
      ' 거인',
    )
    await userEvent.click(
      within(dialog).getByRole('button', { name: '저장 (항목 1개)' }),
    )

    expect(within(dialog).getByRole('alert')).toHaveTextContent(
      '확인할 칸이 1곳 있습니다',
    )
    expect(
      within(character).getByText('원천 사실은 영어로 적어 주세요'),
    ).toBeInTheDocument()
    expect(bodies).toStrictEqual([])
  })

  it('두 관계를 고치면 한 요청에 두 항목을 지문과 바꾼 칸·대기 칸만으로 싣는다', async () => {
    const bodies = spyWrites()
    const digests = await digestsOf(EREN, 7)
    const dialog = await openEdit()

    await userEvent.click(
      within(group(dialog, MIKASA_RELATION)).getByRole('combobox', {
        name: '감정',
      }),
    )
    await userEvent.click(await screen.findByRole('option', { name: '적대' }))
    const reinerDescription = within(group(dialog, REINER_RELATION)).getByRole(
      'textbox',
      {
        name: '관계 설명 (필수)',
      },
    )
    await userEvent.clear(reinerDescription)
    await userEvent.type(reinerDescription, 'Rivals in training.')
    await userEvent.click(
      within(dialog).getByRole('button', { name: '저장 (항목 2개)' }),
    )

    await waitFor(() => {
      expect(bodies).toStrictEqual([
        {
          fact: {
            episode: 7,
            block: 'character-graph',
            foldKey: EREN,
            ordinal: 1,
          },
          items: [
            {
              path: 'characters.0.relations.0',
              digest: digests['characters.0.relations.0'],
              fields: { lineTag: 'Hostility' },
            },
            {
              path: 'characters.0.relations.1',
              digest: digests['characters.0.relations.1'],
              fields: {
                description: 'Rivals in training.',
                lineTag: 'Hostility',
              },
            },
          ],
        },
      ])
    })
  })

  it('서버가 둘째 항목을 거절하면 창 안에 알리고 대기 명령은 그대로다', async () => {
    let rulesRequests = 0
    server.events.on('request:start', ({ request }) => {
      if (request.url.endsWith('/v1/fact-field-rules')) rulesRequests += 1
    })
    server.use(
      http.post('*/v1/anime/:animeId/facts/corrections', () =>
        HttpResponse.json(
          {
            type: 'field-not-editable',
            title: 'field-not-editable',
            status: 400,
          },
          { status: 400 },
        ),
      ),
    )
    const dialog = await openEdit()
    const before = rulesRequests

    await userEvent.click(
      within(group(dialog, MIKASA_RELATION)).getByRole('combobox', {
        name: '감정',
      }),
    )
    await userEvent.click(await screen.findByRole('option', { name: '적대' }))
    await userEvent.click(
      within(dialog).getByRole('button', { name: '저장 (항목 1개)' }),
    )

    expect(
      await within(dialog).findByText(
        '고칠 수 없는 필드나 목록 밖 값이 있습니다 — 필드 규칙을 다시 불러왔습니다',
      ),
    ).toBeInTheDocument()
    await waitFor(() => {
      expect(rulesRequests).toBeGreaterThan(before)
    })
    expect(countOpenSourceFactCommands(12)).toBe(4)
  })

  it('대기 값을 지금 값으로 되돌리면 되돌림으로 보이고 저장 뒤 되돌렸다고 알린다', async () => {
    const dialog = await openEdit()
    const reiner = group(dialog, REINER_RELATION)

    await userEvent.click(
      within(reiner).getByRole('combobox', { name: '감정' }),
    )
    await userEvent.click(await screen.findByRole('option', { name: '중립' }))

    expect(
      within(reiner).getByText('되돌림 — 대기 명령만 거둡니다'),
    ).toBeInTheDocument()

    await userEvent.click(
      within(dialog).getByRole('button', { name: '저장 (항목 1개)' }),
    )

    expect(
      await screen.findByText('되돌렸습니다 — 대기 명령 1건을 거두었습니다'),
    ).toBeInTheDocument()
  })

  it('남의 대기 명령과 겹치면 저장 전에 대신한다고 알리고 저장 뒤 대신한 수를 알린다', async () => {
    const dialog = await openEdit()
    const description = within(group(dialog, REINER_RELATION)).getByRole(
      'textbox',
      {
        name: '관계 설명 (필수)',
      },
    )

    await userEvent.type(description, ' Later rivals.')

    expect(
      within(dialog).getByText(/admin-example2의 명령을 대신합니다/),
    ).toBeInTheDocument()

    await userEvent.click(
      within(dialog).getByRole('button', { name: '저장 (항목 1개)' }),
    )

    expect(
      await screen.findByText(
        '명령 1건을 올렸습니다 — 「사실만 반영」 또는 다음 반영 실행에서 처리됩니다 · 다른 어드민 명령 1건을 대신했습니다',
      ),
    ).toBeInTheDocument()
  })

  it('사실이 그사이 바뀌었으면 창을 닫고 다시 읽은 뒤 알린다', async () => {
    server.use(
      http.post('*/v1/anime/:animeId/facts/corrections', () =>
        HttpResponse.json(
          { type: 'fact-not-found', title: 'fact-not-found', status: 404 },
          { status: 404 },
        ),
      ),
    )
    const dialog = await openEdit()

    await userEvent.type(
      within(group(dialog, REINER_RELATION)).getByRole('textbox', {
        name: '관계 설명 (필수)',
      }),
      ' x',
    )
    await userEvent.click(
      within(dialog).getByRole('button', { name: '저장 (항목 1개)' }),
    )

    expect(
      await screen.findByText(
        '사실이 그사이 바뀌어 저장하지 않았습니다 — 다시 불러왔으니 확인한 뒤 다시 고치세요',
      ),
    ).toBeInTheDocument()
    await waitFor(() => {
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    })
  })

  it('같은 키 둘이라는 거절은 창 안에 알리고 창을 지킨다', async () => {
    server.use(
      http.post('*/v1/anime/:animeId/facts/corrections', () =>
        HttpResponse.json(
          { type: 'fact-ambiguous', title: 'fact-ambiguous', status: 409 },
          { status: 409 },
        ),
      ),
    )
    const dialog = await openEdit()

    await userEvent.type(
      within(group(dialog, REINER_RELATION)).getByRole('textbox', {
        name: '관계 설명 (필수)',
      }),
      ' x',
    )
    await userEvent.click(
      within(dialog).getByRole('button', { name: '저장 (항목 1개)' }),
    )

    expect(
      await within(dialog).findByText(
        /같은 대상 키 사실이 이 회차에 둘 이상이라/,
      ),
    ).toBeInTheDocument()
  })

  it('같은 키 사실은 고치기가 꺼지고 지우기는 대상 전체만 켜진다', async () => {
    await renderAppWithSession({
      initialPath: `${FACTS}?subject=clue-board-clue-2`,
    })
    const article = await screen.findByRole('article', {
      name: '3화 · 단서 정리 · The colossal footprint 사실 · 순번 1',
    })

    expect(
      within(article).getByRole('button', {
        name: '3화 The colossal footprint 1번 고치기',
      }),
    ).toBeDisabled()
    expect(
      within(article).getByText(
        '같은 대상 키 사실이 이 회차에 2개 — 고치기·회차/항목 삭제 불가, 대상 전체 삭제만 됩니다',
      ),
    ).toBeInTheDocument()

    await userEvent.click(
      within(article).getByRole('button', {
        name: '3화 The colossal footprint 1번 사실 지우기',
      }),
    )
    const dialog = await screen.findByRole('dialog')

    expect(
      within(dialog).getByRole('radio', { name: /이 항목만/ }),
    ).toBeDisabled()
    expect(
      within(dialog).getByRole('radio', { name: /이 회차 사실 전체/ }),
    ).toBeDisabled()
    expect(
      within(dialog).getByRole('radio', { name: /이 대상 전체/ }),
    ).toBeChecked()
  })

  it('다시 맞붙은 교전 키 사실은 고치기·지우기가 모두 꺼지고 재개전 사유를 보인다', async () => {
    await renderAppWithSession({
      initialPath: `${FACTS}?subject=${encodeURIComponent('battle-record-battle-0#2')}`,
    })
    const article = await screen.findByRole('article', {
      name: '8화 · 전투 기록 · Battle of Trost (rematch) 사실',
    })

    expect(
      within(article).getByText(
        '다시 맞붙은 교전 키라 사실 목록에서 고치거나 지울 수 없습니다',
      ),
    ).toBeInTheDocument()
    expect(
      within(article).getByRole('button', {
        name: '8화 Battle of Trost (rematch) 고치기',
      }),
    ).toBeDisabled()
    expect(
      within(article).getByRole('button', {
        name: '8화 Battle of Trost (rematch) 사실 지우기',
      }),
    ).toBeDisabled()
    expect(
      within(article).getByRole('button', {
        name: '8화 전투 1 지우기',
      }),
    ).toBeDisabled()
  })
})

describe('사실 지우기', () => {
  async function openItemRemoval(itemName: string) {
    await renderAppWithSession({ initialPath: `${FACTS}?subject=${EREN}` })
    const article = await screen.findByRole('article', { name: EREN_7 })
    await userEvent.click(
      within(article).getByRole('button', { name: `7화 ${itemName} 지우기` }),
    )
    return screen.findByRole('dialog')
  }

  it('항목 줄에서 열면 세 단위·사유 필수·확인 단계를 거쳐 항목 경로와 지문을 싣는다', async () => {
    const bodies = spyWrites()
    const digests = await digestsOf(EREN, 7)
    const dialog = await openItemRemoval(REINER_RELATION)

    expect(within(dialog).getAllByRole('radio')).toHaveLength(3)
    expect(
      within(dialog).getByRole('radio', { name: /이 항목만/ }),
    ).toBeChecked()

    await userEvent.click(
      within(dialog).getByRole('button', { name: '삭제 확인' }),
    )
    expect(
      within(dialog).getByText('지우는 사유를 입력해야 합니다'),
    ).toBeInTheDocument()

    await userEvent.type(
      within(dialog).getByRole('textbox', { name: '사유 (필수)' }),
      '잘못 추출',
    )
    await userEvent.click(
      within(dialog).getByRole('button', { name: '삭제 확인' }),
    )
    await userEvent.click(
      within(dialog).getByRole('button', { name: '확인하고 지우기' }),
    )

    await waitFor(() => {
      expect(bodies).toStrictEqual([
        {
          unit: 'item',
          fact: {
            episode: 7,
            block: 'character-graph',
            foldKey: EREN,
            ordinal: 1,
          },
          itemPath: 'characters.0.relations.1',
          itemDigest: digests['characters.0.relations.1'],
          reason: '잘못 추출',
        },
      ])
    })
  })

  it('지우면 배열이 비는 항목은 이 항목만이 꺼지고 더 큰 단위를 안내한다', async () => {
    const dialog = await openItemRemoval('Eren Yeager (엘런 예거)')

    expect(
      within(dialog).getByRole('radio', { name: /이 항목만/ }),
    ).toBeDisabled()
    expect(
      within(dialog).getByRole('radio', { name: /이 회차 사실 전체/ }),
    ).toBeChecked()
    expect(
      within(dialog).getByText(
        /이 항목을 지우면 인물가 비어 사실이 껍데기가 됩니다 — 「이 회차 사실 전체」나 「이 대상 전체」로 지우세요/,
      ),
    ).toBeInTheDocument()
  })

  it('필수 블록의 사실이 0이 되는 회차 사실 삭제는 경고하되 지운다', async () => {
    await renderAppWithSession({ initialPath: `${FACTS}?subject=${EREN}` })
    const article = await screen.findByRole('article', { name: EREN_7 })
    await userEvent.click(
      within(article).getByRole('button', {
        name: '7화 Eren Yeager 사실 지우기',
      }),
    )
    const dialog = await screen.findByRole('dialog')

    await userEvent.type(
      within(dialog).getByRole('textbox', { name: '사유 (필수)' }),
      '중복',
    )
    await userEvent.click(
      within(dialog).getByRole('button', { name: '삭제 확인' }),
    )

    expect(
      within(dialog).getByText(
        '이 삭제로 7화 인물 관계도의 원천 사실이 하나도 남지 않습니다 — 그 회차 가이드에서 이 블록이 비게 됩니다(막지는 않습니다)',
      ),
    ).toBeInTheDocument()

    await userEvent.click(
      within(dialog).getByRole('button', { name: '확인하고 지우기' }),
    )

    expect(await screen.findByText(/명령 1건을 올렸습니다/)).toBeInTheDocument()
  })

  it('전투 기록 회차 사실 삭제는 교전 번호가 당겨질 수 있다고 안내한다', async () => {
    await renderAppWithSession({
      initialPath: `${FACTS}?subject=battle-record-battle-0`,
    })
    const article = await screen.findByRole('article', {
      name: '6화 · 전투 기록 · Battle of Trost 사실',
    })
    await userEvent.click(
      within(article).getByRole('button', {
        name: '6화 Battle of Trost 사실 지우기',
      }),
    )
    const dialog = await screen.findByRole('dialog')
    await userEvent.type(
      within(dialog).getByRole('textbox', { name: '사유 (필수)' }),
      '중복',
    )
    await userEvent.click(
      within(dialog).getByRole('button', { name: '삭제 확인' }),
    )

    expect(
      within(dialog).getByText(
        '이 전투의 뒤 교전 번호가 당겨질 수 있습니다 — 블록 뷰의 교전 카드 번호가 바뀝니다',
      ),
    ).toBeInTheDocument()
  })

  it('하한 경합으로 거절되면 1단계로 돌아가 이 항목만을 끈다', async () => {
    server.use(
      http.post('*/v1/anime/:animeId/facts/removals', () =>
        HttpResponse.json(
          { type: 'item-removal-below-bound', title: 'x', status: 409 },
          { status: 409 },
        ),
      ),
    )
    const dialog = await openItemRemoval(MIKASA_RELATION)
    await userEvent.type(
      within(dialog).getByRole('textbox', { name: '사유 (필수)' }),
      '중복',
    )
    await userEvent.click(
      within(dialog).getByRole('button', { name: '삭제 확인' }),
    )

    await userEvent.click(
      within(dialog).getByRole('button', { name: '확인하고 지우기' }),
    )

    expect(
      await within(dialog).findByRole('radio', { name: /이 항목만/ }),
    ).toBeDisabled()
    expect(within(dialog).getByRole('alert')).toHaveTextContent(
      '이 항목을 지우면 사실이 비게 됩니다 — 「이 회차 사실 전체」나 「이 대상 전체」로 지우세요',
    )
  })

  it('수집 곡이 든 대상 전체 삭제가 거절되면 삽입곡 링크 탭으로 안내한다', async () => {
    await renderAppWithSession({
      initialPath: `${FACTS}?subject=music-releases-music-0`,
    })
    const article = await screen.findByRole('article', {
      name: '1화 · 삽입곡 정리 · Guren no Yumiya 사실',
    })
    await userEvent.click(
      within(article).getByRole('button', {
        name: '1화 Guren no Yumiya 사실 지우기',
      }),
    )
    const dialog = await screen.findByRole('dialog')
    await userEvent.click(
      within(dialog).getByRole('radio', { name: /이 대상 전체/ }),
    )
    await userEvent.type(
      within(dialog).getByRole('textbox', { name: '사유 (필수)' }),
      '잘못 추출',
    )
    await userEvent.click(
      within(dialog).getByRole('button', { name: '삭제 확인' }),
    )
    await userEvent.click(
      within(dialog).getByRole('button', { name: '확인하고 지우기' }),
    )

    expect(
      await within(dialog).findByText(
        '이 대상에 곡 목록에서 수집된 삽입곡 사실이 있어 지울 수 없습니다 — 삽입곡 링크 탭에서 다루세요',
      ),
    ).toBeInTheDocument()
  })

  it('회차 필터 중 대상 전체 삭제는 2단계에서 전 회차를 받아 경고를 계산한다', async () => {
    const urls: URL[] = []
    server.events.on('request:start', ({ request }) => {
      const url = new URL(request.url)
      if (url.pathname.endsWith('/facts')) urls.push(url)
    })
    await renderAppWithSession({
      initialPath: `${FACTS}?episode=7&subject=${EREN}`,
    })
    const article = await screen.findByRole('article', { name: EREN_7 })
    await userEvent.click(
      within(article).getByRole('button', {
        name: '7화 Eren Yeager 사실 지우기',
      }),
    )
    const dialog = await screen.findByRole('dialog')
    await userEvent.click(
      within(dialog).getByRole('radio', { name: /이 대상 전체/ }),
    )
    await userEvent.type(
      within(dialog).getByRole('textbox', { name: '사유 (필수)' }),
      '중복',
    )
    await userEvent.click(
      within(dialog).getByRole('button', { name: '삭제 확인' }),
    )

    expect(
      await within(dialog).findByText(
        /이 삭제로 3화 인물 관계도의 원천 사실이 하나도 남지 않습니다/,
      ),
    ).toBeInTheDocument()
    expect(
      within(dialog).getByText(/이 삭제로 12화 인물 관계도의/),
    ).toBeInTheDocument()
    expect(
      urls.some(
        (url) =>
          !url.searchParams.has('episode') &&
          url.searchParams.get('subject') === EREN,
      ),
    ).toBe(true)
  })
})
