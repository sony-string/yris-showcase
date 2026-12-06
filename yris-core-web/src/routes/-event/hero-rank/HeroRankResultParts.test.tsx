import { act, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { i18n } from '@/lib/i18n'
import ko from '@/locales/ko.json'
import { useAuthStore } from '@/stores/auth-store'
import { renderWithProviders } from '@/test/test-utils'
import { HeroLicense } from './HeroLicense'
import { HeroRankComments } from './HeroRankComments'
import { SaitamaCompare } from './SaitamaCompare'
import { LicenseImageButton } from './share/LicenseImageButton'

const SCORES = { punch: 10, reaction: 18, jump: 12, side: 12.3, written: 30 }
const STRENGTHS = { best: 'reaction', worst: 'punch' } as const

beforeAll(async () => {
  await i18n.changeLanguage('ko')
})

describe('히어로 협회 회원증', () => {
  it('앞면에 등급·순위·회원 번호·특기·보완 과제와 같은 등급 히어로 사진이 보이고, 뒷면 보기를 누르면 능력치와 재해 레벨이 나온다', async () => {
    const user = userEvent.setup()
    renderWithProviders(
      <HeroLicense
        grade="B"
        total={82.3}
        scores={SCORES}
        strengths={STRENGTHS}
        name=""
        onNameChange={() => {}}
        onNameCommit={() => {}}
      />,
    )

    expect(
      screen.getByRole('heading', { level: 1, name: 'B급 27위' }),
    ).toBeInTheDocument()
    expect(screen.getByText('B-0027')).toBeInTheDocument()
    expect(screen.getByRole('img', { name: '후부키' })).toBeInTheDocument()
    expect(screen.getByText('B급 1위')).toBeInTheDocument()
    expect(
      screen.getByText(ko['event.heroRank.license.bestReaction']),
    ).toBeInTheDocument()
    expect(
      screen.getByText(ko['event.heroRank.license.worstPunch']),
    ).toBeInTheDocument()

    await user.click(
      screen.getByRole('button', { name: ko['event.heroRank.license.toBack'] }),
    )

    expect(
      screen.getByText(ko['event.heroRank.license.stats']),
    ).toBeInTheDocument()
    expect(
      screen.getByText('「호랑이」 레벨까지 혼자 맡길 수 있어요'),
    ).toBeInTheDocument()
    // 뒤집힌 동안 앞면(이름 칸)은 키보드가 닿지 않게 막힌다.
    expect(
      screen
        .getByRole('textbox', { name: ko['event.heroRank.license.name'] })
        .closest('[inert]'),
    ).not.toBeNull()
  })

  it('불합격이면 회원 번호 대신 발급 보류이고, 재해 레벨을 칠하지 않는다', async () => {
    const user = userEvent.setup()
    renderWithProviders(
      <HeroLicense
        grade="fail"
        total={52}
        scores={SCORES}
        strengths={null}
        name=""
        onNameChange={() => {}}
        onNameCommit={() => {}}
      />,
    )

    expect(
      screen.getByText(ko['event.heroRank.license.pending']),
    ).toBeInTheDocument()
    expect(screen.getByRole('img', { name: '사이타마' })).toBeInTheDocument()
    expect(screen.getByText('71점으로 합격')).toBeInTheDocument()
    expect(
      screen.getByText(ko['event.heroRank.license.bestEven']),
    ).toBeInTheDocument()
    await user.click(
      screen.getByRole('button', { name: ko['event.heroRank.license.toBack'] }),
    )
    expect(
      screen.getByText(ko['event.heroRank.license.disasterNone']),
    ).toBeInTheDocument()
  })
})

describe('사이타마와 비교', () => {
  it('사이타마(71점)보다 높으면 몇 점 높은지, 낮으면 몇 점 남았는지 알려 준다', () => {
    const { rerender } = renderWithProviders(<SaitamaCompare total={74.3} />)
    expect(
      screen.getByText('입회 시험 점수는 사이타마보다 3.3점 높아요!'),
    ).toBeInTheDocument()

    rerender(<SaitamaCompare total={65} />)
    expect(screen.getByText('사이타마까지 6점 남았어요.')).toBeInTheDocument()
  })
})

describe('히어로들의 한마디', () => {
  it('목록에 쓴 사람의 등급 꼬리표가 붙고, 비회원은 회원증에 적은 이름이 미리 채워진 채로 내 등급과 함께 남긴다', async () => {
    const user = userEvent.setup()
    act(() =>
      useAuthStore.setState({ isSessionResolved: true, accessToken: null }),
    )
    renderWithProviders(
      <HeroRankComments writer={{ total: 82.3, licenseName: '대머리 망토' }} />,
    )

    const seeded = await screen.findByText('스페이스바 부서질 뻔')
    expect(
      within(seeded.closest('li') as HTMLElement).getByText('S급 13위'),
    ).toBeInTheDocument()

    expect(
      screen.getByRole('textbox', {
        name: ko['event.heroRank.comments.nameLabel'],
      }),
    ).toHaveValue('대머리 망토')
    await user.type(
      screen.getByRole('textbox', {
        name: ko['event.heroRank.comments.contentLabel'],
      }),
      '사이타마보다 높게 나옴',
    )
    await user.click(
      screen.getByRole('button', {
        name: ko['event.heroRank.comments.submit'],
      }),
    )

    const mine = await screen.findByText('사이타마보다 높게 나옴')
    const row = within(mine.closest('li') as HTMLElement)
    expect(row.getByText('B급 27위')).toBeInTheDocument()
    expect(row.getByText('대머리 망토')).toBeInTheDocument()
  })
})

describe('표지의 히어로들의 한마디', () => {
  it('시험을 보기 전에도 다른 사람들의 한마디와 등급을 볼 수 있고, 쓰기 칸 대신 시험을 끝내면 쓸 수 있다는 안내가 있다', async () => {
    act(() =>
      useAuthStore.setState({ isSessionResolved: true, accessToken: null }),
    )
    renderWithProviders(<HeroRankComments writer={null} />)

    const seeded = await screen.findByText('스페이스바 부서질 뻔')
    expect(
      within(seeded.closest('li') as HTMLElement).getByText('S급 13위'),
    ).toBeInTheDocument()
    expect(
      screen.getByText(ko['event.heroRank.comments.writeAfterExam']),
    ).toBeInTheDocument()
    expect(
      screen.queryByRole('textbox', {
        name: ko['event.heroRank.comments.contentLabel'],
      }),
    ).not.toBeInTheDocument()
    expect(
      screen.getAllByRole('button', {
        name: ko['event.heroRank.comments.report'],
      }).length,
    ).toBeGreaterThan(0)
  })
})

describe('회원증 이미지 저장', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('누르면 적은 이름이 들어간 회원증 그림을 만들어 내려받는다', async () => {
    const user = userEvent.setup()
    vi.stubGlobal(
      'URL',
      Object.assign(URL, {
        createObjectURL: vi.fn(() => 'blob:mock'),
        revokeObjectURL: vi.fn(),
      }),
    )
    const createImage = vi.fn(() =>
      Promise.resolve(new Blob(['png'], { type: 'image/png' })),
    )
    renderWithProviders(
      <LicenseImageButton
        input={{
          total: 82.3,
          scores: SCORES,
          strengths: STRENGTHS,
          name: '대머리 망토',
        }}
        createImage={createImage}
      />,
    )

    await user.click(
      screen.getByRole('button', {
        name: ko['event.heroRank.license.saveImage'],
      }),
    )

    expect(createImage).toHaveBeenCalledWith(
      expect.objectContaining({
        name: '대머리 망토',
        gradeLabel: 'B급 27위',
        number: 'B-0027',
      }),
    )
    expect(
      await screen.findByText(ko['event.share.imageSaved']),
    ).toBeInTheDocument()
  })
})
