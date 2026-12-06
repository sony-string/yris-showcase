// 클린챗 — SPEC-FDH-240-cleanbot-api §3.4. app.js의 Panel에 덧붙인다.
// 파일을 나눈 이유: 신고(report.js)·차단처럼 메시지 행을 고치는 기능끼리 app.js의 같은 줄을 서로 고치지 않게 한다.
// 눌러서 보기는 두지 않는다(FR-4는 익스텐션 몫).
'use strict';

/** 가림 문구 — SPEC-FDH-240-cleanbot-ui §3.2 ko. */
const CLEANBOT_MASK = '클린챗이 가린 메시지';

{
  const loadRecent = Panel.prototype.loadRecent;
  const fetchRecent = Panel.prototype.fetchRecent;
  const onChat = Panel.prototype.onChat;
  const render = Panel.prototype.render;

  /**
   * 입장·다시 연결 때 최근 50개 조회와 함께 설정을 읽는다(ARCH-FDH-240 §5.3). 설정을 먼저 읽어, 목록이 원문으로 그려졌다가 가려지는 일과
   * 「연결됨」 뒤에 스위치가 바뀌는 일을 없앤다.
   */
  Panel.prototype.loadRecent = async function (...args) {
    await this.loadCleanbot();
    await loadRecent.apply(this, args);
  };

  /** 최근 50개의 moderation을 받은 값 그대로 기억한다. */
  Panel.prototype.fetchRecent = async function () {
    const recent = await fetchRecent.call(this);
    recent?.forEach((message) => this.moderationOf().set(message.messageId, message.moderation));
    return recent;
  };

  /** 실시간 원소의 f — 없으면 통과(clean)로 읽는다. */
  Panel.prototype.onChat = function (body) {
    for (const element of arrayOf(body)) this.moderationOf().set(element.i, element.f ?? 'clean');
    onChat.call(this, body);
  };

  /** 메시지 행마다 본문 뒤에 처리 상태 꼬리표를 붙이고, 가릴 행은 본문 자리에 가림 문구를 그린다. */
  Panel.prototype.render = function () {
    render.call(this);
    const button = this.cleanbotButton();
    button.textContent = `클린챗 ${this.cleanbot === false ? '꺼짐' : '켜짐'}`;
    for (const li of this.find('.messages').children) {
      const message = this.messages.get(li.title); // 메시지 행만 title = messageId — 알림 줄·대기 행은 건너뛴다
      if (!message) continue;
      const moderation = this.moderationOf().get(message.id);
      const text = li.querySelector('.text');
      if (this.masks(message, moderation)) {
        text.textContent = CLEANBOT_MASK;
        text.style.color = 'var(--muted)';
      }
      const tag = span('moderation', `[${moderation}]`);
      tag.style.cssText = 'flex:none;color:var(--muted);font-size:11px';
      text.after(tag);
    }
  };
}

/** messageId → 받은 처리 상태. 처리 상태는 저장 뒤 바뀌지 않아 목록을 비워도 그대로 둔다. */
Panel.prototype.moderationOf = function () {
  this.moderations ??= new Map();
  return this.moderations;
};

/** ARCH-FDH-240 §5.3 세 조건 — 처리 상태 가림 · 남의 메시지 · 클린챗 켜짐(응답 전·읽기 실패는 켜짐). */
Panel.prototype.masks = function (message, moderation) {
  return moderation === 'profanity' && message.userId !== this.token && this.cleanbot !== false;
};

/** 사용자 선택 옆 「클린챗」 스위치 — 처음 그릴 때 한 번 만든다. */
Panel.prototype.cleanbotButton = function () {
  let button = this.find('[data-action=toggleCleanbot]');
  if (!button) {
    button = document.createElement('button');
    button.type = 'button';
    button.dataset.action = 'toggleCleanbot';
    this.find('[name=user]').after(button);
  }
  return button;
};

/** 패널 사용자의 설정을 읽는다. 읽지 못하면 로그를 남기고 켜짐으로 둔다. */
Panel.prototype.loadCleanbot = async function () {
  try {
    const response = await fetch('/v1/chat/settings/cleanbot', {
      headers: { Authorization: `Bearer ${this.token}` },
      cache: 'no-store',
    });
    const body = await response.json().catch(() => null);
    if (!response.ok || typeof body?.enabled !== 'boolean') {
      throw new Error(`${response.status} ${body?.type ?? ''}`);
    }
    this.cleanbot = body.enabled;
  } catch (error) {
    this.cleanbot = true;
    this.log(`클린챗 설정 읽기 실패 ${error.message} — 켜짐으로 둔다`);
  }
  this.log(`클린챗 ${this.cleanbot ? '켜짐' : '꺼짐'}`);
  this.render();
};

/** PUT 성공 응답 뒤에만 스위치와 목록을 다시 그린다. 실패하면 스위치를 그대로 두고 로그를 남긴다. */
Panel.prototype.toggleCleanbot = async function () {
  if (!this.token) {
    this.log('연결되지 않았다');
    return;
  }
  const button = this.cleanbotButton();
  const enabled = this.cleanbot === false;
  button.disabled = true;
  try {
    const response = await fetch('/v1/chat/settings/cleanbot', {
      method: 'PUT',
      headers: { Authorization: `Bearer ${this.token}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({ enabled }),
    });
    const body = await response.json().catch(() => null);
    if (!response.ok) {
      this.log(`클린챗 설정 저장 실패 ${response.status} ${body?.type ?? ''}`);
      return;
    }
    this.cleanbot = body.enabled;
    this.log(`클린챗 ${this.cleanbot ? '켜짐' : '꺼짐'} 저장`);
    this.render();
  } catch (error) {
    this.log(`클린챗 설정 저장 실패 ${error.message}`);
  } finally {
    button.disabled = false;
  }
};
