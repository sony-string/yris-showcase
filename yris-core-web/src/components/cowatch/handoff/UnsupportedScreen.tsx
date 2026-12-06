import { Link } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { HandoffLayout } from './HandoffLayout'
import { PuzzleIcon } from './HandoffIcons'
import { PRIMARY_LINK } from './handoff-styles'

/**
 * `/cowatch/unsupported` 본문(W10b) — 방 만들기는 PC 크롬 계열에서만 된다는 안내와 「목록으로」.
 *
 * 확장 확인은 보내지 않는다. 방 대상은 라우트가 방 모달로 옮겨서(채팅 참여) 대상 칸이 없다.
 */
export function UnsupportedScreen() {
  const { t } = useTranslation()

  return (
    <HandoffLayout
      icon={<PuzzleIcon className="size-7" />}
      title={t('cowatch.unsupported.title')}
      body={t('cowatch.unsupported.bodyOther')}
      focusKey="unsupported"
      actions={
        <Link to="/cowatch" className={PRIMARY_LINK}>
          {t('cowatch.handoffTarget.list')}
        </Link>
      }
      footer={
        <p className="text-secondary text-[13px]">
          {t('cowatch.unsupported.footnote')}
        </p>
      }
    />
  )
}
