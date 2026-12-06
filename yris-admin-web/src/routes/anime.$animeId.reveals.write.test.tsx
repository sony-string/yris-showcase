import { beforeEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import {
  addMockRevealRow,
  changeMockRevealRow,
  resetRevealMocks,
} from '@/mocks/reveal-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 공개 회차 탭 쓰기 — 저장 요청·저장 뒤 안내와 다시 읽기·충돌 합치기·묶음 사라짐·저장 실패·자동값으로
 * 되돌리기 (SPEC 케이스 17~24·30 일부).
 */

const TAB_PATH = '/anime/12/reveals'
const ZORO_REGISTRY = 'Roronoa Zoro · 롤로노아 조로'
const SAVE_PATH = '*/v1/anime/:animeId/name-reveals/:groupRef'

type User = ReturnType<typeof userEvent.setup>

async function openEditor(user: User, name: string) {
  await user.click(await screen.findByRole('button', { name: `${name} 수정` }))
  return screen.findByRole('group', { name: `${name} 수정 칸` })
}

async function setEpisode(
  user: User,
  editor: HTMLElement,
  label: string,
  value: string,
) {
  const input = within(editor).getByRole('textbox', {
    name: `${label} 공개 회차`,
  })
  await user.clear(input)
  await user.type(input, value)
}

/** 나미를 일괄 3화로 바꾸고 사유를 적는다. */
async function editNami(user: User) {
  const nami = await openEditor(user, '나미')
  const earlier = within(nami).getByRole('button', {
    name: '일괄 한 화 앞당기기',
  })
  await user.click(earlier)
  await user.click(earlier)
  await user.type(
    within(nami).getByRole('textbox', { name: '사유' }),
    '3화 자막',
  )
  return nami
}

function recordSaves() {
  const bodies: unknown[] = []
  server.use(
    http.put(SAVE_PATH, async ({ request }) => {
      bodies.push(await request.clone().json())
      return undefined
    }),
  )
  return bodies
}

function failSave(status: number, type: string, extension = {}) {
  server.use(
    http.put(SAVE_PATH, () =>
      HttpResponse.json({ type, status, ...extension }, { status }),
    ),
  )
}

describe('<RevealEditor /> 저장', () => {
  beforeEach(() => {
    resetRevealMocks()
  })

  it('일괄은 모든 줄을 바꿀 줄로, 표기별은 바꾼 줄만 change로 보낸다', async () => {
    const user = userEvent.setup()
    const bodies = recordSaves()
    await renderAppWithSession({ initialPath: TAB_PATH })

    const nami = await editNami(user)
    await user.click(within(nami).getByRole('button', { name: '저장' }))
    await screen.findByText(/^저장했습니다/)

    const zoro = await openEditor(user, '롤로노아 조로')
    await setEpisode(user, zoro, ZORO_REGISTRY, '1')
    await user.type(
      within(zoro).getByRole('textbox', { name: '사유' }),
      ' 1화 자막 ',
    )
    await user.click(within(zoro).getByRole('button', { name: '저장' }))
    await waitFor(() => {
      expect(bodies).toHaveLength(2)
    })

    expect(bodies).toStrictEqual([
      {
        reason: '3화 자막',
        rows: [
          {
            nameKey: 'registry:nami',
            seenRevealStart: 5,
            seenBasis: 'registry',
            change: true,
            revealStart: 3,
          },
          {
            nameKey: 'roster:나미',
            seenRevealStart: 5,
            seenBasis: 'link',
            change: true,
            revealStart: 3,
          },
        ],
      },
      {
        reason: '1화 자막',
        rows: [
          {
            nameKey: 'registry:zoro',
            seenRevealStart: 3,
            seenBasis: 'registry',
            change: true,
            revealStart: 1,
          },
          {
            nameKey: 'roster:롤로노아 조로',
            seenRevealStart: null,
            seenBasis: 'link',
            change: false,
            revealStart: null,
          },
          {
            nameKey: 'alias:해적 사냥꾼',
            seenRevealStart: 2,
            seenBasis: 'subtitle',
            change: false,
            revealStart: 2,
          },
        ],
      },
    ])
  })

  it('일괄을 들여다보고 돌아와 한 줄만 고쳐 저장하면 나머지 줄은 바꾸지 않은 지금 값으로 보낸다', async () => {
    const user = userEvent.setup()
    const bodies = recordSaves()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const zoro = await openEditor(user, '롤로노아 조로')

    await user.click(within(zoro).getByRole('radio', { name: '일괄' }))
    await user.click(within(zoro).getByRole('radio', { name: '표기별' }))
    await setEpisode(user, zoro, ZORO_REGISTRY, '1')
    await user.type(within(zoro).getByRole('textbox', { name: '사유' }), '1화')
    await user.click(within(zoro).getByRole('button', { name: '저장' }))
    await screen.findByText(/^저장했습니다/)

    expect(
      (
        bodies[0] as {
          rows: { change: boolean; revealStart: number | null }[]
        }
      ).rows.map((row) => [row.change, row.revealStart]),
    ).toStrictEqual([
      [true, 1],
      [false, null],
      [false, 2],
    ])
  })

  it('일괄은 값이 이미 같은 줄도 바꿀 줄로 보내 그 값으로 고정한다', async () => {
    const user = userEvent.setup()
    const bodies = recordSaves()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const zoro = await openEditor(user, '롤로노아 조로')

    await user.click(within(zoro).getByRole('radio', { name: '일괄' }))
    await setEpisode(user, zoro, '일괄', '3')
    await user.type(within(zoro).getByRole('textbox', { name: '사유' }), '3화')
    await user.click(within(zoro).getByRole('button', { name: '저장' }))
    await screen.findByText(/^저장했습니다/)

    expect(bodies).toHaveLength(1)
    expect(
      (
        bodies[0] as { rows: { change: boolean; revealStart: number }[] }
      ).rows.map((row) => [row.change, row.revealStart]),
    ).toStrictEqual([
      [true, 3],
      [true, 3],
      [true, 3],
    ])
  })

  it('저장하면 칸을 닫고 다시 볼 뷰 수와 반영 실행 링크를 담은 안내를 띄우고 다섯 자리를 다시 읽는다', async () => {
    const user = userEvent.setup()
    const { queryClient } = await renderAppWithSession({
      initialPath: TAB_PATH,
    })
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries')
    const zoro = await openEditor(user, '롤로노아 조로')

    await user.click(within(zoro).getByRole('radio', { name: '일괄' }))
    await setEpisode(user, zoro, '일괄', '1')
    await user.type(within(zoro).getByRole('textbox', { name: '사유' }), '1화')
    await user.click(within(zoro).getByRole('button', { name: '저장' }))

    const notice = await screen.findByText(/^저장했습니다/)
    expect(notice).toHaveAttribute('role', 'status')
    expect(notice).toHaveTextContent(
      '저장했습니다 · 챗봇은 바로 적용, 가이드는 반영 실행 때 다시 만듭니다 · 다시 볼 뷰 2개 — 블록 뷰에 표시됩니다',
    )
    expect(screen.getByRole('link', { name: '반영 실행 ↗' })).toHaveAttribute(
      'href',
      '/anime/12/overviews',
    )
    expect(
      screen.queryByRole('group', { name: '롤로노아 조로 수정 칸' }),
    ).not.toBeInTheDocument()
    const keys = invalidate.mock.calls.map(([filters]) => filters?.queryKey)
    for (const key of [
      ['anime', 12, 'name-reveals'],
      ['anime', 12, 'rebuild-pending'],
      ['views', '12'],
      ['view'],
      ['anime', '12', 'activities', 'reveals'],
    ]) {
      expect(keys).toContainEqual(key)
    }
    expect(
      await within(
        await screen.findByRole('row', { name: /롤로노아 조로/ }),
      ).findByText(/^직접 고침 · admin-example/),
    ).toBeInTheDocument()
  })

  it('충돌이면 칸을 지키고 지금 값과 새 줄을 합쳐 「방금 바뀜」을 단 뒤 다시 저장하면 된다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const zoro = await openEditor(user, '롤로노아 조로')
    await setEpisode(user, zoro, ZORO_REGISTRY, '1')
    const reason = within(zoro).getByRole('textbox', { name: '사유' })
    await user.type(reason, '1화 자막')

    changeMockRevealRow('character:zoro', 'alias:해적 사냥꾼', {
      revealStart: 4,
      basis: 'manual',
      pinned: true,
      lastHumanActor: 'admin-example2',
      lastHumanAt: '2026-10-27T09:00:00Z',
    })
    addMockRevealRow('character:zoro', {
      nameKey: 'subtitle:조로',
      kind: 'person',
      role: 'subtitle',
      source: 'subtitle',
      surfaces: ['조로 씨'],
      displayKo: null,
      revealStart: 2,
      basis: 'subtitle',
      pinned: false,
      lastHumanActor: null,
      lastHumanAt: null,
      recheck: false,
      recheckSurfaces: [],
      recheckReleasedRevealStart: null,
      maskedCount: 0,
      maskPending: false,
    })
    await user.click(within(zoro).getByRole('button', { name: '저장' }))

    expect(await within(zoro).findByRole('alert')).toHaveTextContent(
      '다른 어드민이 방금 바꿨습니다 — 지금 값을 확인하고 다시 저장하세요',
    )
    const lines = within(zoro).getByRole('table', { name: '공개 회차 줄' })
    const alias = within(lines).getByRole('row', { name: /^해적 사냥꾼/ })
    expect(within(alias).getByText('4화')).toBeInTheDocument()
    expect(within(alias).getByText('방금 바뀜')).toBeInTheDocument()
    expect(
      within(lines).getByRole('row', { name: /^조로 씨/ }),
    ).toBeInTheDocument()
    expect(
      within(zoro).getByRole('textbox', { name: `${ZORO_REGISTRY} 공개 회차` }),
    ).toHaveValue('1')
    expect(reason).toHaveValue('1화 자막')
    // 목록 줄도 다시 읽어 수정 칸의 새 현재값(다른 어드민의 직접 고침)과 맞춘다.
    expect(
      await within(
        screen.getByRole('row', { name: /Roronoa Zoro · 표기 [0-9]+개/ }),
      ).findByText(/^직접 고침 · admin-example2/),
    ).toBeInTheDocument()

    await user.click(within(zoro).getByRole('button', { name: '저장' }))

    expect(await screen.findByText(/^저장했습니다/)).toBeInTheDocument()
  })

  it('충돌 응답의 줄을 읽을 수 없으면 상세를 다시 읽고 안내를 보인다', async () => {
    const user = userEvent.setup()
    let detailReads = 0
    server.use(
      http.get('*/v1/anime/:animeId/name-reveals/:groupRef', () => {
        detailReads += 1
        return undefined
      }),
    )
    failSave(409, 'reveal-conflict', { rows: 'broken' })
    await renderAppWithSession({ initialPath: TAB_PATH })
    const nami = await editNami(user)
    const readsBefore = detailReads

    await user.click(within(nami).getByRole('button', { name: '저장' }))

    expect(await within(nami).findByRole('alert')).toHaveTextContent(
      '다른 어드민이 방금 바꿨습니다',
    )
    expect(detailReads).toBe(readsBefore + 1)
  })

  it.each([
    [404, 'not-found', '이름 묶음이 바뀌었습니다 — 목록을 다시 불러왔습니다'],
    [400, 'reveal-not-editable', '고칠 수 없는 이름입니다'],
  ])(
    '%s %s이면 칸을 닫고 목록을 다시 읽고 그 줄 자리에 안내를 보인다',
    async (status, type, message) => {
      const user = userEvent.setup()
      let listReads = 0
      server.use(
        http.get('*/v1/anime/:animeId/name-reveals', () => {
          listReads += 1
          return undefined
        }),
      )
      failSave(status, type)
      await renderAppWithSession({ initialPath: TAB_PATH })
      const nami = await editNami(user)
      const readsBefore = listReads

      await user.click(within(nami).getByRole('button', { name: '저장' }))

      expect(await screen.findByText(message)).toHaveAttribute('role', 'status')
      expect(
        screen.queryByRole('group', { name: '나미 수정 칸' }),
      ).not.toBeInTheDocument()
      await waitFor(() => {
        expect(listReads).toBeGreaterThan(readsBefore)
      })
    },
  )

  it.each([['502'], ['네트워크']])(
    '저장이 %s 실패면 칸을 지키고 다시 시도로 다시 보낸다',
    async (kind) => {
      const user = userEvent.setup()
      let failing = true
      server.use(
        http.put(SAVE_PATH, () => {
          if (!failing) return undefined
          return kind === '502'
            ? HttpResponse.json(
                { type: 'contract-unavailable', status: 502 },
                { status: 502 },
              )
            : HttpResponse.error()
        }),
      )
      await renderAppWithSession({ initialPath: TAB_PATH })
      const nami = await editNami(user)

      await user.click(within(nami).getByRole('button', { name: '저장' }))

      const alert = await within(nami).findByRole('alert')
      expect(alert).toHaveTextContent('저장하지 못했습니다')
      failing = false
      await user.click(within(alert).getByRole('button', { name: '다시 시도' }))
      expect(await screen.findByText(/^저장했습니다/)).toBeInTheDocument()
    },
  )
})

describe('<RevertDialog /> 자동값으로 되돌리기', () => {
  beforeEach(() => {
    resetRevealMocks()
  })

  it('사유를 받아 고정 줄 전부를 되돌리고 목록을 다시 읽는다', async () => {
    const user = userEvent.setup()
    const bodies: unknown[] = []
    server.use(
      http.post(
        '*/v1/anime/:animeId/name-reveals/:groupRef/revert',
        async ({ request }) => {
          bodies.push(await request.clone().json())
          return undefined
        },
      ),
    )
    await renderAppWithSession({ initialPath: `${TAB_PATH}?q=우솝` })

    await user.click(
      await screen.findByRole('button', { name: '우솝 자동값으로 되돌리기' }),
    )
    const dialog = await screen.findByRole('dialog')
    expect(
      within(dialog).getByRole('heading', { name: '자동값으로 되돌릴까요?' }),
    ).toBeInTheDocument()
    expect(
      within(dialog).getByText(
        '직접 고친 표시만 풀립니다. 값은 다음 반영 실행이 다시 계산하고, 값이 바뀌면 그 구간 뷰는 다시 승인해야 합니다.',
      ),
    ).toBeInTheDocument()
    const confirm = within(dialog).getByRole('button', {
      name: '자동값으로 되돌리기',
    })
    expect(confirm).toBeDisabled()

    await user.type(
      within(dialog).getByRole('textbox', { name: '사유' }),
      '자동값이 맞음',
    )
    await user.click(confirm)

    await waitFor(() => {
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    })
    expect(bodies).toStrictEqual([
      {
        reason: '자동값이 맞음',
        rows: [
          {
            nameKey: 'registry:usopp',
            seenRevealStart: 9,
            seenBasis: 'manual',
            revert: true,
          },
          {
            nameKey: 'roster:우솝',
            seenRevealStart: 9,
            seenBasis: 'manual',
            revert: true,
          },
        ],
      },
    ])
    await waitFor(() => {
      expect(
        within(screen.getByRole('row', { name: /우솝/ })).queryByText(
          /^직접 고침/,
        ),
      ).not.toBeInTheDocument()
    })
  })

  it('409 reveal-not-pinned이면 「이미 자동값입니다」를 보이고 목록을 다시 읽는다', async () => {
    const user = userEvent.setup()
    let listReads = 0
    server.use(
      http.get('*/v1/anime/:animeId/name-reveals', () => {
        listReads += 1
        return undefined
      }),
      http.post('*/v1/anime/:animeId/name-reveals/:groupRef/revert', () =>
        HttpResponse.json(
          { type: 'reveal-not-pinned', status: 409 },
          { status: 409 },
        ),
      ),
    )
    await renderAppWithSession({ initialPath: `${TAB_PATH}?q=우솝` })
    await user.click(
      await screen.findByRole('button', { name: '우솝 자동값으로 되돌리기' }),
    )
    const dialog = await screen.findByRole('dialog')
    await user.type(
      within(dialog).getByRole('textbox', { name: '사유' }),
      '확인',
    )
    const readsBefore = listReads

    await user.click(
      within(dialog).getByRole('button', { name: '자동값으로 되돌리기' }),
    )

    expect(await screen.findByText('이미 자동값입니다')).toHaveAttribute(
      'role',
      'status',
    )
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    await waitFor(() => {
      expect(listReads).toBeGreaterThan(readsBefore)
    })
  })
})
