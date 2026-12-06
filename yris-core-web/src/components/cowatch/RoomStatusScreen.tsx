import { useEffect, useId, useRef, type ReactNode } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { Icon } from '@astryxdesign/core/Icon'
import { ProhibitIcon, SearchMinusIcon } from '@/components/CowatchIcons'
import { RoomModalFrame } from './CowatchModalFrame'
import { SECONDARY_SURFACE } from './modal-styles'

/** 폭은 내용만큼 — 좌우 여백은 시안 3d·4b처럼 20이다. */
const BUTTON = 'h-11 rounded-md px-5 text-base font-bold'

interface RoomStatusScreenProps {
  icon: ReactNode
  title: string
  /** 설명 줄 — 없으면 제목만. */
  lines: string[]
  primary: { label: string; onClick: () => void }
  secondary?: { label: string; onClick: () => void }
  onClose: () => void
}

/**
 * 방 모달의 가운데 정렬 상태 화면 — 제목 줄·방 요약 없이 아이콘 → 제목 → 설명 → 버튼.
 *
 * 제목이 모달 이름이고 설명이 모달 설명이다. 모달 안에서 이 화면으로 바뀌면(참여하기 뒤 강퇴 등)
 * 포커스를 주 버튼으로 옮긴다 — 한 박자 늦춘다, 처음 그려질 때는 다이얼로그가 제 초기 포커스를 잡는다.
 */
function RoomStatusScreen({
  icon,
  title,
  lines,
  primary,
  secondary,
  onClose,
}: RoomStatusScreenProps) {
  const titleId = useId()
  const descriptionId = useId()
  const primaryRef = useRef<HTMLButtonElement>(null)

  useEffect(() => {
    const timer = setTimeout(() => primaryRef.current?.focus(), 0)
    return () => clearTimeout(timer)
  }, [])

  return (
    <RoomModalFrame
      labelledBy={titleId}
      describedBy={lines.length > 0 ? descriptionId : undefined}
      gapClass="gap-3 items-center text-center"
      onClose={onClose}
    >
      <span aria-hidden className="flex">
        {icon}
      </span>
      <h2 id={titleId} className="text-primary text-[18px] font-bold">
        {title}
      </h2>
      {lines.length > 0 && (
        <p id={descriptionId} className="text-secondary text-[13px]">
          {lines.map((line, index) => (
            <span key={index} className="block">
              {line}
            </span>
          ))}
        </p>
      )}
      <div className="mt-2 flex gap-2">
        {secondary !== undefined && (
          <Button
            type="button"
            variant="secondary"
            label={secondary.label}
            className={`${BUTTON} ${SECONDARY_SURFACE}`}
            onClick={secondary.onClick}
          />
        )}
        <Button
          ref={primaryRef}
          type="button"
          variant="primary"
          label={primary.label}
          className={BUTTON}
          onClick={primary.onClick}
        />
      </div>
    </RoomModalFrame>
  )
}

/** 강퇴(3d) — 방장이 내보낸 방에는 끝날 때까지 들어갈 수 없다는 안내와 같이보기 목록으로. */
export function RoomKickedScreen({ onClose }: { onClose: () => void }) {
  const { t } = useTranslation()
  return (
    <RoomStatusScreen
      icon={<ProhibitIcon className="text-error size-11" />}
      title={t('cowatch.join.kicked')}
      lines={[t('cowatch.join.kickedHint'), t('cowatch.join.kickedSuggest')]}
      primary={{ label: t('cowatch.roomModal.toLobby'), onClick: onClose }}
      onClose={onClose}
    />
  )
}

/** 없는 방(4b) — 형식이 틀린 ID·404·응답 모양 오류. */
export function RoomNotFoundScreen({ onClose }: { onClose: () => void }) {
  const { t } = useTranslation()
  return (
    <RoomStatusScreen
      icon={<SearchMinusIcon className="text-border-strong size-11" />}
      title={t('cowatch.roomModal.notFound')}
      lines={[
        t('cowatch.roomModal.notFoundHint'),
        t('cowatch.roomModal.notFoundSuggest'),
      ]}
      primary={{ label: t('cowatch.roomModal.toLobby'), onClick: onClose }}
      onClose={onClose}
    />
  )
}

/** 방 정보를 읽지 못했다 — 모달 안에서만 실패를 보이고 아래 로비는 그대로 둔다. */
export function RoomFailureScreen({
  onClose,
  onRetry,
}: {
  onClose: () => void
  onRetry: () => void
}) {
  const { t } = useTranslation()
  return (
    <RoomStatusScreen
      // 3d·4b와 같은 44 상자·같은 옅은 회색이다. 레지스트리 아이콘은 제 클래스를 덮어써 크기를 받지 않으므로, 감싼 상자가 색을 주고
      // 안쪽 아이콘 상자와 글자 크기를 44로 늘린다.
      icon={
        <span className="text-border-strong flex size-11 [&>span]:size-11 [&>span]:text-[44px]">
          <Icon icon="warning" size="lg" />
        </span>
      }
      title={t('cowatch.roomModal.error')}
      lines={[]}
      primary={{ label: t('cowatch.roomModal.retry'), onClick: onRetry }}
      secondary={{ label: t('cowatch.roomModal.toLobby'), onClick: onClose }}
      onClose={onClose}
    />
  )
}
