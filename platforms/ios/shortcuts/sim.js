// One card snapshot builds both levels. A tap only selects a locally generated action.
class SimMenu {
  static error(result) {
    return result.code === 'RESULT_TOO_LARGE'
      ? 'SIM 信息超出单次回执上限，请在目标设备的诊断工具中查看完整配置。'
      : result.message;
  }

  constructor(actions, canSwitch) {
    this.actions = actions;
    this.canSwitch = canSwitch && actions.includes(PG.SWITCH);
  }

  slots(slots) {
    if (!slots.length) return notice('设备没有可用卡槽');
    const menu = new Menu('选择 SIM 卡');
    for (const slot of slots) {
      const label = slotLabel(slot);
      const ready = ['READY','LOADED'].includes(slot.state);
      if (!ready) {
        menu.add(label, 'notice ' + label);
      } else if (Array.isArray(slot.profiles) && slot.profiles.length) {
        menu.add(label, 'page ' + JSON.stringify(this.profiles(slot)));
      } else {
        // A regular SIM, unavailable OMAPI, or an overview too large to include profiles.
        const card = new Menu(label);
        if (this.actions.includes(PG.SHOW))
          card.add('查看订阅信息', simCommand(slot.slot, PG.SHOW));
        if (!Array.isArray(slot.profiles) && this.actions.includes(PG.LIST))
          card.add('读取卡内配置', simCommand(slot.slot, PG.LIST));
        menu.add(label, card.labels.length ? 'page ' + JSON.stringify(card.page()) : 'notice ' + this.details(slot));
      }
    }
    return menu.page();
  }

  profiles(slot) {
    if (!slot.profiles.length) return notice('卡内没有可用配置');
    const menu = new Menu(this.canSwitch ? '点击切换指定卡片' : '查看卡片配置');
    const current = slot.state || !this.actions.includes(PG.SHOW)
      ? 'notice ' + this.details(slot) : simCommand(slot.slot, PG.SHOW);
    for (const profile of slot.profiles) {
      const active = profile.status === 'active';
      const name = profile.name && profile.name !== profile.id ? profile.name.trim() : '未命名配置';
      const action = active ? current :
        this.canSwitch && profile.status === 'inactive' ? simCommand(slot.slot, PG.SWITCH, profile.id) :
        'notice 未授权远程切卡或配置状态不可用';
      menu.add(name + (active ? ' · 使用中' : ''), action);
    }
    return menu.page();
  }

  details(slot) {
    return [slotLabel(slot), slot.carrier, slot.state, slot.subscription_details]
      .filter(Boolean).join('\n');
  }

  render(result) {
    if (result.slots) return this.slots(result.slots);
    if (result.profiles) return this.profiles(result);
    if (result.message) return notice(result.message);
    return notice(this.details(result));
  }
}
