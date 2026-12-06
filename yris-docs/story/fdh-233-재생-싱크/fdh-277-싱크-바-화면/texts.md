# SPEC-FDH-233-sync-bar 문구 — ko/en

> [spec.md](spec.md)가 참조하는 싱크 바 문구의 정본(한국어·영어
> 모두)이고, 확장 i18n 번들(react-i18next)의 원본. 키 앞
> `cowatch.sync.`은 생략. 키 규칙·보간 규칙은 spec.md §3.6,
> 숫자·시각 표기는 spec.md §3.5.

| 키 | ko | en |
|---|---|---|
| `top.episode` | 시즌 {{season}} · {{episode}}화 | S{{season}} · E{{episode}} |
| `top.episodeOnly` | {{episode}}화 | E{{episode}} |
| `top.episodeUnknown` | 회차 정보 없음 | Episode unavailable |
| `top.host` | 방장 {{nickname}} | Host {{nickname}} |
| `top.unknownName` | 알 수 없음 | Unknown |
| `status.preparing` | 준비중 | Starting soon |
| `status.playing` | 재생 중 | Playing |
| `status.paused` | 중지 | Paused |
| `status.syncing` | 방 기준으로 맞추는 중… | Syncing to the room… |
| `status.waitingNext` | 다음 화 대기중 | Waiting for next episode |
| `status.completed` | 시청 완료 | Finished |
| `status.stopped` | 싱크 멈춤 | Sync paused |
| `status.ended` | 방 종료 | Room ended |
| `status.loading` | 싱크 불러오는 중… | Loading sync… |
| `status.revoked` | 참가자로 바뀜 | You're now a viewer |
| `status.hostNoVideo` | 내 화면 영상 없음 | No video on your screen |
| `status.hostOtherEpisode` | 내 화면 다른 회차 | Other episode on your screen |
| `status.aligning` | 방 위치에 맞추는 중… | Matching the room's position… |
| `status.hostAway` | 방장 연결 끊김 | Host disconnected |
| `status.newHost` | 새 방장 연결 중… | Connecting the new host… |
| `status.hostSilent` | 방장 신호 없음 | No host signal |
| `status.hostAd` | 방장 광고 대기 | Host ad break |
| `status.hostBuffering` | 방장 버퍼링 대기 | Host buffering |
| `detail.behind` | {{gap}} 뒤 | {{gap}} behind |
| `detail.snapped` | {{target}} 맞춤 | Synced to {{target}} |
| `detail.aheadSnapped` | {{target}} 맞췄어요 | Moved back to {{target}} |
| `detail.otherEpisode` | 다른 회차 | Other episode |
| `card.waitingStart.title` | 방장이 시작하기를 기다리는 중이에요 | Waiting for the host to start |
| `card.waitingStart.body` | 방장이 넷플릭스에서 재생하면 {{episode}}화 처음부터 함께 시작해요 | When the host plays on Netflix, everyone starts E{{episode}} from the beginning |
| `card.drift.title` | 방 기준보다 {{gap}} 뒤예요 | You're {{gap}} behind the room |
| `card.drift.body` | 뒤로 가거나 멈추는 건 자유예요. 방보다 앞서 갈 수는 없어요 | Rewind or pause freely, but you can't get ahead of the room |
| `card.pausedDrift.title` | 방은 {{time}}에서 중지됐어요 | The room paused at {{time}} |
| `card.pausedDrift.body` | {{time}}까지 재생한 뒤 멈춰요. 동기화하면 바로 {{target}} 가요 | You'll play until {{time}}, then pause. Sync to jump to {{target}} now |
| `card.pausedByHost.title` | 방장이 멈췄어요 | The host paused |
| `card.pausedByHost.body` | 방장이 재생하면 함께 이어져요 | You'll continue together when the host plays |
| `card.otherEpisode.title` | 다른 회차를 보고 있어요 | You're on another episode |
| `card.otherEpisode.body` | 방은 {{episode}}화를 보고 있어요 | The room is on E{{episode}} |
| `card.hostOtherEpisode.body` | 방은 {{episode}}화를 보고 있어요. {{episode}}화로 가면 방 위치에 맞춰요 | The room is on E{{episode}}. Go back to it to match the room |
| `card.nextWaiting.title` | 방장이 넘기면 다음 화로 가요 | Moves on when the host skips ahead |
| `card.nextWaiting.titleFinal` | 방장 화면이 끝나면 시청이 끝나요 | Watching ends when the host's video ends |
| `card.nextWaiting.body` | {{episode}}화 끝에서 멈춰 기다려요 | Waiting at the end of E{{episode}} |
| `card.completed.title` | 마지막 회차까지 다 봤어요 | You've watched to the end |
| `card.completed.body` | 방에서 정한 마지막 회차({{episode}}화)가 끝났어요 | The room's last episode (E{{episode}}) has ended |
| `card.noVideo.title` | 영상이 보이지 않습니다 | Can't find the video |
| `card.noVideo.body` | 채팅은 그대로 돼요. 넷플릭스 재생 화면을 열어 주세요 | Chat still works. Open the Netflix player |
| `card.linkMissing.body` | 이 회차는 넷플릭스 링크가 없어 열 수 없어요 | This episode has no Netflix link |
| `card.reconnecting.title` | 연결이 끊겨 다시 연결하는 중이에요 | Reconnecting… |
| `card.reconnecting.body` | 연결되면 방 기준으로 바로 맞춰요 | We'll sync to the room once you're back |
| `card.connectionLost.title` | 연결이 끊겼어요 | Disconnected |
| `card.connectionLost.body` | 자동으로 다시 연결하지 않아요. 눌러서 다시 연결해 주세요 | We won't reconnect on our own. Press Reconnect |
| `card.hostAway.title` | 방장 연결이 끊겼어요 | The host disconnected |
| `card.hostAway.body` | {{seconds}}초 뒤 새 방장이 정해져요 | A new host is picked in {{seconds}}s |
| `card.hostAway.bodySoon` | 곧 새 방장이 정해져요 | A new host will be picked soon |
| `card.hostSilent.title` | 방장 신호가 없어요 | No signal from the host |
| `card.hostSilent.body` | 마지막 신호대로 이어 가요. 신호가 오면 바로 맞춰요 | Continuing from the last signal. We'll sync when it's back |
| `card.hostAd.title` | 방장이 광고를 보고 있어요 | The host is watching an ad |
| `card.hostAd.body` | 광고가 끝나면 함께 이어 봐요 | You'll continue together after the ad |
| `card.hostReady.title` | 방을 만들었어요 · 내가 방장 | Room created · You're the host |
| `card.hostReady.body` | 넷플릭스에서 ▶ 재생 버튼을 누르면 모두 함께 시작해요 | Press ▶ Play on Netflix to start everyone together |
| `card.hostPausedPlay.title` | 방이 멈춰 있어요 | The room is paused |
| `card.hostPausedPlay.body` | 넷플릭스에서 ▶ 재생 버튼을 누르면 모두 함께 이어서 봐요 | Press ▶ Play on Netflix to keep watching together |
| `card.hostNoVideo.title` | 내 화면에 영상이 보이지 않습니다 | No video on your screen |
| `card.hostNoVideo.body` | 넷플릭스 재생 화면을 열면 방 위치에 바로 맞춰요 | Open the Netflix player to jump to the room's position |
| `card.hostNoVideo.bodyReady` | 넷플릭스 재생 화면을 열면 시작할 수 있어요 | Open the Netflix player to start |
| `card.hostIntro.title` | 내가 방장이에요 | You're the host |
| `card.hostIntro.body` | 넷플릭스에서 조작하면 모두에게 적용돼요 | What you do on Netflix applies to everyone |
| `card.hostNearEnd.title` | {{episode}}화가 곧 끝나요 | E{{episode}} is almost over |
| `card.hostNearEnd.body` | 「다음 화로」를 누르면 모두 다음 화로 넘어가요 | Press Next episode to move everyone on |
| `card.finalNearEnd.title` | 마지막 회차예요 | This is the last episode |
| `card.finalNearEnd.body` | {{episode}}화가 끝나면 같이보기가 끝나요 | Watching ends when E{{episode}} ends |
| `card.hostRevoked.title` | 방장이 {{nickname}} 님으로 바뀌었어요 | {{nickname}} is now the host |
| `card.hostRevoked.body` | 이제 {{nickname}} 님을 따라 봐요 | You're now following {{nickname}} |
| `button.resync` | 동기화 | Sync now |
| `button.findVideo` | 다시 찾기 | Find video |
| `button.reconnect` | 다시 연결 | Reconnect |
| `button.goToEpisode` | {{episode}}화로 이동 | Go to E{{episode}} |
| `button.goToRoomEpisode` | 방 회차로 이동 | Go to room episode |
| `button.next` | 다음 화로 | Next episode |
| `button.collapse` | 싱크 바 접기 | Collapse sync bar |
| `button.expand` | 싱크 바 펼치기 | Expand sync bar |
