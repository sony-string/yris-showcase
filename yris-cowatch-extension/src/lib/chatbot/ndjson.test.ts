import { describe, expect, it, vi } from 'vitest'
import { readNdjson } from '@/lib/chatbot/ndjson'

/** NDJSON 줄 읽기 (SPEC-FDH-12-fe-panel §3.2 · §8). */

function streamOf(chunks: Uint8Array[]): Response {
  return new Response(
    new ReadableStream<Uint8Array>({
      start(controller) {
        for (const chunk of chunks) controller.enqueue(chunk)
        controller.close()
      },
    }),
  )
}

async function collect(response: Response, onInvalidLine?: () => void) {
  const values: unknown[] = []
  for await (const value of readNdjson(response, onInvalidLine)) {
    values.push(value)
  }
  return values
}

describe('readNdjson', () => {
  it('줄마다 JSON 값 하나를 순서대로 낸다', async () => {
    const body = new TextEncoder().encode('{"a":1}\n{"a":2}\n')

    await expect(collect(streamOf([body]))).resolves.toStrictEqual([
      { a: 1 },
      { a: 2 },
    ])
  })

  it('청크가 줄 가운데와 한글 글자 가운데에서 끊겨도 줄 단위로 읽는다', async () => {
    const bytes = new TextEncoder().encode(
      '{"text":"검은 숲에 있어요"}\n{"text":"끝"}',
    )
    // 12번째 바이트는 「검」(3바이트) 가운데다.
    const chunks = [bytes.slice(0, 12), bytes.slice(12, 30), bytes.slice(30)]

    await expect(collect(streamOf(chunks))).resolves.toStrictEqual([
      { text: '검은 숲에 있어요' },
      { text: '끝' },
    ])
  })

  it('JSON이 아닌 줄은 그 줄만 버리고 알린다', async () => {
    const onInvalidLine = vi.fn()
    const body = new TextEncoder().encode('{"a":1}\n깨진 줄\n\n{"a":2}\n')

    await expect(
      collect(streamOf([body]), onInvalidLine),
    ).resolves.toStrictEqual([{ a: 1 }, { a: 2 }])
    expect(onInvalidLine).toHaveBeenCalledTimes(1)
  })

  it('본문이 없는 응답은 아무것도 내지 않는다', async () => {
    await expect(
      collect(new Response(null, { status: 200 })),
    ).resolves.toStrictEqual([])
  })
  it('signal이 끊기면 기다리던 읽기를 놓고 그때까지 읽은 줄로 끝난다', async () => {
    // 본문이 끝나지 않는 스트림 — 한 줄만 주고 더는 아무것도 오지 않는다.
    const response = new Response(
      new ReadableStream<Uint8Array>({
        start(controller) {
          controller.enqueue(new TextEncoder().encode('{"a":1}\n'))
        },
      }),
    )
    const controller = new AbortController()
    const values: unknown[] = []

    const reading = (async () => {
      for await (const value of readNdjson(
        response,
        undefined,
        controller.signal,
      )) {
        values.push(value)
      }
    })()
    await vi.waitFor(() => expect(values).toHaveLength(1))
    controller.abort()

    await expect(reading).resolves.toBeUndefined()
    expect(values).toStrictEqual([{ a: 1 }])
  })
})
