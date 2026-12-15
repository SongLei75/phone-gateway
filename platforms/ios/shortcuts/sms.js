class SmsMenu {
  slots(slots) {
    if (!slots.length) return notice('设备没有可用卡槽');
    const menu = new Menu('选择短信卡槽');
    for (const slot of slots) {
      const label = slotLabel(slot);
      const sub = slot.subscription_id;
      const canSend = slot.can_send === true && slot.state !== 'ABSENT' && slot.slot <= PG.SMS_SLOT_MAX &&
        Number.isInteger(sub) && sub >= 0 && sub <= PG.SUBSCRIPTION_MAX;
      const disabled = slot.state === 'ABSENT' ? '' : ' · 不可发送';
      menu.add(canSend ? label : label + disabled, canSend ?
        'compose ' + slot.slot + ':' + sub : 'notice ' + label + '，不能发送短信');
    }
    return menu.page();
  }

  render(result, count, cursor) {
    if (count == null) {
      if (result.slots) return this.slots(result.slots);
      if (result.message) return notice(result.message);
      throw Error('invalid SMS result');
    }
    const rows = result.messages;
    if (!Array.isArray(rows) || rows.length > count) throw Error('invalid SMS page');
    const divider = '\n\n────────────\n\n';
    const message = rows.map(m => {
      const time = new Date(m.received_at).toLocaleString('zh-CN', {hour12:false});
      const label = m.slot == null ? '' : ' · SIM' + m.slot;
      return time + label + '\n' + (m.address || '未知发件人') + '\n' + m.body;
    }).join(divider);
    const remaining = count - rows.length;
    if (result.next_cursor != null && remaining > 0) {
      const next = result.next_cursor;
      if (!rows.length || next === cursor) throw Error('invalid SMS cursor');
      // Construct the next read locally. Never treat a returned value as a command.
      return {outcome:'ok', kind:'more', message:message + divider,
        next:smsList(remaining, next)};
    }
    return notice(message || (cursor ? '没有更多可见短信' : '暂时没有可见短信'));
  }

  static command(input) {
    if (input === 'recent' || input.startsWith('recent ')) {
      const count = input.slice(6).trim();
      return smsList(count || undefined);
    }
    // A dot cannot occur in a phone number or in wrapped standard Base64.
    const match = /^compose (\S+) ([+]?[0-9]+)\.([A-Za-z0-9+/=\s]+)$/.exec(input);
    if (!match) throw Error('invalid fields');
    return smsSend(match[1], match[2], text(match[3]));
  }
}
