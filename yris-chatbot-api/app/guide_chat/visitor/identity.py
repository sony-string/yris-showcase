"""요청자 판정(SPEC-FDH-12-visitor §2 「요청자 판정」, ARCH-FDH-12 LD-25 · §5.6).

- `Authorization`이 있으면 회원으로만 판정한다 — AT가 무효면 401이고 방문자로 내려가지 않는다(AT 갱신 전
  질문이 비로그인 한도를 써 버리지 않게).
- 없으면 방문자 번호 — 쿠키 `yris_vid`를 먼저, 없거나 형식이 틀리면 헤더 `X-Yris-Visitor-Id`. 헤더는
  스크립트가 고를 수 있어 쿠키가 정본이다(SD-25). 둘 다 없으면 400 `visitor-unidentified`(401이면 FE가
  토큰 갱신을 한다).
- 회원 요청에 방문자 번호도 실려 있으면 라우트 전에 그 번호의 대화를 옮긴다(LD-27). 번호는 비우지 않는다.

챗봇은 쿠키를 내려주지 않는다 — 발급은 core-api다(LD-26).
"""

from __future__ import annotations

from fastapi import Request

from app.episode_recall.auth import AccessTokenVerifier
from app.guide_chat.api.problems import ApiProblem
from app.guide_chat.ports import Requester
from app.guide_chat.visitor.merge import Merge
from app.usage_event import COOKIE, HEADER, parse_visitor_id, visitor_from


def visitor_id(request: Request) -> str | None:
    """쿠키 → 헤더 순의 방문자 번호(소문자). 형식이 틀린 값은 없는 것으로 본다.

    기록 거부 표시와 무관하다 — 대화 소유와 옮기기는 거부해도 그대로다(거부는 사건 줄에만 적용).
    """
    return parse_visitor_id(request.cookies.get(COOKIE)) or parse_visitor_id(request.headers.get(HEADER))


class Identity:
    def __init__(
        self, verifier: AccessTokenVerifier, merge: Merge, *, web_origins: frozenset[str] = frozenset()
    ) -> None:
        self._verifier = verifier
        self._merge = merge
        self._web_origins = web_origins

    async def resolve(self, request: Request) -> Requester:
        visitor = visitor_id(request)
        mark = visitor_from(request, self._web_origins)
        authorization = request.headers.get("authorization")
        if authorization is not None:
            uid = self._verifier.uid_from_header(authorization)
            if uid is None:
                raise ApiProblem("unauthenticated")
            if visitor is not None:
                await self._merge.run(uid, visitor)
            return Requester("member", uid, visitor, mark)
        if visitor is None:
            raise ApiProblem("visitor-unidentified")
        return Requester("visitor", visitor, visitor, mark)
