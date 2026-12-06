/** 화면 자리표시 — 화면 코드만 보인다(SPEC §3.3). 각 화면 조각이 자기 화면으로 바꾼다. */
export function ScreenSlot({ code }: { code: string }) {
  return (
    <section aria-label={code} className="text-secondary p-4 text-sm">
      {code}
    </section>
  )
}
