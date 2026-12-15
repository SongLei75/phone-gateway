// One signing and reply bridge for all modules. The native adapter owns HTTP and user input.
function prepare(input) {
  const command = /^(compose|recent)( |$)/.test(input) ? SmsMenu.command(input) : input;
  const [module, op, arg, cursor] = command.split(' ', 4);
  const sealed = module === PG.SMS || (module === PG.SIM && arg !== PG.SWITCH);
  let view = sealed ? module.slice(1) : 'plain';
  if (module === PG.SMS && op === PG.LIST) {
    if (cursor !== undefined && !validCursor(cursor)) throw Error('invalid cursor');
    view += ':' + listCount(arg) + ':' + (cursor || '');
  }
  return {outcome:'ok', ...sign(command, sealed), view};
}

function render(input) {
  const [,id,view,encoded,...options] = input.split(' ');
  const result = openResult(id, encoded);
  const [module, count, cursor] = view.split(':');
  if (result.outcome !== 'ok') {
    const message = '/' + module === PG.SIM ? SimMenu.error(result) : result.message;
    return {outcome:'error', code:result.code, message:message || '操作失败'};
  }
  switch ('/' + module) {
    case PG.SIM: {
      const actions = options.join(' ').split(/[^a-z_]+/);
      return new SimMenu(actions, result.can_switch === true).render(result);
    }
    case PG.SMS:
      return new SmsMenu().render(result, count === undefined ? null : listCount(count), cursor);
    default: throw Error('unknown module');
  }
}

// Shortcuts wraps long Base64 values. Template literals tolerate line breaks.
const input = text(`__PG_COMMAND_B64__`);
try {
  const result = input.startsWith('reply ') ? render(input) : prepare(input);
  document.body.textContent = JSON.stringify(result);
} catch (_) {
  const message = input.startsWith('recent') ? '请输入 1 到 ' + PG.SMS_LIST_MAX + ' 之间的整数。' :
    input.startsWith('compose ') ? '请检查收件号码和短信长度。' : '无法处理命令或验证设备回执。';
  document.body.textContent = JSON.stringify({outcome:'error', message});
}
