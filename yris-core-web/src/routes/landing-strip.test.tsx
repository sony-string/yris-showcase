import { useState, type ReactElement } from 'react'
import { afterEach, describe, expect, it } from 'vitest'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { i18n, type Language } from '@/lib/i18n'
import { EpisodeStrip } from './-landing/EpisodeStrip'
import {
  AUTO_REVEAL_EPISODE,
  FRIEREN_SEASON1_EPISODE_COUNT,
  frierenStillUrl,
} from './-landing/frieren-episodes'

/**
 * 랜딩 회차 띠(`EpisodeStrip`) — 가이드 챕터의 스포일러 경계 데모가 쓰는 공용 부품의 계약.
 *
 * 띠의 약속은 셋이다: 손잡이 앞만 본 회차이고 뒤는 서리 면에 번호·제목만 있다, 조작은 슬라이더 하나로
 * 키보드·누르기 모두 된다, 공개 범위(`revealUpTo`와 사용자가 직접 닿은 회차) 뒤 프레임에는 `<img>` 자체가
 * 없다(브라우저가 스틸을 요청하지 않는다). 스틸 경로가 아직 비어 있으면 공개 범위 안에서도 이미지 대신
 * 번호 자리표시가 선다 — 경로가 채워지면 같은 단언이 이미지가 실제로 붙는지까지 본다.
 */

const MAX = FRIEREN_SEASON1_EPISODE_COUNT
const UNWATCHED = '아직 안 본 회차'

async function renderStrip(ui: ReactElement, language: Language = 'ko') {
  await i18n.changeLanguage(language)
  return render(ui)
}

/** 부모가 회차를 들고 있는 조작형 띠 — 페이지에서 쓰는 모양 그대로다. */
function InteractiveStrip({ initial = AUTO_REVEAL_EPISODE }) {
  const [episode, setEpisode] = useState(initial)
  return (
    <EpisodeStrip
      episode={episode}
      max={MAX}
      revealUpTo={AUTO_REVEAL_EPISODE}
      onEpisodeChange={setEpisode}
    />
  )
}

/** 회차 프레임 목록 — 이름은 표시 언어를 따른다. */
function frames(): HTMLElement[] {
  const list = screen.getByRole('list', {
    name: /^(시즌 1 회차|Season 1 episodes)$/,
  })
  return within(list).getAllByRole('listitem')
}

function frame(episode: number): HTMLElement {
  const found = frames()[episode - 1]
  if (found === undefined) throw new Error(`${episode}화 프레임이 없다`)
  return found
}

/** 공개 범위 뒤 프레임에는 이미지 요소가 없고, 앞 프레임은 스틸 경로가 있을 때만 이미지가 붙는다. */
function expectStillsOnlyUpTo(revealed: number) {
  frames().forEach((item, index) => {
    const episode = index + 1
    const image = item.querySelector('img')
    if (episode > revealed) {
      expect(image, `${episode}화`).toBeNull()
    } else if (frierenStillUrl(episode) === null) {
      expect(image, `${episode}화`).toBeNull()
    } else {
      expect(image, `${episode}화`).toHaveAttribute(
        'src',
        frierenStillUrl(episode),
      )
      expect(image).toHaveAttribute('loading', 'lazy')
      expect(image).toHaveAttribute('alt', '')
    }
  })
}

/** 본 회차 — 서리 글자도, 첫 잠긴 칸의 「N화도 봤어요?」 단추 글자도 없는 프레임. */
function watchedEpisodes(): number[] {
  return frames()
    .map((item, index) => ({ item, episode: index + 1 }))
    .filter(
      ({ item }) =>
        !within(item).queryByText(UNWATCHED) &&
        !item.textContent?.includes('봤어요?'),
    )
    .map(({ episode }) => episode)
}

afterEach(async () => {
  await i18n.changeLanguage('ko')
})

describe('랜딩 회차 띠', () => {
  it('3화에 선 띠는 1~3화만 본 회차이고, 4화부터는 서리 면에 번호·제목만 있으며 이미지 요소가 없다', async () => {
    await renderStrip(
      <EpisodeStrip episode={3} max={MAX} revealUpTo={AUTO_REVEAL_EPISODE} />,
    )

    expect(frames()).toHaveLength(MAX)
    expect(watchedEpisodes()).toEqual([1, 2, 3])
    expect(frame(4)).toHaveTextContent('4화')
    expect(frame(4)).toHaveTextContent('혼이 잠드는 땅')
    expect(frame(4)).toHaveTextContent(UNWATCHED)
    expect(frame(1)).toHaveTextContent('모험의 끝')
    expectStillsOnlyUpTo(3)
    // 조작 함수를 주지 않으면 정적 표시다 — 슬라이더도, 누를 프레임도 없다.
    expect(screen.queryByRole('slider')).not.toBeInTheDocument()
    expect(screen.queryByRole('button')).not.toBeInTheDocument()
    expect(screen.getByText('화까지')).toHaveTextContent('3화까지')
  })

  it('→ ← 키로 한 화씩 옮기면 손잡이 값과 서리가 함께 바뀌고, Home·End는 처음과 끝으로 간다 — 탭 순서는 첫 잠긴 칸 단추, 손잡이 순이다', async () => {
    const user = userEvent.setup()
    await renderStrip(<InteractiveStrip />)

    await user.tab()
    expect(screen.getByRole('button', { name: '4화까지 봤어요' })).toHaveFocus()
    await user.tab()
    const slider = screen.getByRole('slider', { name: '여기까지 봤어요' })
    expect(slider).toHaveFocus()
    expect(slider).toHaveAttribute('aria-valuenow', '3')

    await user.keyboard('{ArrowRight}')

    expect(slider).toHaveAttribute('aria-valuenow', '4')
    expect(slider).toHaveAttribute('aria-valuetext', '4화까지 봤어요')
    expect(watchedEpisodes()).toEqual([1, 2, 3, 4])

    await user.keyboard('{ArrowLeft}{ArrowLeft}')

    expect(slider).toHaveAttribute('aria-valuenow', '2')
    expect(frame(3)).toHaveTextContent('3화도 봤어요?')
    expect(frame(4)).toHaveTextContent(UNWATCHED)

    await user.keyboard('{End}')
    expect(slider).toHaveAttribute('aria-valuenow', String(MAX))
    expect(watchedEpisodes()).toHaveLength(MAX)

    await user.keyboard('{Home}')
    expect(slider).toHaveAttribute('aria-valuenow', '1')
    expect(watchedEpisodes()).toEqual([1])
  })

  it('프레임을 누르면 그 회차까지 본 것으로 옮겨진다', async () => {
    const user = userEvent.setup()
    await renderStrip(<InteractiveStrip />)

    await user.click(screen.getByRole('button', { name: '6화까지 봤어요' }))

    expect(screen.getByRole('slider')).toHaveAttribute('aria-valuenow', '6')
    expect(watchedEpisodes()).toEqual([1, 2, 3, 4, 5, 6])
  })

  it('스틸은 3화와 방문자가 직접 옮겨 닿은 가장 먼 회차까지만 불러오고, 손잡이를 되돌려도 그 뒤는 여전히 이미지 요소가 없다', async () => {
    const user = userEvent.setup()
    await renderStrip(<InteractiveStrip />)

    expectStillsOnlyUpTo(3)

    screen.getByRole('slider').focus()
    await user.keyboard('{ArrowRight}{ArrowRight}')

    expectStillsOnlyUpTo(5)

    await user.keyboard('{ArrowLeft}{ArrowLeft}{ArrowLeft}')

    // 되돌아가도 이미 연 4·5화는 서리 밑에 남고, 6화부터는 여전히 요청하지 않는다.
    expect(screen.getByRole('slider')).toHaveAttribute('aria-valuenow', '2')
    expect(frame(4)).toHaveTextContent(UNWATCHED)
    expectStillsOnlyUpTo(5)
  })

  it('조작형 띠의 첫 잠긴 칸은 「N화도 봤어요?」 단추가 되고, 나머지 잠긴 칸은 자물쇠만 보인다 — 「아직 안 본 회차」 글자는 보조 기술에 남는다', async () => {
    const user = userEvent.setup()
    await renderStrip(<InteractiveStrip />)

    expect(frame(4)).toHaveTextContent('4화도 봤어요?')
    for (const episode of [5, 6, MAX]) {
      expect(within(frame(episode)).getByText(UNWATCHED)).toHaveClass('sr-only')
    }

    await user.click(screen.getByRole('button', { name: '5화까지 봤어요' }))

    expect(frame(6)).toHaveTextContent('6화도 봤어요?')
    expect(frame(4)).not.toHaveTextContent('봤어요?')
  })

  it('정적인 띠(조작 없음)의 첫 잠긴 칸은 단추가 아니라 「아직 안 본 회차」 글자를 보인다', async () => {
    await renderStrip(
      <EpisodeStrip episode={3} max={MAX} revealUpTo={AUTO_REVEAL_EPISODE} />,
    )

    expect(within(frame(4)).getByText(UNWATCHED)).not.toHaveClass('sr-only')
    expect(frame(4)).not.toHaveTextContent('봤어요?')
  })

  it('영어로 보면 회차 제목과 서리 문구가 영어다', async () => {
    await renderStrip(
      <EpisodeStrip episode={3} max={MAX} revealUpTo={AUTO_REVEAL_EPISODE} />,
      'en',
    )

    expect(frame(4)).toHaveTextContent('The Land Where Souls Rest')
    expect(frame(4)).toHaveTextContent('Not watched yet')
    expect(frame(4)).toHaveTextContent('Ep. 4')
  })
})
