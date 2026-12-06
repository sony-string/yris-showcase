import type { ReactNode } from 'react'
import { Link } from '@tanstack/react-router'
import { Trans, useTranslation } from 'react-i18next'
import { Wordmark } from '@/components/Wordmark'
import { useLanguage } from '@/hooks/use-language'
import {
  COUPANG_PLAY_TRADEMARK_OWNER,
  TVING_TRADEMARK_OWNER,
} from '@/lib/cowatch-ott'
import type { Language } from '@/lib/i18n'

/**
 * 공통 푸터 — 워드마크 + 정책 링크 + 고지 3종 + 저작권(SPEC-FDH-26-shell §3 · 케이스 16·19).
 * Figma `Footer`(node `19:28`) 정합 — 본문 배경(`bg-body`) 위 상단 보더, 세로 스택.
 *
 * 고지는 정책 링크 줄과 © 줄 사이에 OTT(넷플릭스·TVING·쿠팡플레이) → 가이드 출처 → TMDB 순서로 둔다. 글씨는 © 줄과 같은
 * Body/Supporting(12px · 줄높이 20px)이고 **현재 표시 언어로만** 나온다(en·ko 병기 폐기 — 택일
 * 2026-07-22). TMDB 고지만 예외로 두 언어 모두 TMDB가 정한 영어 원문이다.
 *
 * OTT 줄은 **제휴·후원·승인 관계가 없다는 고지**라서 서비스명 `Netflix`·`TVING`·`쿠팡플레이`를 글자로만 적는다
 * (로고 없음). 방이 정해지기 전 자리라 아는 OTT 이름을 모두 쓴다(SD-3 — 화면 문구에 방의 OTT 이름을 넣기로 해 C-3
 * 「OTT 서비스명을 쓰지 않음」과 어긋난다. `/update-context` 대상). TVING·쿠팡플레이 상표권자 이름은
 * `lib/cowatch-ott.ts`의 `TVING_TRADEMARK_OWNER`·`COUPANG_PLAY_TRADEMARK_OWNER` 한 곳에 둔다.
 *
 * 이용약관 링크는 **FDH-28이 채웠다**(SPEC-FDH-28-auth-fe §7 작업 7 — 정책 문서 2종 + 푸터 링크).
 * 셸이 이 자리를 비워 뒀던 것은 대상 페이지 소유가 FDH-28이었기 때문이고, 그 페이지가 도착했다.
 * 문구 키가 `footer.*`가 아니라 `policy.terms.name`인 것은 §9가 그 키를 "푸터·모달 링크·페이지
 * 제목 공용"으로 지정했기 때문이다 — 같은 이름을 세 군데에 따로 적지 않는다.
 */

/**
 * 공식 배포처의 Alt short(blue) 원본 그대로 — 출처·수령일은 `public/brand/README.md`. 푸터가 없는 이벤트
 * 화면(학생회·쿠루미 출처 줄)도 같은 로고를 쓴다.
 */
export const TMDB_LOGO_SRC = '/brand/tmdb_blue_short.svg'

/**
 * TMDB가 요구하는 고지 원문(constraints.md C-6). 번역 허용 여부가 규정에 없어 i18n 번들에 넣지
 * 않는다 — Spotify 버튼 문구(`SpotifyLinkButton`)와 같은 처리다. 이벤트 화면 출처 줄도 이 원문을 그대로 쓴다.
 */
export const TMDB_NOTICE =
  'This service uses TMDB and the TMDB APIs but is not endorsed, certified, or otherwise approved by TMDB.'

/** 문의 메일 주소 — 주소는 번역 대상이 아니라 번들 밖에 둔다. */
const CONTACT_EMAIL = 'yris.anime@gmail.com'

/** 화면 아래에 고정된 UI(가이드 챗봇 입력바)가 푸터가 보이는지 알아낼 때 찾는 id다. */
export const SITE_FOOTER_ID = 'site-footer'

const FANDOM_URL = 'https://www.fandom.com'
const WIKIPEDIA_URL = 'https://ko.wikipedia.org'

/** CC BY-SA 4.0 증서는 표시 언어판으로 연다 — 영어는 언어 접미 없는 기본 증서다. */
const CC_BY_SA_URL: Record<Language, string> = {
  ko: 'https://creativecommons.org/licenses/by-sa/4.0/deed.ko',
  en: 'https://creativecommons.org/licenses/by-sa/4.0/',
}

/** 고지 3줄과 © 줄이 함께 쓰는 Figma Body/Supporting(12px · 줄높이 20px) + 보조 텍스트 색. */
const SUPPORTING_TEXT = 'text-secondary text-sm leading-5 font-medium'

export function Footer() {
  const { t } = useTranslation()
  const language = useLanguage()

  return (
    <footer
      id={SITE_FOOTER_ID}
      className="border-border bg-body border-t pointer-coarse:group-has-[[data-page=cowatch-chat]]/shell:hidden pointer-coarse:group-has-[[data-page=tier-board]]/shell:hidden"
    >
      <div className="mx-auto flex max-w-360 flex-col items-start gap-3 px-4 py-8 lg:px-12">
        {/* 좁은 화면에서는 링크 줄이 워드마크 아래로 넘어간다. */}
        <div className="flex flex-wrap items-center gap-x-8 gap-y-3">
          <Wordmark isCompact />

          <div className="flex flex-wrap items-center gap-4">
            <Link
              to="/policies/privacy-policy"
              className="text-primary hover:underline hover:underline-offset-4"
            >
              {t('footer.privacyPolicy')}
            </Link>
            <Link
              to="/policies/terms"
              className="text-primary hover:underline hover:underline-offset-4"
            >
              {t('policy.terms.name')}
            </Link>
            {/* 문의 창구는 정책 링크 줄 끝이다 — 어느 화면에서든 같은 자리에서 찾을 수 있다. */}
            <Link
              to="/support"
              className="text-primary hover:underline hover:underline-offset-4"
            >
              {t('footer.contact')}
            </Link>
          </div>
        </div>

        <div className="flex w-full flex-col gap-1">
          {/* 문의 폼(`/support`)과 따로, 메일로 바로 닿는 길이다. */}
          <p className={SUPPORTING_TEXT}>
            {t('footer.contactEmail')}{' '}
            <a
              href={`mailto:${CONTACT_EMAIL}`}
              className="text-primary underline"
            >
              {CONTACT_EMAIL}
            </a>
          </p>
          <p className={SUPPORTING_TEXT}>
            {t('footer.ottNotice', {
              tvingOwner: TVING_TRADEMARK_OWNER[language],
              coupangPlayOwner: COUPANG_PLAY_TRADEMARK_OWNER[language],
            })}
          </p>
          <p className={SUPPORTING_TEXT}>
            <Trans
              t={t}
              i18nKey="footer.guideSources"
              components={{
                fandom: <NoticeLink href={FANDOM_URL} />,
                wikipedia: <NoticeLink href={WIKIPEDIA_URL} />,
                license: <NoticeLink href={CC_BY_SA_URL[language]} />,
              }}
            />
          </p>
          {/* 모바일은 로고를 문구 위에 쌓고, 데스크톱은 문구 왼쪽에 둔다. 로고 칸은 위아래 4px 여백을
              둔 20px 높이라 문구 첫 줄과 높이가 같다 — 문구가 두 줄로 넘어가도 로고는 첫 줄에 붙는다.
              TMDB 로고는 우리 워드마크(36px)보다 눈에 덜 띄어야 한다(TMDB 규정) — 높이는 Figma 값 12px. */}
          <div className="flex flex-col items-start lg:flex-row lg:gap-2">
            <div className="flex shrink-0 py-1">
              <img src={TMDB_LOGO_SRC} alt="TMDB" className="h-3 w-auto" />
            </div>
            <p lang="en" className={`min-w-0 ${SUPPORTING_TEXT}`}>
              {TMDB_NOTICE}
            </p>
          </div>
        </div>

        <p className={SUPPORTING_TEXT}>{t('footer.copyright')}</p>
      </div>
    </footer>
  )
}

interface NoticeLinkProps {
  href: string
  /** 링크 글자는 번들 문장의 태그 안쪽을 `<Trans>`가 채운다. */
  children?: ReactNode
}

/** 고지 문장 안 외부 링크 — 새 탭으로 열어 보던 화면을 지킨다. 밑줄 위치는 Figma대로 글꼴 기본값이다. */
function NoticeLink({ href, children }: NoticeLinkProps) {
  return (
    <a
      href={href}
      target="_blank"
      rel="noopener noreferrer"
      className="text-primary underline"
    >
      {children}
    </a>
  )
}
