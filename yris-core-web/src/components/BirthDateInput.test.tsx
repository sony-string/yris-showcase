import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useState } from 'react'
import { describe, expect, it } from 'vitest'

import { BirthDateInput } from '@/components/BirthDateInput'
import { toIsoBirthDate } from '@/lib/birth-date'
import { i18n } from '@/lib/i18n'
import { renderWithProviders } from '@/test/test-utils'

/** `renderWithProviders`는 라우터를 태우지 않아 표시 언어를 세우지 않는다 — 문구 정본이 한국어라 여기서 못박는다. */
async function renderInput(initial = '') {
  await i18n.changeLanguage('ko')
  return renderWithProviders(<Harness initial={initial} />)
}

function Harness({ initial = '' }: { initial?: string }) {
  const [value, setValue] = useState(initial)
  return (
    <>
      <BirthDateInput value={value} onChange={setValue} />
      <output data-testid="iso">{value}</output>
    </>
  )
}

describe('<BirthDateInput />', () => {
  it('숫자만 쳐도 YYYY.MM.DD로 점이 끼고 8자리가 되면 ISO 값을 올린다', async () => {
    const user = userEvent.setup()
    await renderInput()

    await user.type(screen.getByLabelText(/^생년월일/), '20010416')

    expect(screen.getByLabelText(/^생년월일/)).toHaveValue('2001.04.16')
    expect(screen.getByTestId('iso')).toHaveTextContent('2001-04-16')
  })

  it('대시·슬래시를 섞어 쳐도 같은 값이 된다', async () => {
    const user = userEvent.setup()
    await renderInput()

    await user.type(screen.getByLabelText(/^생년월일/), '2001-04/16')

    expect(screen.getByTestId('iso')).toHaveTextContent('2001-04-16')
  })

  it('8자리가 안 되면 값을 올리지 않는다', async () => {
    const user = userEvent.setup()
    await renderInput()

    await user.type(screen.getByLabelText(/^생년월일/), '200104')

    expect(screen.getByLabelText(/^생년월일/)).toHaveValue('2001.04')
    expect(screen.getByTestId('iso')).toHaveTextContent('')
  })

  it('달력에 없는 날짜는 오류로 알리고 값을 올리지 않는다', async () => {
    const user = userEvent.setup()
    await renderInput()

    await user.type(screen.getByLabelText(/^생년월일/), '20010230')

    // Astryx `FieldStatus`는 같은 문구를 화면 읽기용 공용 안내 영역(`aria-live`, body 직속)에도 한 박자 늦게 넣는다 —
    // 부하에 따라 그 영역이 먼저 차면 같은 글자가 둘이라 흔들렸다. 칸 아래 보이는 문구만 본다.
    expect(
      screen.getByText('올바른 날짜가 아니에요.', {
        ignore: 'script, style, [aria-live]',
      }),
    ).toBeVisible()
    expect(screen.getByTestId('iso')).toHaveTextContent('')
  })

  it('지우기 버튼을 누르면 값이 비워진다', async () => {
    const user = userEvent.setup()
    await renderInput('2001-04-16')

    await user.click(
      screen.getByRole('button', {
        name: (name) => name.includes('생년월일'),
      }),
    )

    expect(screen.getByLabelText(/^생년월일/)).toHaveValue('')
    expect(screen.getByTestId('iso')).toHaveTextContent('')
  })
})

describe('toIsoBirthDate', () => {
  it('윤년 2월 29일은 받고 평년 2월 29일은 거른다', () => {
    expect(toIsoBirthDate('2012.02.29')).toBe('2012-02-29')
    expect(toIsoBirthDate('2013.02.29')).toBeUndefined()
  })
})
