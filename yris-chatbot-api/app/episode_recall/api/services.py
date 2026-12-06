"""앱 수명 동안의 서비스 묶음 — lifespan이 만들고 `app.state.services`에 둔다."""

from __future__ import annotations

from dataclasses import dataclass

from app.episode_recall.api.intake import Intake
from app.episode_recall.api.slots import Slots
from app.episode_recall.auth import AccessTokenVerifier
from app.episode_recall.conversation import ConversationService
from app.episode_recall.obs.metrics import Metrics
from app.episode_recall.recall import RecallRunner
from app.episode_recall.request import RequestService
from app.episode_recall.settings import Settings
from app.episode_recall.store import RedisGateway


@dataclass
class Services:
    settings: Settings
    verifier: AccessTokenVerifier
    gateway: RedisGateway
    requests: RequestService
    conversation: ConversationService
    runner: RecallRunner
    intake: Intake
    job_slots: Slots
    waiter_slots: Slots
    metrics: Metrics
