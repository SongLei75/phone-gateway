// Runtime-neutral JS codec. The build supplies PG from wire.json.
function checkedCommand(command) {
  if (!command.startsWith('/') || /[\r\n\x00]/.test(command) ||
      new TextEncoder().encode(command).length > PG.COMMAND_BYTES) throw Error('invalid command');
  return command;
}

function listCount(value) {
  if (value === undefined) return PG.SMS_LIST_MAX;
  const count = Number(value);
  if (!/^[0-9]+$/.test(value) || count < 1 || count > PG.SMS_LIST_MAX)
    throw Error('invalid count');
  return count;
}

function validCursor(value) {
  return typeof value === 'string' && value.length <= PG.CURSOR_BYTES && /^[A-Za-z0-9._-]+$/.test(value);
}

function smsList(count, cursor) {
  const parts = [PG.SMS, PG.LIST];
  if (count !== undefined) parts.push(listCount(count));
  if (cursor !== undefined) {
    if (count === undefined || !validCursor(cursor)) throw Error('invalid cursor');
    parts.push(cursor);
  }
  return checkedCommand(parts.join(' '));
}

function smsSend(target, number, body) {
  const digits = number.replace(/^\+/, '');
  const parts = /^(\d+)(?::(\d+))?$/.exec(target);
  if (!parts || Number(parts[1]) > PG.SMS_SLOT_MAX ||
      (parts[2] !== undefined && Number(parts[2]) > PG.SUBSCRIPTION_MAX) || !/^\d+$/.test(digits) ||
      digits.length < PG.NUMBER_MIN || digits.length > PG.NUMBER_MAX ||
      !body.trim() || body.includes('\0')) throw Error('invalid SMS');
  return checkedCommand([PG.SMS, target, PG.SEND, number, JSON.stringify(body)].join(' '));
}

function simCommand(slot, action, id) {
  if (!Number.isInteger(slot) || slot < 0 || slot > PG.SIM_SLOT_MAX ||
      ![PG.SHOW, PG.LIST, PG.SWITCH].includes(action)) throw Error('invalid SIM command');
  const fields = [PG.SIM, slot, action];
  if (action === PG.SWITCH) {
    if (typeof id !== 'string' || !/^\d+$/.test(id) ||
        id.length < PG.ICCID_MIN || id.length > PG.ICCID_MAX) throw Error('invalid profile');
    fields.push(id);
  }
  return checkedCommand(fields.join(' '));
}
