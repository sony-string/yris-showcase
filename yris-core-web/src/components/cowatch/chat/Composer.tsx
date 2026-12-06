import {
  useCallback,
  useEffect,
  useLayoutEffect,
  useRef,
  useState,
  type FormEvent,
  type ReactNode,
} from 'react'
import { useTranslation } from 'react-i18next'
import { useChatRoomContext } from '@/components/cowatch/chat/ChatRoom'
import type { Rejection } from '@/lib/cowatch/chat/chat-store'
import { FLOOD_NOTICE_MS, restoreInput } from '@/lib/cowatch/chat/flood'
import arrowRight from '@/components/cowatch/chat/arrow-right.svg'

/** 입력창에서 막는 입력 종류(SD-11) — 단축키·우클릭 메뉴 모두 이 이벤트를 거친다. */
const BLOCKED_INPUT_TYPES = new Set([
  'insertFromPaste',
  'insertFromDrop',
  'deleteByCut',
])

const block = (event: { preventDefault(): void }) => event.preventDefault()

/** 거부 순간 흔들림(SPEC-FDH-238-flood-ui §3.3) — 0.38초, 구간마다 ease-in-out. */
const SHAKE: Keyframe[] = (
  [
    [0, 0],
    [0.15, -7],
    [0.3, 6],
    [0.45, -5],
    [0.6, 4],
    [0.75, -2],
    [0.9, 1],
    [1, 0],
  ] as const
).map(([offset, x]) => ({
  offset,
  transform: `translateX(${x}px)`,
  easing: 'ease-in-out',
}))

type Notice = { kind: 'reason'; reason: Rejection } | { kind: 'flood' }

/**
 * 입력창(SPEC-FDH-237-chat-ui §2 「전송·확정」·「입력창 복사·붙여넣기 차단」 · Figma `FDH237/Composer`
 * Default·Focus·Error·Off). Enter 또는 전송 버튼으로 보내고, 한글 조합 중 Enter는 조합만 끝낸다.
 *
 * 입력창 아래 한 줄은 거부 사유와 도배 안내가 같이 쓴다(SPEC-FDH-238-flood-ui §2). 도배 안내는 마지막
 * 거부 10초 뒤 지우고, 그동안에도 입력창을 잠그지 않는다. 방이 끝났거나 차단 목록을 받기 전이면 잠근다.
 *
 * 웹 채팅 화면(SPEC-FDH-344-chat-web §2 「화면 배치」·시안 Main)은 입력창 왼쪽에 `leading`(⋯ 방 메뉴)을 두고,
 * 상자 50px·보내기 44px(누르는 곳 44px)·아래 안전 영역 여백을 쓴다. 채팅 화면이 입력 중인지 알 수 있게 폼에
 * `data-chat-composer`를 단다.
 */
export function Composer({ leading }: { leading?: ReactNode }) {
  const { t } = useTranslation()
  const { send, onProblem, ended, blockState } = useChatRoomContext()
  const locked = ended || blockState !== 'ready'
  const [text, setText] = useState('')
  const [notice, setNotice] = useState<Notice | null>(null)
  const inputRef = useRef<HTMLInputElement>(null)
  const boxRef = useRef<HTMLDivElement>(null)

  // 되돌림 상태(flood-ui §5) — 그리기와 무관해 ref로 둔다.
  const lastRestored = useRef<string | null>(null)
  const composing = useRef(false)
  const restoreQueue = useRef<string[]>([])
  const caretToEnd = useRef(false)

  // React의 onBeforeInput은 inputType을 싣지 않아 네이티브 리스너로 건다.
  useEffect(() => {
    const input = inputRef.current
    if (!input) return
    const onBeforeInput = (event: InputEvent) => {
      if (BLOCKED_INPUT_TYPES.has(event.inputType)) event.preventDefault()
    }
    input.addEventListener('beforeinput', onBeforeInput)
    return () => input.removeEventListener('beforeinput', onBeforeInput)
  }, [])

  /** 미룬 되돌림을 받은 순서대로 입력창에 얹는다. */
  const applyRestores = useCallback(() => {
    let next = inputRef.current?.value ?? ''
    for (const rejected of restoreQueue.current.splice(0)) {
      next = restoreInput(rejected, next, lastRestored.current)
      lastRestored.current = next
    }
    caretToEnd.current = true
    setText(next)
  }, [])

  useLayoutEffect(() => {
    const input = inputRef.current
    if (!caretToEnd.current || !input) return
    caretToEnd.current = false
    input.setSelectionRange(text.length, text.length)
  }, [text])

  useEffect(() => {
    let timer: ReturnType<typeof setTimeout> | undefined
    let shake: Animation | undefined
    const off = onProblem((problem) => {
      if (problem.kind === 'rejected') {
        clearTimeout(timer)
        setNotice({ kind: 'reason', reason: problem.reason })
        return
      }
      setNotice((prev) => (prev?.kind === 'flood' ? prev : { kind: 'flood' }))
      clearTimeout(timer)
      timer = setTimeout(
        () => setNotice((prev) => (prev?.kind === 'flood' ? null : prev)),
        FLOOD_NOTICE_MS,
      )
      const box = boxRef.current
      // jsdom엔 animate가 없다. 동작 줄이기면 흔들지 않는다.
      if (
        typeof box?.animate === 'function' &&
        !window.matchMedia('(prefers-reduced-motion: reduce)').matches
      ) {
        shake?.cancel()
        shake = box.animate(SHAKE, { duration: 380 })
      }
      if (problem.restoreText === null) return
      restoreQueue.current.push(problem.restoreText)
      if (!composing.current) applyRestores()
    })
    return () => {
      off()
      clearTimeout(timer)
    }
  }, [onProblem, applyRestores])

  const submit = (event: FormEvent) => {
    event.preventDefault()
    if (locked) return
    const rejected = send(text)
    if (rejected) {
      setNotice({ kind: 'reason', reason: rejected })
      return
    }
    setText('')
    lastRestored.current = null
    setNotice((prev) => (prev?.kind === 'reason' ? null : prev))
  }

  const shown = locked ? null : notice
  const box = locked
    ? 'border-border-elevated bg-body'
    : shown
      ? 'border-brand-coral bg-elevated shadow-[0_8px_24px_var(--color-shadow)]'
      : 'border-border-elevated bg-elevated shadow-[0_6px_20px_var(--color-shadow)] focus-within:border-border-strong focus-within:shadow-[0_8px_24px_var(--color-shadow)]'

  return (
    <form
      onSubmit={submit}
      data-chat-composer=""
      className="flex shrink-0 flex-col gap-1.5 pt-2 pr-3 pb-[env(safe-area-inset-bottom)] pl-1.5"
    >
      <div className="flex items-center gap-1">
        {leading}
        <div
          ref={boxRef}
          className={`flex h-[50px] min-w-0 flex-1 items-center gap-2 overflow-clip rounded-[14px] border pr-[3px] pl-3.5 ${box}`}
        >
          <input
            ref={inputRef}
            type="text"
            value={text}
            disabled={locked}
            aria-label={t('panel.chat.placeholder')}
            aria-invalid={shown?.kind === 'reason'}
            placeholder={
              ended ? t('panel.chat.ended') : t('panel.chat.placeholder')
            }
            onChange={(event) => {
              const value = event.target.value
              setText(value)
              if (value === '') lastRestored.current = null
              // 거부 사유는 고쳐 쓰면 지운다. 도배 안내는 10초 타이머만 지운다.
              setNotice((prev) => (prev?.kind === 'reason' ? null : prev))
            }}
            onCompositionStart={() => {
              composing.current = true
            }}
            onCompositionEnd={() => {
              composing.current = false
              if (restoreQueue.current.length > 0) applyRestores()
            }}
            onKeyDown={(event) => {
              // 조합 중 Enter는 조합 확정이다 — 폼 제출로 반쪽 글자가 나가지 않게 막는다.
              if (event.key === 'Enter' && event.nativeEvent.isComposing)
                event.preventDefault()
            }}
            onPaste={block}
            onCopy={block}
            onCut={block}
            onDrop={block}
            className="text-primary placeholder:text-secondary disabled:placeholder:text-border-strong min-w-0 flex-1 bg-transparent text-[15px] leading-[22.5px] font-medium outline-none"
          />
          <button
            type="submit"
            disabled={locked}
            aria-label={t('panel.chat.send')}
            className={`flex size-11 shrink-0 items-center justify-center rounded-[11px] ${locked ? 'bg-border' : 'bg-accent-bg'}`}
          >
            <span
              aria-hidden="true"
              className="bg-on-accent size-[17px] [mask-size:100%_100%]"
              style={{ maskImage: `url("${arrowRight}")` }}
            />
          </button>
        </div>
      </div>
      <p
        aria-live="polite"
        className={`text-brand-coral h-[18px] text-[12px] leading-[18px] font-medium ${leading ? 'pl-[62px]' : 'pl-4'}`}
      >
        {shown?.kind === 'reason'
          ? t(`panel.chat.reason.${shown.reason}`)
          : shown?.kind === 'flood'
            ? t('panel.chat.flood')
            : null}
      </p>
    </form>
  )
}
