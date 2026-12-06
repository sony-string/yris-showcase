import { beforeEach, describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { HttpResponse, http } from 'msw'
import {
  fulfillMockCharacterDecision,
  patchMockCharacters,
  resetCharacterMocks,
} from '@/mocks/characters-handlers'
import { server } from '@/mocks/server'
import type { PendingDecision } from '@/schemas/characters'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 등장인물 탭 쓰기 — 결정 패널 · 대화 상자 4종 · 반대 결정 · 반영 대기 줄 · 취소 · 오류 문구
 * (SPEC-FDH-355-identity-ui 케이스 8~27 · §8), 회차 기준 나누기 · 나누기 해제(SPEC-FDH-355-split 케이스
 * 12 화면 쪽 · 14~16).
 *
 * 기본 목은 상태를 실제로 바꾼다 — 적재하면 대기 결정이 그 대상의 행에 붙고, 다시 읽은 목록에 그 줄이 선다.
 * 요청 본문은 앞에 얹은 기록 핸들러가 잡고 기본 목으로 흘려보낸다.
 */

const TAB_PATH = '/anime/18/characters'
const DECISIONS_URL = '*/v1/anime/:animeId/character-decisions'
const CANCEL_URL = '*/v1/anime/:animeId/character-decisions/:commandId/cancel'
const EMILIA = '18:character:emilia'
const SATELLA = '18:character:satella'
/** 묶기 찾기의 사테라 줄 — 14화부터 나뉜 새 인물(`satella~14`)도 「사테라」라 엔티티 id까지 본다. */
const SATELLA_OPTION = /^사테라\s?18:character:satella$/

type User = ReturnType<typeof userEvent.setup>

async function openPanel(user: User, name: string) {
  await user.click(await screen.findByRole('button', { name: `${name} 결정` }))
  return screen.findByRole('group', { name: `${name} 결정 패널` })
}

const card = (panel: HTMLElement, title: string) =>
  within(panel).getByRole('button', { name: new RegExp(`^${title}`) })

async function openCard(
  user: User,
  panel: HTMLElement,
  title: string,
  dialogName: string,
) {
  await user.click(card(panel, title))
  return screen.findByRole('dialog', { name: dialogName })
}

const reasonBox = (dialog: HTMLElement) =>
  within(dialog).getByRole('textbox', { name: '사유 (필수)' })

async function confirmWithReason(
  user: User,
  dialog: HTMLElement,
  confirmLabel: string,
  reason = '검수 사유',
) {
  await user.type(reasonBox(dialog), reason)
  await user.click(within(dialog).getByRole('button', { name: confirmLabel }))
}

async function waitDialogClosed() {
  await waitFor(() => {
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })
}

/** 요청 본문을 기록하고 기본 목으로 흘려보낸다. */
function recordBodies(url: string = DECISIONS_URL) {
  const bodies: unknown[] = []
  server.use(
    http.post(url, async ({ request }) => {
      bodies.push(await request.clone().json())
      return undefined
    }),
  )
  return bodies
}

function failWith(status: number, type: string, detail?: string) {
  server.use(
    http.post(DECISIONS_URL, () =>
      HttpResponse.json({ type, title: type, status, detail }, { status }),
    ),
  )
}

function pendingDecision(
  overrides: Partial<PendingDecision> = {},
): PendingDecision {
  return {
    commandId: '00000000-0000-4000-8000-000000000101',
    commandType: 'cast_designate',
    targetEntityId: EMILIA,
    castId: null,
    correction: { cast_id: '88572' },
    reason: '본명 Emilia 행',
    actorName: '김민우',
    createdAt: '2026-10-27T01:00:00Z',
    lastDigestFailure: null,
    ...overrides,
  }
}

function addEmiliaPending(decision: PendingDecision) {
  patchMockCharacters((list) => {
    list.characters[0].pending.push(decision)
  })
}

/** 사테라를 에밀리아 무리에서 떼어 따로 선 인물로 둔다 — 묶기 전 상태(US-2). */
function separateSatella() {
  patchMockCharacters((list) => {
    const emilia = list.characters[0]
    const [representative, satella] = emilia.members
    emilia.members = [representative]
    list.characters.push({
      ...emilia,
      rootEntityId: satella.entityId,
      displayKo: '사테라',
      factCount: satella.factCount,
      members: [{ ...satella, mergeOrigin: null, mergeLocked: false }],
      castMatch: { castId: '88573', kind: 'real' },
      castCandidates: [],
      signals: {
        castUnmatched: false,
        castDropped: false,
        portraitGap: false,
        suspicionReasons: [],
      },
      portrait: {
        castId: '88573',
        url: 'data:,',
        revealEpisode: 1,
        overridden: false,
        hidden: false,
      },
      pending: [],
    })
  })
}

function removeEmiliaPortrait() {
  patchMockCharacters((list) => {
    list.characters[0].portrait = null
  })
}

describe('<MergeDialog /> 같은 사람으로 묶기', () => {
  beforeEach(() => {
    resetCharacterMocks()
    separateSatella()
  })

  it('사테라를 찾아 대표 바꾸기 없이 확정하면 사테라를 에밀리아로 묶어 보내고, 닫힌 뒤 다시 읽는다 (케이스 8)', async () => {
    const user = userEvent.setup()
    const bodies = recordBodies()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '에밀리아')
    const dialog = await openCard(
      user,
      panel,
      '같은 사람으로 묶기',
      '같은 사람으로 묶기',
    )

    await user.type(
      within(dialog).getByRole('searchbox', { name: '함께 묶을 인물 찾기' }),
      '사테라',
    )
    expect(
      within(dialog).queryByRole('radio', { name: /^에밀리아/ }),
    ).not.toBeInTheDocument()
    await user.click(
      within(dialog).getByRole('radio', { name: SATELLA_OPTION }),
    )

    const absorbed = within(dialog).getByRole('region', { name: '합쳐질 인물' })
    expect(absorbed).toHaveTextContent('사테라')
    expect(absorbed).toHaveTextContent('출연 목록 짝Satella — 자동 · 본명 일치')
    expect(absorbed).toHaveTextContent('초상1화부터')
    expect(absorbed).toHaveTextContent('사실172건')
    expect(
      within(dialog).getByRole('region', { name: '대표 — 남는 노드' }),
    ).toHaveTextContent('에밀리아')
    expect(
      within(dialog).getByText(/^관계도에는 에밀리아 노드 하나만 남습니다/),
    ).toBeInTheDocument()

    await confirmWithReason(user, dialog, '묶기 확정', '  1~3화 가명  ')
    await waitDialogClosed()

    expect(bodies).toStrictEqual([
      {
        commandType: 'entity_merge',
        entityId: SATELLA,
        into: EMILIA,
        reason: '1~3화 가명',
      },
    ])
    // 다시 읽은 목록 — 대기 결정은 대상 엔티티(사테라)의 대표 행에 붙는다.
    expect(
      await screen.findByText(
        '반영 대기 결정 1건 — 작품 개요 탭에서 반영 실행을 걸면 들어갑니다',
      ),
    ).toBeInTheDocument()
    expect(
      within(
        screen.getByRole('row', { name: /18:character:satella(?!~)/ }),
      ).getByText('반영 대기 1'),
    ).toBeInTheDocument()
  })

  it('「대표 바꾸기」를 누르고 확정하면 entityId와 into가 뒤바뀐다 (케이스 9)', async () => {
    const user = userEvent.setup()
    const bodies = recordBodies()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '에밀리아')
    const dialog = await openCard(
      user,
      panel,
      '같은 사람으로 묶기',
      '같은 사람으로 묶기',
    )
    await user.type(
      within(dialog).getByRole('searchbox', { name: '함께 묶을 인물 찾기' }),
      'satella',
    )
    await user.click(
      within(dialog).getByRole('radio', { name: SATELLA_OPTION }),
    )

    await user.click(
      within(dialog).getByRole('button', { name: '대표 바꾸기' }),
    )

    expect(
      within(dialog).getByRole('region', { name: '합쳐질 인물' }),
    ).toHaveTextContent('에밀리아')
    expect(
      within(dialog).getByRole('region', { name: '대표 — 남는 노드' }),
    ).toHaveTextContent('사테라')
    await confirmWithReason(user, dialog, '묶기 확정')
    await waitDialogClosed()

    expect(bodies).toStrictEqual([
      {
        commandType: 'entity_merge',
        entityId: EMILIA,
        into: SATELLA,
        reason: '검수 사유',
      },
    ])
    expect(
      await within(panel).findByText('반영 대기 · 인물 묶기 → 사테라로'),
    ).toBeInTheDocument()
  })

  it('계약이 거부하면 대화 상자를 연 채 「확정할 수 없음 — 거절 문장」을 보인다 (케이스 10)', async () => {
    const user = userEvent.setup()
    failWith(
      409,
      'contract-rejected',
      '가면↔본명 — 한쪽 이름이 다른 쪽의 정체를 숨기는 가면이다',
    )
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '에밀리아')
    const dialog = await openCard(
      user,
      panel,
      '같은 사람으로 묶기',
      '같은 사람으로 묶기',
    )
    await user.type(
      within(dialog).getByRole('searchbox', { name: '함께 묶을 인물 찾기' }),
      '사테라',
    )
    await user.click(
      within(dialog).getByRole('radio', { name: SATELLA_OPTION }),
    )

    await confirmWithReason(user, dialog, '묶기 확정')

    expect(await within(dialog).findByRole('alert')).toHaveTextContent(
      '확정할 수 없음 — 가면↔본명 — 한쪽 이름이 다른 쪽의 정체를 숨기는 가면이다',
    )
    expect(
      within(dialog).queryByRole('button', { name: '다시 시도' }),
    ).not.toBeInTheDocument()
    expect(screen.getByRole('dialog', { name: '같은 사람으로 묶기' })).toBe(
      dialog,
    )
  })
})

describe('<UnmergeDialog /> 묶음 풀기', () => {
  beforeEach(() => {
    resetCharacterMocks()
  })

  it('구성원 둘인 행은 경고를 보이고 대표는 고를 수 없다 — 확정하면 고른 구성원을 떼어 보낸다 (케이스 11)', async () => {
    const user = userEvent.setup()
    const bodies = recordBodies()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '에밀리아')
    const dialog = await openCard(
      user,
      panel,
      '묶음 풀기',
      '묶음 풀기 — 에밀리아',
    )

    expect(within(dialog).getAllByRole('radio')).toHaveLength(1)
    expect(within(dialog).getByRole('radio', { name: /^사테라/ })).toBeChecked()
    expect(
      within(dialog).queryByRole('radio', { name: /^에밀리아/ }),
    ).not.toBeInTheDocument()
    expect(
      within(dialog).getByText(
        '묶여 있던 동안 들어온 사실은 대표 쪽에 남습니다',
      ),
    ).toBeInTheDocument()

    await confirmWithReason(user, dialog, '풀기 확정', '정합이 잘못 묶음')
    await waitDialogClosed()

    expect(bodies).toStrictEqual([
      {
        commandType: 'entity_unmerge',
        entityId: SATELLA,
        reason: '정합이 잘못 묶음',
      },
    ])
    expect(
      await within(panel).findByText(
        '반영 대기 · 인물 묶음 풀기 → 사테라 떼기',
      ),
    ).toBeInTheDocument()
  })

  it('구성원이 하나뿐인 행은 「묶음 풀기」 카드가 닫히고 「묶인 인물이 없습니다」를 적는다 (케이스 12)', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '나츠키 스바루')

    expect(card(panel, '묶음 풀기')).toBeDisabled()
    expect(card(panel, '묶음 풀기')).toHaveTextContent('묶인 인물이 없습니다')
    expect(card(panel, '같은 사람으로 묶기')).toBeEnabled()
  })

  it('사유가 공백뿐이면 확정이 꺼지고 요청이 나가지 않는다 (케이스 23)', async () => {
    const user = userEvent.setup()
    const bodies = recordBodies()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '에밀리아')
    const dialog = await openCard(
      user,
      panel,
      '묶음 풀기',
      '묶음 풀기 — 에밀리아',
    )

    await user.type(reasonBox(dialog), '   ')
    const confirm = within(dialog).getByRole('button', { name: '풀기 확정' })
    expect(confirm).toBeDisabled()
    expect(
      within(dialog).getByText('사유를 적으면 확정 단추가 켜집니다'),
    ).toBeInTheDocument()
    await user.click(confirm)

    expect(bodies).toStrictEqual([])
    expect(screen.getByRole('dialog', { name: '묶음 풀기 — 에밀리아' })).toBe(
      dialog,
    )
  })
})

describe('<CastDialog /> 출연 목록 인물 지정', () => {
  beforeEach(() => {
    resetCharacterMocks()
  })

  it('후보 두 행이 먼저 서고 「해당 없음」을 고르면 castId none으로 보낸다 (케이스 13)', async () => {
    const user = userEvent.setup()
    const bodies = recordBodies()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '에밀리아')
    const dialog = await openCard(
      user,
      panel,
      '출연 목록 인물 지정',
      '출연 목록 인물 지정 — 에밀리아',
    )

    expect(within(dialog).getByText('지금: 짝 없음')).toBeInTheDocument()
    expect(within(dialog).getAllByRole('radio')).toHaveLength(3)
    expect(
      within(dialog)
        .getAllByText(/^(Emilia|Satella|해당 없음)$/)
        .map((label) => label.textContent),
    ).toStrictEqual(['Emilia', 'Satella', '해당 없음'])

    await user.click(within(dialog).getByRole('radio', { name: /^해당 없음/ }))
    await confirmWithReason(user, dialog, '지정 확정', '출연 목록에 없는 인물')
    await waitDialogClosed()

    expect(bodies).toStrictEqual([
      {
        commandType: 'cast_designate',
        entityId: EMILIA,
        castId: 'none',
        reason: '출연 목록에 없는 인물',
      },
    ])
    expect(
      await within(panel).findByText('반영 대기 · 출연 목록 지정 → 해당 없음'),
    ).toBeInTheDocument()
  })

  it('후보에 없으면 출연 목록 전체에서 찾아 고른다 — AniList id 없는 행은 찾지 않는다', async () => {
    const user = userEvent.setup()
    const bodies = recordBodies()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '에밀리아')
    const dialog = await openCard(
      user,
      panel,
      '출연 목록 인물 지정',
      '출연 목록 인물 지정 — 에밀리아',
    )
    const search = within(dialog).getByRole('searchbox', {
      name: '후보에 없으면 출연 목록 전체에서 찾기',
    })

    await user.type(search, 'cultist')
    expect(within(dialog).getByText('찾은 행이 없습니다')).toBeInTheDocument()
    await user.clear(search)
    await user.type(search, 'レム')
    await user.click(within(dialog).getByRole('radio', { name: /^Rem/ }))
    await user.clear(search)
    // 고른 행은 검색어를 지워도 목록에 남는다 — 보이지 않는 행이 골라진 채 확정되지 않게.
    expect(within(dialog).getByRole('radio', { name: /^Rem/ })).toBeChecked()
    await confirmWithReason(user, dialog, '지정 확정')
    await waitDialogClosed()

    expect(bodies).toStrictEqual([
      {
        commandType: 'cast_designate',
        entityId: EMILIA,
        castId: '88576',
        reason: '검수 사유',
      },
    ])
  })

  it('고른 행이 다른 인물의 짝이면 SD-6 경고를 보이되 확정은 켜진다 (케이스 14)', async () => {
    const user = userEvent.setup()
    const bodies = recordBodies()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '에밀리아')
    const dialog = await openCard(
      user,
      panel,
      '출연 목록 인물 지정',
      '출연 목록 인물 지정 — 에밀리아',
    )

    await user.type(
      within(dialog).getByRole('searchbox', {
        name: '후보에 없으면 출연 목록 전체에서 찾기',
      }),
      'puck',
    )
    await user.click(within(dialog).getByRole('radio', { name: /^Puck/ }))

    expect(
      within(dialog).getByText(
        '퍽이 이미 이 행과 짝입니다 — 같은 사람이면 묶기를 씁니다. 관계도에 노드 둘이 설 수 있고 초상은 근거가 강한 한쪽만 받습니다',
      ),
    ).toBeInTheDocument()
    await user.type(reasonBox(dialog), '같은 사람이 아님')
    expect(
      within(dialog).getByRole('button', { name: '지정 확정' }),
    ).toBeEnabled()
    await user.click(within(dialog).getByRole('button', { name: '지정 확정' }))
    await waitDialogClosed()
    expect(bodies).toHaveLength(1)
  })

  it('출연 목록이 없는 작품은 지정 카드가 닫히고 「이 작품은 출연 목록이 없습니다」를 적는다 (케이스 15)', async () => {
    const user = userEvent.setup()
    patchMockCharacters((list) => {
      list.castAvailable = false
      list.cast = []
    })
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '에밀리아')

    expect(card(panel, '출연 목록 인물 지정')).toBeDisabled()
    expect(card(panel, '출연 목록 인물 지정')).toHaveTextContent(
      '이 작품은 출연 목록이 없습니다',
    )
  })

  it('사람이 정한 짝이 있으면 「지정 해제」로 cast_designate_clear를 보낸다 (케이스 16)', async () => {
    const user = userEvent.setup()
    const bodies = recordBodies()
    patchMockCharacters((list) => {
      list.characters[0].castDesignation = '88572'
    })
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '에밀리아')
    expect(
      within(await openPanel(user, '나츠키 스바루')).queryByRole('button', {
        name: '지정 해제',
      }),
    ).not.toBeInTheDocument()
    const emiliaPanel = await openPanel(user, '에밀리아')
    expect(panel).not.toBeInTheDocument()

    await user.click(
      within(emiliaPanel).getByRole('button', { name: '지정 해제' }),
    )
    const dialog = await screen.findByRole('dialog', {
      name: '출연 목록 지정 해제 — 에밀리아',
    })
    expect(within(dialog).getByText('지금 지정: Emilia 행')).toBeInTheDocument()
    await confirmWithReason(user, dialog, '해제 확정', '지정이 틀렸다')
    await waitDialogClosed()

    expect(bodies).toStrictEqual([
      {
        commandType: 'cast_designate_clear',
        entityId: EMILIA,
        reason: '지정이 틀렸다',
      },
    ])
  })
})

describe('<PortraitDialog /> 초상 공개 회차', () => {
  beforeEach(() => {
    resetCharacterMocks()
  })

  async function openPortrait(user: User) {
    const panel = await openPanel(user, '에밀리아')
    const dialog = await openCard(
      user,
      panel,
      '초상 공개 회차',
      '초상 공개 회차 — Emilia 행 그림',
    )
    return { panel, dialog }
  }

  it('「N화부터 보임」 1은 portrait_reveal의 revealFrom 1로 보낸다 (케이스 17)', async () => {
    const user = userEvent.setup()
    const bodies = recordBodies()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const { dialog } = await openPortrait(user)

    expect(within(dialog).getByRole('radio', { name: /^자동/ })).toBeChecked()
    expect(
      within(dialog).getByText(
        '정체 노출 의심 그림입니다 — 자동으로는 본명이 공개된 뒤에만 붙입니다.',
      ),
    ).toBeInTheDocument()
    await user.click(
      within(dialog).getByRole('radio', { name: /^N화부터 보임/ }),
    )
    await user.type(
      within(dialog).getByRole('textbox', { name: '공개 회차' }),
      '1',
    )
    await confirmWithReason(
      user,
      dialog,
      '공개 회차 확정',
      '1화부터 얼굴이 나온다',
    )
    await waitDialogClosed()

    expect(bodies).toStrictEqual([
      {
        commandType: 'portrait_reveal',
        castId: '88572',
        revealFrom: 1,
        reason: '1화부터 얼굴이 나온다',
      },
    ])
  })

  it('「안 보임」은 hidden true만 싣고 revealFrom은 없다 (케이스 18)', async () => {
    const user = userEvent.setup()
    const bodies = recordBodies()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const { dialog } = await openPortrait(user)

    await user.click(within(dialog).getByRole('radio', { name: /^안 보임/ }))
    await confirmWithReason(user, dialog, '공개 회차 확정')
    await waitDialogClosed()

    expect(bodies).toStrictEqual([
      {
        commandType: 'portrait_reveal',
        castId: '88572',
        hidden: true,
        reason: '검수 사유',
      },
    ])
  })

  it('사람 값이 있으면 그 값이 처음 선택이고, 바꾸지 않으면 확정이 꺼진다 — 「자동」은 해제다 (케이스 19)', async () => {
    const user = userEvent.setup()
    const bodies = recordBodies()
    patchMockCharacters((list) => {
      list.cast[0].revealFrom = 3
    })
    await renderAppWithSession({ initialPath: TAB_PATH })
    const { dialog } = await openPortrait(user)

    expect(
      within(dialog).getByRole('radio', { name: /^N화부터 보임/ }),
    ).toBeChecked()
    expect(
      within(dialog).getByRole('textbox', { name: '공개 회차' }),
    ).toHaveValue('3')
    await user.type(reasonBox(dialog), '자동값으로 돌린다')
    const confirm = within(dialog).getByRole('button', {
      name: '공개 회차 확정',
    })
    expect(confirm).toBeDisabled()

    await user.click(within(dialog).getByRole('radio', { name: /^자동/ }))
    expect(confirm).toBeEnabled()
    await user.click(confirm)
    await waitDialogClosed()

    expect(bodies).toStrictEqual([
      {
        commandType: 'portrait_reveal_clear',
        castId: '88572',
        reason: '자동값으로 돌린다',
      },
    ])
  })

  it('회차가 0 · 빈 값 · 1.5면 확정이 꺼진다 (케이스 22)', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const { dialog } = await openPortrait(user)
    await user.click(
      within(dialog).getByRole('radio', { name: /^N화부터 보임/ }),
    )
    await user.type(reasonBox(dialog), '사유')
    const episode = within(dialog).getByRole('textbox', { name: '공개 회차' })
    const confirm = within(dialog).getByRole('button', {
      name: '공개 회차 확정',
    })

    for (const value of ['0', '', '1.5']) {
      await user.clear(episode)
      if (value !== '') await user.type(episode, value)
      expect(confirm).toBeDisabled()
      expect(
        within(dialog).getByText('1 이상의 정수를 적습니다'),
      ).toBeInTheDocument()
    }
    await user.clear(episode)
    await user.type(episode, '2')
    expect(confirm).toBeEnabled()
  })

  it('짝 · 지정 · 대기 지정이 모두 없으면 초상 카드가 닫히고 이유를 적는다 (케이스 21)', async () => {
    const user = userEvent.setup()
    removeEmiliaPortrait()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '에밀리아')

    expect(card(panel, '초상 공개 회차')).toBeDisabled()
    expect(card(panel, '초상 공개 회차')).toHaveTextContent(
      '출연 목록 짝이 없어 초상이 없습니다 — 먼저 출연 목록 지정',
    )
  })

  it('짝이 없어도 반영 대기 출연 지정 88572가 있으면 초상 카드가 열리고 대상이 88572다 (케이스 20)', async () => {
    const user = userEvent.setup()
    const bodies = recordBodies()
    removeEmiliaPortrait()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '에밀리아')
    const cast = await openCard(
      user,
      panel,
      '출연 목록 인물 지정',
      '출연 목록 인물 지정 — 에밀리아',
    )
    await user.click(within(cast).getByRole('radio', { name: /^Emilia/ }))
    await confirmWithReason(user, cast, '지정 확정', '본명 Emilia 행')
    await waitDialogClosed()
    expect(
      await within(panel).findByText('반영 대기 · 출연 목록 지정 → Emilia 행'),
    ).toBeInTheDocument()

    const dialog = await openCard(
      user,
      panel,
      '초상 공개 회차',
      '초상 공개 회차 — Emilia 행 그림',
    )
    expect(
      within(dialog).getByText(
        '쓰는 노드: 에밀리아(출연 목록 지정 · 반영 대기)',
      ),
    ).toBeInTheDocument()
    await user.click(
      within(dialog).getByRole('radio', { name: /^N화부터 보임/ }),
    )
    await user.type(
      within(dialog).getByRole('textbox', { name: '공개 회차' }),
      '1',
    )
    await confirmWithReason(user, dialog, '공개 회차 확정', '1화부터')
    await waitDialogClosed()

    expect(bodies).toStrictEqual([
      {
        commandType: 'cast_designate',
        entityId: EMILIA,
        castId: '88572',
        reason: '본명 Emilia 행',
      },
      {
        commandType: 'portrait_reveal',
        castId: '88572',
        revealFrom: 1,
        reason: '1화부터',
      },
    ])
    // 서버는 짝이 아직 없는 그림의 초상 결정을 출연 행에만 붙인다 — 그 결정을 내린 행에서 보인다.
    expect(
      await within(panel).findByText('반영 대기 · 초상 공개 회차 → 1화부터'),
    ).toBeInTheDocument()
    expect(
      screen.getByText(
        '반영 대기 결정 2건 — 작품 개요 탭에서 반영 실행을 걸면 들어갑니다',
      ),
    ).toBeInTheDocument()
  })
})

describe('<DecisionPanel /> 반영 대기 · 취소 · 오류', () => {
  beforeEach(() => {
    resetCharacterMocks()
  })

  it('같은 종류 결정이 대기 중이면 SD-9 문구를 보이고 목록을 다시 읽어 그 줄을 보인다 (케이스 24)', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '에밀리아')
    expect(
      within(panel).queryByRole('list', { name: '반영 대기 결정' }),
    ).not.toBeInTheDocument()
    // 화면을 연 뒤 다른 어드민이 같은 인물에 출연 목록 지정을 적재했다.
    addEmiliaPending(pendingDecision())

    const dialog = await openCard(
      user,
      panel,
      '출연 목록 인물 지정',
      '출연 목록 인물 지정 — 에밀리아',
    )
    await user.click(within(dialog).getByRole('radio', { name: /^Satella/ }))
    await confirmWithReason(user, dialog, '지정 확정')

    expect(await within(dialog).findByRole('alert')).toHaveTextContent(
      '이 인물에 반영 대기 중인 같은 종류 결정이 있습니다. 바꾸려면 그 결정을 먼저 취소합니다',
    )
    const lines = await within(panel).findByRole('list', {
      name: '반영 대기 결정',
    })
    expect(lines).toHaveTextContent('반영 대기 · 출연 목록 지정 → Emilia 행')
    expect(lines).toHaveTextContent('김민우')
    expect(screen.getByRole('dialog', { name: /^출연 목록 인물 지정/ })).toBe(
      dialog,
    )
  })

  it('대기 줄의 「취소」는 사유를 받아 cancel을 부르고, 다시 읽은 목록에서 그 줄이 사라진다 (케이스 25)', async () => {
    const user = userEvent.setup()
    const decision = pendingDecision()
    addEmiliaPending(decision)
    const bodies = recordBodies(CANCEL_URL)
    const canceledIds: string[] = []
    server.use(
      http.post(CANCEL_URL, ({ params }) => {
        canceledIds.push(String(params.commandId))
        return undefined
      }),
    )
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '에밀리아')
    expect(
      within(panel).getByText(/^김민우 · .* · 사유: 본명 Emilia 행$/),
    ).toBeInTheDocument()

    await user.click(
      within(panel).getByRole('button', {
        name: '반영 대기 · 출연 목록 지정 → Emilia 행 취소',
      }),
    )
    const dialog = await screen.findByRole('dialog', { name: '취소 확인' })
    expect(
      within(dialog).getByText(
        '반영 실행 전에만 거둘 수 있습니다. 이미 반영됐으면 지정 해제를 씁니다.',
      ),
    ).toBeInTheDocument()
    await confirmWithReason(user, dialog, '취소 확정', ' 잘못 고름 ')
    await waitDialogClosed()

    expect(bodies).toStrictEqual([{ reason: '잘못 고름' }])
    expect(canceledIds).toStrictEqual([decision.commandId])
    await waitFor(() => {
      expect(
        within(panel).queryByRole('list', { name: '반영 대기 결정' }),
      ).not.toBeInTheDocument()
    })
    expect(screen.queryByText(/^반영 대기 결정 \d+건/)).not.toBeInTheDocument()
  })

  it('이미 반영된 묶기를 취소하면 「이미 반영된 결정입니다 — 묶음 풀기를 씁니다」다 (케이스 26)', async () => {
    const user = userEvent.setup()
    const decision = pendingDecision({
      commandType: 'entity_merge',
      correction: { into: '18:character:natsuki-subaru' },
    })
    addEmiliaPending(decision)
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '에밀리아')
    // 화면을 연 뒤 반영 실행이 그 결정을 소화했다.
    fulfillMockCharacterDecision(decision.commandId)

    await user.click(
      within(panel).getByRole('button', {
        name: '반영 대기 · 인물 묶기 → 나츠키 스바루로 취소',
      }),
    )
    const dialog = await screen.findByRole('dialog', { name: '취소 확인' })
    await confirmWithReason(user, dialog, '취소 확정')

    expect(await within(dialog).findByRole('alert')).toHaveTextContent(
      '이미 반영된 결정입니다 — 묶음 풀기를 씁니다',
    )
  })

  it('그사이 사라진 결정을 취소하면 「그 결정을 찾을 수 없습니다 — 목록을 다시 읽었습니다」이고 그 줄이 빠진다', async () => {
    const user = userEvent.setup()
    addEmiliaPending(pendingDecision())
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '에밀리아')
    patchMockCharacters((list) => {
      list.characters[0].pending = []
    })

    await user.click(
      within(panel).getByRole('button', {
        name: '반영 대기 · 출연 목록 지정 → Emilia 행 취소',
      }),
    )
    const dialog = await screen.findByRole('dialog', { name: '취소 확인' })
    await confirmWithReason(user, dialog, '취소 확정')

    expect(await within(dialog).findByRole('alert')).toHaveTextContent(
      '그 결정을 찾을 수 없습니다 — 목록을 다시 읽었습니다',
    )
    await waitFor(() => {
      expect(
        within(panel).queryByRole('list', { name: '반영 대기 결정' }),
      ).not.toBeInTheDocument()
    })
  })

  it('소화에 실패한 대기 결정은 「소화 실패 — 사유 · 취소하고 다시 내립니다」를 붙인다 (케이스 27)', async () => {
    const user = userEvent.setup()
    addEmiliaPending(
      pendingDecision({ lastDigestFailure: 'merge_guard_rejected' }),
    )
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '에밀리아')

    expect(
      within(panel).getByText(
        '소화 실패 — merge_guard_rejected · 취소하고 다시 내립니다',
      ),
    ).toBeInTheDocument()
  })

  it('400은 「요청이 올바르지 않습니다 — detail」, 네트워크 실패는 「저장하지 못했습니다」와 다시 시도다', async () => {
    const user = userEvent.setup()
    let mode: 'invalid' | 'network' | 'pass' = 'invalid'
    server.use(
      http.post(DECISIONS_URL, () => {
        if (mode === 'invalid') {
          return HttpResponse.json(
            {
              type: 'invalid-request',
              title: 'invalid-request',
              status: 400,
              detail: 'castId 필드가 없다',
            },
            { status: 400 },
          )
        }
        return mode === 'network' ? HttpResponse.error() : undefined
      }),
    )
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '에밀리아')
    const dialog = await openCard(
      user,
      panel,
      '출연 목록 인물 지정',
      '출연 목록 인물 지정 — 에밀리아',
    )
    await user.click(within(dialog).getByRole('radio', { name: /^Emilia/ }))
    await confirmWithReason(user, dialog, '지정 확정')
    expect(await within(dialog).findByRole('alert')).toHaveTextContent(
      '요청이 올바르지 않습니다 — castId 필드가 없다',
    )

    mode = 'network'
    await user.click(within(dialog).getByRole('button', { name: '지정 확정' }))
    await waitFor(() => {
      expect(within(dialog).getByRole('alert')).toHaveTextContent(
        '저장하지 못했습니다',
      )
    })

    mode = 'pass'
    await user.click(within(dialog).getByRole('button', { name: '다시 시도' }))
    await waitDialogClosed()
  })

  it('다시 읽은 목록에서 펼친 행이 사라지면(다른 어드민의 묶기가 반영됨) 펼침이 닫힌다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '에밀리아')
    const dialog = await openCard(
      user,
      panel,
      '출연 목록 인물 지정',
      '출연 목록 인물 지정 — 에밀리아',
    )
    await user.click(within(dialog).getByRole('radio', { name: /^해당 없음/ }))
    patchMockCharacters((list) => {
      list.characters = list.characters.slice(1)
    })

    await confirmWithReason(user, dialog, '지정 확정')
    await waitDialogClosed()

    await waitFor(() => {
      expect(
        screen.queryByRole('group', { name: '에밀리아 결정 패널' }),
      ).not.toBeInTheDocument()
    })
    expect(
      screen.queryByRole('row', { name: /18:character:emilia/ }),
    ).not.toBeInTheDocument()
  })
})

/** 나누기 전 상태 — 시드의 사테라 14화 나누기 규칙과 그 새 인물 행을 걷는다. */
function unsplitSatella() {
  patchMockCharacters((list) => {
    list.characters = list.characters.filter((row) => row.splitSource === null)
    for (const row of list.characters) {
      for (const member of row.members) member.split = null
    }
  })
}

describe('<SplitDialog /> 회차 기준 나누기 (SPEC-FDH-355-split)', () => {
  beforeEach(() => {
    resetCharacterMocks()
  })

  it('나뉜 구성원 줄에 「14화부터 나뉨 → 사테라」, 새 인물 행에 「사테라에서 14화부터 나뉜 인물」이 서고 패널 카드는 다섯이다 (케이스 12)', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: TAB_PATH })

    const emilia = await screen.findByRole('row', {
      name: /18:character:emilia/,
    })
    expect(within(emilia).getAllByRole('cell')[3]).toHaveTextContent(
      '사테라18:character:satella어드민이 묶음 · 잠김14화부터 나뉨 → 사테라',
    )
    const newcomer = screen.getByRole('row', {
      name: /18:character:satella~14/,
    })
    expect(within(newcomer).getAllByRole('cell')[1]).toHaveTextContent(
      '사테라18:character:satella~14사테라에서 14화부터 나뉜 인물',
    )

    const panel = await openPanel(user, '에밀리아')
    for (const title of [
      '같은 사람으로 묶기',
      '묶음 풀기',
      '출연 목록 인물 지정',
      '초상 공개 회차',
      '회차 기준 나누기',
    ]) {
      expect(card(panel, title)).toBeEnabled()
    }
    expect(
      within(panel).getByRole('button', { name: '나누기 해제 — 사테라' }),
    ).toBeInTheDocument()
  })

  it('구성원 둘인 행에서 사테라를 14화 기준으로 나누면 entity_split을 보내고 대기 줄이 선다 (케이스 14)', async () => {
    const user = userEvent.setup()
    unsplitSatella()
    const bodies = recordBodies()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '에밀리아')
    const dialog = await openCard(
      user,
      panel,
      '회차 기준 나누기',
      '회차 기준 나누기 — 에밀리아',
    )

    // 구성원이 둘이면 미리 고르지 않는다 — 대표도 고를 수 있다.
    expect(within(dialog).getAllByRole('radio')).toHaveLength(2)
    expect(
      within(dialog).getByRole('radio', { name: /^에밀리아/ }),
    ).not.toBeChecked()
    await user.click(within(dialog).getByRole('radio', { name: /^사테라/ }))
    await user.type(
      within(dialog).getByRole('textbox', { name: '기준 회차' }),
      '14',
    )

    expect(
      within(dialog).getByText('나눈 뒤 「Satella」로 들어오는 사실이 가는 곳'),
    ).toBeInTheDocument()
    expect(within(dialog).getByText('1~13화')).toBeInTheDocument()
    expect(within(dialog).getByText('에밀리아 노드')).toBeInTheDocument()
    expect(within(dialog).getByText('14화~')).toBeInTheDocument()
    expect(within(dialog).getByText('새 인물 「사테라」')).toBeInTheDocument()
    expect(
      within(dialog).getByText(
        '이미 생성된 14화 이후 사실은 옮겨지지 않습니다',
      ),
    ).toBeInTheDocument()
    expect(
      within(dialog).queryByText(/^나눌 인물의 이름 전부가/),
    ).not.toBeInTheDocument()

    await confirmWithReason(
      user,
      dialog,
      '나누기 확정',
      '2기의 Satella는 질투의 마녀',
    )
    await waitDialogClosed()

    expect(bodies).toStrictEqual([
      {
        commandType: 'entity_split',
        entityId: SATELLA,
        fromEpisode: 14,
        reason: '2기의 Satella는 질투의 마녀',
      },
    ])
    expect(
      await within(panel).findByText(
        '반영 대기 · 회차 기준 나누기 → 사테라 14화부터',
      ),
    ).toBeInTheDocument()
  })

  it('기준 회차가 1 · 0 · 빈 값 · 1.5면 확정이 꺼지고, 구성원 하나인 행은 미리 골라 대표 안내를 보인다 (케이스 15)', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '나츠키 스바루')
    const dialog = await openCard(
      user,
      panel,
      '회차 기준 나누기',
      '회차 기준 나누기 — 나츠키 스바루',
    )
    expect(
      within(dialog).getByRole('radio', { name: /^나츠키 스바루/ }),
    ).toBeChecked()
    await user.type(reasonBox(dialog), '사유')
    const episode = within(dialog).getByRole('textbox', { name: '기준 회차' })
    const confirm = within(dialog).getByRole('button', { name: '나누기 확정' })

    for (const value of ['1', '0', '', '1.5']) {
      await user.clear(episode)
      if (value !== '') await user.type(episode, value)
      expect(confirm).toBeDisabled()
      if (value !== '') {
        expect(
          within(dialog).getByText('2 이상의 정수를 적습니다'),
        ).toBeInTheDocument()
      }
    }
    await user.clear(episode)
    await user.type(episode, '2')
    expect(confirm).toBeEnabled()
    expect(within(dialog).getByText('1화')).toBeInTheDocument()
    expect(
      within(dialog).getByText(
        '나눌 인물의 이름 전부가 2화부터 새 인물로 갑니다',
      ),
    ).toBeInTheDocument()
  })

  it('규칙이 있는 구성원은 대화 상자에서 고를 수 없고, 「나누기 해제」로 entity_split_clear를 보낸다 (케이스 16)', async () => {
    const user = userEvent.setup()
    const bodies = recordBodies()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '에밀리아')

    const split = await openCard(
      user,
      panel,
      '회차 기준 나누기',
      '회차 기준 나누기 — 에밀리아',
    )
    const satella = within(split).getByRole('radio', { name: /^사테라/ })
    expect(satella).toBeDisabled()
    expect(satella).toHaveAccessibleName(/14화부터 나뉨 → 사테라$/)
    await user.keyboard('{Escape}')
    await waitDialogClosed()

    await user.click(
      within(panel).getByRole('button', { name: '나누기 해제 — 사테라' }),
    )
    const dialog = await screen.findByRole('dialog', {
      name: '나누기 해제 — 사테라',
    })
    expect(
      within(dialog).getByText('지금: 14화부터 나뉨 → 사테라'),
    ).toBeInTheDocument()
    await confirmWithReason(user, dialog, '해제 확정', '같은 사람이었다')
    await waitDialogClosed()

    expect(bodies).toStrictEqual([
      {
        commandType: 'entity_split_clear',
        entityId: SATELLA,
        reason: '같은 사람이었다',
      },
    ])
    expect(
      await within(panel).findByText(
        '반영 대기 · 나누기 해제 → 사테라 원래대로',
      ),
    ).toBeInTheDocument()
  })

  it('그사이 다른 어드민이 나눠 두었으면 계약 거절 문장을 연 채 보인다', async () => {
    const user = userEvent.setup()
    await renderAppWithSession({ initialPath: TAB_PATH })
    const panel = await openPanel(user, '퍽')
    const dialog = await openCard(
      user,
      panel,
      '회차 기준 나누기',
      '회차 기준 나누기 — 퍽',
    )
    patchMockCharacters((list) => {
      const puck = list.characters.find(
        (row) => row.rootEntityId === '18:character:puck',
      )
      if (puck) {
        puck.members[0].split = {
          fromEpisode: 20,
          intoEntityId: '18:character:puck~20',
        }
      }
    })

    await user.type(
      within(dialog).getByRole('textbox', { name: '기준 회차' }),
      '20',
    )
    await confirmWithReason(user, dialog, '나누기 확정')

    expect(await within(dialog).findByRole('alert')).toHaveTextContent(
      '확정할 수 없음 — 이미 나뉘어 있다 — 먼저 나누기를 해제한다: 18:character:puck',
    )
  })
})
