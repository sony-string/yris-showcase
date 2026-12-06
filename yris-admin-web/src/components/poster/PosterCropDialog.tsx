import { useEffect, useId, useRef, useState } from 'react'
import type { RefObject } from 'react'
import { Dialog, Slider } from '@astryxdesign/core'
import Cropper from 'react-easy-crop'
import type { Area, Point } from 'react-easy-crop'
import { POSTER_LABELS } from './poster-files'
import {
  POSTER_FRAMES,
  centeredArea,
  isUsableArea,
  posterOutputSize,
} from './poster-export'
import type { PixelArea, PosterKind, Size } from './poster-export'

interface PosterCropDialogProps {
  kind: PosterKind
  /** 미리보기용 `blob:` 주소. */
  imageUrl: string
  /** 원본 픽셀 크기. */
  image: Size
  /** 「적용」 뒤 WebP를 만드는 중이다. */
  isExporting: boolean
  onCancel: () => void
  onApply: (area: PixelArea) => void
  /** 미리보기가 원본을 그리지 못했다. */
  onImageError: () => void
}

// 같이보기 버튼 표(`-cowatch-titles/ui.tsx` BUTTON.outlineMd·dark)와 같은 값 — 이 창이 쓰는 둘만 옮겨 둔다.
const BUTTON_OUTLINE =
  'border-border bg-surface text-primary inline-flex items-center justify-center gap-1 rounded-[10px] border px-[14px] py-[9px] text-[12px] leading-none font-bold whitespace-nowrap disabled:cursor-not-allowed disabled:opacity-50'
const BUTTON_DARK =
  'bg-accent text-on-accent inline-flex items-center justify-center gap-1 rounded-[10px] px-[18px] py-[10px] text-[12px] leading-none font-bold whitespace-nowrap disabled:cursor-not-allowed disabled:opacity-50'

const MIN_ZOOM = 1
const MAX_ZOOM = 3

/**
 * 창이 다 열렸는가. 창은 0.95배에서 커지며 열리는데, 그동안 자르기 부품이 틀을 재면 작게 재어
 * 자르기 영역이 틀보다 작게 굳는다(크기가 아니라 변형이 바뀐 것이라 다시 재지 않는다). 그래서 여는
 * 애니메이션이 끝난 뒤에 부품을 붙인다. 애니메이션이 없으면(동작 줄이기 설정·테스트 환경) 곧바로다.
 *
 * 창(`Dialog`)이 자기 효과에서 `showModal()`로 열리므로, 그보다 뒤에 도는 바깥 컴포넌트의 효과에서 본다.
 */
function useOpened(dialogRef: RefObject<HTMLDialogElement | null>) {
  const [isOpened, setOpened] = useState(false)
  useEffect(() => {
    const animations = dialogRef.current?.getAnimations?.() ?? []
    let isCurrent = true
    void Promise.allSettled(
      animations.map((animation) => animation.finished),
    ).then(() => {
      if (isCurrent) setOpened(true)
    })
    return () => {
      isCurrent = false
    }
  }, [dialogRef])
  return isOpened
}

/**
 * 포스터 자르기 창 — 틀 비율은 칸에 고정이다(목록 포스터 16:9, 메인 배너 5:2, 가이드 커버 2:3,
 * 메인 공지 배너 PC 5:2·모바일 4:3).
 *
 * 고른 영역(원본 픽셀)은 이미지를 다 읽은 뒤 자르기 부품이 알려 주고, 그 전에는 처음 영역(가운데·틀
 * 가득)을 쓴다 — 두 값은 같은 자리다. 고른 영역의 원본이 출력 크기보다 작으면 경고만 하고
 * 「적용」은 막지 않는다.
 */
export function PosterCropDialog({
  kind,
  imageUrl,
  image,
  isExporting,
  onCancel,
  onApply,
  onImageError,
}: PosterCropDialogProps) {
  const { name, ratio } = POSTER_LABELS[kind]
  const headingId = useId()
  const dialogRef = useRef<HTMLDialogElement>(null)
  const isOpened = useOpened(dialogRef)
  const [crop, setCrop] = useState<Point>({ x: 0, y: 0 })
  const [zoom, setZoom] = useState(MIN_ZOOM)
  const [area, setArea] = useState<PixelArea>(() =>
    centeredArea(image, POSTER_FRAMES[kind].aspect),
  )
  const output = posterOutputSize(area, kind)

  return (
    <Dialog
      ref={dialogRef}
      isOpen
      width={640}
      maxHeight="90vh"
      padding={6}
      // 백드롭 클릭으로 닫히지 않게 form을 쓴다 — Esc는 「취소」와 같다. 만드는 중에는 닫지 않는다.
      purpose="form"
      aria-labelledby={headingId}
      onOpenChange={(isOpen) => {
        if (!isOpen && !isExporting) onCancel()
      }}
    >
      <div className="flex flex-col gap-[14px]">
        <div className="flex flex-col gap-1">
          <h2 id={headingId} className="text-primary text-[16px] font-bold">
            {`${name} 자르기`}
          </h2>
          <p className="text-secondary text-[11px]">
            {`${ratio} 틀 · 끌어서 옮기고 막대·휠·핀치로 확대한다 · ${output.width}×${output.height} WebP로 올린다`}
          </p>
        </div>

        <CropFrame
          kind={kind}
          imageUrl={imageUrl}
          isOpened={isOpened}
          crop={crop}
          zoom={zoom}
          onCropChange={setCrop}
          onZoomChange={setZoom}
          onAreaChange={setArea}
          onImageError={onImageError}
        />

        <Slider
          label="확대"
          value={zoom}
          min={MIN_ZOOM}
          max={MAX_ZOOM}
          step={0.01}
          valueDisplay="text"
          formatValue={(value) => `${value.toFixed(1)}배`}
          onChange={setZoom}
        />

        {output.isSmall && (
          <div
            role="status"
            className="bg-orange-subtle text-orange-vivid flex flex-col gap-[3px] rounded-[10px] px-4 py-[13px]"
          >
            <p className="text-[12px] font-bold">원본이 작아 흐릴 수 있다</p>
            <div className="text-[11px]">{`고른 영역 그대로 ${output.width}×${output.height}로 올린다`}</div>
          </div>
        )}

        <div className="flex justify-end gap-2">
          <button
            type="button"
            className={BUTTON_OUTLINE}
            disabled={isExporting}
            onClick={onCancel}
          >
            취소
          </button>
          <button
            type="button"
            className={BUTTON_DARK}
            disabled={isExporting}
            aria-busy={isExporting || undefined}
            onClick={() => onApply(area)}
          >
            {isExporting ? '만드는 중…' : '적용'}
          </button>
        </div>
      </div>
    </Dialog>
  )
}

/** 틀 비율 — Tailwind가 읽도록 클래스를 통째로 적는다. */
const FRAME_CLASS: Record<PosterKind, string> = {
  cover: 'aspect-[16/9]',
  banner: 'aspect-[5/2]',
  // 세로 틀이 창 폭을 다 쓰면 창보다 길어진다 — 폭을 묶어 가운데 둔다.
  'anime-cover': 'mx-auto aspect-[2/3] max-w-[260px]',
  'tier-poster': 'mx-auto aspect-[2/3] max-w-[260px]',
  'main-banner-pc': 'aspect-[5/2]',
  'main-banner-mobile': 'mx-auto aspect-[4/3] max-w-[480px]',
}

interface CropFrameProps {
  kind: PosterKind
  imageUrl: string
  isOpened: boolean
  crop: Point
  zoom: number
  onCropChange: (crop: Point) => void
  onZoomChange: (zoom: number) => void
  onAreaChange: (area: PixelArea) => void
  onImageError: () => void
}

/**
 * 자르기 틀 — 틀이 곧 자르기 영역이다. 원본을 틀에 가득 채운(`cover`) 배율 1에서 가운데로 시작하고,
 * 끌어서 옮기고 막대·휠·핀치로 1~3배 확대한다. 배율 1 아래로는 줄이지 않아 틀에 빈 곳이 생기지 않는다.
 */
function CropFrame({
  kind,
  imageUrl,
  isOpened,
  crop,
  zoom,
  onCropChange,
  onZoomChange,
  onAreaChange,
  onImageError,
}: CropFrameProps) {
  const { ratio } = POSTER_LABELS[kind]

  function handleCropComplete(_percentages: Area, pixels: Area) {
    // 이미지를 다 읽기 전에는 0·NaN 영역이 온다 — 처음 영역을 그대로 둔다.
    if (isUsableArea(pixels)) onAreaChange(pixels)
  }

  return (
    <div
      role="group"
      aria-label={`자르기 틀 ${ratio}`}
      className={`bg-inverted relative w-full overflow-hidden rounded-[10px] ${FRAME_CLASS[kind]}`}
    >
      {isOpened && (
        <Cropper
          image={imageUrl}
          crop={crop}
          zoom={zoom}
          aspect={POSTER_FRAMES[kind].aspect}
          minZoom={MIN_ZOOM}
          maxZoom={MAX_ZOOM}
          objectFit="cover"
          showGrid={false}
          onCropChange={onCropChange}
          onZoomChange={onZoomChange}
          onCropComplete={handleCropComplete}
          mediaProps={{ alt: '자를 원본', onError: onImageError }}
        />
      )}
      {kind === 'banner' && <MobileSafeArea />}
    </div>
  )
}

/**
 * 메인 배너 틀의 가운데 68% 폭 — 사용자 웹 모바일 캐러셀 카드(343×200, 약 1.7:1)는 5:2 배너의
 * 가운데 이만큼만 보여 준다. 끌기·휠이 아래 자르기 부품에 닿도록 포인터를 통과시킨다.
 */
function MobileSafeArea() {
  return (
    <div className="border-on-dark pointer-events-none absolute inset-y-0 left-[16%] w-[68%] border-x-2 border-dashed">
      <span className="bg-inverted/70 text-on-dark absolute top-2 left-1/2 -translate-x-1/2 rounded-[6px] px-2 py-[3px] text-[10px] font-bold whitespace-nowrap">
        모바일에서도 보이는 부분
      </span>
    </div>
  )
}
