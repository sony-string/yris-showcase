import { http, HttpResponse } from 'msw'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { BLOCK_PAYLOADS } from '@/mocks/review-fixtures'
import { resetReviewMocks } from '@/mocks/review-handlers'
import { server } from '@/mocks/server'
import { cardTargetSchema } from '@/schemas/review'
import { renderAppWithSession } from '@/test/test-utils'
import { CorrectionComposer } from './CorrectionComposer'

/** 번역(KO) 뷰 카드 — 근원 방식이 닫혀 있다. */
const KO_CARD = cardTargetSchema.parse({
  viewPath: 'battle.0',
  editableFields: ['aftermath'],
})

beforeEach(() => {
  resetReviewMocks()
})

/** 값 교정은 지목이 선행한다 — 「값 교정」을 눌러 지목 모드를 세우고 카드를 고른다. */
async function pickCard(
  user: ReturnType<typeof userEvent.setup>,
  name: string,
  lang = 'ko',
) {
  await renderAppWithSession({
    initialPath:
      lang === 'ko'
        ? '/anime/12/blocks/views'
        : `/anime/12/blocks/views?lang=${lang}`,
  })
  await screen.findByText(`12:12:${lang}:episode-summary`)
  await user.click(screen.getByRole('button', { name: '값 교정' }))
  await user.click(
    screen.getByRole('button', { name: `${name} — 값 교정 대상 선택` }),
  )
}

describe('<CorrectionComposer />', () => {
  it('지목한 카드의 자리와 필드만 지금 값으로 열린다', async () => {
    const user = userEvent.setup()
    await pickCard(user, '누락된 좌표')

    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getByText('값 교정 명령 적재')).toBeInTheDocument()
    expect(
      within(dialog).getByText('회차별 요약 · 누락된 좌표'),
    ).toBeInTheDocument()
    expect(within(dialog).getByText('summaryBase.1')).toBeInTheDocument()
    expect(
      within(dialog).getByRole('radio', { name: '이 뷰만 고치기' }),
    ).toBeChecked()
    expect(within(dialog).getByLabelText('새 값')).toHaveValue('누락된 좌표')
    expect(
      within(dialog).getByText(
        '이 값은 이름 가림 게이트를 지나지 않고 그대로 게시됩니다 — 미공개 이름을 쓰지 마세요',
      ),
    ).toBeInTheDocument()
    expect(
      within(dialog).getByText(
        '명령은 지금 적재만 되고, 다음 잡(반영 실행)에서 처리됩니다',
      ),
    ).toBeInTheDocument()
  })

  it('한국어 뷰의 원천 사실 고치기는 영어 원문에서 시작하고 영어만 받는다', async () => {
    const user = userEvent.setup()
    let body: Record<string, unknown> | null = null
    server.use(
      http.post('*/v1/commands', async ({ request }) => {
        body = (await request.json()) as Record<string, unknown>
        return HttpResponse.json({ commandId: 'cmd-spy' })
      }),
    )
    await pickCard(user, '누락된 좌표')
    const dialog = await screen.findByRole('dialog')
    await user.click(
      within(dialog).getByRole('radio', { name: '원천 사실 고치기' }),
    )
    expect(
      within(dialog).getByText(
        '앞 회차 문단을 고치면 그 회차 이후 모든 경계 카드가 다음 잡에서 함께 바뀝니다',
      ),
    ).toBeInTheDocument()
    await user.click(within(dialog).getByRole('radio', { name: '4화' }))

    expect(
      await within(dialog).findByText('영어 원문 현재 값'),
    ).toBeInTheDocument()
    expect(within(dialog).getByLabelText('새 값')).toHaveValue('Missing chart')
    expect(within(dialog).getByText('한국어 현재 값(참고)')).toBeInTheDocument()
    expect(
      within(dialog).getByText('한국어는 다음 잡에서 재번역으로 따라옵니다'),
    ).toBeInTheDocument()
    expect(
      within(dialog).queryByText(
        '이 값은 이름 가림 게이트를 지나지 않고 그대로 게시됩니다 — 미공개 이름을 쓰지 마세요',
      ),
    ).not.toBeInTheDocument()

    await user.clear(within(dialog).getByLabelText('새 값'))
    await user.type(within(dialog).getByLabelText('새 값'), '되찾은 좌표')
    await user.type(within(dialog).getByLabelText('사유 (필수)'), '원문 오기')
    await user.click(
      within(dialog).getByRole('button', { name: '원천 사실 교정 확인' }),
    )
    expect(
      await within(dialog).findByText('원천 사실은 영어로 적어 주세요'),
    ).toBeInTheDocument()

    await user.clear(within(dialog).getByLabelText('새 값'))
    await user.type(within(dialog).getByLabelText('새 값'), 'Recovered chart')
    await user.click(
      within(dialog).getByRole('button', { name: '원천 사실 교정 확인' }),
    )
    await user.click(
      within(dialog).getByRole('button', { name: '확인하고 적재' }),
    )

    await waitFor(() => expect(body).not.toBe(null))
    expect(body).toStrictEqual({
      commandType: 'delta_correct',
      targetKey: { viewKey: '12:12:ko:episode-summary' },
      reason: '원문 오기',
      correction: {
        mode: 'source',
        viewPath: 'summaryBase.1',
        correctedFields: { title: 'Recovered chart' },
        sourceIndex: 0,
      },
    })
  })

  it('원어 뷰의 원천 사실 고치기는 확인 단계를 거쳐 방식과 카드 자리만 싣는다', async () => {
    const user = userEvent.setup()
    let body: Record<string, unknown> | null = null
    server.use(
      http.post('*/v1/commands', async ({ request }) => {
        body = (await request.json()) as Record<string, unknown>
        return HttpResponse.json({ commandId: 'cmd-spy' })
      }),
    )
    await pickCard(user, '누락된 좌표', 'en')
    const dialog = await screen.findByRole('dialog')
    await user.click(
      within(dialog).getByRole('radio', { name: '원천 사실 고치기' }),
    )
    // 합쳐진 카드라 고칠 회차 사실을 고른다 — 기본은 가장 최근 회차다.
    expect(within(dialog).getByRole('radio', { name: '9화' })).toBeChecked()
    await user.click(within(dialog).getByRole('radio', { name: '4화' }))
    await user.clear(within(dialog).getByLabelText('새 값'))
    await user.type(within(dialog).getByLabelText('새 값'), 'Recovered chart')
    await user.type(within(dialog).getByLabelText('사유 (필수)'), '원문 오기')

    await user.click(
      within(dialog).getByRole('button', { name: '원천 사실 교정 확인' }),
    )

    const confirmStep = within(dialog).getByRole('region', {
      name: '적재 전 확인',
    })
    expect(
      within(confirmStep).getByText('Missing chart → Recovered chart'),
    ).toBeInTheDocument()
    expect(within(confirmStep).getByText('4화')).toBeInTheDocument()
    expect(body).toBe(null)

    await user.click(
      within(confirmStep).getByRole('button', { name: '확인하고 적재' }),
    )

    await waitFor(() => expect(body).not.toBe(null))
    expect(body).toStrictEqual({
      commandType: 'delta_correct',
      targetKey: { viewKey: '12:12:en:episode-summary' },
      reason: '원문 오기',
      correction: {
        mode: 'source',
        viewPath: 'summaryBase.1',
        correctedFields: { title: 'Recovered chart' },
        sourceIndex: 0,
      },
    })
  })

  it('카드 삭제는 값 입력 없이 확인 뒤 카드 자리만 싣는다', async () => {
    const user = userEvent.setup()
    let body: Record<string, unknown> | null = null
    server.use(
      http.post('*/v1/commands', async ({ request }) => {
        body = (await request.json()) as Record<string, unknown>
        return HttpResponse.json({ commandId: 'cmd-spy' })
      }),
    )
    await pickCard(user, '누락된 좌표', 'en')
    const dialog = await screen.findByRole('dialog')

    await user.click(within(dialog).getByRole('radio', { name: '카드 삭제' }))
    expect(within(dialog).queryByLabelText('새 값')).not.toBeInTheDocument()
    await user.type(within(dialog).getByLabelText('사유 (필수)'), '중복 카드')
    await user.click(
      within(dialog).getByRole('button', { name: '카드 삭제 확인' }),
    )
    await user.click(within(dialog).getByRole('button', { name: '뒤로' }))
    await user.click(
      within(dialog).getByRole('button', { name: '카드 삭제 확인' }),
    )
    await user.click(
      within(dialog).getByRole('button', { name: '확인하고 적재' }),
    )

    await waitFor(() => expect(body).not.toBe(null))
    expect(body).toStrictEqual({
      commandType: 'delta_correct',
      targetKey: { viewKey: '12:12:en:episode-summary' },
      reason: '중복 카드',
      correction: { mode: 'remove', viewPath: 'summaryBase.1' },
    })
  })

  it('출처가 아직 없는 카드는 원천 사실 고치기를 닫고 다음 잡 뒤로 안내한다', () => {
    render(
      <CorrectionComposer
        animeId="12"
        isRebuildPending={false}
        failure={null}
        onFailureClear={() => undefined}
        viewKey="12:12:en:character-graph"
        lang="en"
        blockType="character-graph"
        payload={BLOCK_PAYLOADS['character-graph']}
        target={{
          viewPath: 'characters.0',
          label: '인물 관계도 · 첫 인물',
          values: { description: 'A navigator.' },
          card: cardTargetSchema.parse({
            viewPath: 'characters.0',
            editableFields: ['description'],
            foldKey: 'navigator',
            sourceEditable: false,
            removable: true,
          }),
        }}
        isSubmitting={false}
        onSubmit={() => undefined}
        onClose={() => undefined}
      />,
    )
    const dialog = screen.getByRole('dialog')

    expect(
      within(dialog).getByRole('radio', { name: '원천 사실 고치기' }),
    ).toBeDisabled()
    expect(
      within(dialog).getByText(
        '원천 사실 고치기 — 이 카드의 회차별 사실 정보가 아직 없습니다 — 다음 잡이 돈 뒤 열립니다',
      ),
    ).toBeInTheDocument()
    expect(
      within(dialog).getByRole('radio', { name: '카드 삭제' }),
    ).toBeEnabled()
  })

  it('같은 문장을 여러 회차 사실이 함께 내면 모두 고쳐야 바뀐다고 알린다', async () => {
    const user = userEvent.setup()
    const shared = { description: 'The crew sails north.' }
    render(
      <CorrectionComposer
        animeId="12"
        isRebuildPending={false}
        failure={null}
        onFailureClear={() => undefined}
        viewKey="12:12:en:world-memo"
        lang="en"
        blockType="world-memo"
        payload={BLOCK_PAYLOADS['world-memo']}
        target={{
          viewPath: 'worldMemo.0',
          label: '세계관 메모 · 항로',
          values: shared,
          card: cardTargetSchema.parse({
            viewPath: 'worldMemo.0',
            editableFields: ['description'],
            foldKey: 'route',
            sourceEditable: true,
            removable: true,
            sources: [
              {
                foldKey: 'route',
                episodeOrdinal: 3,
                factPath: 'worldMemo.0',
                fields: shared,
              },
              {
                foldKey: 'route',
                episodeOrdinal: 7,
                factPath: 'worldMemo.0',
                fields: shared,
              },
            ],
          }),
        }}
        isSubmitting={false}
        onSubmit={() => undefined}
        onClose={() => undefined}
      />,
    )
    const dialog = screen.getByRole('dialog')

    await user.click(
      within(dialog).getByRole('radio', { name: '원천 사실 고치기' }),
    )

    expect(
      within(dialog).getByText(
        '같은 문장이 3화·7화 사실에 함께 있습니다 — 모두 고쳐야 바뀝니다',
      ),
    ).toBeInTheDocument()
  })

  it('카드 삭제는 같은 원천 사실이 낸 카드 수를 경고한다', () => {
    render(
      <CorrectionComposer
        animeId="12"
        isRebuildPending={false}
        failure={null}
        onFailureClear={() => undefined}
        viewKey="12:12:en:deduction-board"
        lang="en"
        blockType="deduction-board"
        payload={BLOCK_PAYLOADS['deduction-board']}
        target={{
          viewPath: 'columns.suspects.0',
          label: '증거/추론 보드 · 용의자',
          values: {},
          card: cardTargetSchema.parse({
            viewPath: 'columns.suspects.0',
            editableFields: [],
            foldKey: 'suspect-0',
            factCardCount: 3,
            removable: true,
          }),
        }}
        isSubmitting={false}
        onSubmit={() => undefined}
        onClose={() => undefined}
      />,
    )

    expect(
      within(screen.getByRole('dialog')).getByText(
        '이 카드의 원천 사실이 이 뷰에서 카드 3장을 냅니다 — 3장이 함께 사라집니다',
      ),
    ).toBeInTheDocument()
  })

  it('받은 카드 자리를 그대로 되돌려 보내고 근원 축은 싣지 않는다', async () => {
    const user = userEvent.setup()
    let body: Record<string, unknown> | null = null
    server.use(
      http.post('*/v1/commands', async ({ request }) => {
        body = (await request.json()) as Record<string, unknown>
        return HttpResponse.json({ commandId: 'cmd-spy' })
      }),
    )
    await pickCard(user, '누락된 좌표')
    const dialog = await screen.findByRole('dialog')
    await user.clear(within(dialog).getByLabelText('새 값'))
    await user.type(within(dialog).getByLabelText('새 값'), '되찾은 좌표')
    await user.type(
      within(dialog).getByLabelText('사유 (필수)'),
      '좌표 서술 오류',
    )

    await user.click(
      within(dialog).getByRole('button', { name: '값 교정 적재' }),
    )

    await waitFor(() => expect(body).not.toBe(null))
    expect(body).toStrictEqual({
      commandType: 'delta_correct',
      targetKey: { viewKey: '12:12:ko:episode-summary' },
      reason: '좌표 서술 오류',
      correction: {
        viewPath: 'summaryBase.1',
        correctedFields: { title: '되찾은 좌표' },
      },
    })
  })

  it('사유 없이 적재하면 사유를 요구한다', async () => {
    const user = userEvent.setup()
    await pickCard(user, '누락된 좌표')
    const dialog = await screen.findByRole('dialog')

    await user.click(
      within(dialog).getByRole('button', { name: '값 교정 적재' }),
    )

    expect(
      await within(dialog).findByText('사유를 입력해야 합니다'),
    ).toBeInTheDocument()
  })

  it('상세가 고칠 칸을 비워 준 카드도 그 카드의 모든 칸으로 열린다', async () => {
    const user = userEvent.setup()
    await pickCard(user, '다음 관측')

    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getByText('summaryBase.2')).toBeInTheDocument()
    expect(within(dialog).getByLabelText('새 값')).toHaveValue('다음 관측')
  })

  it('적재에 성공하면 지목 모드가 풀리고 그 뷰 명령 목록이 최신화된다', async () => {
    const user = userEvent.setup()
    await pickCard(user, '누락된 좌표')
    const dialog = await screen.findByRole('dialog')
    await user.type(within(dialog).getByLabelText('사유 (필수)'), '좌표 오류')

    await user.click(
      within(dialog).getByRole('button', { name: '값 교정 적재' }),
    )

    expect(
      await screen.findByText(
        '명령이 쌓였습니다 — 반영은 증분 잡이 소화할 때 이뤄집니다',
      ),
    ).toBeInTheDocument()
    expect(screen.getByRole('button', { name: '값 교정' })).toBeInTheDocument()
    const commands = await screen.findByRole('region', {
      name: '이 뷰의 미소화 명령',
    })
    expect(await within(commands).findByText(/값 교정/)).toBeInTheDocument()
  })

  describe('문자열이 아닌 값', () => {
    /** 계약이 고칠 수 있는 필드로 내는 목록 값 — 전투의 여파 목록 같은 것. */
    function renderListField() {
      const onSubmit = vi.fn()
      render(
        <CorrectionComposer
          animeId="12"
          isRebuildPending={false}
          failure={null}
          onFailureClear={() => undefined}
          viewKey="12:12:ko:battle-record"
          lang="ko"
          blockType="battle-record"
          payload={BLOCK_PAYLOADS['battle-record']}
          target={{
            viewPath: 'battle.0',
            label: '전투 기록 · 첫 교전',
            values: {
              aftermath: ['해도 복원 작업 착수', '남쪽 해협 항로 봉쇄'],
            },
            card: KO_CARD,
          }}
          isSubmitting={false}
          onSubmit={onSubmit}
          onClose={() => undefined}
        />,
      )
      return { onSubmit, dialog: screen.getByRole('dialog') }
    }

    it('목록 값은 JSON 원문으로 열리고 형태를 지켜 보낸다', async () => {
      const user = userEvent.setup()
      const { onSubmit, dialog } = renderListField()

      expect(
        within(dialog).getByText(
          /숫자·목록·객체·null 값이라 JSON 원문으로 편집합니다/,
        ),
      ).toBeInTheDocument()
      expect(within(dialog).getByLabelText('새 값')).toHaveValue(
        JSON.stringify(['해도 복원 작업 착수', '남쪽 해협 항로 봉쇄'], null, 2),
      )

      await user.clear(within(dialog).getByLabelText('새 값'))
      // user-event는 「[」를 키 서술자로 읽으므로 JSON 원문은 붙여 넣는다.
      await user.click(within(dialog).getByLabelText('새 값'))
      await user.paste('["해도 복원 완료"]')
      await user.type(within(dialog).getByLabelText('사유 (필수)'), '여파 정리')
      await user.click(
        within(dialog).getByRole('button', { name: '값 교정 적재' }),
      )

      expect(onSubmit).toHaveBeenCalledWith(
        expect.objectContaining({
          correction: {
            viewPath: 'battle.0',
            correctedFields: { aftermath: ['해도 복원 완료'] },
          },
        }),
      )
    })

    /** 끝나지 않은 전투의 종료 회차 — 계약상 정수 또는 null인 칸이다. */
    function renderNullField() {
      const onSubmit = vi.fn()
      render(
        <CorrectionComposer
          animeId="12"
          isRebuildPending={false}
          failure={null}
          onFailureClear={() => undefined}
          viewKey="12:12:ko:battle-record"
          lang="ko"
          blockType="battle-record"
          payload={BLOCK_PAYLOADS['battle-record']}
          target={{
            viewPath: 'battle.1',
            label: '전투 기록 · 기록소 봉쇄',
            values: { endEp: null },
            card: cardTargetSchema.parse({
              viewPath: 'battle.1',
              editableFields: ['endEp'],
            }),
          }}
          isSubmitting={false}
          onSubmit={onSubmit}
          onClose={() => undefined}
        />,
      )
      return { onSubmit, dialog: screen.getByRole('dialog') }
    }

    it('null 값 칸은 JSON 원문으로 열리고 손대지 않으면 null 그대로 보낸다', async () => {
      const user = userEvent.setup()
      const { onSubmit, dialog } = renderNullField()

      expect(within(dialog).getByLabelText('새 값')).toHaveValue('null')
      expect(
        within(dialog).getByText(
          /숫자·목록·객체·null 값이라 JSON 원문으로 편집합니다/,
        ),
      ).toBeInTheDocument()
      await user.type(within(dialog).getByLabelText('사유 (필수)'), '값 확인')
      await user.click(
        within(dialog).getByRole('button', { name: '값 교정 적재' }),
      )

      expect(onSubmit).toHaveBeenCalledWith(
        expect.objectContaining({
          correction: {
            viewPath: 'battle.1',
            correctedFields: { endEp: null },
          },
        }),
      )
    })

    it('null 값 칸에 숫자를 적으면 숫자로 보낸다', async () => {
      const user = userEvent.setup()
      const { onSubmit, dialog } = renderNullField()

      await user.clear(within(dialog).getByLabelText('새 값'))
      await user.type(within(dialog).getByLabelText('새 값'), '12')
      await user.type(within(dialog).getByLabelText('사유 (필수)'), '전투 종료')
      await user.click(
        within(dialog).getByRole('button', { name: '값 교정 적재' }),
      )

      expect(onSubmit).toHaveBeenCalledWith(
        expect.objectContaining({
          correction: {
            viewPath: 'battle.1',
            correctedFields: { endEp: 12 },
          },
        }),
      )
    })

    it('JSON이 깨지면 적재하지 않고 그 자리에서 알린다', async () => {
      const user = userEvent.setup()
      const { onSubmit, dialog } = renderListField()

      await user.clear(within(dialog).getByLabelText('새 값'))
      await user.click(within(dialog).getByLabelText('새 값'))
      await user.paste('[깨진 값')
      await user.type(within(dialog).getByLabelText('사유 (필수)'), '여파 정리')
      await user.click(
        within(dialog).getByRole('button', { name: '값 교정 적재' }),
      )

      expect(
        await within(dialog).findByText('새 값이 올바른 JSON이 아닙니다'),
      ).toBeInTheDocument()
      expect(onSubmit).not.toHaveBeenCalled()
    })
  })

  describe('본문에 없는 필드', () => {
    it('계약이 알린 필드가 본문에 없으면 선택지에서 빼고 이름만 밝힌다', () => {
      render(
        <CorrectionComposer
          animeId="12"
          isRebuildPending={false}
          failure={null}
          onFailureClear={() => undefined}
          viewKey="12:12:ko:music-releases"
          lang="ko"
          blockType="music-releases"
          payload={BLOCK_PAYLOADS['music-releases']}
          target={{
            viewPath: 'music.0',
            label: '삽입곡 정리 · 별의 항로',
            values: { title: '별의 항로', artist: undefined },
            card: KO_CARD,
          }}
          isSubmitting={false}
          onSubmit={() => undefined}
          onClose={() => undefined}
        />,
      )
      const dialog = screen.getByRole('dialog')

      expect(
        within(dialog).getByText(
          '본문에 없는 필드라 여기서 고칠 수 없습니다 · artist',
        ),
      ).toBeInTheDocument()
      expect(within(dialog).getByLabelText('새 값')).toHaveValue('별의 항로')
    })

    it('본문에 있는 필드가 하나도 없으면 적재를 막는다', () => {
      render(
        <CorrectionComposer
          animeId="12"
          isRebuildPending={false}
          failure={null}
          onFailureClear={() => undefined}
          viewKey="12:12:ko:character-graph"
          lang="ko"
          blockType="character-graph"
          payload={BLOCK_PAYLOADS['character-graph']}
          target={{
            viewPath: 'characters.0.relations.0',
            label: '인물 관계도 · 관계선',
            values: { lineTag: undefined, typeTag: undefined },
            card: KO_CARD,
          }}
          isSubmitting={false}
          onSubmit={() => undefined}
          onClose={() => undefined}
        />,
      )
      const dialog = screen.getByRole('dialog')

      expect(
        within(dialog).getByText(
          '이 뷰만 고치기 — 계약이 알린 필드가 이 카드 본문에 없어 여기서 고칠 수 없습니다',
        ),
      ).toBeInTheDocument()
      expect(
        within(dialog).getByRole('button', { name: '값 교정 적재' }),
      ).toBeDisabled()
    })
  })

  describe('사용자 웹 스키마 검사', () => {
    /** 전투 기록 뷰에서 끝나지 않은 전투 카드를 지목하고 종료 회차 칸을 고른다. */
    async function pickBattleEndEp(user: ReturnType<typeof userEvent.setup>) {
      await renderAppWithSession({
        initialPath: '/anime/12/blocks/views?block=battle-record',
      })
      await screen.findByText('12:12:ko:battle-record')
      await user.click(screen.getByRole('button', { name: '값 교정' }))
      await user.click(
        screen.getByRole('button', { name: '기록소 봉쇄 — 값 교정 대상 선택' }),
      )
      const dialog = await screen.findByRole('dialog')
      await user.click(
        within(dialog).getByRole('combobox', { name: '고칠 필드' }),
      )
      await user.click(await screen.findByRole('option', { name: 'endEp' }))
      return dialog
    }

    function spyCommands() {
      const requests: unknown[] = []
      server.use(
        http.post('*/v1/commands', async ({ request }) => {
          requests.push(await request.json())
          return HttpResponse.json({ commandId: 'cmd-spy' })
        }),
      )
      return requests
    }

    it('사용자 웹이 블록을 숨길 값이면 적재하지 않고 경로와 사유를 알린다', async () => {
      const user = userEvent.setup()
      const requests = spyCommands()
      const dialog = await pickBattleEndEp(user)

      await user.clear(within(dialog).getByLabelText('새 값'))
      await user.type(within(dialog).getByLabelText('새 값'), '"12화"')
      await user.type(within(dialog).getByLabelText('사유 (필수)'), '전투 종료')
      await user.click(
        within(dialog).getByRole('button', { name: '값 교정 적재' }),
      )

      expect(
        await within(dialog).findByText(
          '이 값이면 사용자 화면에서 이 블록 전체가 숨겨집니다 — battle.1.endEp: 숫자 값이어야 합니다 (지금은 문자열)',
        ),
      ).toBeInTheDocument()
      expect(requests).toStrictEqual([])
    })

    it('사용자 웹 스키마를 지나는 값은 그대로 적재한다', async () => {
      const user = userEvent.setup()
      const requests = spyCommands()
      const dialog = await pickBattleEndEp(user)

      await user.clear(within(dialog).getByLabelText('새 값'))
      await user.type(within(dialog).getByLabelText('새 값'), '12')
      await user.type(within(dialog).getByLabelText('사유 (필수)'), '전투 종료')
      await user.click(
        within(dialog).getByRole('button', { name: '값 교정 적재' }),
      )

      await waitFor(() => expect(requests).toHaveLength(1))
      expect(requests[0]).toStrictEqual({
        commandType: 'delta_correct',
        targetKey: { viewKey: '12:12:ko:battle-record' },
        reason: '전투 종료',
        correction: {
          viewPath: 'battle.1',
          correctedFields: { endEp: 12 },
        },
      })
    })
  })
})
