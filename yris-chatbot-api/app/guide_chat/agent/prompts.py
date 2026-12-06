"""프롬프트 파일(SPEC-FDH-12-chatbot-core §3.2) — `app/guide_chat/prompts/`의 다섯 파일과 `prompt_version`.

`prompt_version`은 프롬프트 파일 전부와 도구 11개의 이름 · 설명 · 인자 스키마를 이어 붙인 것의 SHA-256
앞 12자다. 손으로 올리는 버전 상수는 없다 — 한 글자만 바뀌어도 값이 바뀐다.
"""

from __future__ import annotations

import hashlib
import json
import tomllib
from collections.abc import Iterable
from dataclasses import dataclass
from pathlib import Path
from typing import Any

PROMPT_DIR = Path(__file__).resolve().parents[1] / "prompts"
FILES = ("instructions.md", "guard.md", "summary.md", "subtitle_translate.md", "messages.toml")


@dataclass(frozen=True)
class Prompts:
    instructions: str  # 루프 지시문의 고정부
    guard: str  # 입력 가드 분류 — `{title}` · `{n}`
    summary: str  # 롤링 요약 — `{title}` · `{language}`
    subtitle_translate: str  # 자막 사실 한글화(배치)
    messages: dict[str, Any]  # 정형 거절문 3종 · 「나오지 않는다」 문장(ko · en)
    version: str  # 파일 다섯의 해시 재료 — 도구 스키마와 합쳐 `prompt_version`이 된다

    def refusal(self, reason: str, lang: str, title: str) -> str:
        return self.messages["refusal"][reason][lang].format(title=title)

    def absent(self, lang: str) -> str:
        return self.messages["absent"][lang]


def load_prompts(directory: Path = PROMPT_DIR) -> Prompts:
    texts = {name: (directory / name).read_text(encoding="utf-8") for name in FILES}
    return Prompts(
        instructions=texts["instructions.md"].strip(),
        guard=texts["guard.md"].strip(),
        summary=texts["summary.md"].strip(),
        subtitle_translate=texts["subtitle_translate.md"].strip(),
        messages=tomllib.loads(texts["messages.toml"]),
        version="\0".join(f"{name}\0{texts[name]}" for name in FILES),
    )


def prompt_version(prompts: Prompts, tools: Iterable[Any]) -> str:
    """프롬프트 파일 + 도구의 이름 · 설명 · 인자 스키마 → SHA-256 앞 12자."""
    parts = [prompts.version]
    parts += [
        f"{tool.name}\0{tool.description}\0{json.dumps(tool.params_json_schema, sort_keys=True)}"
        for tool in tools
    ]
    return hashlib.sha256("\0".join(parts).encode()).hexdigest()[:12]
