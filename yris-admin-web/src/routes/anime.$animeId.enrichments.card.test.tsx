import { beforeEach, describe, expect, it } from 'vitest'
import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import {
  ENRICHMENT_ANIME_ID,
  resetEnrichmentMocks,
} from '@/mocks/enrichment-handlers'
import { renderAppWithSession } from '@/test/test-utils'

/**
 * 보강 후보 카드 — 재료 12종·빈 값 여덟 갈래·조건 배지·여닫이·판정 축 (SPEC-FDH-143-web §4
 * 케이스 2~12).
 *
 * 기본 목이 곧 계약 예시라 카드마다 갈라지는 값이 이미 들어 있다 — 첫 쪽의 눈에 띄는 9건이
 * 이 파일의 대상이고, 블록 종류가 서로 달라 카드 이름으로 짚힌다.
 */

const TAB_PATH = `/anime/${ENRICHMENT_ANIME_ID}/enrichments`

const FULL_CARD = '1화 · 능력 정리 후보'
const EMPTY_CARD = '1화 · 단서 정리 후보'
const UNKNOWN_CARD = '1화 · future-block 후보'
const PROMOTE_PENDING_CARD = '2화 · 전투 기록 후보'
const REJECT_PENDING_CARD = '2화 · 세계관 메모 후보'
const FOUR_FINDINGS_CARD = '2화 · 증거/추론 보드 후보'

/** 카드 하나 안으로 좁힌다 — 한 쪽에 20장이 서 있어 이름으로 짚지 않으면 다른 카드가 걸린다. */
async function card(name: string) {
  return within(await screen.findByRole('article', { name }))
}

beforeEach(() => {
  resetEnrichmentMocks()
})

describe('<EnrichmentCard /> 재료', () => {
  it('모든 칸이 찬 후보의 재료 12종이 카드 안에서 읽힌다 (케이스 2)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    const full = await card(FULL_CARD)

    expect(full.getByRole('heading', { level: 3 })).toHaveTextContent('1화')
    expect(full.getByText(/회차 제목 1화 · 별을 줍는 아이/)).toBeInTheDocument()
    expect(full.getByText(/블록 종류 능력 정리/)).toBeInTheDocument()
    expect(full.getByText(/신뢰도 0\.912/)).toBeInTheDocument()
    expect(full.getByText(/임계값 0\.850/)).toBeInTheDocument()
    expect(
      full.getByText(/본문 루카의 별빛 감응은 달빛 아래에서만/),
    ).toBeInTheDocument()
    expect(
      full.getByRole('button', { name: '구조 본문 전량 보기' }),
    ).toBeInTheDocument()
    expect(full.getByText(/인용 줄 번호 12, 48/)).toBeInTheDocument()
    expect(
      full.getByText(/21:character:luca, 21:term:starlight-resonance/),
    ).toBeInTheDocument()
    expect(
      within(full.getByRole('group', { name: '수용 조건' })).getAllByText(
        /[✓×]/,
      ),
    ).toHaveLength(5)
    expect(full.getByText(/오기로 보인다/)).toBeInTheDocument()
    expect(
      full.getByText(/하네스 정지 사유 수리 한도 도달/),
    ).toBeInTheDocument()
  })

  it('조건 5종이 ✓와 ×로 갈려 표시된다 — ④만 거짓인 후보 (케이스 3)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    const conditions = within(
      (await card(FULL_CARD)).getByRole('group', { name: '수용 조건' }),
    )

    expect(conditions.getByText('① 줄 인용 ✓')).toBeInTheDocument()
    expect(conditions.getByText('② 신뢰도 ✓')).toBeInTheDocument()
    expect(conditions.getByText('③ 전방 누출 없음 ✓')).toBeInTheDocument()
    expect(conditions.getByText('④ 하네스 ×')).toBeInTheDocument()
    expect(conditions.getByText('⑤ 신규 엔티티 없음 ✓')).toBeInTheDocument()
  })

  it('신뢰도·임계값·회차 제목의 빈 값이 서로 다르게 표시된다 (케이스 4)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    const empty = await card(EMPTY_CARD)

    expect(empty.getByText(/신뢰도 점수 없음/)).toBeInTheDocument()
    expect(empty.getByText(/임계값 임계값 기록 없음/)).toBeInTheDocument()
    expect(empty.getByText(/회차 제목 회차 제목 미확보/)).toBeInTheDocument()
  })

  it('빈 값 여덟 갈래가 한 카드에서 각각 제 문면으로 선다 — 하나로 뭉치지 않는다 (케이스 5)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    const empty = await card(EMPTY_CARD)

    for (const text of [
      '회차 제목 미확보',
      '점수 없음',
      '임계값 기록 없음',
      '구조 파손 — 본문 키가 없는 후보',
      '인용 0건',
      '참조 0건',
      '지적 없음',
      '하네스 미실행',
    ]) {
      expect(empty.getByText(new RegExp(text))).toBeInTheDocument()
    }
  })

  it('미지 블록 종류·미지 정지 사유는 계약값 원문으로 그려지고 카드가 죽지 않는다 (케이스 6)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    const unknown = await card(UNKNOWN_CARD)

    expect(unknown.getByText(/블록 종류 future-block/)).toBeInTheDocument()
    expect(
      unknown.getByText(/하네스 정지 사유 future_stop/),
    ).toBeInTheDocument()
    // 파싱 실패로 쪽이 죽지 않았다 — 다른 카드도 함께 서 있다.
    expect(screen.getAllByRole('article').length).toBeGreaterThan(1)
  })

  it('하네스 지적의 채점 기준·대상·사유·근거 줄이 표시되고 근거 줄이 없으면 그 자리만 빈다 (케이스 7)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    const full = await card(FULL_CARD)

    expect(
      full.getByText(/채점 기준 naming-consistency · 대상 본문 2문장/),
    ).toBeInTheDocument()
    expect(full.getByText(/근거 줄 48/)).toBeInTheDocument()

    // 두 번째 지적은 근거 줄이 없다 — 펼쳐 보면 나머지 세 칸은 그대로 선다.
    await userEvent.click(
      full.getByRole('button', { name: '하네스 지적 1건 더 보기' }),
    )

    expect(
      full.getByText(/채점 기준 citation-scope · 대상 본문 전체/),
    ).toBeInTheDocument()
    expect(
      full.getByText(/사유 근거 줄이 지목되지 않은 서술이 섞여 있다/),
    ).toBeInTheDocument()
    // 「근거 줄 N」 줄은 첫 지적에만 있다 — 둘째 지적은 그 자리만 비었다.
    expect(full.queryAllByText(/^근거 줄 /)).toHaveLength(1)
  })
})

describe('<EnrichmentCard /> 여닫이', () => {
  it('구조 본문 전량은 접힘이 기본이고 펼치면 JSON 원문이 나온다 (케이스 8)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    const full = await card(FULL_CARD)

    expect(full.queryByText(/"block_type"/)).not.toBeInTheDocument()
    const toggle = full.getByRole('button', { name: '구조 본문 전량 보기' })
    expect(toggle).toHaveAttribute('aria-expanded', 'false')

    await userEvent.click(toggle)

    expect(full.getByText(/"block_type": "ability-table"/)).toBeInTheDocument()
    expect(full.getByText(/"reveal_max_episode": 1/)).toBeInTheDocument()
    expect(
      full.getByRole('button', { name: '구조 본문 전량 접기' }),
    ).toHaveAttribute('aria-expanded', 'true')
  })

  it('지적 4건이면 여닫이 이름에 남은 3건이 드러나고 펼치면 4건 전부 선다 (케이스 9)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    const four = await card(FOUR_FINDINGS_CARD)

    expect(four.getByText(/하네스 지적 4건/)).toBeInTheDocument()
    expect(four.getByText(/1번째 지적 사유/)).toBeInTheDocument()
    expect(four.queryByText(/2번째 지적 사유/)).not.toBeInTheDocument()

    await userEvent.click(
      four.getByRole('button', { name: '하네스 지적 3건 더 보기' }),
    )

    for (const index of [1, 2, 3, 4]) {
      expect(four.getByText(`사유 ${index}번째 지적 사유`)).toBeInTheDocument()
    }
  })

  it('참조 키를 나열하고 등재 여부를 말하지 못한다는 사실과 글로서리 길을 함께 낸다 (케이스 10)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    const full = await card(FULL_CARD)

    expect(
      full.getByText(/21:character:luca, 21:term:starlight-resonance/),
    ).toBeInTheDocument()
    expect(
      full.getByText(/어느 참조가 미등재인지는 이 탭이 말하지 못합니다/),
    ).toBeInTheDocument()
    expect(
      full.getByRole('link', { name: '글로서리 탭에서 대조' }),
    ).toHaveAttribute(
      'href',
      expect.stringContaining(`/anime/${ENRICHMENT_ANIME_ID}/glossaries`),
    )
  })
})

describe('<EnrichmentCard /> 판정 축', () => {
  it('대기 후보는 승격·반려가 살아 있고 취소가 없다 (케이스 11)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })
    const full = await card(FULL_CARD)

    expect(full.getByRole('button', { name: '승격' })).toBeEnabled()
    expect(full.getByRole('button', { name: '반려' })).toBeEnabled()
    expect(full.queryByRole('button', { name: '취소' })).not.toBeInTheDocument()
    expect(full.queryByText(/반영 대기/)).not.toBeInTheDocument()
  })

  it('반영 대기 카드는 배지·비활성 판정 버튼·취소·즉시 반영 아님 안내를 함께 세운다 (케이스 12)', async () => {
    await renderAppWithSession({ initialPath: TAB_PATH })

    const promote = await card(PROMOTE_PENDING_CARD)
    expect(promote.getByText('승격 요청함 · 반영 대기')).toBeInTheDocument()
    expect(promote.getByRole('button', { name: '승격' })).toBeDisabled()
    expect(promote.getByRole('button', { name: '반려' })).toBeDisabled()
    expect(promote.getByRole('button', { name: '취소' })).toBeEnabled()
    expect(
      promote.getByText('즉시 반영이 아니며 다음 증분 잡이 소화합니다'),
    ).toBeInTheDocument()

    const reject = await card(REJECT_PENDING_CARD)
    expect(reject.getByText('반려 요청함 · 반영 대기')).toBeInTheDocument()
    expect(reject.getByRole('button', { name: '승격' })).toBeDisabled()
    expect(reject.getByRole('button', { name: '취소' })).toBeEnabled()
  })
})
