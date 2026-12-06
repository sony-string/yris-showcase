import { useTranslation } from 'react-i18next'
import { MusicLinkButton } from '@/blocks/MusicLinkButton'
import { linkKindOf } from '@/blocks/music-links'

/**
 * YouTube 규격 버튼 (SPEC-FDH-149-web §2·§3 · PRD-FDH-149 FR-3·FR-5·FR-6).
 *
 * YouTube는 문구를 강제하지 않아 표시 언어에 따른다(`YouTube에서 듣기` / `Listen on YouTube` —
 * 장부 SD-3). 아이콘은 원색 그대로 높이 20px(FR-6 최소값)이고, 흰 surface 위에만 놓인다(FR-7).
 */

/**
 * 공식 배포본 `youtube-icon.zip`(brand.youtube)의 Digital/01 Red 파일명 그대로 — 출처·수령일은
 * `public/brand/README.md`. zip에 벡터는 ai·eps뿐이라 웹용 디지털 PNG 원본을 쓴다(변환 = 재그리기 금지).
 */
const YOUTUBE_ICON_SRC = '/brand/yt_icon_red_digital.png'

interface YouTubeLinkButtonProps {
  title: string
  url: string
}

export function YouTubeLinkButton({ title, url }: YouTubeLinkButtonProps) {
  const { t } = useTranslation()
  const linkKind = linkKindOf('youtube', url)

  return (
    <MusicLinkButton
      provider="youtube"
      href={url}
      linkKind={linkKind}
      ariaLabel={t(`guide.music.youtube.aria.${linkKind}`, { title })}
      logo={<img src={YOUTUBE_ICON_SRC} alt="" className="h-5 w-auto" />}
    >
      {t('guide.music.youtube.label')}
    </MusicLinkButton>
  )
}
