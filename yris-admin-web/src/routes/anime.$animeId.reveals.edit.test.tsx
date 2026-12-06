import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import { server } from '@/mocks/server'
import { changeMockRevealRow, resetRevealMocks } from '@/mocks/reveal-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 공개 회차 탭 수정 칸 — 처음 모드·역할 이름표·모드 전환·회차 입력·저장 막힘·미리보기
 * (SPEC 케이스 8~16·29). 저장·충돌·되돌리기는 형제 파일이 진다.
 */

const TAB_PATH = '/anime/12/reveals'
const ZORO_REGISTRY = 'Roronoa Zoro · 롤로노아 조로'
const ZORO_ROSTER = '롤로노아 조로 · 조로'
const ZORO_ALIAS = '해적 사냥꾼'

type User = ReturnType<typeof userEvent.setup>

async function openEditor(user: User, name: string) {
  await user.click(await screen.findByRole('button', { name: `${name} 수정` }))
  return screen.findByRole('group', { name: `${name} 수정 칸` })
}

function lineRow(editor: HTMLElement, surfaces: string) {
  return within(
    within(editor).getByRole('table', { name: '공개 회차 줄' }),
  ).getByRole('row', { name: new RegExp(`^${surfaces}`) })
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
  return input
}

describe('<RevealEditor /> 모드와 입력', () => {
  beforeEach(() => {
    resetRevealMocks()
  })

  it('줄 값이 같으면 일괄, 다르면 표기별로 열고 줄이 하나면 전환을 숨긴다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: TAB_PATH })

    const nami = await openEditor(user, '나미')
    expect(within(nami).getByRole('radio', { name: '일괄' })).toBeChecked()
    expect(within(nami).getByText('줄 2개 · 표기 2개')).toBeInTheDocument()
    await user.click(within(nami).getByRole('button', { name: '취소' }))

    const zoro = await openEditor(user, '롤로노아 조로')
    expect(within(zoro).getByRole('radio', { name: '표기별' })).toBeChecked()
    expect(
      within(zoro).getByText('표기마다 회차를 정합니다'),
    ).toBeInTheDocument()
    expect(within(zoro).getByText('줄 3개 · 표기 4개')).toBeInTheDocument()
    await user.click(within(zoro).getByRole('button', { name: '취소' }))

    const koby = await openEditor(user, '코비')
    expect(
      within(koby).queryByRole('radiogroup', { name: '수정 방식' }),
    ).not.toBeInTheDocument()
    expect(
      within(koby).getByRole('textbox', { name: '일괄 공개 회차' }),
    ).toBeDisabled()
    expect(
      within(koby).getByRole('checkbox', { name: '일괄 끝까지 가림(미정)' }),
    ).toBeChecked()
  })

  it('역할 이름표를 줄 종류와 역할로 붙인다', async () => {
    const user = userEvent.setup()
    const { unmount } = await renderAppWithSession({ initialPath: TAB_PATH })

    const zoro = await openEditor(user, '롤로노아 조로')
    expect(
      within(lineRow(zoro, ZORO_REGISTRY)).getByText('인물 정보'),
    ).toBeInTheDocument()
    expect(
      within(lineRow(zoro, ZORO_ROSTER)).getByText('인물 목록'),
    ).toBeInTheDocument()
    expect(
      within(lineRow(zoro, ZORO_ALIAS)).getByText('별칭'),
    ).toBeInTheDocument()
    await user.click(within(zoro).getByRole('button', { name: '취소' }))

    const shanks = await openEditor(user, '샹크스')
    expect(
      within(lineRow(shanks, '샹크스')).getByText('자막'),
    ).toBeInTheDocument()
    expect(
      within(lineRow(shanks, '빨간 머리')).getByText('수동'),
    ).toBeInTheDocument()
    unmount()

    await renderAppWithSession({
      initialPath: `${TAB_PATH}?kind=ability-battle`,
    })
    const santoryu = await openEditor(user, '삼도류')
    expect(within(santoryu).getByText('능력 정보')).toBeInTheDocument()
    await user.click(within(santoryu).getByRole('button', { name: '취소' }))
    const battle = await openEditor(user, '조로 대 모건')
    expect(within(battle).getByText('전투 정보')).toBeInTheDocument()
  })

  it('일괄에서 1화로 정하고 표기별로 바꾸면 세 줄이 1화로 채워지고 해적 사냥꾼만 2화로 되돌린다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const zoro = await openEditor(user, '롤로노아 조로')

    await user.click(within(zoro).getByRole('radio', { name: '일괄' }))
    await setEpisode(user, zoro, '일괄', '1')
    await user.click(within(zoro).getByRole('radio', { name: '표기별' }))

    for (const surfaces of [ZORO_REGISTRY, ZORO_ROSTER, ZORO_ALIAS]) {
      expect(
        within(zoro).getByRole('textbox', { name: `${surfaces} 공개 회차` }),
      ).toHaveValue('1')
    }

    await setEpisode(user, zoro, ZORO_ALIAS, '2')

    expect(
      within(zoro).queryByRole('button', { name: `${ZORO_ALIAS} 되돌리기` }),
    ).not.toBeInTheDocument()
    expect(
      within(zoro).getByRole('button', { name: `${ZORO_REGISTRY} 되돌리기` }),
    ).toBeInTheDocument()

    await user.click(
      within(zoro).getByRole('button', { name: `${ZORO_ROSTER} 되돌리기` }),
    )
    expect(
      within(zoro).getByRole('checkbox', {
        name: `${ZORO_ROSTER} 끝까지 가림(미정)`,
      }),
    ).toBeChecked()
  })

  it('값이 다른 줄들을 일괄로 바꾸면 첫 줄 값만 보이고 안내를 띄우며, 값을 바꾸는 순간 모든 줄에 적용한다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const zoro = await openEditor(user, '롤로노아 조로')

    await user.click(within(zoro).getByRole('radio', { name: '일괄' }))

    expect(
      within(zoro).getByRole('textbox', { name: '일괄 공개 회차' }),
    ).toHaveValue('3')
    expect(
      within(zoro).getByText('값을 바꾸면 모든 줄이 이 값으로 바뀝니다'),
    ).toBeInTheDocument()
    expect(within(zoro).queryByText(/^→ /)).not.toBeInTheDocument()
    await user.type(within(zoro).getByRole('textbox', { name: '사유' }), '확인')
    expect(within(zoro).getByRole('button', { name: '저장' })).toBeDisabled()

    await setEpisode(user, zoro, '일괄', '4')

    for (const surfaces of [ZORO_REGISTRY, ZORO_ROSTER, ZORO_ALIAS]) {
      expect(
        within(lineRow(zoro, surfaces)).getByText('→ 4화'),
      ).toBeInTheDocument()
    }
    expect(within(zoro).getByRole('button', { name: '저장' })).toBeEnabled()
  })

  it('일괄을 들여다보고 값을 안 바꾼 채 표기별로 돌아오면 줄 값이 전환 전 그대로다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const zoro = await openEditor(user, '롤로노아 조로')

    await user.click(within(zoro).getByRole('radio', { name: '일괄' }))
    await user.click(within(zoro).getByRole('radio', { name: '표기별' }))

    expect(
      within(zoro).getByRole('textbox', { name: `${ZORO_REGISTRY} 공개 회차` }),
    ).toHaveValue('3')
    expect(
      within(zoro).getByRole('checkbox', {
        name: `${ZORO_ROSTER} 끝까지 가림(미정)`,
      }),
    ).toBeChecked()
    expect(
      within(zoro).getByRole('textbox', { name: `${ZORO_ALIAS} 공개 회차` }),
    ).toHaveValue('2')
    expect(
      within(zoro).queryByRole('button', { name: /되돌리기$/ }),
    ).not.toBeInTheDocument()
    expect(within(zoro).getByText('변경 없음')).toBeInTheDocument()
  })

  it('회차는 1~마지막 경계로 묶이고 끝까지 가림을 고르면 숫자 입력이 꺼진다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const nami = await openEditor(user, '나미')

    expect(await setEpisode(user, nami, '일괄', '0')).toHaveValue('1')
    expect(await setEpisode(user, nami, '일괄', '13')).toHaveValue('12')

    await user.click(
      within(nami).getByRole('checkbox', { name: '일괄 끝까지 가림(미정)' }),
    )

    expect(
      within(nami).getByRole('textbox', { name: '일괄 공개 회차' }),
    ).toBeDisabled()
    expect(within(nami).getAllByText('→ 끝까지 가림(미정)')).toHaveLength(2)
  })

  it('바뀐 줄이 없거나 사유가 비거나 1,001자면 저장을 끄고 사유 안내를 보인다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const nami = await openEditor(user, '나미')
    const save = within(nami).getByRole('button', { name: '저장' })
    const reason = within(nami).getByRole('textbox', { name: '사유' })

    expect(save).toBeDisabled()
    expect(within(nami).getByText('변경 없음')).toBeInTheDocument()

    await user.click(
      within(nami).getByRole('button', { name: '일괄 한 화 앞당기기' }),
    )
    expect(save).toBeDisabled()
    expect(
      within(nami).getByText('사유를 적어야 저장할 수 있습니다'),
    ).toBeInTheDocument()

    await user.click(reason)
    await user.paste('가'.repeat(1001))
    expect(save).toBeDisabled()
    expect(
      within(nami).getByText('사유는 1,000자까지입니다'),
    ).toBeInTheDocument()

    await user.clear(reason)
    await user.type(reason, '4화 자막 확인')
    expect(save).toBeEnabled()
  })
})

describe('<RevealEditor /> 미리보기', () => {
  beforeEach(() => {
    resetRevealMocks()
  })

  it('나미 5화를 3화로 앞당기면 입력이 멈춘 뒤 한 번만 불러 앞당김 한 줄을 보인다', async () => {
    const user = userEvent.setup()
    const bodies: unknown[] = []
    server.use(
      http.post(
        '*/v1/anime/:animeId/name-reveals/:groupRef/preview',
        async ({ request }) => {
          bodies.push(await request.clone().json())
          return undefined
        },
      ),
    )
    await renderAppWithSession({ initialPath: TAB_PATH })
    const nami = await openEditor(user, '나미')
    const earlier = within(nami).getByRole('button', {
      name: '일괄 한 화 앞당기기',
    })

    await user.click(earlier)
    await user.click(earlier)
    expect(bodies).toHaveLength(0)

    expect(
      await within(nami).findByText(
        '앞당김 · 3~4화 뷰 12개 다시 만듦 · 승인 유지',
      ),
    ).toBeInTheDocument()
    expect(bodies).toStrictEqual([
      {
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
    ])
  })

  it('늦춤과 앞당김이 섞이고 사람 수정본이 있으면 일부 재승인과 다시 볼 뷰 수를 보인다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const zoro = await openEditor(user, '롤로노아 조로')

    await setEpisode(user, zoro, ZORO_REGISTRY, '1')
    await setEpisode(user, zoro, ZORO_ALIAS, '5')

    expect(
      await within(zoro).findByText(
        '앞당김·늦춤 · 1~4화 뷰 24개 다시 만듦 · 일부 재승인 · 다시 볼 뷰 2개',
      ),
    ).toBeInTheDocument()
  })

  it('미리보기가 409 충돌이면 저장 충돌처럼 지금 값을 합쳐 「방금 바뀜」을 달고 입력을 지킨 뒤 다시 부른다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const nami = await openEditor(user, '나미')
    changeMockRevealRow('character:nami', 'roster:나미', {
      revealStart: 4,
      basis: 'manual',
      pinned: true,
    })
    const earlier = within(nami).getByRole('button', {
      name: '일괄 한 화 앞당기기',
    })
    await user.click(earlier)
    await user.click(earlier)

    expect(await within(nami).findByRole('alert')).toHaveTextContent(
      '다른 어드민이 방금 바꿨습니다 — 지금 값을 확인하고 다시 저장하세요',
    )
    const roster = within(
      within(nami).getByRole('table', { name: '공개 회차 줄' }),
    ).getByRole('row', { name: /인물 목록/ })
    expect(within(roster).getByText('4화')).toBeInTheDocument()
    expect(within(roster).getByText('방금 바뀜')).toBeInTheDocument()
    expect(
      within(nami).getByRole('textbox', { name: '일괄 공개 회차' }),
    ).toHaveValue('3')
    expect(
      await within(nami).findByText(
        '앞당김 · 3~4화 뷰 12개 다시 만듦 · 승인 유지',
      ),
    ).toBeInTheDocument()
  })

  it('미리보기가 실패해도 안내 글줄만 보이고 저장은 막지 않는다', async () => {
    const user = userEvent.setup()
    server.use(
      http.post('*/v1/anime/:animeId/name-reveals/:groupRef/preview', () =>
        HttpResponse.json(
          { type: 'contract-unavailable', status: 502 },
          { status: 502 },
        ),
      ),
    )
    await renderAppWithSession({ initialPath: TAB_PATH })
    const nami = await openEditor(user, '나미')

    await user.click(
      within(nami).getByRole('button', { name: '일괄 한 화 앞당기기' }),
    )
    await user.type(within(nami).getByRole('textbox', { name: '사유' }), '확인')

    expect(
      await within(nami).findByText('미리보기를 불러오지 못했습니다'),
    ).toBeInTheDocument()
    expect(within(nami).getByRole('button', { name: '저장' })).toBeEnabled()
    expect(
      screen.getByRole('table', { name: '공개 회차 목록' }),
    ).toBeInTheDocument()
  })

  it('입력이 있는 칸에서 다른 줄을 열면 먼저 묻고, 계속 고치면 그대로 둔다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const nami = await openEditor(user, '나미')
    await user.type(within(nami).getByRole('textbox', { name: '사유' }), '메모')

    await user.click(screen.getByRole('button', { name: '코비 수정' }))
    const confirm = await screen.findByRole('dialog')
    expect(
      within(confirm).getByText('입력한 내용이 사라집니다'),
    ).toBeInTheDocument()
    await user.click(
      within(confirm).getByRole('button', { name: '계속 고치기' }),
    )

    await waitFor(() => {
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    })
    expect(
      screen.getByRole('group', { name: '나미 수정 칸' }),
    ).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: '코비 수정' }))
    await user.click(
      within(await screen.findByRole('dialog')).getByRole('button', {
        name: '버리고 이동',
      }),
    )

    expect(
      await screen.findByRole('group', { name: '코비 수정 칸' }),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('group', { name: '나미 수정 칸' }),
    ).not.toBeInTheDocument()
  })
})
