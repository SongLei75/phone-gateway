// Keep presentation on the producer. Only this adapter generates navigation and commands.
class Menu {
  constructor(title) {
    this.title = title;
    this.labels = [];
    this.commands = [];
  }

  add(label, command) {
    // Native Shortcuts returns the chosen text. Disambiguate only actual collisions.
    let unique = label;
    for (let n = 2; unique === '取消' || this.labels.includes(unique); n++)
      unique = label + ' · 同名 ' + n;
    this.labels.push(unique);
    this.commands.push(command);
  }

  page() {
    return {outcome:'ok', kind:'menu', title:this.title, labels:[...this.labels, '取消'], commands:[...this.commands, 'stop']};
  }
}

function notice(message) {
  return {outcome:'ok', kind:'message', message};
}

function slotLabel(slot) {
  if (!Number.isInteger(slot.slot) || slot.slot < 0) throw Error('invalid slot');
  const state = {ABSENT:'未插卡', PIN_REQUIRED:'需要 PIN'}[slot.state];
  const name = slot.name || slot.display_name || slot.carrier;
  const fallback = slot.subscription_id == null ? '未就绪' : '订阅 ' + slot.subscription_id;
  return 'SIM' + slot.slot + ' ' + (state || name || fallback);
}
