/** 서명 없는 시험용 JWT — 골격은 본문(`sub`·`iat`·`exp`)만 읽는다(`lib/jwt.ts`). */
export function makeAccessToken(claims: {
  sub: string
  iat?: number
  exp?: number
}): string {
  const iat = claims.iat ?? Math.floor(Date.now() / 1000)
  const exp = claims.exp ?? iat + 600
  const encode = (value: object) =>
    btoa(JSON.stringify(value))
      .replace(/\+/g, '-')
      .replace(/\//g, '_')
      .replace(/=+$/, '')
  return `${encode({ alg: 'HS256', typ: 'JWT' })}.${encode({ sub: claims.sub, iat, exp })}.signature`
}
