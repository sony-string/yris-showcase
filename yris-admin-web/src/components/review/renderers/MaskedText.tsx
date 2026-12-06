import { splitMaskTokens } from '../masking'

/** 마스킹 자리를 눈에 띄게 남긴 본문. 화면이 새로 가리지 않고 가려진 자리만 짚는다. */
export function MaskedText({ text }: { text: string }) {
  return (
    <>
      {splitMaskTokens(text).map((part, index) =>
        part.isMask ? (
          <mark
            key={index}
            aria-label="이름 가림 자리"
            className="bg-mask-surface text-mask-text rounded px-1 font-bold"
          >
            {part.text}
          </mark>
        ) : (
          <span key={index}>{part.text}</span>
        ),
      )}
    </>
  )
}
