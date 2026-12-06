// 채팅 테스트 클라이언트 — SPEC-FDH-237-test-client. 빌드 도구 없이 브라우저가 그대로 읽는다.
'use strict';

// stub 고정 데이터(같이보기 계약의 예시 데이터). 방 ID는 방 담당 고정 데이터(com.yris.cowatch.common.stub.StubFixtures)와 같다 —
// R2는 비번방(입장 코드 482913, 방장·참여 U2)이다.
const USERS = { U1: '민우', U2: '영표', U3: '의현', U4: '방문자' };
const ROOMS = {
  R1: 'r_00000000000070008000000000000101',
  R2: 'r_00000000000070008000000000000102',
  R3: 'r_00000000000070008000000000000103',
};
const DEFAULT_PANELS = [['U1', 'R1'], ['U2', 'R1'], ['U3', 'R1']];
const RECEIPT_TIMEOUT_MS = 5000;
const LOG_LIMIT = 300;
const WS_URL = `${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}/ws`;
const ALNUM = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789';

/** x-request-id — 영숫자 8자. */
function newRequestId() {
  return Array.from(crypto.getRandomValues(new Uint8Array(8)), (b) => ALNUM[b % ALNUM.length]).join('');
}

/** messageId(`m_` + UUID v7 32자리)의 앞 48비트 = 서버 수신 시각(밀리초) → 기기 시간대 HH:mm (LD-8). */
function hhmm(messageId) {
  const at = new Date(parseInt(messageId.slice(2, 14), 16));
  return `${String(at.getHours()).padStart(2, '0')}:${String(at.getMinutes()).padStart(2, '0')}`;
}

/** 방 알림 줄의 정렬 키 — 받은 순간의 밀리초를 messageId와 같은 자리에 두고 `~`로 같은 밀리초의 메시지 뒤에 선다. */
function noticeKey() {
  return `m_${Date.now().toString(16).padStart(12, '0')}~`;
}

/** 텍스트 노드로만 그린다 — 본문·닉네임을 HTML로 해석하지 않는다(US-4). */
function span(className, text) {
  const el = document.createElement('span');
  el.className = className;
  el.textContent = text;
  return el;
}

function arrayOf(body) {
  const parsed = JSON.parse(body);
  return Array.isArray(parsed) ? parsed : [parsed];
}

let panelCount = 0;

class Panel {
  constructor(user, room) {
    this.el = document.getElementById('panel-template').content.firstElementChild.cloneNode(true);
    this.el.querySelector('.title').textContent = `#${++panelCount}`;
    this.fill('[name=user]', Object.entries(USERS).map(([key, name]) => [key, `${key} ${name}`]), user);
    this.fill('[name=room]', Object.keys(ROOMS).map((key) => [key, key]), room);
    this.el.addEventListener('click', (event) => {
      const action = event.target.dataset?.action;
      if (action) this[action]();
    });
    this.find('[name=text]').addEventListener('keydown', (event) => {
      if (event.key !== 'Enter' || event.shiftKey || event.isComposing) return; // Shift+Enter는 줄바꿈
      event.preventDefault();
      this.send();
    });
    this.client = null;
    this.attempt = 0; // 연결 시도 번호 — 「연결」·「다시 연결」·「끊기」마다 올려, 지난 시도의 남은 단계를 멈춘다
    this.blocked = new Set(); // 차단한 UID — 연결할 때마다 서버 목록으로 갈아 끼운다(FDH-243)
    this.clear();
  }

  find(selector) {
    return this.el.querySelector(selector);
  }

  fill(selector, options, selected) {
    const select = this.find(selector);
    for (const [value, label] of options) select.add(new Option(label, value, false, value === selected));
  }

  /** 목록·대기·카운터를 비운다 — 「연결」은 새로 시작, 「다시 연결」은 유지. */
  clear() {
    this.messages = new Map(); // messageId → {id, userId, nickname, text, requestId}
    this.pending = new Map(); // requestId → 본문
    this.notices = new Map(); // eventId → {key, text}
    this.seen = new Set(); // 받은 서로 다른 messageId
    this.stored = new Map(); // `작성자|요청 ID` → 그 요청으로 받은 messageId 집합
    this.lastSent = null;
    this.render();
  }

  connect() {
    this.open(null);
  }

  /** 다시 연결 — 교체 판정과 교체 때 지울 옛 행을 위해 지금 목록을 기억해 둔다. */
  reconnect() {
    this.open({
      messages: new Set(this.messages.keys()),
      notices: new Set(this.notices.keys()),
      pending: new Set(this.pending.keys()),
    });
  }

  disconnect() {
    this.attempt += 1; // 토큰 대기·구독 확인 대기 중이면 그 뒤 단계를 멈춘다
    if (this.client) this.client.deactivate();
    else this.setState('연결 안 됨');
  }

  clearLog() {
    this.find('.log').replaceChildren();
  }

  /** 토큰 → 차단 목록 → CONNECT → 구독 → RECEIPT → 최근 50개 조회 (ARCH §5.5 입장). before는 다시 연결 전 목록. */
  async open(before) {
    this.clearClient();
    if (!before) this.clear();
    const attempt = ++this.attempt; // 버튼을 연달아 눌러도 마지막 시도만 연결한다
    this.roomId = ROOMS[this.find('[name=room]').value];
    this.setState('연결 중');
    let token;
    try {
      const response = await fetch('/stub/tokens', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ user: this.find('[name=user]').value }),
      });
      if (!response.ok) throw new Error(`HTTP ${response.status}`);
      token = (await response.json()).accessToken;
    } catch (error) {
      if (attempt !== this.attempt) return;
      this.log(`토큰 발급 실패 ${error.message}`);
      this.setState('연결 안 됨');
      return;
    }
    if (attempt !== this.attempt) return;
    this.token = token;
    const blockedLoaded = await this.loadBlocked();
    if (attempt !== this.attempt) return;
    if (!blockedLoaded) {
      this.setState('연결 안 됨');
      return;
    }
    const client = new StompJs.Client({
      brokerURL: WS_URL,
      connectHeaders: { Authorization: `Bearer ${this.token}`, 'x-client': 'test-client/0.1' },
      heartbeatIncoming: 10000,
      heartbeatOutgoing: 10000,
      reconnectDelay: 0, // 자동 재접속 없음 — 시나리오를 사람이 통제한다
      logRawCommunication: true,
      debug: (line) => {
        if (this.find('[name=raw]').checked) this.log(line);
      },
    });
    client.onConnect = () => this.subscribe(client, before, attempt);
    client.onStompError = (frame) => this.log(`ERROR ${frame.headers.message ?? ''} ${frame.body}`);
    client.onWebSocketClose = (event) => {
      if (this.client !== client) return;
      this.setState(`닫힘(${event.code})`, 'bad');
      this.log(`연결 종료 코드 ${event.code}${event.reason ? ` ${event.reason}` : ''}`);
    };
    this.client = client;
    client.activate();
  }

  /** 이전 연결의 콜백이 새 연결 상태를 건드리지 않게 떼어 내고 닫는다. */
  clearClient() {
    const old = this.client;
    this.client = null;
    old?.deactivate();
  }

  subscribe(client, before, attempt) {
    if (attempt !== this.attempt) return;
    client.subscribe('/user/queue/errors', (frame) => this.onProblem(JSON.parse(frame.body)));
    client.subscribe('/user/queue/room', (frame) => this.onRoomEvents(frame.body));
    client.subscribe(`/topic/rooms/${this.roomId}/room`, (frame) => this.onRoomEvents(frame.body));
    this.setState('구독 확인 대기');
    const receipt = `chat-${newRequestId()}`;
    let proceeded = false;
    const proceed = (confirmed) => {
      if (proceeded || attempt !== this.attempt) return;
      proceeded = true;
      this.log(confirmed ? `RECEIPT ${receipt}` : '구독 확인 없음 — 5초가 지나 조회를 진행한다');
      this.loadRecent(client, before, attempt);
    };
    client.watchForReceipt(receipt, () => proceed(true));
    client.subscribe(`/topic/rooms/${this.roomId}/chat`, (frame) => this.onChat(frame.body), { receipt });
    setTimeout(() => proceed(false), RECEIPT_TIMEOUT_MS);
  }

  async loadRecent(client, before, attempt) {
    const recent = await this.fetchRecent();
    if (attempt !== this.attempt) return;
    if (recent) {
      // 다시 연결: 전에 있던 목록과 겹치는 messageId가 하나도 없으면 끊긴 사이 50개 넘게 쌓인 것 — 옛 행(메시지·알림·대기)을 지우고 교체한다(US-3-2)
      if (before?.messages.size && !recent.some((message) => before.messages.has(message.messageId))) {
        before.messages.forEach((id) => this.messages.delete(id));
        before.notices.forEach((id) => this.notices.delete(id));
        before.pending.forEach((id) => this.pending.delete(id));
        this.log(`겹치는 messageId 없음 — 목록을 새 ${recent.length}개로 교체`);
      }
      for (const message of recent) {
        this.merge({
          id: message.messageId,
          userId: message.sender.userId,
          nickname: message.sender.nickname,
          text: message.text,
          requestId: message.requestId,
        });
      }
      this.log(`최근 ${recent.length}개 조회`);
      this.render();
    }
    if (client.connected) this.setState('연결됨', 'ok');
  }

  async fetchRecent() {
    try {
      const response = await fetch(`/v1/rooms/${this.roomId}/messages`, {
        headers: { Authorization: `Bearer ${this.token}` },
        cache: 'no-store',
      });
      const body = await response.json().catch(() => null);
      if (!response.ok) {
        this.log(`조회 실패 ${response.status} ${body?.type ?? ''}`);
        return null;
      }
      return body.messages;
    } catch (error) {
      this.log(`조회 실패 ${error.message}`);
      return null;
    }
  }

  onChat(body) {
    for (const element of arrayOf(body)) {
      this.merge({ id: element.i, userId: element.u, nickname: element.n, text: element.b, requestId: element.c });
    }
    this.render();
  }

  /** messageId로 합친다. 같은 messageId는 한 행. 요청 ID가 대기 메시지와 맞으면 그 대기 행을 뺀다. */
  merge(message) {
    this.seen.add(message.id);
    if (message.requestId) {
      this.pending.delete(message.requestId);
      const key = `${message.userId}|${message.requestId}`;
      if (!this.stored.has(key)) this.stored.set(key, new Set());
      this.stored.get(key).add(message.id);
    }
    if (!this.messages.has(message.id)) this.messages.set(message.id, message);
  }

  onProblem(problem) {
    if (problem.requestId && this.pending.delete(problem.requestId)) this.render();
    this.log(
      `오류 ${problem.type} ${problem.status}${problem.detail ? ` ${problem.detail}` : ''}` +
        `${problem.destination ? ` ${problem.destination}` : ''}${problem.requestId ? ` requestId=${problem.requestId}` : ''}`,
    );
  }

  onRoomEvents(body) {
    for (const event of arrayOf(body)) {
      this.log(`방 이벤트 ${event.type} ${JSON.stringify(event.payload ?? {})}`);
      if (this.notices.has(event.eventId)) continue;
      let text;
      if (event.type === 'room.host-changed') {
        const host = event.payload.host;
        text = `알림 · 방장 변경 → ${host?.nickname ?? host?.userId} (${event.payload.reason})`;
      } else if (event.type === 'room.ended') {
        text = `알림 · 방 종료 (${event.payload.reason})`;
      } else {
        continue;
      }
      this.notices.set(event.eventId, { key: noticeKey(), text });
    }
    this.render();
  }

  send() {
    const input = this.find('[name=text]');
    if (this.sendText(newRequestId(), input.value)) input.value = '';
  }

  resend() {
    if (!this.lastSent) {
      this.log('아직 보낸 메시지가 없다');
      return;
    }
    this.sendText(this.lastSent.requestId, this.lastSent.text);
  }

  burst() {
    const count = Number(this.find('[name=burst-count]').value);
    const interval = Number(this.find('[name=burst-interval]').value);
    if (!Number.isInteger(count) || count < 1) {
      this.log('연속 전송 개수는 1 이상의 정수여야 한다');
      return;
    }
    clearInterval(this.burstTimer);
    let sent = 0;
    this.burstTimer = setInterval(() => {
      sent += 1;
      if (!this.sendText(newRequestId(), `#${sent}`) || sent >= count) clearInterval(this.burstTimer);
    }, interval);
  }

  /** 본문을 정규화·판정하지 않고 그대로 보낸다 — 서버 거부를 그대로 보기 위해서다. */
  sendText(requestId, text) {
    if (!this.client?.connected) {
      this.log('연결되지 않았다');
      return false;
    }
    this.client.publish({
      destination: `/app/rooms/${this.roomId}/chat`,
      headers: { 'x-request-id': requestId, 'content-type': 'application/json' },
      body: JSON.stringify({ text }),
    });
    this.lastSent = { requestId, text };
    const confirmed = [...this.messages.values()].some((message) => message.requestId === requestId);
    if (!confirmed) {
      this.pending.set(requestId, text);
      this.render();
    }
    return true;
  }

  /** 최근 50개를 새로 조회해 목록의 마지막 50개와 messageId 집합을 비교한다(SC-1). 목록은 바꾸지 않는다. */
  async compare() {
    const recent = await this.fetchRecent();
    if (!recent) return;
    const fetched = new Set(recent.map((message) => message.messageId));
    const listed = [...this.messages.keys()].sort().slice(-50);
    const listedSet = new Set(listed);
    const missing = [...fetched].filter((id) => !listedSet.has(id));
    const extra = listed.filter((id) => !fetched.has(id));
    this.find('.compare-result').textContent = `누락 ${missing.length} · 초과 ${extra.length}`;
    this.log(`대조 — 조회 ${fetched.size}개 · 목록 마지막 ${listed.length}개 · 누락 ${missing.length} · 초과 ${extra.length}`);
    missing.forEach((id) => this.log(`  누락(조회에만 있음) ${id}`));
    extra.forEach((id) => this.log(`  초과(목록에만 있음) ${id}`));
  }

  render() {
    const rows = [
      ...[...this.messages.values()]
        .filter((message) => !this.blocked.has(message.userId)) // 차단한 사람의 행만 뺀다 — 보관(messages)·대조는 그대로
        .map((message) => ({ key: message.id, message })),
      ...this.notices.values(),
    ].sort((a, b) => (a.key < b.key ? -1 : a.key > b.key ? 1 : 0));
    const items = rows.map((row) => {
      const li = document.createElement('li');
      if (row.message) {
        const { id, userId, nickname, text } = row.message;
        li.title = id;
        li.append(span('time', hhmm(id)), span('nick', nickname ?? userId.slice(0, 8)), span('text', text));
        if (userId !== this.token) li.append(this.blockButton(userId));
      } else {
        li.className = 'notice';
        li.textContent = row.text;
      }
      return li;
    });
    for (const [requestId, text] of this.pending) {
      const li = document.createElement('li');
      li.className = 'pending';
      li.title = `requestId=${requestId}`;
      li.append(span('badge', '대기'), span('text', text));
      items.push(li);
    }
    const list = this.find('.messages');
    list.replaceChildren(...items);
    list.scrollTop = list.scrollHeight;
    let duplicates = 0;
    this.stored.forEach((ids) => (duplicates += ids.size - 1));
    this.find('.distinct').textContent = this.seen.size;
    this.find('.duplicates').textContent = duplicates;
    this.renderBlocked();
  }

  // ── 차단 (SPEC-FDH-243-block-api §3.3) ──────────────────────────────────────────────
  // 익스텐션과 달리 확인 없이 바로 차단한다 — 시나리오를 빠르게 재현하려는 검증 도구라서다.

  /** 차단 목록을 받아 패널에 둔다. 받지 못하면 로그를 남기고 false — 부른 쪽이 연결하지 않는다. */
  async loadBlocked() {
    try {
      const response = await fetch('/v1/blocked-users', {
        headers: { Authorization: `Bearer ${this.token}` },
        cache: 'no-store',
      });
      const body = await response.json().catch(() => null);
      if (!response.ok) {
        this.log(`차단 목록 실패 ${response.status} ${body?.type ?? ''}`);
        return false;
      }
      this.blocked = new Set(body.userIds);
      this.log(`차단 목록 ${this.blocked.size}명`);
      this.render();
      return true;
    } catch (error) {
      this.log(`차단 목록 실패 ${error.message}`);
      return false;
    }
  }

  /**
   * 200이면 목록에 더하고 다시 그린다. 그 밖엔 목록을 바꾸지 않고 상태 코드·type을 남긴다.
   * 결과는 익스텐션 BlockStore.block과 같은 세 값 — 신고 뒤 차단(report.js)이 쓴다.
   */
  async block(userId) {
    try {
      const response = await fetch(`/v1/blocked-users/${userId}`, {
        method: 'PUT',
        headers: { Authorization: `Bearer ${this.token}` },
      });
      if (!response.ok) {
        const body = await response.json().catch(() => null);
        this.log(`차단 실패 ${userId.slice(0, 8)} ${response.status} ${body?.type ?? ''}`);
        return response.status === 409 ? 'full' : 'failed';
      }
      this.blocked.add(userId);
      this.log(`차단 ${userId.slice(0, 8)}`);
      this.render();
      return 'blocked';
    } catch (error) {
      this.log(`차단 실패 ${userId.slice(0, 8)} ${error.message}`);
      return 'failed';
    }
  }

  blockButton(userId) {
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'block';
    button.textContent = '차단';
    button.addEventListener('click', () => this.block(userId));
    return button;
  }

  renderBlocked() {
    this.find('.blocked-count').textContent = this.blocked.size;
    this.find('.blocked-ids').textContent = [...this.blocked].map((id) => id.slice(0, 8)).join(' ');
  }

  setState(text, kind = '') {
    const state = this.find('.state');
    state.textContent = text;
    state.dataset.kind = kind;
  }

  log(text) {
    const list = this.find('.log');
    const li = document.createElement('li');
    li.textContent = `${new Date().toTimeString().slice(0, 8)} ${text}`;
    list.append(li);
    while (list.childElementCount > LOG_LIMIT) list.firstElementChild.remove();
    list.scrollTop = list.scrollHeight;
  }
}

function addPanel(user, room) {
  document.getElementById('panels').append(new Panel(user, room).el);
}

document.getElementById('server').textContent = location.host;
document.getElementById('add-panel').addEventListener('click', () => addPanel('U3', 'R1'));
DEFAULT_PANELS.forEach(([user, room]) => addPanel(user, room));
