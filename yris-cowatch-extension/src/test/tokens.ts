/** 서명 없는 시험용 JWT — 골격은 본문(`sub`·`iat`·`exp`·`kind`)만 읽는다(`lib/jwt.ts`). */
export function makeAccessToken(claims: {
  sub: string
  iat?: number
  exp?: number
  /** 비회원 토큰이면 `GUEST`. */
  kind?: string
}): string {
  const iat = claims.iat ?? Math.floor(Date.now() / 1000)
  const exp = claims.exp ?? iat + 600
  const encode = (value: object) =>
    btoa(JSON.stringify(value))
      .replace(/\+/g, '-')
      .replace(/\//g, '_')
      .replace(/=+$/, '')
  const kind = claims.kind === undefined ? {} : { kind: claims.kind }
  return `${encode({ alg: 'HS256', typ: 'JWT' })}.${encode({ sub: claims.sub, iat, exp, ...kind })}.signature`
}
