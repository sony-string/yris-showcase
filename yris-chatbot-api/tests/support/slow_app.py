"""하위 프로세스 uvicorn용 팩토리 — 가짜 엔진(지연 `FDH256_ENGINE_DELAY_S`)으로 운영 앱을 조립한다.

`python -m uvicorn --factory tests.support.slow_app:create_app`로만 쓴다(종료 신호 시험, 케이스 89~91).
Langfuse는 MockTransport(외부 호출 없음).
"""

from __future__ import annotations

import os

from app.main import create_app as create_production_app
from fastapi import FastAPI

from tests.support.fakes import LangfuseStub, ScriptedEngine, Step, engine_factory, related


def create_app() -> FastAPI:
    delay = float(os.environ["FDH256_ENGINE_DELAY_S"])
    engine = ScriptedEngine(default=Step(outcome=related((1, 1)), delay=delay))
    return create_production_app(
        engine_factory=engine_factory(engine), langfuse_transport=LangfuseStub().transport()
    )
