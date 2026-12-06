// 신고 — SPEC-FDH-239-report-api §3.6. app.js의 Panel에 덧붙인다.
// 파일을 나눈 이유: 차단(FDH-243) 등 다른 기능도 메시지 행에 버튼을 더하므로 app.js의 같은 줄을 서로 고치지 않게 한다.
'use strict';

/** 사유 코드(SPEC §3.2) — 자동완성만 돕는다. 페이지는 검증하지 않는다 — 서버 거부를 그대로 보기 위해서다. */
const REPORT_REASONS = ['ABUSE', 'SPOILER', 'ADVERTISING', 'FLOOD', 'OTHER'];

{
  const reasons = document.createElement('datalist');
  reasons.id = 'report-reasons';
  for (const code of REPORT_REASONS) reasons.append(new Option(code));
  document.body.append(reasons);

  const render = Panel.prototype.render;

  /** 목록을 그린 뒤 메시지 행마다 「신고」를 붙인다. 자기 메시지 행에도 둔다(own-message 확인용). */
  Panel.prototype.render = function () {
    render.call(this);
    for (const li of this.find('.messages').children) {
      const message = this.messages.get(li.title); // 메시지 행만 title = messageId — 알림 줄·대기 행은 건너뛴다
      if (!message) continue;
      const button = document.createElement('button');
      button.type = 'button';
      button.textContent = '신고';
      button.style.cssText = 'margin-left:auto;flex:none;padding:0 6px;font-size:11px';
      button.addEventListener('click', () => this.openReport(message));
      li.append(button);
    }
  };
}

/** 목록 아래 신고 줄을 연다 — 목록은 메시지가 올 때마다 다시 그려지므로 입력 줄은 목록 밖에 하나만 둔다. */
Panel.prototype.openReport = function (message) {
  if (!this.reportRow) {
    this.reportRow = document.createElement('div');
    this.reportRow.className = 'row';
    this.reportRow.innerHTML =
      '<span class="report-target"></span>' +
      '<input name="report-reason" list="report-reasons" placeholder="사유 코드" size="12" aria-label="신고 사유">' +
      '<input name="report-text" placeholder="직접 입력 사유" aria-label="직접 입력 사유" style="flex:1">' +
      '<button type="button" data-action="sendReport">신고 보내기</button>' +
      '<button type="button" data-action="closeReport">닫기</button>';
    this.find('.messages').after(this.reportRow);
  }
  this.reportTarget = message;
  this.clearAsk();
  this.reportRow.querySelector('.report-target').textContent =
    `신고 ${message.nickname ?? message.userId.slice(0, 8)} · ${message.id.slice(0, 10)}`;
  this.reportRow.querySelector('[name=report-reason]').focus();
};

Panel.prototype.closeReport = function () {
  this.reportRow?.remove();
  this.reportRow = null;
  this.reportTarget = null;
};

/** 입력 그대로 보낸다. stub 서버가 싣는 처리 구분 헤더(X-Report-Outcome)를 로그에 보인다. */
Panel.prototype.sendReport = async function () {
  const target = this.reportTarget;
  if (!target || !this.token) {
    this.log('연결되지 않았다');
    return;
  }
  const label = `신고 ${target.id.slice(0, 10)}`;
  try {
    const response = await fetch(`/v1/rooms/${this.roomId}/messages/${target.id}/reports`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${this.token}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({
        reason: this.reportRow.querySelector('[name=report-reason]').value,
        reasonText: this.reportRow.querySelector('[name=report-text]').value,
      }),
    });
    if (response.ok) {
      this.log(`${label} → ${response.headers.get('X-Report-Outcome') ?? '(처리 구분 헤더 없음)'}`);
      this.askBlock(target);
      return;
    }
    const problem = await response.json().catch(() => null);
    this.log(`${label} 실패 ${response.status} ${problem?.type ?? ''}`);
  } catch (error) {
    this.log(`${label} 실패 ${error.message}`);
  }
};

/**
 * 신고 뒤 차단 묻기 — 익스텐션 신고 모달의 완료 화면처럼 200이면 처리 구분과 관계없이 묻고, 「차단」은 확인 없이 보낸다
 * (PRD-FDH-243 US-4). 차단 기능(FDH-243)이 없는 페이지와 자기 메시지에는 묻지 않는다.
 */
Panel.prototype.askBlock = function (target) {
  this.clearAsk();
  if (typeof this.block !== 'function' || target !== this.reportTarget || target.userId === this.token) return;
  const ask = document.createElement('span');
  ask.className = 'report-ask';
  ask.append(`${target.nickname ?? target.userId.slice(0, 8)} 님을 차단할까요? `);
  const button = document.createElement('button');
  button.type = 'button';
  button.dataset.action = 'blockReported';
  button.textContent = '차단';
  ask.append(button);
  this.reportRow.append(ask);
};

Panel.prototype.clearAsk = function () {
  this.reportRow?.querySelector('.report-ask')?.remove();
};

/** 차단됨 → 신고 줄을 닫는다(그 사람 행은 이미 사라졌다) · 가득 참 → 「차단」을 없앤다 · 실패 → 다시 누를 수 있다. */
Panel.prototype.blockReported = async function () {
  const target = this.reportTarget;
  const button = this.reportRow?.querySelector('[data-action=blockReported]');
  if (!target || !button) return;
  button.disabled = true;
  const result = await this.block(target.userId);
  if (result === 'blocked') this.closeReport();
  else if (result === 'full') button.remove();
  else button.disabled = false;
};
