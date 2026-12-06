import { describe, expect, it } from 'vitest'
import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { renderApp } from '@/test/test-utils'
import {
  COUPANG_PLAY_TRADEMARK_OWNER,
  TVING_TRADEMARK_OWNER,
} from '@/lib/cowatch-ott'
import ko from '@/locales/ko.json'
import en from '@/locales/en.json'

/**
 * 공통 푸터 — SPEC-FDH-26-shell §4 케이스 16·19 + 출처·고지 3종(Figma `Footer` 19:28).
 *
 * **번역 문구는 번들 값을 참조한다**(사용자 지시 2026-07-25) — 문구를 고쳐도 테스트가 깨지지 않는다.
 * 검증 대상은 **어느 키가 어느 언어로 렌더되는가**다. 고지가 현재 표시 언어로만 나오는 것(병기
 * 폐기 — 택일 2026-07-22)이 이 파일의 주제다.
 *
 * 예외는 TMDB 고지다 — 번들 밖 영어 원문 고정값이라(TMDB 규정) 문장을 그대로 단언한다. 외부 링크의
 * 주소도 출처 표시 의무의 대상이라 값까지 못박는다.
 *
 * 개인정보처리방침 링크 대상 페이지의 본문·법무 확인은 FDH-28 소유라 여기선 자리와 이동만 본다.
 *
 * ⚠ **C-3 가드 없음** — 푸터는 비제휴·상표 고지 목적으로 `Netflix`·`TVING`·`쿠팡플레이`를 적는다(SPEC-FDH-409-web
 * §3.10). 이 자리 밖의 OTT 서비스명 노출을 잡아 줄 자동 그물은 없다 — 구현·리뷰에서 사람이 지켜야 한다.
 */

const TMDB_NOTICE =
  'This service uses TMDB and the TMDB APIs but is not endorsed, certified, or otherwise approved by TMDB.'

/** OTT 고지 화면 글자 — 번들 값의 TVING·쿠팡플레이 상표권자 자리에 그 언어의 값을 넣는다. */
const OTT_NOTICE = {
  ko: ko['footer.ottNotice']
    .replace('{{tvingOwner}}', TVING_TRADEMARK_OWNER.ko)
    .replace('{{coupangPlayOwner}}', COUPANG_PLAY_TRADEMARK_OWNER.ko),
  en: en['footer.ottNotice']
    .replace('{{tvingOwner}}', TVING_TRADEMARK_OWNER.en)
    .replace('{{coupangPlayOwner}}', COUPANG_PLAY_TRADEMARK_OWNER.en),
}

/** `<Trans>` 태그를 걷어낸 화면 글자 — 번들 값에서 링크 표시용 태그만 지운다. */
function plainText(value: string): string {
  return value.replace(/<\/?\w+>/g, '')
}

describe('<Footer />', () => {
  it('한국어 표시 언어에서 고지 3종이 한국어 번들 값으로만 노출된다', async () => {
    await renderApp({ initialPath: '/', language: 'ko' })

    const footer = screen.getByRole('contentinfo')

    expect(footer).toHaveTextContent(OTT_NOTICE.ko)
    expect(footer).toHaveTextContent(plainText(ko['footer.guideSources']))
    expect(footer).toHaveTextContent(TMDB_NOTICE)
    // 병기 없음 — 다른 언어 문구는 화면에 없다.
    expect(footer).not.toHaveTextContent(OTT_NOTICE.en)
    expect(footer).not.toHaveTextContent(plainText(en['footer.guideSources']))
  })

  it('영어 표시 언어에서 고지 3종이 영어 번들 값으로만 노출된다', async () => {
    await renderApp({ initialPath: '/', language: 'en' })

    const footer = screen.getByRole('contentinfo')

    expect(footer).toHaveTextContent(OTT_NOTICE.en)
    expect(footer).toHaveTextContent(plainText(en['footer.guideSources']))
    expect(footer).toHaveTextContent(TMDB_NOTICE)
    expect(footer).not.toHaveTextContent(OTT_NOTICE.ko)
    expect(footer).not.toHaveTextContent(plainText(ko['footer.guideSources']))
  })

  // SPEC-FDH-409-web §4 케이스 58 — TVING 상표권자 이름(SD-27)까지 §3.10 문구 그대로다. 쿠팡플레이 줄은
  // cowatch-extension#66 계약 §7(상표권자 쿠팡 주식회사 / Coupang Corp.).
  it.each([
    [
      'ko',
      'YRIS는 Netflix·TVING·쿠팡플레이와 제휴·후원·승인 관계가 없습니다. Netflix는 Netflix, Inc.의, TVING은 주식회사 티빙의, 쿠팡플레이는 쿠팡 주식회사의 상표입니다.',
    ],
    [
      'en',
      'YRIS has no partnership, sponsorship, or endorsement relationship with Netflix, TVING, or Coupang Play. Netflix is a trademark of Netflix, Inc., TVING is a trademark of TVING Corp., and Coupang Play is a trademark of Coupang Corp.',
    ],
  ] as const)('%s 푸터 OTT 고지는 §3.10 문구다', async (language, notice) => {
    await renderApp({ initialPath: '/', language })

    expect(screen.getByRole('contentinfo')).toHaveTextContent(notice)
  })

  it('가이드 출처 고지의 Fandom·위키백과·CC BY-SA 링크가 새 탭으로 출처 주소를 연다', async () => {
    await renderApp({ initialPath: '/', language: 'ko' })

    const footer = screen.getByRole('contentinfo')
    const expected = [
      ['Fandom', 'https://www.fandom.com'],
      ['위키백과', 'https://ko.wikipedia.org'],
      ['CC BY-SA', 'https://creativecommons.org/licenses/by-sa/4.0/deed.ko'],
    ] as const

    for (const [name, href] of expected) {
      const link = within(footer).getByRole('link', { name })
      expect(link).toHaveAttribute('href', href)
      expect(link).toHaveAttribute('target', '_blank')
      expect(link).toHaveAttribute('rel', 'noopener noreferrer')
    }
  })

  it('영어 표시 언어에서는 CC BY-SA 링크가 영어 기본 증서를 연다', async () => {
    await renderApp({ initialPath: '/', language: 'en' })

    const footer = screen.getByRole('contentinfo')

    expect(
      within(footer).getByRole('link', { name: 'Korean Wikipedia' }),
    ).toHaveAttribute('href', 'https://ko.wikipedia.org')
    expect(
      within(footer).getByRole('link', { name: 'CC BY-SA' }),
    ).toHaveAttribute('href', 'https://creativecommons.org/licenses/by-sa/4.0/')
  })

  it('TMDB 고지 옆에 TMDB 공식 로고가 대체 텍스트 TMDB로 노출된다', async () => {
    await renderApp({ initialPath: '/', language: 'ko' })

    const footer = screen.getByRole('contentinfo')
    const logo = within(footer).getByRole('img', { name: 'TMDB' })

    expect(logo).toHaveAttribute('src', '/brand/tmdb_blue_short.svg')
    // 고지 문장은 두 언어 모두 영어 원문이라 낭독기가 영어로 읽도록 언어를 표시한다.
    expect(within(footer).getByText(TMDB_NOTICE)).toHaveAttribute('lang', 'en')
  })

  it('걷어낸 OTT 독립 서비스·작품 출처 고지가 번들과 화면에 남지 않는다', async () => {
    // 「자세한 출처는 각 가이드에 표기」는 사실이 아니라 지웠다 — 번역 대상으로도 남기지 않는다.
    const removedKeys = ['footer.ottDisclaimer', 'footer.sourceNotice']

    expect(Object.keys(ko).filter((key) => removedKeys.includes(key))).toEqual(
      [],
    )
    expect(Object.keys(en).filter((key) => removedKeys.includes(key))).toEqual(
      [],
    )

    await renderApp({ initialPath: '/', language: 'ko' })

    expect(screen.getByRole('contentinfo')).not.toHaveTextContent(
      '각 가이드에 표기',
    )
  })

  it('푸터에 문의 메일 주소가 메일 링크로 나온다', async () => {
    await renderApp({ initialPath: '/', language: 'ko' })

    const footer = screen.getByRole('contentinfo')
    expect(footer).toHaveTextContent(ko['footer.contactEmail'])
    expect(
      within(footer).getByRole('link', { name: 'yris.anime@gmail.com' }),
    ).toHaveAttribute('href', 'mailto:yris.anime@gmail.com')
  })

  it('푸터의 개인정보처리방침 링크를 누르면 해당 경로로 이동한다', async () => {
    const user = userEvent.setup()
    const { router } = await renderApp({ initialPath: '/', language: 'ko' })

    const footer = screen.getByRole('contentinfo')
    const policyLink = within(footer).getByRole('link', {
      name: ko['footer.privacyPolicy'],
    })

    expect(policyLink).toBeVisible()
    await user.click(policyLink)

    await waitFor(() => {
      expect(router.state.location.pathname).toBe('/policies/privacy-policy')
    })
  })
})
