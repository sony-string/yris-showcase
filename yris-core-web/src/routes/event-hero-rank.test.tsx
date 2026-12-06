import { afterEach, describe, expect, it, vi } from 'vitest'
import { act, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { TMDB_NOTICE } from '@/components/Footer'
import { renderApp } from '@/test/test-utils'
import ko from '@/locales/ko.json'

/**
 * 「히어로 협회 등급 판정」(`/event/hero-rank`) — 표지·친구 결과·출처 줄과 펀치 측정 한 판을 본다. 시험의 시간은
 * 가짜 시계로 돌린다(셋 세기 3초, 연타 10초).
 */

const PATH = '/event/hero-rank'

afterEach(() => {
  vi.useRealTimers()
})

describe('히어로 협회 등급 판정 이벤트', () => {
  it('표지는 시험 이름·다섯 가지 시험·시작 버튼을 보여 주고, 맨 아래 출처 줄에 권리 표기와 TMDB 고지를 단다', async () => {
    await renderApp({ initialPath: PATH })

    expect(
      screen.getByRole('heading', {
        level: 1,
        name: ko['event.heroRank.intro.title'],
      }),
    ).toBeInTheDocument()
    for (const key of ['punch', 'reaction', 'jump', 'side', 'written']) {
      expect(
        screen.getByText(ko[`event.heroRank.${key}.title` as keyof typeof ko], {
          exact: false,
        }),
      ).toBeInTheDocument()
    }
    expect(
      screen.getByRole('button', { name: ko['event.heroRank.intro.start'] }),
    ).toBeInTheDocument()
    expect(
      screen.getByText('©ONE・村田雄介/集英社・ヒーロー協会本部'),
    ).toBeInTheDocument()
    expect(screen.getByText(TMDB_NOTICE)).toBeInTheDocument()
    expect(
      screen.getByText(ko['event.heroRank.frame.disclaimer']),
    ).toBeInTheDocument()
  })

  it('표지 아래에 히어로들의 한마디가 보여 시험을 보지 않아도 다른 사람들의 등급과 한마디를 읽을 수 있다', async () => {
    await renderApp({ initialPath: PATH })

    expect(await screen.findByText('스페이스바 부서질 뻔')).toBeInTheDocument()
    expect(
      screen.getByText(ko['event.heroRank.comments.writeAfterExam']),
    ).toBeInTheDocument()
  })

  it('친구가 보낸 주소(?s=)로 들어오면 표지에 친구의 등급·순위가 뜬다 — 예전 주소의 ?n=은 무시한다', async () => {
    await renderApp({ initialPath: `${PATH}?s=823&n=reaction-punch` })

    expect(
      screen.getByText(ko['event.heroRank.friend.label']),
    ).toBeInTheDocument()
    expect(screen.getByText('B급 27위')).toBeInTheDocument()
  })

  it('주소의 친구 결과 값이 범위 밖이면 친구 카드를 띄우지 않는다', async () => {
    await renderApp({ initialPath: `${PATH}?s=5000` })

    expect(
      screen.queryByText(ko['event.heroRank.friend.label']),
    ).not.toBeInTheDocument()
  })

  it('왼쪽 위 이벤트 이름을 누르면 진행 중인 시험을 접고 첫 화면으로 돌아가고, 오른쪽 위는 Yris로 간다', async () => {
    const user = userEvent.setup()
    await renderApp({ initialPath: PATH })

    await user.click(
      screen.getByRole('button', { name: ko['event.heroRank.intro.start'] }),
    )
    expect(
      screen.getByRole('region', { name: ko['event.heroRank.punch.title'] }),
    ).toBeInTheDocument()

    await user.click(
      screen.getByRole('link', {
        name: ko['event.heroRank.frame.home'],
      }),
    )
    expect(
      screen.getByRole('heading', {
        level: 1,
        name: ko['event.heroRank.intro.title'],
      }),
    ).toBeInTheDocument()
    expect(
      screen.getByRole('link', {
        name: new RegExp(ko['event.heroRank.frame.toYris']),
      }),
    ).toHaveAttribute('href', '/')
  })

  it('펀치 측정은 셋을 센 뒤 10초 동안 스페이스바 연타 횟수를 세고 점수를 보여 준다', async () => {
    await renderApp({ initialPath: PATH })
    vi.useFakeTimers({
      shouldAdvanceTime: true,
      toFake: [
        'setTimeout',
        'clearTimeout',
        'setInterval',
        'clearInterval',
        'performance',
      ],
    })
    const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime })

    await user.click(
      screen.getByRole('button', { name: ko['event.heroRank.intro.start'] }),
    )
    const exam = screen.getByRole('region', {
      name: ko['event.heroRank.punch.title'],
    })
    await user.click(
      within(exam).getByRole('button', {
        name: ko['event.heroRank.exam.start'],
      }),
    )
    // 3·2·1 — 한 초씩 넘겨야 다음 초의 타이머가 걸린다.
    for (let second = 0; second < 3; second += 1) {
      act(() => vi.advanceTimersByTime(1000))
    }

    for (let index = 0; index < 30; index += 1) await user.keyboard('[Space]')
    act(() => vi.advanceTimersByTime(10_100))

    expect(within(exam).getByText('연타 30회')).toBeInTheDocument()
    expect(within(exam).getByText('2.9 / 20점')).toBeInTheDocument()
    expect(
      within(exam).getByRole('button', {
        name: ko['event.heroRank.exam.next'],
      }),
    ).toBeInTheDocument()
  })
})
